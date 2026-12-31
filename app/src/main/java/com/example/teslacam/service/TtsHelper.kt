package com.example.teslacam.service

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.teslacam.data.AppPreferences
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/** v1.2.1: TTS 준비·발화·오류 상태를 화면으로 전달하는 리스너(모두 기본 no-op). */
interface TtsListener {
    fun onTtsReady() {}
    fun onTtsIssue(message: String) {}
    fun onTtsQueued() {}
    fun onTtsStarted() {}
    fun onTtsError(message: String) {}
}

/**
 * 한국어 안내 음성을 재생하는 TTS 래퍼.
 *
 * v1.2.1 변경:
 * - AudioAttributes를 `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` → **`USAGE_MEDIA`**로 바꿨다.
 *   갤럭시 + 차량 블루투스 / 폰 스피커 환경에서 내비 안내 스트림은 볼륨 0 또는 라우팅 누락으로
 *   무음이 될 수 있어, 일반 미디어(음성) 경로로 확실히 들리게 한다.
 * - 오디오 포커스 요청이 거절돼도 **발화를 계속 진행**한다(경고 로그만 남김).
 * - 초기화 실패(`TextToSpeech.ERROR`)·한국어 데이터 누락·발화 요청 거절·재생 오류를
 *   [TtsListener]로 알려 UI 상태 줄에 원인을 표시할 수 있게 했다.
 * - `STREAM_MUSIC` 볼륨이 0인지 조회한다(시스템 볼륨을 강제로 바꾸지는 않고 안내만 한다).
 *
 * v1.2.2 변경(더 사람스러운 음성):
 * - [TtsEnginePolicy]로 Google 한국어 TTS(`com.google.android.tts`)를 자동 우선 선택한다(설정에서 시스템 기본과 전환 가능).
 * - `engine.voices` 중 한국어 음성을 [TtsVoiceSelector]로 점수화해 고품질 음성을 고른다.
 *   네트워크가 없으면 네트워크 음성을 제외해 로컬 음성으로 안전하게 폴백한다.
 * - 말하기 속도(기본 0.96)와 피치(기본 1.00)를 설정값으로 적용한다.
 * - 발화 직전 [TtsTextPreprocessor]로 단위(`km`, `%`, `°C`)와 문장부호 호흡을 다듬는다.
 *
 * v1.2.3 변경(음성 미리듣기 앱 멈춤 수정):
 * - **원인**: `toCandidate()`가 음성 하나마다 `engine.defaultVoice` Binder IPC를 반복 호출했고
 *   (Google TTS는 음성이 수백 개), 그 변환·`setVoice`·`engine.voices`·`old.shutdown()`이 모두
 *   메인 스레드에서 실행돼 앱이 멈췄다.
 * - 음성 목록 조회·한국어 필터·`setVoice`·`setSpeechRate/Pitch`·엔진 종료·생성을 **단일 작업 스레드**로 옮겼다.
 * - `defaultVoice`는 한국어 음성이 있을 때 **딱 한 번만** 조회하고, 비한국어 음성은 변환 전에 먼저 버린다.
 * - 엔진 세대 번호([TtsEngineGeneration])로 이전 엔진의 늦은 `onInit` 콜백을 무시한다.
 * - 속도·피치만 바뀌면 음성 재선택 없이 `setSpeechRate`·`setPitch`만 적용한다([TtsSettingsDiff]).
 * - `setVoice` 실패·예외 시 로컬 한국어 음성으로 즉시 폴백한다.
 * - 음성 목록은 [loadKoreanVoices]로 비동기 조회한다(메인 스레드에서 `engine.voices`를 읽지 않음).
 */
class TtsHelper(
    context: Context,
    private val listener: TtsListener? = null,
    initialSettings: TtsSettings? = null
) {

    private val appContext = context.applicationContext
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val audioFocusRequest: AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(audioAttributes)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { }
            .build()

    @Volatile
    private var settings: TtsSettings = (initialSettings ?: AppPreferences(appContext).ttsSettings()).clamped()

    @Volatile
    private var tts: TextToSpeech? = null

    @Volatile
    private var ready = false

    @Volatile
    private var initFailed = false

    @Volatile
    private var released = false

    @Volatile
    private var activeUtteranceId: String? = null

    /**
     * v1.2.5: 엔진 초기화 전에 들어온 발화 대기 목록.
     * 차량 BT 연결 안내(QUEUE_FLUSH) 직후 브리핑(QUEUE_ADD)이 이어 들어와도
     * 앞 문장을 덮어쓰지 않고 순서대로 발화한다.
     */
    private data class PendingUtterance(
        val text: String,
        val queueMode: Int,
        val volume: Float
    )

    private val pendingLock = Any()
    private val pendingQueue = ArrayList<PendingUtterance>()

    private val hasFocus = AtomicBoolean(false)

    /** v1.2.3: 엔진 세대 번호. 재초기화할 때마다 증가해 이전 엔진의 늦은 콜백을 무시한다. */
    private val engineGeneration = TtsEngineGeneration()

    /** v1.2.3: TTS 엔진 Binder IPC를 메인 스레드 대신 순서대로 처리하는 단일 작업 스레드. */
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "MyTeslaTts").apply { isDaemon = true }
    }

    /** 음성 엔진이 초기화돼 발화할 수 있는 상태인지. */
    val isReady: Boolean get() = ready && !released

    /** 대기 중이거나 지금 발화 중인 문장이 있는지(실제 발화가 시작됐는지 판단용). */
    val hasPendingOrActiveSpeech: Boolean
        get() = synchronized(pendingLock) { pendingQueue.isNotEmpty() } || activeUtteranceId != null

    /** v1.2.5: 엔진 초기화 전 발화 대기를 큐 규칙에 맞게 넣는다. FLUSH면 기존 대기를 비운다. */
    private fun enqueuePending(item: PendingUtterance) {
        synchronized(pendingLock) {
            if (item.queueMode == TextToSpeech.QUEUE_FLUSH) pendingQueue.clear()
            pendingQueue.add(item)
        }
    }

    /** v1.2.5: 대기 중인 발화를 순서대로 꺼낸다. */
    private fun drainPending(): List<PendingUtterance> = synchronized(pendingLock) {
        val drained = pendingQueue.toList()
        pendingQueue.clear()
        drained
    }

    /** 지금 적용된 TTS 설정. */
    val currentSettings: TtsSettings get() = settings

    /** `STREAM_MUSIC` 볼륨이 0인지(폰 미디어 볼륨이 꺼져 있는지). */
    val isMediaVolumeZero: Boolean
        get() = try {
            audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
        } catch (e: Exception) {
            false
        }

    init {
        val generation = engineGeneration.next()
        runOnWorker { createEngine(generation) }
    }

    /** 작업 스레드에 작업을 넣는다. 종료된 뒤 들어온 작업은 조용히 버린다. */
    private fun runOnWorker(task: () -> Unit) {
        try {
            worker.execute {
                try {
                    task()
                } catch (e: Exception) {
                    Log.w(TAG, "TTS 작업 실패: ${e.javaClass.simpleName}", e)
                }
            }
        } catch (e: RejectedExecutionException) {
            Log.w(TAG, "TTS 작업 거부(이미 종료됨)")
        }
    }

    /** 반드시 작업 스레드에서 호출한다. */
    private fun createEngine(generation: Int) {
        if (released || !engineGeneration.isCurrent(generation)) return
        val enginePackage = TtsEnginePolicy.resolveEnginePackage(settings.enginePreference, installedTtsEngines())
        val callback = TextToSpeech.OnInitListener { status -> onEngineInit(generation, status) }
        val engine = try {
            if (enginePackage != null) {
                Log.i(TAG, "TTS 엔진 선택: $enginePackage")
                TextToSpeech(appContext, callback, enginePackage)
            } else {
                Log.i(TAG, "TTS 엔진 선택: 시스템 기본")
                TextToSpeech(appContext, callback)
            }
        } catch (e: Exception) {
            Log.w(TAG, "TextToSpeech 생성 실패: ${e.javaClass.simpleName}", e)
            if (!released && engineGeneration.isCurrent(generation)) {
                initFailed = true
                listener?.onTtsError(TtsFeedback.ENGINE_INIT_FAILED)
            }
            return
        }
        if (released || !engineGeneration.isCurrent(generation)) {
            // 생성 도중 설정이 바뀌었거나 종료됐으면 이 엔진은 바로 정리한다.
            try {
                engine.shutdown()
            } catch (e: Exception) {
                Log.w(TAG, "TTS 엔진 정리 실패: ${e.javaClass.simpleName}")
            }
            return
        }
        tts = engine
    }

    private fun onEngineInit(generation: Int, status: Int) {
        if (released || !engineGeneration.isCurrent(generation)) {
            // 이미 종료됐거나 새 엔진으로 교체된 뒤 늦게 도착한 초기화 콜백은 무시한다.
            return
        }
        if (status != TextToSpeech.SUCCESS) {
            ready = false
            initFailed = true
            Log.w(TAG, "TextToSpeech 초기화 실패: $status")
            listener?.onTtsError(TtsFeedback.initFailed(status))
            return
        }
        // v1.2.3: 음성 목록 조회·setVoice 같은 Binder IPC가 메인 스레드를 막지 않도록 작업 스레드에서 설정한다.
        runOnWorker {
            if (released || !engineGeneration.isCurrent(generation)) return@runOnWorker
            val engine = tts ?: return@runOnWorker
            val languageMissing = configureEngine(engine)
            if (released || !engineGeneration.isCurrent(generation)) return@runOnWorker
            ready = true
            initFailed = false
            if (languageMissing) {
                Log.w(TAG, TtsFeedback.LANGUAGE_MISSING)
                listener?.onTtsIssue(TtsFeedback.LANGUAGE_MISSING)
            }
            listener?.onTtsReady()

            val queued = drainPending()
            if (queued.isNotEmpty()) {
                queued.forEachIndexed { index, item ->
                    val utteranceId = newUtteranceId()
                    activeUtteranceId = utteranceId
                    // 첫 대기는 저장된 큐 모드(보통 FLUSH), 뒤이은 대기(BT 연결 안내 뒤 브리핑)는 ADD로 이어 말한다.
                    val mode = if (index == 0) item.queueMode else TextToSpeech.QUEUE_ADD
                    speakNow(engine, item.text, mode, item.volume, utteranceId)
                }
            }
        }
    }

    /** 엔진 설정(작업 스레드 전용). 한국어 데이터가 없어 기본 언어로 대체했으면 true. */
    private fun configureEngine(engine: TextToSpeech): Boolean {
        engine.setAudioAttributes(audioAttributes)
        val languageMissing = applyVoiceAndTuning(engine)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                finishUtterance(utteranceId)
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                finishUtterance(utteranceId)
            }

            override fun onError(utteranceId: String?) {
                val isActive = utteranceId == null || utteranceId == activeUtteranceId
                finishUtterance(utteranceId)
                if (isActive) listener?.onTtsError(TtsFeedback.PLAYBACK_FAILED)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                finishUtterance(utteranceId)
                listener?.onTtsError(TtsFeedback.playbackFailed(errorCode))
            }
        })
        return languageMissing
    }

    /** 말하기 속도·피치만 적용한다(음성 목록 IPC 없음). 작업 스레드 전용. */
    private fun applyTuning(engine: TextToSpeech) {
        engine.setSpeechRate(TtsVoiceSelector.clampRate(settings.speechRate))
        engine.setPitch(TtsVoiceSelector.clampPitch(settings.pitch))
    }

    /**
     * 속도·피치를 적용하고 한국어 음성 중 가장 자연스러운 음성을 고른다.
     * 한국어 데이터가 없어 기본 언어로 대체했으면 true. 작업 스레드 전용.
     */
    private fun applyVoiceAndTuning(engine: TextToSpeech): Boolean {
        applyTuning(engine)

        val koreanResult = engine.setLanguage(Locale.KOREAN)
        val languageMissing = koreanResult == TextToSpeech.LANG_MISSING_DATA ||
            koreanResult == TextToSpeech.LANG_NOT_SUPPORTED
        if (languageMissing) {
            engine.setLanguage(Locale.getDefault())
        }

        try {
            applySelectedKoreanVoice(engine)
        } catch (e: Exception) {
            Log.w(TAG, "TTS 음성 선택 실패(기본 한국어 음성 유지): ${e.javaClass.simpleName}")
        }
        return languageMissing
    }

    /**
     * v1.2.3: 엔진 음성 목록을 한 번만 읽어 한국어만 먼저 추린 뒤 고른다.
     * `engine.defaultVoice` 조회는 한국어 음성이 있을 때 딱 한 번만 한다.
     */
    private fun applySelectedKoreanVoice(engine: TextToSpeech) {
        val nativeVoices = engine.voices ?: return
        if (nativeVoices.isEmpty()) return
        val koreanNatives = nativeVoices.filter { isKoreanVoice(it) }
        if (koreanNatives.isEmpty()) return
        val candidates = TtsVoiceCatalog.koreanCandidates(
            voices = koreanNatives.map { toInfo(it) },
            defaultVoiceNameProvider = { runCatching { engine.defaultVoice?.name }.getOrNull() }
        )
        val chosen = TtsVoiceSelector.pickPreferred(candidates, settings.voiceName, isNetworkAvailable()) ?: return
        val native = koreanNatives.firstOrNull { it.name == chosen.name } ?: return
        val result = try {
            engine.setVoice(native)
        } catch (e: Exception) {
            Log.w(TAG, "TTS setVoice 예외: ${e.javaClass.simpleName}")
            TextToSpeech.ERROR
        }
        if (result == TextToSpeech.ERROR) {
            Log.w(TAG, "TTS 음성 설정 실패: ${chosen.name}")
            // v1.2.3: 네트워크 음성 선택 실패·지연 시 로컬 한국어 음성으로 즉시 폴백한다.
            fallbackToLocalKoreanVoice(engine, koreanNatives, candidates, chosen.name)
        }
    }

    private fun fallbackToLocalKoreanVoice(
        engine: TextToSpeech,
        koreanNatives: List<Voice>,
        candidates: List<TtsVoiceSelector.VoiceCandidate>,
        failedName: String
    ) {
        val local = TtsVoiceCatalog.pickBestLocal(candidates, excludedName = failedName) ?: return
        val native = koreanNatives.firstOrNull { it.name == local.name } ?: return
        try {
            val fallbackResult = engine.setVoice(native)
            if (fallbackResult == TextToSpeech.ERROR) {
                Log.w(TAG, "TTS 로컬 음성 폴백 실패: ${local.name}")
            } else {
                Log.i(TAG, "TTS 로컬 음성 폴백: ${local.name}")
            }
        } catch (e: Exception) {
            Log.w(TAG, "TTS 로컬 음성 폴백 예외: ${e.javaClass.simpleName}")
        }
    }

    private fun isKoreanVoice(voice: Voice): Boolean = toInfo(voice).isKorean

    /** Android Voice → 순수 메타데이터(IPC 없음). */
    private fun toInfo(voice: Voice): TtsVoiceCatalog.VoiceInfo {
        val locale = voice.locale
        return TtsVoiceCatalog.VoiceInfo(
            name = voice.name.orEmpty(),
            language = locale?.language.orEmpty(),
            country = locale?.country.orEmpty(),
            quality = voice.quality,
            requiresNetwork = voice.isNetworkConnectionRequired
        )
    }

    /**
     * v1.2.3: 지금 엔진에서 쓸 수 있는 한국어 음성 목록(선호 점수 높은 순)을 **작업 스레드에서** 읽어
     * [onResult]로 넘긴다. 콜백은 작업 스레드에서 호출되므로 UI 갱신은 호출자가 메인 스레드로 옮긴다.
     */
    fun loadKoreanVoices(onResult: (List<TtsVoiceSelector.VoiceCandidate>) -> Unit) {
        if (released || !ready) {
            onResult(emptyList())
            return
        }
        runOnWorker {
            if (released || !ready) {
                onResult(emptyList())
                return@runOnWorker
            }
            onResult(koreanVoicesNow())
        }
    }

    /** 작업 스레드 전용. */
    private fun koreanVoicesNow(): List<TtsVoiceSelector.VoiceCandidate> {
        val engine = tts ?: return emptyList()
        return try {
            val nativeVoices = engine.voices ?: return emptyList()
            val koreanNatives = nativeVoices.filter { isKoreanVoice(it) }
            val candidates = TtsVoiceCatalog.koreanCandidates(
                voices = koreanNatives.map { toInfo(it) },
                defaultVoiceNameProvider = { runCatching { engine.defaultVoice?.name }.getOrNull() }
            )
            TtsVoiceCatalog.sortedForDisplay(candidates, isNetworkAvailable())
        } catch (e: Exception) {
            Log.w(TAG, "TTS 음성 목록 조회 실패: ${e.javaClass.simpleName}")
            emptyList()
        }
    }

    /**
     * 설정 화면에서 바꾼 속도·피치·음성·엔진을 반영한다.
     * v1.2.3: 실제 변경분만 작업 스레드에서 적용한다. 속도·피치만 바뀌면 음성 목록을 다시 읽지 않는다.
     */
    fun updateSettings(newSettings: TtsSettings) {
        val safe = newSettings.clamped()
        val previous = settings
        settings = safe
        if (released) return
        when (TtsSettingsDiff.classify(previous, safe)) {
            TtsSettingsChange.NONE -> Unit
            TtsSettingsChange.TUNING_ONLY -> runOnWorker {
                if (released) return@runOnWorker
                val engine = tts ?: return@runOnWorker
                if (!ready) return@runOnWorker
                applyTuning(engine)
            }
            TtsSettingsChange.VOICE_RESELECT -> runOnWorker {
                if (released) return@runOnWorker
                val engine = tts ?: return@runOnWorker
                if (!ready) return@runOnWorker
                applyVoiceAndTuning(engine)
            }
            TtsSettingsChange.ENGINE_REINIT -> reinitEngine()
        }
    }

    /**
     * 엔진 교체. 세대 번호를 먼저 올려 이전 엔진의 늦은 콜백을 무효화하고,
     * 이전 엔진 종료(`shutdown`)와 새 엔진 생성은 작업 스레드에서 한다.
     */
    private fun reinitEngine() {
        val generation = engineGeneration.next()
        ready = false
        initFailed = false
        val old = tts
        tts = null
        runOnWorker {
            if (released) return@runOnWorker
            try {
                old?.shutdown()
            } catch (e: Exception) {
                Log.w(TAG, "TTS 엔진 재초기화 중 종료 실패: ${e.javaClass.simpleName}")
            }
            if (released || !engineGeneration.isCurrent(generation)) return@runOnWorker
            createEngine(generation)
        }
    }

    /**
     * [text]를 읽는다.
     *
     * @param queueMode [TextToSpeech.QUEUE_FLUSH] 또는 [TextToSpeech.QUEUE_ADD].
     * @param queueIfNotReady TTS 엔진이 아직 초기화되지 않았을 때 문장을 보관했다가
     *                        준비되면 읽을지 여부. 서비스는 false(다음 위치 업데이트에서 다시 시도),
     *                        화면의 브리핑 버튼은 true를 사용한다.
     * @return 이번 호출에서 발화를 요청(또는 준비 후 발화 대기)했으면 true.
     */
    fun speak(
        text: String,
        queueMode: Int = TextToSpeech.QUEUE_FLUSH,
        queueIfNotReady: Boolean = false,
        volume: Float = 1.0f
    ): Boolean {
        if (released) {
            listener?.onTtsError(TtsFeedback.ENGINE_RELEASED)
            return false
        }
        val clampedVolume = volume.coerceIn(0f, 1f)
        if (!ready) {
            if (initFailed) {
                listener?.onTtsError(TtsFeedback.ENGINE_INIT_FAILED)
                return false
            }
            if (queueIfNotReady) {
                enqueuePending(PendingUtterance(text, queueMode, clampedVolume))
                listener?.onTtsQueued()
            } else {
                listener?.onTtsError(TtsFeedback.NOT_READY)
            }
            return false
        }
        return enqueueSpeak(text, queueMode, clampedVolume)
    }

    /** v1.2.3: 발화도 작업 스레드 큐에 넣어 설정 적용(setVoice·setSpeechRate) 뒤에 순서대로 실행한다. */
    private fun enqueueSpeak(text: String, queueMode: Int, volume: Float): Boolean {
        val utteranceId = newUtteranceId()
        activeUtteranceId = utteranceId
        runOnWorker {
            if (released) {
                finishUtterance(utteranceId)
                return@runOnWorker
            }
            val engine = tts
            if (engine == null || !ready) {
                // 그 사이 엔진이 재초기화됨 → 준비되면 읽도록 대기에 넣는다.
                if (activeUtteranceId == utteranceId) activeUtteranceId = null
                if (!initFailed) {
                    enqueuePending(PendingUtterance(text, queueMode, volume))
                    listener?.onTtsQueued()
                } else {
                    listener?.onTtsError(TtsFeedback.NOT_READY)
                }
                return@runOnWorker
            }
            speakNow(engine, text, queueMode, volume, utteranceId)
        }
        return true
    }

    private fun newUtteranceId(): String = "mytesla_${UUID.randomUUID()}"

    /** 작업 스레드 전용. */
    private fun speakNow(
        engine: TextToSpeech,
        text: String,
        queueMode: Int,
        volume: Float,
        utteranceId: String
    ): Boolean {
        // 더 새로운 발화 요청이 이미 들어와 있으면 그 ID를 유지한다(연타 시 최신 요청 우선).
        if (activeUtteranceId == null) activeUtteranceId = utteranceId

        // v1.2.1: 포커스가 거절돼도 발화는 계속한다(무음으로 조용히 끝나지 않게).
        if (!hasFocus.get()) {
            val focusResult = try {
                audioManager.requestAudioFocus(audioFocusRequest)
            } catch (e: Exception) {
                Log.w(TAG, "${TtsFeedback.FOCUS_DENIED_NOTE}: ${e.javaClass.simpleName}")
                AudioManager.AUDIOFOCUS_REQUEST_FAILED
            }
            if (focusResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                hasFocus.set(true)
            } else {
                Log.w(TAG, "${TtsFeedback.FOCUS_DENIED_NOTE}: $focusResult")
            }
        }

        // 시스템 미디어 볼륨은 건드리지 않고 이 발화에만 KEY_PARAM_VOLUME 비율을 적용한다.
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume.coerceIn(0f, 1f))
        }
        // v1.2.2: 화면 표시용 원본은 그대로 두고, 엔진에 넘기는 문장만 호흡 좋게 다듬는다.
        val spokenText = TtsTextPreprocessor.prepare(text)
        val result = try {
            engine.speak(spokenText, queueMode, params, utteranceId)
        } catch (e: Exception) {
            Log.w(TAG, "TextToSpeech.speak 예외: ${e.javaClass.simpleName}")
            TextToSpeech.ERROR
        }
        if (result != TextToSpeech.SUCCESS) {
            if (activeUtteranceId == utteranceId) activeUtteranceId = null
            abandonFocusIfHeld()
            Log.w(TAG, "TextToSpeech.speak 실패: $result")
            listener?.onTtsError(TtsFeedback.speakRejected(result))
            return false
        }
        listener?.onTtsStarted()
        return true
    }

    private fun finishUtterance(utteranceId: String?) {
        if (utteranceId != null && utteranceId == activeUtteranceId) {
            activeUtteranceId = null
            abandonFocusIfHeld()
        }
    }

    private fun abandonFocusIfHeld() {
        if (hasFocus.compareAndSet(true, false)) {
            try {
                audioManager.abandonAudioFocusRequest(audioFocusRequest)
            } catch (e: Exception) {
                Log.w(TAG, "오디오 포커스 해제 실패: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun isNetworkAvailable(): Boolean = try {
        val connectivityManager =
            appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val network = connectivityManager?.activeNetwork
        val capabilities = if (network != null) connectivityManager?.getNetworkCapabilities(network) else null
        capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (e: Exception) {
        false
    }

    private fun installedTtsEngines(): List<String> {
        return try {
            val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
            appContext.packageManager.queryIntentServices(intent, 0)
                .mapNotNull { it.serviceInfo?.packageName }
                .distinct()
        } catch (e: Exception) {
            Log.w(TAG, "설치된 TTS 엔진 조회 실패: ${e.javaClass.simpleName}")
            emptyList()
        }
    }

    /** 서비스/화면 종료 시 반드시 호출한다. 엔진 종료도 작업 스레드에서 처리한다. */
    fun shutdown() {
        released = true
        engineGeneration.next()
        ready = false
        synchronized(pendingLock) { pendingQueue.clear() }
        activeUtteranceId = null
        abandonFocusIfHeld()
        val old = tts
        tts = null
        runOnWorker {
            try {
                old?.stop()
            } catch (e: Exception) {
                Log.w(TAG, "TTS stop 실패: ${e.javaClass.simpleName}")
            }
            try {
                old?.shutdown()
            } catch (e: Exception) {
                Log.w(TAG, "TTS shutdown 실패: ${e.javaClass.simpleName}")
            }
        }
        try {
            worker.shutdown()
        } catch (e: Exception) {
            Log.w(TAG, "TTS 작업 스레드 종료 실패: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        private const val TAG = "TtsHelper"
    }
}

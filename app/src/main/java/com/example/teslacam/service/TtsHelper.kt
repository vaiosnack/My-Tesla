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

    @Volatile
    private var pendingText: String? = null

    @Volatile
    private var pendingQueueMode: Int = TextToSpeech.QUEUE_FLUSH

    @Volatile
    private var pendingVolume: Float = 1.0f

    private val hasFocus = AtomicBoolean(false)

    /** 음성 엔진이 초기화돼 발화할 수 있는 상태인지. */
    val isReady: Boolean get() = ready && !released

    /** 대기 중이거나 지금 발화 중인 문장이 있는지(실제 발화가 시작됐는지 판단용). */
    val hasPendingOrActiveSpeech: Boolean get() = pendingText != null || activeUtteranceId != null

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
        initEngine()
    }

    private fun initEngine() {
        val enginePackage = TtsEnginePolicy.resolveEnginePackage(settings.enginePreference, installedTtsEngines())
        val callback = TextToSpeech.OnInitListener { status -> onEngineInit(status) }
        tts = try {
            if (enginePackage != null) {
                Log.i(TAG, "TTS 엔진 선택: $enginePackage")
                TextToSpeech(appContext, callback, enginePackage)
            } else {
                TextToSpeech(appContext, callback)
            }
        } catch (e: Exception) {
            Log.w(TAG, "TextToSpeech 생성 실패: ${e.javaClass.simpleName}", e)
            initFailed = true
            listener?.onTtsError(TtsFeedback.ENGINE_INIT_FAILED)
            null
        }
    }

    private fun onEngineInit(status: Int) {
        if (released) {
            // 이미 shutdown()된 뒤 늦게 도착한 초기화 콜백은 무시한다.
            return
        }
        if (status == TextToSpeech.SUCCESS) {
            val engine = tts
            if (engine != null) {
                val languageMissing = configureEngine(engine)
                ready = true
                initFailed = false
                if (languageMissing) {
                    Log.w(TAG, TtsFeedback.LANGUAGE_MISSING)
                    listener?.onTtsIssue(TtsFeedback.LANGUAGE_MISSING)
                }
                listener?.onTtsReady()

                val queued = pendingText
                pendingText = null
                if (queued != null) {
                    speakNow(queued, pendingQueueMode, pendingVolume)
                }
            }
        } else {
            ready = false
            initFailed = true
            Log.w(TAG, "TextToSpeech 초기화 실패: $status")
            listener?.onTtsError(TtsFeedback.initFailed(status))
        }
    }

    /** 엔진 설정. 한국어 데이터가 없어 기본 언어로 대체했으면 true. */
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

    /**
     * 속도·피치를 적용하고 한국어 음성 중 가장 자연스러운 음성을 고른다.
     * 한국어 데이터가 없어 기본 언어로 대체했으면 true.
     */
    private fun applyVoiceAndTuning(engine: TextToSpeech): Boolean {
        engine.setSpeechRate(TtsVoiceSelector.clampRate(settings.speechRate))
        engine.setPitch(TtsVoiceSelector.clampPitch(settings.pitch))

        val koreanResult = engine.setLanguage(Locale.KOREAN)
        val languageMissing = koreanResult == TextToSpeech.LANG_MISSING_DATA ||
            koreanResult == TextToSpeech.LANG_NOT_SUPPORTED
        if (languageMissing) {
            engine.setLanguage(Locale.getDefault())
        }

        try {
            val nativeVoices = engine.voices
            if (nativeVoices != null && nativeVoices.isNotEmpty()) {
                val candidates = nativeVoices.map { toCandidate(it, engine) }
                val chosen = TtsVoiceSelector.pickPreferred(
                    voices = candidates,
                    preferredName = settings.voiceName,
                    networkAvailable = isNetworkAvailable()
                )
                if (chosen != null) {
                    val native = nativeVoices.firstOrNull { it.name == chosen.name }
                    if (native != null) {
                        val result = engine.setVoice(native)
                        if (result == TextToSpeech.ERROR) {
                            Log.w(TAG, "TTS 음성 설정 실패: ${chosen.name}")
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "TTS 음성 선택 실패(기본 한국어 음성 유지): ${e.javaClass.simpleName}")
        }
        return languageMissing
    }

    private fun toCandidate(voice: Voice, engine: TextToSpeech): TtsVoiceSelector.VoiceCandidate {
        val defaultName = runCatching { engine.defaultVoice?.name }.getOrNull()
        val locale = voice.locale
        return TtsVoiceSelector.VoiceCandidate(
            name = voice.name.orEmpty(),
            language = locale?.language.orEmpty(),
            country = locale?.country.orEmpty(),
            quality = voice.quality,
            requiresNetwork = voice.isNetworkConnectionRequired,
            isDefault = !defaultName.isNullOrEmpty() && defaultName == voice.name
        )
    }

    /** 지금 엔진에서 쓸 수 있는 한국어 음성 목록(선호 점수 높은 순). 엔진 준비 전이면 빈 목록. */
    fun koreanVoices(): List<TtsVoiceSelector.VoiceCandidate> {
        val engine = tts ?: return emptyList()
        if (!ready) return emptyList()
        val online = isNetworkAvailable()
        return try {
            engine.voices?.map { toCandidate(it, engine) }.orEmpty()
                .filter { it.isKorean }
                .sortedWith(
                    compareByDescending<TtsVoiceSelector.VoiceCandidate> { TtsVoiceSelector.score(it, online) }
                        .thenByDescending { it.quality }
                        .thenBy { it.name }
                )
        } catch (e: Exception) {
            Log.w(TAG, "TTS 음성 목록 조회 실패: ${e.javaClass.simpleName}")
            emptyList()
        }
    }

    /** 설정 화면에서 바꾼 속도·피치·음성·엔진을 즉시 반영한다. */
    fun updateSettings(newSettings: TtsSettings) {
        val safe = newSettings.clamped()
        val engineChanged = safe.enginePreference != settings.enginePreference
        settings = safe
        if (released) return
        if (engineChanged) {
            val old = tts
            ready = false
            initFailed = false
            try {
                old?.shutdown()
            } catch (e: Exception) {
                Log.w(TAG, "TTS 엔진 재초기화 중 종료 실패: ${e.javaClass.simpleName}")
            }
            tts = null
            initEngine()
            return
        }
        val engine = tts
        if (ready && engine != null) {
            applyVoiceAndTuning(engine)
        }
    }

    /**
     * [text]를 읽는다.
     *
     * @param queueMode [TextToSpeech.QUEUE_FLUSH] 또는 [TextToSpeech.QUEUE_ADD].
     * @param queueIfNotReady TTS 엔진이 아직 초기화되지 않았을 때 문장을 보관했다가
     *                        준비되면 읽을지 여부. 서비스는 false(다음 위치 업데이트에서 다시 시도),
     *                        화면의 브리핑 버튼은 true를 사용한다.
     * @return 이번 호출에서 실제로 발화를 요청했으면 true.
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
                pendingText = text
                pendingQueueMode = queueMode
                pendingVolume = clampedVolume
                listener?.onTtsQueued()
            } else {
                listener?.onTtsError(TtsFeedback.NOT_READY)
            }
            return false
        }
        return speakNow(text, queueMode, clampedVolume)
    }

    private fun speakNow(text: String, queueMode: Int, volume: Float): Boolean {
        val engine = tts ?: run {
            listener?.onTtsError(TtsFeedback.ENGINE_INIT_FAILED)
            return false
        }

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

        val utteranceId = "mytesla_${UUID.randomUUID()}"
        activeUtteranceId = utteranceId
        // 시스템 미디어 볼륨은 건드리지 않고 이 발화에만 KEY_PARAM_VOLUME 비율을 적용한다.
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume.coerceIn(0f, 1f))
        }
        // v1.2.2: 화면 표시용 원본은 그대로 두고, 엔진에 넘기는 문장만 호흡 좋게 다듬는다.
        val spokenText = TtsTextPreprocessor.prepare(text)
        val result = engine.speak(spokenText, queueMode, params, utteranceId)
        if (result != TextToSpeech.SUCCESS) {
            activeUtteranceId = null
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

    /** 서비스/화면 종료 시 반드시 호출한다. */
    fun shutdown() {
        released = true
        ready = false
        pendingText = null
        activeUtteranceId = null
        abandonFocusIfHeld()
        tts?.stop()
        tts?.shutdown()
        tts = null
    }

    companion object {
        private const val TAG = "TtsHelper"
    }
}

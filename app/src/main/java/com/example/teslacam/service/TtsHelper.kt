package com.example.teslacam.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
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
 */
class TtsHelper(
    context: Context,
    private val listener: TtsListener? = null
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

    /** `STREAM_MUSIC` 볼륨이 0인지(폰 미디어 볼륨이 꺼져 있는지). */
    val isMediaVolumeZero: Boolean
        get() = try {
            audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
        } catch (e: Exception) {
            false
        }

    init {
        tts = TextToSpeech(appContext) { status ->
            if (released) {
                // 이미 shutdown()된 뒤 늦게 도착한 초기화 콜백은 무시한다.
            } else if (status == TextToSpeech.SUCCESS) {
                val engine = tts
                if (engine != null) {
                    val languageMissing = configureEngine(engine)
                    ready = true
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
                initFailed = true
                Log.w(TAG, "TextToSpeech 초기화 실패: $status")
                listener?.onTtsError(TtsFeedback.initFailed(status))
            }
        }
    }

    /** 엔진 설정. 한국어 데이터가 없어 기본 언어로 대체했으면 true. */
    private fun configureEngine(engine: TextToSpeech): Boolean {
        engine.setAudioAttributes(audioAttributes)
        val koreanResult = engine.setLanguage(Locale.KOREAN)
        val languageMissing = koreanResult == TextToSpeech.LANG_MISSING_DATA ||
            koreanResult == TextToSpeech.LANG_NOT_SUPPORTED
        if (languageMissing) {
            engine.setLanguage(Locale.getDefault())
        }
        engine.setSpeechRate(1.0f)
        engine.setPitch(1.0f)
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
        val result = engine.speak(text, queueMode, params, utteranceId)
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

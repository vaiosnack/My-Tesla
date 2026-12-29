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

/**
 * 한국어 안내 음성을 재생하는 TTS 래퍼.
 *
 * - AudioAttributes USAGE_ASSISTANCE_NAVIGATION_GUIDANCE를 사용해 차량 내비게이션 안내처럼
 *   블루투스 스피커로 라우팅되게 한다.
 * - 발화 동안 AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK 오디오 포커스를 요청해, 재생 중인 음악을
 *   완전히 끄지 않고 잠시 볼륨만 낮췄다가 발화가 끝나면 원래대로 돌아오게 한다.
 */
class TtsHelper(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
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

    init {
        tts = TextToSpeech(appContext) { status ->
            if (released) {
                // 이미 shutdown()된 뒤 늦게 도착한 초기화 콜백은 무시한다.
            } else if (status == TextToSpeech.SUCCESS) {
                val engine = tts
                if (engine != null) {
                    configureEngine(engine)
                    ready = true

                    val queued = pendingText
                    pendingText = null
                    if (queued != null) {
                        speakNow(queued, pendingQueueMode, pendingVolume)
                    }
                }
            } else {
                Log.w(TAG, "TextToSpeech 초기화 실패: $status")
            }
        }
    }

    private fun configureEngine(engine: TextToSpeech) {
        engine.setAudioAttributes(audioAttributes)
        val koreanResult = engine.setLanguage(Locale.KOREAN)
        if (koreanResult == TextToSpeech.LANG_MISSING_DATA ||
            koreanResult == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            Log.w(TAG, "한국어 TTS 데이터가 없어 기본 언어로 대체합니다.")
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
                finishUtterance(utteranceId)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                finishUtterance(utteranceId)
            }
        })
    }

    /**
     * [text]를 읽는다.
     *
     * @param queueMode [TextToSpeech.QUEUE_FLUSH] 또는 [TextToSpeech.QUEUE_ADD].
     * @param queueIfNotReady TTS 엔진이 아직 초기화되지 않았을 때 문장을 보관했다가
     *                        준비되면 읽을지 여부. 서비스는 false(다음 위치 업데이트에서 다시 시도),
     *                        화면의 테스트 버튼은 true를 사용한다.
     * @return 이번 호출에서 실제로 발화를 요청했으면 true.
     */
    fun speak(
        text: String,
        queueMode: Int = TextToSpeech.QUEUE_FLUSH,
        queueIfNotReady: Boolean = false,
        volume: Float = 1.0f
    ): Boolean {
        if (released) return false
        val clampedVolume = volume.coerceIn(0f, 1f)
        if (!ready) {
            if (queueIfNotReady) {
                pendingText = text
                pendingQueueMode = queueMode
                pendingVolume = clampedVolume
            }
            return false
        }
        return speakNow(text, queueMode, clampedVolume)
    }

    private fun speakNow(text: String, queueMode: Int, volume: Float): Boolean {
        val engine = tts ?: return false

        val focusResult = audioManager.requestAudioFocus(audioFocusRequest)
        if (focusResult != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            Log.w(TAG, "오디오 포커스를 얻지 못했습니다: $focusResult")
            return false
        }
        hasFocus.set(true)

        val utteranceId = "teslacam_${UUID.randomUUID()}"
        activeUtteranceId = utteranceId
        // v1.4.0 ③: 시스템 미디어 볼륨은 건드리지 않고 이 발화에만 KEY_PARAM_VOLUME 비율을 적용한다.
        // (주간 1.0 / 야간 기본 0.65 — NightVolumePolicy)
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume.coerceIn(0f, 1f))
        }
        val result = engine.speak(text, queueMode, params, utteranceId)
        if (result != TextToSpeech.SUCCESS) {
            activeUtteranceId = null
            abandonFocusIfHeld()
            return false
        }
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
            audioManager.abandonAudioFocusRequest(audioFocusRequest)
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

package com.example.teslacam.service

/**
 * v1.2.1: TTS 상태·오류를 화면에 보여 줄 한국어 문구(순수 Kotlin — JVM 단위 테스트 대상).
 *
 * 예전에는 TTS 초기화 실패·오디오 포커스 거절·재생 요청 실패가 Log.w만 남기고 조용히 끝나
 * 사용자가 왜 브리핑이 안 나오는지 알 수 없었다. 모든 실패 지점이 이 문구를 통해 UI로 전달된다.
 */
object TtsFeedback {
    const val ENGINE_QUEUED = "음성 엔진 준비 중…"
    const val ENGINE_INIT_FAILED = "음성 엔진 오류: 초기화 실패"
    const val LANGUAGE_MISSING = "한국어 음성 데이터가 없어 기본 음성으로 읽어요"
    const val ENGINE_RELEASED = "음성 엔진이 종료되어 읽을 수 없어요"
    const val NOT_READY = "음성 엔진이 아직 준비되지 않았어요"
    const val SPEAK_REJECTED = "음성 엔진 오류: 재생 요청이 거절됐어요"
    const val PLAYBACK_FAILED = "음성 재생 오류"
    const val MEDIA_VOLUME_ZERO = "미디어 볼륨이 꺼져 있어요 — 폰 볼륨을 올려 주세요"
    /** 오디오 포커스를 못 받아도 발화는 진행하므로 화면 오류가 아니라 참고 로그로만 남긴다. */
    const val FOCUS_DENIED_NOTE = "오디오 포커스를 얻지 못했지만 발화를 계속합니다"

    fun initFailed(status: Int): String = "$ENGINE_INIT_FAILED ($status)"
    fun speakRejected(code: Int): String = "$SPEAK_REJECTED ($code)"
    fun playbackFailed(errorCode: Int): String = "$PLAYBACK_FAILED ($errorCode)"

    /** 브리핑 상태 줄: 미디어 볼륨이 0이면 재생 중이어도 함께 경고한다. */
    fun briefingStatus(base: String, mediaVolumeZero: Boolean): String =
        if (mediaVolumeZero) "$base · $MEDIA_VOLUME_ZERO" else base

    /** 브리핑 미리보기 문장(너무 길면 말줄임). */
    fun preview(speech: String, maxChars: Int = 220): String {
        val oneLine = speech.replace(Regex("\\s+"), " ").trim()
        return if (oneLine.length <= maxChars) oneLine else oneLine.take(maxChars - 1).trimEnd() + "…"
    }
}

package com.example.teslacam.service

/**
 * v1.2.2: TTS 엔진·한국어 음성 선택과 말하기 속도/피치 범위를 다루는 순수 Kotlin 로직
 * (Android 의존 없음 — JVM 단위 테스트 대상).
 *
 * - Android `TextToSpeech`의 `Voice.quality` 값(100~500)과 같은 척도를 쓴다.
 * - 한국어(ko / ko-KR) 음성만 후보로 삼고, 품질이 높을수록, ko-KR이면, 로컬 음성이면 가점한다.
 * - 네트워크 음성(`isNetworkConnectionRequired` 또는 이름에 network 포함)은
 *   고품질(HIGH 이상)이고 네트워크가 사용 가능할 때만 우선 가점한다. 오프라인이면 제외해
 *   로컬 음성으로 안전하게 폴백한다.
 */
object TtsVoiceSelector {

    const val QUALITY_VERY_LOW = 100
    const val QUALITY_LOW = 200
    const val QUALITY_NORMAL = 300
    const val QUALITY_HIGH = 400
    const val QUALITY_VERY_HIGH = 500

    const val DEFAULT_SPEECH_RATE = 0.96f
    const val MIN_SPEECH_RATE = 0.90f
    const val MAX_SPEECH_RATE = 1.20f

    const val DEFAULT_PITCH = 1.00f
    const val MIN_PITCH = 0.90f
    const val MAX_PITCH = 1.10f

    fun clampRate(value: Float): Float =
        if (!value.isFinite()) DEFAULT_SPEECH_RATE else value.coerceIn(MIN_SPEECH_RATE, MAX_SPEECH_RATE)

    fun clampPitch(value: Float): Float =
        if (!value.isFinite()) DEFAULT_PITCH else value.coerceIn(MIN_PITCH, MAX_PITCH)

    data class VoiceCandidate(
        val name: String,
        val language: String,
        val country: String = "",
        val quality: Int = QUALITY_NORMAL,
        val requiresNetwork: Boolean = false,
        val isDefault: Boolean = false
    ) {
        val isKorean: Boolean get() = language.equals("ko", ignoreCase = true)
        val isNetworkVoice: Boolean get() = requiresNetwork || name.contains("network", ignoreCase = true)
    }

    /** 이 음성을 지금 환경에서 쓸 수 있는지와 선호도 점수. 쓸 수 없으면 -1. */
    fun score(voice: VoiceCandidate, networkAvailable: Boolean): Int {
        if (!voice.isKorean) return -1
        if (voice.requiresNetwork && !networkAvailable) return -1
        var score = voice.quality.coerceIn(QUALITY_VERY_LOW, QUALITY_VERY_HIGH)
        if (voice.country.equals("KR", ignoreCase = true)) score += 30
        if (voice.isNetworkVoice && networkAvailable && voice.quality >= QUALITY_HIGH) score += 120
        if (!voice.requiresNetwork) score += 10
        if (voice.isDefault) score += 5
        return score
    }

    /** 지금 환경에서 고를 수 있는 한국어 음성 중 가장 점수가 높은 것. 없으면 null. */
    fun selectBest(voices: List<VoiceCandidate>, networkAvailable: Boolean): VoiceCandidate? {
        return voices
            .filter { score(it, networkAvailable) >= 0 }
            .sortedWith(
                compareByDescending<VoiceCandidate> { score(it, networkAvailable) }
                    .thenByDescending { it.quality }
                    .thenBy { it.name }
            )
            .firstOrNull()
    }

    /**
     * 사용자가 직접 고른 음성이 있으면 (지금 환경에서 쓸 수 있을 때만) 그 음성을 쓰고,
     * 없거나 오프라인이라 쓸 수 없으면 자동 선택([selectBest])으로 폴백한다.
     */
    fun pickPreferred(
        voices: List<VoiceCandidate>,
        preferredName: String?,
        networkAvailable: Boolean
    ): VoiceCandidate? {
        val wanted = preferredName?.trim().orEmpty()
        if (wanted.isNotEmpty()) {
            val preferred = voices.firstOrNull { it.name == wanted }
            if (preferred != null && score(preferred, networkAvailable) >= 0) return preferred
        }
        return selectBest(voices, networkAvailable)
    }
}

/** v1.2.2: TTS 엔진 선택 규칙과 사용자 설정 묶음(순수 Kotlin). */
object TtsEnginePolicy {
    const val GOOGLE_TTS_PACKAGE = "com.google.android.tts"
    const val PREF_AUTO = ""
    const val PREF_SYSTEM = "system"

    /**
     * 설정값과 설치된 TTS 엔진 패키지 목록에서 실제로 쓸 엔진 패키지를 고른다.
     * null이면 Android 시스템 기본 엔진을 쓰라는 뜻이다.
     *
     * - 자동(PREF_AUTO): Google 한국어 TTS가 설치돼 있으면 우선, 없으면 시스템 기본.
     * - 시스템 기본(PREF_SYSTEM): 항상 null(시스템 기본).
     * - Google TTS 지정: 설치돼 있으면 Google, 없으면 시스템 기본.
     */
    fun resolveEnginePackage(preference: String, installedEngines: List<String>): String? {
        val pref = preference.trim()
        val googleInstalled = installedEngines.contains(GOOGLE_TTS_PACKAGE)
        return when {
            pref == PREF_SYSTEM -> null
            pref == GOOGLE_TTS_PACKAGE -> if (googleInstalled) GOOGLE_TTS_PACKAGE else null
            pref.isEmpty() -> if (googleInstalled) GOOGLE_TTS_PACKAGE else null
            pref in installedEngines -> pref
            else -> if (googleInstalled) GOOGLE_TTS_PACKAGE else null
        }
    }
}

/** v1.2.2: 사용자가 고른 TTS 속도·피치·음성·엔진 설정. */
data class TtsSettings(
    val speechRate: Float = TtsVoiceSelector.DEFAULT_SPEECH_RATE,
    val pitch: Float = TtsVoiceSelector.DEFAULT_PITCH,
    val voiceName: String = "",
    val enginePreference: String = TtsEnginePolicy.PREF_AUTO
) {
    fun clamped(): TtsSettings = copy(
        speechRate = TtsVoiceSelector.clampRate(speechRate),
        pitch = TtsVoiceSelector.clampPitch(pitch),
        voiceName = voiceName.trim(),
        enginePreference = enginePreference.trim()
    )
}

package com.example.teslacam.service

import java.util.concurrent.atomic.AtomicInteger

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

/**
 * v1.2.3: 엔진 음성 목록에서 **한국어를 먼저 거른 뒤** 후보로 바꾸는 순수 로직.
 *
 * Google TTS는 음성이 수백 개라 비한국어까지 전부 변환하지 않고, 엔진 Binder IPC인
 * `defaultVoice` 조회는 한국어 음성이 있을 때 **딱 한 번만** 호출한다.
 */
object TtsVoiceCatalog {
    const val KOREAN_LANGUAGE = "ko"

    /** Android `Voice`에서 읽어 온 음성 메타데이터(IPC 없음). */
    data class VoiceInfo(
        val name: String,
        val language: String,
        val country: String = "",
        val quality: Int = TtsVoiceSelector.QUALITY_NORMAL,
        val requiresNetwork: Boolean = false
    ) {
        val isKorean: Boolean get() = language.equals(KOREAN_LANGUAGE, ignoreCase = true)
    }

    /**
     * 한국어 음성만 먼저 걸러 [TtsVoiceSelector.VoiceCandidate]로 변환한다.
     * [defaultVoiceNameProvider]는 한국어 음성이 하나 이상 있을 때 정확히 한 번만 호출한다.
     */
    fun koreanCandidates(
        voices: List<VoiceInfo>,
        defaultVoiceNameProvider: () -> String?
    ): List<TtsVoiceSelector.VoiceCandidate> {
        val korean = voices.filter { it.isKorean }
        if (korean.isEmpty()) return emptyList()
        val defaultName = defaultVoiceNameProvider()
        return korean.map { info ->
            TtsVoiceSelector.VoiceCandidate(
                name = info.name,
                language = info.language,
                country = info.country,
                quality = info.quality,
                requiresNetwork = info.requiresNetwork,
                isDefault = !defaultName.isNullOrEmpty() && defaultName == info.name
            )
        }
    }

    /** 화면 목록·선택용 정렬(선호 점수 높은 순). */
    fun sortedForDisplay(
        candidates: List<TtsVoiceSelector.VoiceCandidate>,
        networkAvailable: Boolean
    ): List<TtsVoiceSelector.VoiceCandidate> =
        candidates.sortedWith(
            compareByDescending<TtsVoiceSelector.VoiceCandidate> { TtsVoiceSelector.score(it, networkAvailable) }
                .thenByDescending { it.quality }
                .thenBy { it.name }
        )

    /**
     * `setVoice` 실패 시 폴백용: 네트워크 음성을 뺀 로컬 한국어 음성 중 가장 점수가 높은 것.
     * [excludedName]은 방금 실패한 음성(같은 음성을 다시 시도하지 않도록).
     */
    fun pickBestLocal(
        candidates: List<TtsVoiceSelector.VoiceCandidate>,
        excludedName: String? = null
    ): TtsVoiceSelector.VoiceCandidate? =
        candidates
            .filter { !it.isNetworkVoice && it.name != excludedName }
            .map { it to TtsVoiceSelector.score(it, networkAvailable = false) }
            .filter { it.second >= 0 }
            .sortedWith(
                compareByDescending<Pair<TtsVoiceSelector.VoiceCandidate, Int>> { it.second }
                    .thenByDescending { it.first.quality }
                    .thenBy { it.first.name }
            )
            .firstOrNull()
            ?.first
}

/** v1.2.3: 설정 변경 종류 — 속도·피치만 바뀌면 음성 목록(engine.voices)을 다시 읽지 않는다. */
enum class TtsSettingsChange { NONE, TUNING_ONLY, VOICE_RESELECT, ENGINE_REINIT }

object TtsSettingsDiff {
    /** [previous]·[next]는 clamped 상태여야 한다. */
    fun classify(previous: TtsSettings, next: TtsSettings): TtsSettingsChange {
        if (previous.enginePreference != next.enginePreference) return TtsSettingsChange.ENGINE_REINIT
        if (previous.voiceName != next.voiceName) return TtsSettingsChange.VOICE_RESELECT
        if (previous.speechRate != next.speechRate || previous.pitch != next.pitch) return TtsSettingsChange.TUNING_ONLY
        return TtsSettingsChange.NONE
    }
}

/**
 * v1.2.3: TTS 엔진 세대 번호. 엔진을 새로 만들 때마다 [next]로 증가하며,
 * 이전 세대의 늦게 도착한 `onInit` 콜백은 [isCurrent]가 false라 무시된다.
 */
class TtsEngineGeneration {
    private val counter = AtomicInteger(0)

    val current: Int get() = counter.get()

    fun next(): Int = counter.incrementAndGet()

    fun isCurrent(generation: Int): Boolean = generation == counter.get()
}

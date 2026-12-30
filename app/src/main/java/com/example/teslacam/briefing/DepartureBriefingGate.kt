package com.example.teslacam.briefing

/**
 * v1.2.2: 「운전 시작」 자동 브리핑이 한 주행(서비스 인스턴스) 세션에서 정확히 한 번만
 * 울리도록 막는 순수 Kotlin 게이트(JVM 단위 테스트 대상).
 *
 * - 같은 인스턴스에서 한 번 처리한 뒤에는 [Decision.SKIP_ALREADY_SPOKEN]으로 무조건 막는다.
 * - 서비스가 곧바로 재시작돼 새 인스턴스가 만들어져도, 마지막 자동 브리핑 시각에서
 *   [cooldownMs](기본 30분) 안이면 [Decision.SKIP_COOLDOWN]으로 막는다.
 * - 사용자가 직접 누르는 수동 브리핑은 이 게이트를 쓰지 않으므로 쿨다운과 무관하게 즉시 실행된다.
 *
 * v1.2.4 변경(실패 시 재시도 허용):
 * - [decide]는 실행 여부만 정한다. 이 세션에서 발화를 마쳤다는 확정은 실제 TTS 발화 요청이
 *   성공한 뒤 [markSpoken]으로 남긴다.
 * - 브리핑 생성 실패·빈 문장·TTS 거절이면 [resetIfNotSpoken]으로 게이트를 다시 열어
 *   같은 세션의 다음 트리거에서 다시 시도할 수 있다(성공 후에는 세션당 1회·30분 쿨다운 유지).
 */
class DepartureBriefingGate(
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS
) {
    enum class Decision { SPEAK, SKIP_ALREADY_SPOKEN, SKIP_COOLDOWN }

    private var handledThisSession = false
    private var spokenThisSession = false

    /** 이 서비스 인스턴스에서 자동 브리핑을 이미 처리(발화 또는 쿨다운 건너뜀)했는지. */
    val hasHandledThisSession: Boolean get() = handledThisSession

    /** 이 서비스 인스턴스에서 자동 브리핑의 실제 발화 요청이 성공했는지. */
    val hasSpokenThisSession: Boolean get() = spokenThisSession

    /**
     * 자동 브리핑을 시도할지 결정한다.
     *
     * @param nowWallMs 현재 벽시계 시각(ms).
     * @param lastAutoBriefingAtMillis 마지막 자동 브리핑 시각(SharedPreferences에 저장된 값, 없으면 0).
     */
    fun decide(nowWallMs: Long, lastAutoBriefingAtMillis: Long): Decision {
        if (handledThisSession) return Decision.SKIP_ALREADY_SPOKEN
        if (lastAutoBriefingAtMillis > 0L && nowWallMs >= lastAutoBriefingAtMillis &&
            nowWallMs - lastAutoBriefingAtMillis < cooldownMs
        ) {
            // 같은 출발에서 서비스가 재시작된 경우 — 이 인스턴스에서도 다시 울리지 않는다.
            handledThisSession = true
            return Decision.SKIP_COOLDOWN
        }
        handledThisSession = true
        return Decision.SPEAK
    }

    /** 실제 TTS 발화 요청이 성공했을 때 호출 — 이 세션의 자동 브리핑을 발화 완료로 확정한다. */
    fun markSpoken() {
        handledThisSession = true
        spokenThisSession = true
    }

    /** 발화 시도가 실패했을 때 호출 — 아직 발화하지 못했으면 다음 트리거에서 다시 시도할 수 있게 연다. */
    fun resetIfNotSpoken() {
        if (!spokenThisSession) handledThisSession = false
    }

    fun reset() {
        handledThisSession = false
        spokenThisSession = false
    }

    companion object {
        /** 자동 브리핑 쿨다운 기본값(30분). */
        const val DEFAULT_COOLDOWN_MS = 30L * 60L * 1000L
    }
}

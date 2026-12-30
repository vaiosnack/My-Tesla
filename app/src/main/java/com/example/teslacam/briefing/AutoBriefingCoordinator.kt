package com.example.teslacam.briefing

/**
 * v1.2.4: 자동 브리핑 한 번의 시도와 30분 쿨다운 기록 시점을 관리하는 순수 Kotlin 조정자.
 *
 * - [decide]는 실행 여부만 판단하며, 이 시점에는 마지막 자동 브리핑 시각을 기록하지 않는다.
 *   (v1.2.3까지는 브리핑을 만들기 전에 시각을 먼저 저장해, 생성 실패·빈 문장·TTS 실패 시에도
 *   30분 동안 자동 브리핑이 통째로 막혔다.)
 * - [completeAttempt]는 `BriefingEngine.build()`와 TTS 발화 요청이 끝난 뒤 그 결과를 넘겨 호출한다.
 *   발화 요청이 성공(`spoken || hasPendingOrActiveSpeech`)했을 때만 새 시각(ms)을 돌려주고,
 *   실패하면 null을 돌려주며 게이트를 다시 열어 같은 세션의 다음 트리거에서 재시도할 수 있게 한다.
 * - 수동 브리핑은 이 조정자를 전혀 거치지 않으므로 자동 브리핑의 세션 상태·쿨다운에 영향을 주지 않는다.
 */
class AutoBriefingCoordinator(
    private val gate: DepartureBriefingGate = DepartureBriefingGate()
) {
    val hasSpokenThisSession: Boolean get() = gate.hasSpokenThisSession
    val hasHandledThisSession: Boolean get() = gate.hasHandledThisSession

    fun decide(nowWallMs: Long, lastAutoBriefingAtMillis: Long): DepartureBriefingGate.Decision =
        gate.decide(nowWallMs, lastAutoBriefingAtMillis)

    /**
     * 자동 브리핑 시도의 결과를 반영한다.
     *
     * @param speechRequested TTS 발화 요청이 성공했거나(`spoken || hasPendingOrActiveSpeech`) 발화 대기로 등록됐는지.
     * @param nowWallMs 발화 요청이 끝난 현재 시각(ms).
     * @return 성공 시 `lastDepartureBriefingAtMillis`에 기록할 시각, 실패 시 null(쿨다운 미기록·재시도 허용).
     */
    fun completeAttempt(speechRequested: Boolean, nowWallMs: Long): Long? {
        if (!speechRequested) {
            gate.resetIfNotSpoken()
            return null
        }
        gate.markSpoken()
        return nowWallMs
    }

    fun reset() {
        gate.reset()
    }
}

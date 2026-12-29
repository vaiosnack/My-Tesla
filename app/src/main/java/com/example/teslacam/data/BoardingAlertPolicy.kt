package com.example.teslacam.data

/**
 * 「알림」 스위치의 자동 전환 규칙(순수 Kotlin, JVM 단위 테스트 대상).
 *
 * - 앱의 알림 스위치 기본값은 OFF다.
 * - 차량 블루투스에 연결(탑승)하면 「탑승 시 알림 자동 ON」 설정이 켜져 있고 사용자가 직접
 *   중지한 상태가 아니면 자동으로 알림 ON으로 바꾼다.
 * - 차량 블루투스 연결이 풀리면(하차) 자동으로 알림 OFF로 돌린다.
 * - 사용자가 직접 껐다면 같은 블루투스 연결이 유지되는 동안은 자동으로 다시 켜지 않는다(수동 중지 존중).
 */
object BoardingAlertPolicy {

    /** 탑승(블루투스 연결) 시 취할 동작. */
    enum class BoardAction { TURN_ON_AND_START, KEEP_OFF, ALREADY_ON }

    fun onBoarding(
        autoAlertOnBoard: Boolean,
        manualStopped: Boolean,
        alreadyOn: Boolean
    ): BoardAction = when {
        alreadyOn -> BoardAction.ALREADY_ON
        !autoAlertOnBoard -> BoardAction.KEEP_OFF
        manualStopped -> BoardAction.KEEP_OFF
        else -> BoardAction.TURN_ON_AND_START
    }

    /** 하차(블루투스 최종 해제) 시에는 항상 알림 OFF로 돌린다. */
    fun onLeaving(): Boolean = false

    /** 사용자가 홈 화면 스위치를 직접 켜면 수동 중지 상태를 풀고 알림 ON. */
    fun onManualToggleToOn(): Boolean = true

    /** 사용자가 직접 끄면 알림 OFF + (같은 연결에서 다시 켜지지 않도록) 수동 중지로 기록. */
    fun onManualToggleToOff(): Boolean = false

    // ---------------------------------------------------------------------
    // v1.2.2: 연결/해제 이벤트 처리 · 자동 시작 결과 반영 · 상태 동기화
    // ---------------------------------------------------------------------

    /** 연결 이벤트 처리 결과. [manualStoppedAfter]는 연결 이벤트에서 절대 지워지지 않는다. */
    data class ConnectionDecision(
        val action: BoardAction,
        val manualStoppedAfter: Boolean
    ) {
        val shouldStartService: Boolean get() = action == BoardAction.TURN_ON_AND_START
    }

    /** 해제(하차) 이벤트 처리 결과 — 알림 OFF, 수동 중지 해제. */
    data class DisconnectionDecision(
        val alertsEnabled: Boolean,
        val manualStopped: Boolean
    )

    /**
     * 차량 블루투스 연결 이벤트(ACL/A2DP/HEADSET) 처리.
     * 같은 연결에서 프로필 이벤트가 여러 번 와도 [manualStopped]를 지우지 않는다.
     * (수동 중지 해제는 실제 연결 해제 [onDisconnectedEvent]에서만 한다.)
     */
    fun onConnectedEvent(
        autoAlertOnBoard: Boolean,
        manualStopped: Boolean,
        alreadyOn: Boolean
    ): ConnectionDecision {
        val action = onBoarding(autoAlertOnBoard, manualStopped, alreadyOn)
        return ConnectionDecision(action = action, manualStoppedAfter = manualStopped)
    }

    /** 실제 하차(블루투스 완전 해제) 처리 — 알림 OFF, 다음 연결을 위해 수동 중지 해제. */
    fun onDisconnectedEvent(): DisconnectionDecision =
        DisconnectionDecision(alertsEnabled = onLeaving(), manualStopped = false)

    /**
     * 자동 시작 결과에 따른 알림 스위치 값.
     * 서비스 시작이 실패(true가 아님)하면 절대 ON으로 남기지 않는다.
     */
    fun alertsEnabledAfterAutoStart(startSucceeded: Boolean): Boolean = startSucceeded

    /**
     * UI의 알림 스위치 값과 실제 서비스 상태를 맞춘다.
     * 서비스가 실행 중이 아니고 시작 요청 직후의 유예 시간도 아니면 알림 OFF로 되돌린다.
     */
    fun reconcileAlertsEnabled(
        alertsEnabled: Boolean,
        serviceRunning: Boolean,
        startPending: Boolean
    ): Boolean = if (alertsEnabled && !serviceRunning && !startPending) false else alertsEnabled
}

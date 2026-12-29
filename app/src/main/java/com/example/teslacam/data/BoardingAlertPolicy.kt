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
}

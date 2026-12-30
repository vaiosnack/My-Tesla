package com.example.teslacam.briefing

import com.example.teslacam.data.BriefingTriggerMode

/**
 * v1.2.4: 차량 블루투스 "연결됨" 사실이 서비스에 직접 전달됐을 때(`fromBtConnect = true`)의 규칙(순수 Kotlin).
 *
 * - [fallbackAllowed]: BluetoothReceiver가 실제 차량 BT 연결 이벤트를 받아 서비스를 시작/재호출하면
 *   그 사실 자체가 연결 증거다. 서비스 시작 직후에는 A2DP/HEADSET 프로필 바인딩이 아직 끝나지 않아
 *   `BluetoothConnectionChecker.isTargetDeviceConnected()`가 false를 돌려줄 수 있는데, 이때도
 *   25초 폴백을 허용해야 지하주차장(GPS 속도 7km/h 미만)에서 자동 브리핑이 울린다.
 *   한 번 fromBtConnect로 알림된 세션에서는 재조회가 false여도(BT 명시적 해제 전까지) 폴백 허용을 유지한다.
 * - [rearmAction]: 서비스가 이미 실행 중일 때 fromBtConnect=true 요청이 다시 들어오면
 *   (앱에서 알림을 켜 둔 채 차량에 탔거나, 직전 하차 이벤트를 놓친 채 다시 연결된 경우)
 *   실행 중이어도 「운전 시작」 재무장 / 「BT 연결 시」 트리거를 타게 한다.
 */
object BtConnectSessionPolicy {

    enum class RearmAction { NONE, TRIGGER_NOW, ARM, ENSURE_FALLBACK }

    /** 세션 시작·매 틱마다 25초 폴백을 허용할지. fromBtConnect 세션이면 재조회 결과와 무관하게 허용한다. */
    fun fallbackAllowed(fromBtConnectSession: Boolean, targetDeviceConnectedNow: Boolean): Boolean =
        fromBtConnectSession || targetDeviceConnectedNow

    /**
     * 이미 실행 중인 서비스에 차량 BT 연결이 다시 들어왔을 때의 동작.
     *
     * @param mode 현재 브리핑 시작 모드
     * @param alreadySpokenThisSession 이 서비스 세션에서 자동 브리핑을 이미 발화했는지
     * @param btConnectSessionActive 이 서비스 세션에 이미 BT 연결 알림이 들어왔었는지
     * @param detectorArmed 「운전 시작」 감지기가 무장되어 있는지
     * @param detectorTriggered 감지기가 이미 트리거되었는지
     */
    fun rearmAction(
        mode: BriefingTriggerMode,
        alreadySpokenThisSession: Boolean,
        btConnectSessionActive: Boolean,
        detectorArmed: Boolean,
        detectorTriggered: Boolean
    ): RearmAction = when (mode) {
        BriefingTriggerMode.MANUAL -> RearmAction.NONE
        BriefingTriggerMode.BT_CONNECT ->
            if (alreadySpokenThisSession) RearmAction.NONE else RearmAction.TRIGGER_NOW
        BriefingTriggerMode.DRIVE_START -> when {
            alreadySpokenThisSession -> RearmAction.NONE
            btConnectSessionActive && detectorArmed && !detectorTriggered -> RearmAction.ENSURE_FALLBACK
            else -> RearmAction.ARM
        }
    }
}

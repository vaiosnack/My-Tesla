package com.example.teslacam.util

/**
 * v1.3.3 — 블루투스 "연결/해제" 브로드캐스트 판별 규칙 (순수 Kotlin, JVM 단위 테스트 대상).
 *
 * Android가 보내는 블루투스 연결 관련 브로드캐스트는 다음 네 가지다.
 *  1. [ACTION_ACL_CONNECTED] / [ACTION_ACL_DISCONNECTED] — 기기와의 ACL 링크 연결/해제
 *  2. [ACTION_A2DP_CONNECTION_STATE_CHANGED] — A2DP(미디어 오디오) 프로필 연결 상태 변경
 *  3. [ACTION_HEADSET_CONNECTION_STATE_CHANGED] — HEADSET(HFP/핸즈프리) 프로필 연결 상태 변경
 *
 * 차량 오디오는 보통 ACL 연결 직후 A2DP·HEADSET 프로필이 잇달아 연결되므로 같은 연결 한 번에
 * 최대 3개의 이벤트가 도착한다. 프로필 이벤트는 `EXTRA_STATE`가 `STATE_CONNECTED` 또는
 * `STATE_DISCONNECTED`일 때만 연결/해제로 인정하고, `STATE_CONNECTING`·`STATE_DISCONNECTING`
 * 같은 중간 상태는 무시한다.
 *
 * 문자열 상수를 Android 프레임워크 클래스 대신 여기서 직접 정의해 JVM 단위 테스트에서
 * android.jar 스텁 없이 그대로 검증할 수 있게 했다. 값은 Android SDK의 공개 상수와 동일하다.
 */
object BluetoothConnectionRules {

    /** `BluetoothDevice.ACTION_ACL_CONNECTED` */
    const val ACTION_ACL_CONNECTED = "android.bluetooth.device.action.ACL_CONNECTED"

    /** `BluetoothDevice.ACTION_ACL_DISCONNECTED` */
    const val ACTION_ACL_DISCONNECTED = "android.bluetooth.device.action.ACL_DISCONNECTED"

    /** `BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED` (Android 8+ 암시적 브로드캐스트 예외) */
    const val ACTION_A2DP_CONNECTION_STATE_CHANGED =
        "android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED"

    /** `BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED` (Android 8+ 암시적 브로드캐스트 예외) */
    const val ACTION_HEADSET_CONNECTION_STATE_CHANGED =
        "android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED"

    /** 프로필 연결 상태 브로드캐스트의 `BluetoothProfile.EXTRA_STATE` 키. */
    const val EXTRA_STATE = "android.bluetooth.profile.extra.STATE"

    /** `BluetoothProfile.STATE_DISCONNECTED` */
    const val STATE_DISCONNECTED = 0

    /** `BluetoothProfile.STATE_CONNECTING` */
    const val STATE_CONNECTING = 1

    /** `BluetoothProfile.STATE_CONNECTED` */
    const val STATE_CONNECTED = 2

    /** `BluetoothProfile.STATE_DISCONNECTING` */
    const val STATE_DISCONNECTING = 3

    /** EXTRA_STATE가 없을 때 쓸 기본값(어떤 상태와도 일치하지 않음). */
    const val NO_STATE = Int.MIN_VALUE

    /** 이벤트가 연결 시작인지 연결 해제인지. */
    enum class ConnectionTransition { CONNECTED, DISCONNECTED }

    /**
     * 브로드캐스트 action과 프로필 상태 값으로 연결/해제 전이를 판별한다.
     * 처리할 필요가 없는 이벤트(중간 상태·모르는 action·상태 누락)는 null.
     *
     * @param action 인텐트 action
     * @param profileState 프로필 이벤트의 `EXTRA_STATE` 값. ACL 이벤트에서는 무시한다(없으면 null).
     */
    fun transitionFor(action: String?, profileState: Int?): ConnectionTransition? = when (action) {
        ACTION_ACL_CONNECTED -> ConnectionTransition.CONNECTED
        ACTION_ACL_DISCONNECTED -> ConnectionTransition.DISCONNECTED
        ACTION_A2DP_CONNECTION_STATE_CHANGED,
        ACTION_HEADSET_CONNECTION_STATE_CHANGED -> when (profileState) {
            STATE_CONNECTED -> ConnectionTransition.CONNECTED
            STATE_DISCONNECTED -> ConnectionTransition.DISCONNECTED
            else -> null
        }
        else -> null
    }

    /** A2DP/HEADSET 프로필 연결 상태 브로드캐스트인지. */
    fun isProfileStateAction(action: String?): Boolean =
        action == ACTION_A2DP_CONNECTION_STATE_CHANGED ||
            action == ACTION_HEADSET_CONNECTION_STATE_CHANGED

    /** ACL 연결 해제 브로드캐스트인지(프로필보다 우선하는 링크 단절 신호). */
    fun isAclDisconnect(action: String?): Boolean = action == ACTION_ACL_DISCONNECTED

    /**
     * 중복 방어용 기기 식별 키. MAC 주소가 있으면 대소문자·공백을 정리해 쓰고,
     * 없으면 읽을 수 있는 기기 이름(별칭 포함 첫 이름)으로 대체한다.
     */
    fun deviceKey(address: String?, fallbackName: String?): String {
        val normalizedAddress = BluetoothDeviceMatcher.normalizeAddress(address)
        if (normalizedAddress.isNotEmpty()) return normalizedAddress
        return fallbackName?.trim().orEmpty()
    }
}

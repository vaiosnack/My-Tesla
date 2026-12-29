package com.example.teslacam.util

import com.example.teslacam.util.BluetoothConnectionRules.ConnectionTransition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothConnectionRulesTest {

    // ---------------------------------------------------------------------
    // ACL 연결/해제 브로드캐스트
    // ---------------------------------------------------------------------

    @Test
    fun aclConnectedAndDisconnectedAreTransitions() {
        assertEquals(
            ConnectionTransition.CONNECTED,
            BluetoothConnectionRules.transitionFor(BluetoothConnectionRules.ACTION_ACL_CONNECTED, null)
        )
        assertEquals(
            ConnectionTransition.DISCONNECTED,
            BluetoothConnectionRules.transitionFor(BluetoothConnectionRules.ACTION_ACL_DISCONNECTED, null)
        )
    }

    @Test
    fun aclTransitionsIgnoreProfileStateValue() {
        // ACL 브로드캐스트에는 EXTRA_STATE가 없거나 엉뚱한 값이어도 action만으로 판별한다.
        assertEquals(
            ConnectionTransition.CONNECTED,
            BluetoothConnectionRules.transitionFor(BluetoothConnectionRules.ACTION_ACL_CONNECTED, 99)
        )
        assertTrue(
            BluetoothConnectionRules.transitionFor(BluetoothConnectionRules.ACTION_ACL_DISCONNECTED, 2) ==
                ConnectionTransition.DISCONNECTED
        )
    }

    // ---------------------------------------------------------------------
    // 프로필(A2DP · HEADSET) 연결 상태 변경 브로드캐스트
    // ---------------------------------------------------------------------

    @Test
    fun a2dpConnectedAndDisconnectedStatesAreTransitions() {
        assertEquals(
            ConnectionTransition.CONNECTED,
            BluetoothConnectionRules.transitionFor(
                BluetoothConnectionRules.ACTION_A2DP_CONNECTION_STATE_CHANGED,
                BluetoothConnectionRules.STATE_CONNECTED
            )
        )
        assertEquals(
            ConnectionTransition.DISCONNECTED,
            BluetoothConnectionRules.transitionFor(
                BluetoothConnectionRules.ACTION_A2DP_CONNECTION_STATE_CHANGED,
                BluetoothConnectionRules.STATE_DISCONNECTED
            )
        )
    }

    @Test
    fun headsetConnectedAndDisconnectedStatesAreTransitions() {
        assertEquals(
            ConnectionTransition.CONNECTED,
            BluetoothConnectionRules.transitionFor(
                BluetoothConnectionRules.ACTION_HEADSET_CONNECTION_STATE_CHANGED,
                BluetoothConnectionRules.STATE_CONNECTED
            )
        )
        assertEquals(
            ConnectionTransition.DISCONNECTED,
            BluetoothConnectionRules.transitionFor(
                BluetoothConnectionRules.ACTION_HEADSET_CONNECTION_STATE_CHANGED,
                BluetoothConnectionRules.STATE_DISCONNECTED
            )
        )
    }

    @Test
    fun intermediateProfileStatesAreIgnored() {
        // STATE_CONNECTING / STATE_DISCONNECTING / 값 없음 / 미지의 값은 시작·종료 어느 쪽으로도 보지 않는다.
        val actions = listOf(
            BluetoothConnectionRules.ACTION_A2DP_CONNECTION_STATE_CHANGED,
            BluetoothConnectionRules.ACTION_HEADSET_CONNECTION_STATE_CHANGED
        )
        val ignoredStates = listOf(
            BluetoothConnectionRules.STATE_CONNECTING,
            BluetoothConnectionRules.STATE_DISCONNECTING,
            BluetoothConnectionRules.NO_STATE,
            null,
            99
        )
        for (action in actions) {
            for (state in ignoredStates) {
                assertNull("action=$action state=$state", BluetoothConnectionRules.transitionFor(action, state))
            }
        }
    }

    @Test
    fun unknownOrMissingActionIsIgnored() {
        assertNull(BluetoothConnectionRules.transitionFor(null, null))
        assertNull(BluetoothConnectionRules.transitionFor("", null))
        assertNull(
            BluetoothConnectionRules.transitionFor(
                "android.bluetooth.a2dp.profile.action.PLAYING_STATE_CHANGED",
                BluetoothConnectionRules.STATE_CONNECTED
            )
        )
        assertNull(
            BluetoothConnectionRules.transitionFor(
                "android.bluetooth.device.action.ACL_DISCONNECT_REQUESTED",
                null
            )
        )
    }

    // ---------------------------------------------------------------------
    // 헬퍼
    // ---------------------------------------------------------------------

    @Test
    fun actionHelpersIdentifyProfileAndAclDisconnectActions() {
        assertTrue(
            BluetoothConnectionRules.isProfileStateAction(
                BluetoothConnectionRules.ACTION_A2DP_CONNECTION_STATE_CHANGED
            )
        )
        assertTrue(
            BluetoothConnectionRules.isProfileStateAction(
                BluetoothConnectionRules.ACTION_HEADSET_CONNECTION_STATE_CHANGED
            )
        )
        assertFalse(
            BluetoothConnectionRules.isProfileStateAction(BluetoothConnectionRules.ACTION_ACL_CONNECTED)
        )
        assertFalse(BluetoothConnectionRules.isProfileStateAction(null))

        assertTrue(BluetoothConnectionRules.isAclDisconnect(BluetoothConnectionRules.ACTION_ACL_DISCONNECTED))
        assertFalse(BluetoothConnectionRules.isAclDisconnect(BluetoothConnectionRules.ACTION_ACL_CONNECTED))
        assertFalse(BluetoothConnectionRules.isAclDisconnect(BluetoothConnectionRules.ACTION_A2DP_CONNECTION_STATE_CHANGED))
    }

    @Test
    fun deviceKeyPrefersNormalizedAddressAndFallsBackToName() {
        assertEquals(
            "A4:C1:38:AB:CD:9F",
            BluetoothConnectionRules.deviceKey(" a4:c1:38:ab:cd:9f ", "Tesla Model 3")
        )
        assertEquals("Tesla Model 3", BluetoothConnectionRules.deviceKey(null, " Tesla Model 3 "))
        assertEquals("Tesla Model 3", BluetoothConnectionRules.deviceKey("   ", "Tesla Model 3"))
        assertEquals("", BluetoothConnectionRules.deviceKey(null, null))
    }
}

package com.example.teslacam.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothEventDeduplicatorTest {

    private val car = "A4:C1:38:AB:CD:9F"
    private val otherCar = "11:22:33:44:55:66"

    @Test
    fun connectBurstFromAclA2dpHeadsetIsHandledOnce() {
        // 차량 연결 시 ACL_CONNECTED → A2DP 연결 → HEADSET 연결이 수백 ms~수 초 안에 잇달아 온다.
        val dedupe = BluetoothEventDeduplicator()
        assertTrue(dedupe.shouldHandleConnect(car, 1_000L))
        assertFalse(dedupe.shouldHandleConnect(car, 1_200L))
        assertFalse(dedupe.shouldHandleConnect(car, 3_500L))
    }

    @Test
    fun connectIsHandledAgainAfterWindow() {
        val dedupe = BluetoothEventDeduplicator(connectWindowMs = 5_000L)
        assertTrue(dedupe.shouldHandleConnect(car, 1_000L))
        // 정확히 창 경계(5,000ms)에 도달하면 새 이벤트로 본다.
        assertTrue(dedupe.shouldHandleConnect(car, 6_000L))
    }

    @Test
    fun connectFromDifferentDeviceIsNotSuppressed() {
        val dedupe = BluetoothEventDeduplicator()
        assertTrue(dedupe.shouldHandleConnect(car, 1_000L))
        assertTrue(dedupe.shouldHandleConnect(otherCar, 1_100L))
    }

    @Test
    fun disconnectBurstFromAclA2dpHeadsetIsHandledOnce() {
        // 하차 시 ACL_DISCONNECTED 뒤 A2DP·HEADSET STATE_DISCONNECTED가 잇달아 와도 한 번만 처리한다.
        val dedupe = BluetoothEventDeduplicator()
        assertTrue(dedupe.shouldHandleDisconnect(car, 50_000L))
        assertFalse(dedupe.shouldHandleDisconnect(car, 50_050L))
        assertFalse(dedupe.shouldHandleDisconnect(car, 58_000L))
    }

    @Test
    fun disconnectIsHandledAgainAfterWindow() {
        val dedupe = BluetoothEventDeduplicator(disconnectWindowMs = 10_000L)
        assertTrue(dedupe.shouldHandleDisconnect(car, 50_000L))
        assertTrue(dedupe.shouldHandleDisconnect(car, 60_000L))
    }

    @Test
    fun immediateReconnectAfterDisconnectIsNotTreatedAsDuplicateConnect() {
        // 연결 → 곧바로 해제 → 다시 연결(문 잠금 해제·시동 등으로 링크가 잠깐 끊겼다 붙는 경우).
        val dedupe = BluetoothEventDeduplicator()
        assertTrue(dedupe.shouldHandleConnect(car, 1_000L))
        assertTrue(dedupe.shouldHandleDisconnect(car, 2_000L))
        // 해제를 처리했으면 연결 중복 창은 무효화돼 곧바로 재연결돼도 새 연결로 처리돼야 한다.
        assertTrue(dedupe.shouldHandleConnect(car, 2_100L))
        // 재연결 뒤에 잇달은 A2DP·HEADSET 연결 이벤트는 새 연결의 중복으로 보고 한 번만 처리한다.
        assertFalse(dedupe.shouldHandleConnect(car, 2_200L))
        assertFalse(dedupe.shouldHandleConnect(car, 2_500L))
    }

    @Test
    fun reconnectInvalidatesStaleDisconnectWindow() {
        val dedupe = BluetoothEventDeduplicator()
        assertTrue(dedupe.shouldHandleDisconnect(car, 10_000L))
        assertTrue(dedupe.shouldHandleConnect(car, 12_000L))
        // 2초 뒤 진짜로 다시 해제된 경우 이전 해제 중복 창(10초)에 걸려 무시되면 안 된다.
        assertTrue(dedupe.shouldHandleDisconnect(car, 14_000L))
    }

    @Test
    fun clockGoingBackwardsIsNotTreatedAsDuplicate() {
        val dedupe = BluetoothEventDeduplicator()
        assertTrue(dedupe.shouldHandleConnect(car, 10_000L))
        assertTrue(dedupe.shouldHandleConnect(car, 9_000L))
    }

    @Test
    fun everyReconnectAfterDisconnectIsHandledExactlyOnce() {
        // v1.2.5: 연결 → (중복) → 해제 → 재연결 → 해제 → 재연결 — 매 연결마다 정확히 1회 통과.
        val dedupe = BluetoothEventDeduplicator()

        // 1번째 연결 + 같은 연결의 ACL/A2DP/HEADSET 연속 중복
        assertTrue(dedupe.shouldHandleConnect(car, 1_000L))
        assertFalse(dedupe.shouldHandleConnect(car, 1_200L))
        assertFalse(dedupe.shouldHandleConnect(car, 3_000L))

        // 해제 + 같은 해제의 연속 중복
        assertTrue(dedupe.shouldHandleDisconnect(car, 60_000L))
        assertFalse(dedupe.shouldHandleDisconnect(car, 60_100L))

        // 2번째 연결(해제 직후 곧바로 재연결)
        assertTrue(dedupe.shouldHandleConnect(car, 61_000L))
        assertFalse(dedupe.shouldHandleConnect(car, 61_150L))

        // 해제 후 3번째 연결
        assertTrue(dedupe.shouldHandleDisconnect(car, 120_000L))
        assertTrue(dedupe.shouldHandleConnect(car, 121_000L))
        assertFalse(dedupe.shouldHandleConnect(car, 121_100L))
    }

    @Test
    fun resetClearsAllMemory() {
        val dedupe = BluetoothEventDeduplicator()
        assertTrue(dedupe.shouldHandleConnect(car, 1_000L))
        dedupe.reset()
        assertTrue(dedupe.shouldHandleConnect(car, 1_100L))
        assertTrue(dedupe.shouldHandleDisconnect(car, 1_200L))
        dedupe.reset()
        assertTrue(dedupe.shouldHandleDisconnect(car, 1_300L))
    }
}

package com.example.teslacam.briefing

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveStartDetectorTest {

    private fun detector() = DriveStartDetector(speedThresholdKmh = 7.0, holdMs = 2_500L, fallbackMs = 25_000L)

    @Test
    fun `does not trigger before armed`() {
        val d = detector()
        assertFalse(d.onLocation(30.0, 0L))
        assertFalse(d.onTick(30_000L))
    }

    @Test
    fun `triggers when speed stays above threshold for hold time`() {
        val d = detector()
        d.arm(0L)
        assertFalse(d.onLocation(8.0, 1_000L))
        assertFalse(d.onLocation(12.0, 2_000L))
        assertFalse(d.onLocation(15.0, 3_400L))
        assertTrue(d.onLocation(18.0, 3_500L))
        // 한 번만 트리거
        assertFalse(d.onLocation(20.0, 6_000L))
    }

    @Test
    fun `speed below threshold resets hold timer`() {
        val d = detector()
        d.arm(0L)
        assertFalse(d.onLocation(10.0, 1_000L))
        assertFalse(d.onLocation(3.0, 2_000L))
        assertFalse(d.onLocation(10.0, 3_000L))
        assertFalse(d.onLocation(10.0, 5_000L))
        assertTrue(d.onLocation(10.0, 5_500L))
    }

    @Test
    fun `speed between 5 and 10 threshold respected`() {
        val d = detector()
        d.arm(0L)
        assertFalse(d.onLocation(6.9, 1_000L))
        assertFalse(d.onLocation(6.9, 4_000L))
        assertFalse(d.onLocation(7.0, 5_000L))
        assertFalse(d.onLocation(7.0, 7_400L))
        assertTrue(d.onLocation(7.0, 7_500L))
    }

    @Test
    fun `falls back after 25 seconds when gps speed never arrives`() {
        val d = detector()
        d.arm(0L)
        assertFalse(d.onTick(24_999L))
        assertTrue(d.onTick(25_000L))
        assertFalse(d.onTick(26_000L))
    }

    @Test
    fun `null speed locations still fall back after 25 seconds`() {
        val d = detector()
        d.arm(1_000L)
        assertFalse(d.onLocation(null, 2_000L))
        assertFalse(d.onLocation(null, 25_000L))
        assertTrue(d.onLocation(null, 26_000L))
    }

    @Test
    fun `disarmed detector never triggers`() {
        val d = detector()
        d.arm(0L)
        d.disarm()
        assertFalse(d.onLocation(30.0, 5_000L))
        assertFalse(d.onTick(30_000L))
    }

    @Test
    fun `re-arming resets previous trigger`() {
        val d = detector()
        d.arm(0L)
        assertTrue(d.onTick(25_000L))
        assertFalse(d.hasTriggered.not())
        d.arm(30_000L)
        assertFalse(d.hasTriggered)
        assertFalse(d.onTick(40_000L))
    }
}

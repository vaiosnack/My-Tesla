package com.example.teslacam.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardingAlertPolicyTest {

    @Test
    fun `boarding turns alert on when auto-on is enabled`() {
        val action = BoardingAlertPolicy.onBoarding(autoAlertOnBoard = true, manualStopped = false, alreadyOn = false)
        assertEquals(BoardingAlertPolicy.BoardAction.TURN_ON_AND_START, action)
    }

    @Test
    fun `boarding keeps alert off when auto-on setting is disabled`() {
        val action = BoardingAlertPolicy.onBoarding(autoAlertOnBoard = false, manualStopped = false, alreadyOn = false)
        assertEquals(BoardingAlertPolicy.BoardAction.KEEP_OFF, action)
    }

    @Test
    fun `boarding respects manual stop during the same connection`() {
        val action = BoardingAlertPolicy.onBoarding(autoAlertOnBoard = true, manualStopped = true, alreadyOn = false)
        assertEquals(BoardingAlertPolicy.BoardAction.KEEP_OFF, action)
    }

    @Test
    fun `boarding does nothing when alert is already on`() {
        val action = BoardingAlertPolicy.onBoarding(autoAlertOnBoard = true, manualStopped = false, alreadyOn = true)
        assertEquals(BoardingAlertPolicy.BoardAction.ALREADY_ON, action)
    }

    @Test
    fun `leaving always turns alert off`() {
        assertFalse(BoardingAlertPolicy.onLeaving())
    }

    @Test
    fun `manual toggle clears manual stop on turning on and sets it on turning off`() {
        assertTrue(BoardingAlertPolicy.onManualToggleToOn())
        assertFalse(BoardingAlertPolicy.onManualToggleToOff())
    }

    @Test
    fun `briefing trigger mode defaults to drive start and parses keys`() {
        assertEquals(BriefingTriggerMode.DRIVE_START, BriefingTriggerMode.fromKey(null))
        assertEquals(BriefingTriggerMode.BT_CONNECT, BriefingTriggerMode.fromKey("bt_connect"))
        assertEquals(BriefingTriggerMode.MANUAL, BriefingTriggerMode.fromKey("manual"))
        assertEquals(BriefingTriggerMode.DRIVE_START, BriefingTriggerMode.fromKey("unknown"))
        assertTrue(BriefingTriggerMode.isValidKey("drive_start"))
        assertFalse(BriefingTriggerMode.isValidKey("unknown_mode"))
    }
}

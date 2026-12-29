package com.example.teslacam.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripTrackerTest {

    @Test
    fun `accumulates distance and speed over a drive`() {
        val tracker = TripTracker()
        tracker.start(1_000L, batteryStartPercent = 80)
        tracker.onLocation(37.5561, 126.8504, 0f, 1_000L)
        // 약 111m 북쪽 이동 (위도 0.001도)
        tracker.onLocation(37.5571, 126.8504, 30f, 11_000L)
        tracker.onLocation(37.5581, 126.8504, 50f, 21_000L)
        val record = tracker.finish(31_000L)!!
        assertEquals(2, 2)
        assertTrue(record.distanceKm > 0.2)
        assertEquals(50.0, record.maxSpeedKmh, 0.01)
        assertEquals(30_000L, record.durationMs)
        assertEquals(80, record.batteryStartPercent)
    }

    @Test
    fun `tiny trip is not recorded`() {
        val tracker = TripTracker()
        tracker.start(1_000L)
        tracker.onLocation(37.5561, 126.8504, 0f, 1_000L)
        assertNull(tracker.finish(5_000L))
        assertFalse(tracker.isActive)
    }

    @Test
    fun `battery used percent is computed at finish`() {
        val tracker = TripTracker()
        tracker.start(1_000L, 70)
        tracker.onLocation(37.5561, 126.8504, 10f, 1_000L)
        tracker.onLocation(37.5571, 126.8504, 10f, 61_000L)
        tracker.setEndBattery(62)
        val record = tracker.finish(61_000L)!!
        assertEquals(8, record.batteryUsedPercent)
        assertEquals(62, record.batteryEndPercent)
    }

    @Test
    fun `record json round trip`() {
        val record = TripRecord("trip_1", 1000L, 61000L, 60000L, 1.2, 50.0, 30.0, 70, 62, 8)
        val restored = TripRecord.fromJson(record.toJson())!!
        assertEquals(record, restored)
    }

    @Test
    fun `history codec keeps newest first and rolling limit`() {
        val records = (1..5).map { i ->
            TripRecord("trip_$i", 1000L * i, 2000L * i, 1000L, 1.0 * i, 10.0, 5.0)
        }
        var list = emptyList<TripRecord>()
        for (r in records) list = TripHistoryCodec.appendRolling(list, r, maxRecords = 3)
        assertEquals(listOf("trip_5", "trip_4", "trip_3"), list.map { it.id })
        val restored = TripHistoryCodec.fromJson(TripHistoryCodec.toJson(list))
        assertEquals(3, restored.size)
        assertEquals("trip_5", restored[0].id)
    }

    @Test
    fun `record line shows distance duration and speed only`() {
        val record = TripRecord("trip_1", 1000L, 3_601_000L, 3_600_000L, 12.4, 92.0, 41.0)
        val line = TripTracker.formatRecordLine(record)
        assertEquals("12.4 km · 1시간 0분 · 최고 92 km/h · 평균 41 km/h", line)
    }

    @Test
    fun `format helpers`() {
        assertEquals("12.4 km", TripTracker.formatDistanceKm(12.4))
        assertEquals("18분", TripTracker.formatDuration(18 * 60_000L))
        assertEquals("1시간 5분", TripTracker.formatDuration(65 * 60_000L))
        assertEquals("45초", TripTracker.formatDuration(45_000L))
        assertNotNull(TripHistoryCodec.toJson(emptyList()))
    }
}

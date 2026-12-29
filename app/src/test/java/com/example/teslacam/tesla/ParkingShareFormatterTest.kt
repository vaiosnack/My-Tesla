package com.example.teslacam.tesla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** v1.5.0 ⑦ — 주차 위치·배터리 공유 텍스트 포맷터 단위 테스트. */
class ParkingShareFormatterTest {

    private val savedAt = 1_766_920_500_000L // 임의 시각(테스트는 같은 포맷터로 변환해 비교)

    @Test
    fun buildsKoreanTextWithVehicleInfoAndMapLink() {
        val snapshot = ParkingSnapshot(
            savedAtMillis = savedAt,
            latitude = 37.6159,
            longitude = 126.7201,
            batteryPercent = 78,
            batteryRangeKm = 350.4,
            chargingState = "Disconnected",
            note = "B2 E구역"
        )
        val share = ParkingShareFormatter.build(snapshot)
        assertNotNull(share)
        share!!
        assertEquals("내 차 주차 위치", share.subject)
        val expectedTime = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA).format(Date(savedAt))
        assertTrue(share.text.contains("내 차 주차 위치를 공유합니다."))
        assertTrue(share.text.contains("주차 시각: $expectedTime"))
        assertTrue(share.text.contains("위치: 37.61590, 126.72010"))
        assertTrue(share.text.contains("배터리: 78% · 주행가능 약 350km · 충전: 연결 안 됨"))
        assertTrue(share.text.contains("메모: B2 E구역"))
        assertTrue(share.text.contains("지도: https://maps.google.com/?q=37.61590,126.72010"))
    }

    @Test
    fun withoutVehicleInfoIncludesOnlyLocationAndTime() {
        val snapshot = ParkingSnapshot(
            savedAtMillis = savedAt,
            latitude = 37.5,
            longitude = 127.0
        )
        val share = ParkingShareFormatter.build(snapshot)!!
        assertTrue(share.text.contains("위치: 37.50000, 127.00000"))
        assertFalse(share.text.contains("배터리:"))
        assertFalse(share.text.contains("메모:"))
        assertTrue(share.text.contains("지도: https://maps.google.com/?q=37.50000,127.00000"))
    }

    @Test
    fun chargingStateIsLocalizedWhenPresent() {
        val snapshot = ParkingSnapshot(
            savedAtMillis = savedAt,
            latitude = 37.5,
            longitude = 127.0,
            batteryPercent = 64,
            chargingState = "Charging"
        )
        val share = ParkingShareFormatter.build(snapshot)!!
        assertTrue(share.text.contains("배터리: 64% · 충전: 충전 중"))
    }

    @Test
    fun returnsNullWhenNoSnapshotOrNoLocation() {
        assertNull(ParkingShareFormatter.build(null))
        assertNull(ParkingShareFormatter.build(ParkingSnapshot(savedAtMillis = savedAt)))
        assertNull(ParkingShareFormatter.build(ParkingSnapshot(savedAtMillis = savedAt, latitude = 37.5, longitude = null)))
        assertNull(
            ParkingShareFormatter.build(
                ParkingSnapshot(savedAtMillis = savedAt, latitude = 999.0, longitude = 127.0)
            )
        )
    }

    @Test
    fun mapUrlFormatting() {
        assertEquals("https://maps.google.com/?q=37.61590,126.72010", ParkingShareFormatter.mapUrl(37.6159, 126.7201))
        assertEquals("https://maps.google.com/?q=-33.86880,151.20930", ParkingShareFormatter.mapUrl(-33.8688, 151.2093))
    }
}

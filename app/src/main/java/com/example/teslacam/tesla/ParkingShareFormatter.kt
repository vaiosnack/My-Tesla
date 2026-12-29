package com.example.teslacam.tesla

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** 공유 시트에 넘길 제목·본문(순수 데이터). */
data class ParkingShareText(
    val subject: String,
    val text: String
)

/**
 * v1.5.0 ⑦ — `last_parking_snapshot.json`을 카톡/문자로 바로 붙여넣을 수 있는 한국어 텍스트로 만든다(순수 Kotlin).
 *
 * - 테슬라 연동 정보(배터리% · 주행가능거리 · 충전 상태)가 있으면 함께 넣고, 없으면 폰 GPS 좌표와 시각만 넣는다.
 * - 지도 링크는 좌표 기반 구글 지도 링크(`https://maps.google.com/?q=lat,lng`) — 클릭하면 지도 앱/브라우저로 열린다.
 * - 위치가 없는 스냅샷이면 null을 돌려준다(공유할 내용 없음 → 호출자가 안내).
 */
object ParkingShareFormatter {

    const val SUBJECT = "내 차 주차 위치"
    const val MAP_URL_PREFIX = "https://maps.google.com/?q="

    fun build(snapshot: ParkingSnapshot?): ParkingShareText? {
        snapshot ?: return null
        if (!snapshot.hasLocation()) return null
        val lat = snapshot.latitude ?: return null
        val lon = snapshot.longitude ?: return null
        if (!lat.isFinite() || !lon.isFinite()) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null

        val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA).format(Date(snapshot.savedAtMillis))
        val lines = ArrayList<String>()
        lines += "🚗 내 차 주차 위치를 공유합니다."
        lines += "주차 시각: $time"
        lines += "위치: " + String.format(Locale.US, "%.5f, %.5f", lat, lon)

        buildVehicleLine(snapshot)?.let { lines += it }
        val note = snapshot.note.trim()
        if (note.isNotEmpty()) lines += "메모: $note"
        lines += "지도: " + mapUrl(lat, lon)

        return ParkingShareText(subject = SUBJECT, text = lines.joinToString("\n"))
    }

    fun mapUrl(lat: Double, lon: Double): String =
        MAP_URL_PREFIX + String.format(Locale.US, "%.5f,%.5f", lat, lon)

    /** 차량 정보가 있으면 `배터리: 78% · 주행가능 약 350km · 충전: 연결 안 됨` 한 줄. 없으면 null. */
    fun buildVehicleLine(snapshot: ParkingSnapshot): String? {
        if (!snapshot.hasVehicleData()) return null
        val parts = ArrayList<String>()
        snapshot.batteryPercent?.let { parts += "배터리: ${it}%" }
        snapshot.batteryRangeKm?.let { range ->
            parts += "주행가능 약 ${range.roundToInt().coerceAtLeast(0)}km"
        }
        val charging = snapshot.chargingState?.trim()?.takeIf { it.isNotEmpty() }
        if (charging != null) {
            parts += "충전: ${TeslaStatusFormatter.chargingStateLabel(charging)}"
        }
        if (parts.isEmpty()) return null
        return parts.joinToString(" · ")
    }
}

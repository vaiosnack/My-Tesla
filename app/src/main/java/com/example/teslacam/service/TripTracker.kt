package com.example.teslacam.service

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 주행 요약 기록 한 건(순수 Kotlin).
 *
 * 서비스 시작(차량 블루투스 연결)부터 종료(연결 해제)까지의 출발~도착 시간·거리만 요약한다.
 */
data class TripRecord(
    val id: String,
    val startedAtMillis: Long,
    val endedAtMillis: Long,
    val durationMs: Long,
    val distanceKm: Double,
    val maxSpeedKmh: Double,
    val avgSpeedKmh: Double,
    val batteryStartPercent: Int? = null,
    val batteryEndPercent: Int? = null,
    val batteryUsedPercent: Int? = null
) {
    fun toJson(): JSONObject {
        val obj = JSONObject()
        obj.put("id", id)
        obj.put("startedAtMillis", startedAtMillis)
        obj.put("endedAtMillis", endedAtMillis)
        obj.put("durationMs", durationMs)
        obj.put("distanceKm", distanceKm)
        obj.put("maxSpeedKmh", maxSpeedKmh)
        obj.put("avgSpeedKmh", avgSpeedKmh)
        obj.put("batteryStartPercent", batteryStartPercent?.let { it.toString() } ?: "")
        obj.put("batteryEndPercent", batteryEndPercent?.let { it.toString() } ?: "")
        obj.put("batteryUsedPercent", batteryUsedPercent?.let { it.toString() } ?: "")
        return obj
    }

    companion object {
        fun fromJson(obj: JSONObject): TripRecord? {
            val id = obj.optString("id", "").trim()
            if (id.isEmpty()) return null
            val started = obj.optLong("startedAtMillis", 0L)
            val ended = obj.optLong("endedAtMillis", 0L)
            if (started <= 0L) return null
            return TripRecord(
                id = id,
                startedAtMillis = started,
                endedAtMillis = ended,
                durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                distanceKm = optDouble(obj, "distanceKm") ?: 0.0,
                maxSpeedKmh = optDouble(obj, "maxSpeedKmh") ?: 0.0,
                avgSpeedKmh = optDouble(obj, "avgSpeedKmh") ?: 0.0,
                batteryStartPercent = optIntOrNull(obj, "batteryStartPercent"),
                batteryEndPercent = optIntOrNull(obj, "batteryEndPercent"),
                batteryUsedPercent = optIntOrNull(obj, "batteryUsedPercent")
            )
        }

        private fun optDouble(obj: JSONObject, key: String): Double? {
            if (!obj.has(key) || obj.isNull(key)) return null
            return when (val value = obj.opt(key)) {
                is Number -> value.toDouble()
                is String -> value.trim().toDoubleOrNull()
                else -> null
            }?.takeIf { it.isFinite() }
        }

        private fun optIntOrNull(obj: JSONObject, key: String): Int? {
            if (!obj.has(key) || obj.isNull(key)) return null
            return when (val value = obj.opt(key)) {
                is Number -> value.toInt()
                is String -> value.trim().toIntOrNull()
                else -> null
            }
        }
    }
}

/**
 * `trip_history.json` 직렬화/역직렬화 (순수 Kotlin — JVM 단위 테스트 대상).
 * 최신 기록이 앞(index 0)에 오며 최대 [MAX_RECORDS]건까지 롤링 보관한다.
 */
internal object TripHistoryCodec {

    const val FILE_NAME = "trip_history.json"
    const val MAX_RECORDS = 100
    private const val VERSION = 2

    fun toJson(records: List<TripRecord>): String {
        val root = JSONObject()
        root.put("version", VERSION)
        val array = JSONArray()
        for (record in records.take(MAX_RECORDS)) array.put(record.toJson())
        root.put("records", array)
        return root.toString()
    }

    fun fromJson(json: String?): List<TripRecord> {
        val text = json?.trim()?.removePrefix("\uFEFF").orEmpty()
        if (text.isEmpty()) return emptyList()
        return try {
            val array: JSONArray = if (text.startsWith("[")) {
                JSONArray(text)
            } else {
                JSONObject(text).optJSONArray("records") ?: return emptyList()
            }
            val result = ArrayList<TripRecord>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                TripRecord.fromJson(obj)?.let { result.add(it) }
            }
            result.take(MAX_RECORDS)
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun appendRolling(
        existing: List<TripRecord>,
        record: TripRecord,
        maxRecords: Int = MAX_RECORDS
    ): List<TripRecord> = (listOf(record) + existing).take(maxRecords.coerceAtLeast(1))

    /** v1.2.2: 종료 배터리 보정을 허용하는 최대 지연 시간(15분). */
    const val BATTERY_END_WINDOW_MS = 15L * 60L * 1000L

    /**
     * 종료 배터리%를 보정할 대상 기록을 고른다.
     *
     * - `endedAtMillis`가 [nowMillis] 기준 최근 [windowMs](15분) 안이고,
     * - 아직 [TripRecord.batteryEndPercent]가 비어 있으며,
     * - [notAfterMillis]가 주어지면 그 시각 이전에 끝난 기록만 고른다
     *   (하차 시점 이전에 끝난 주행으로 한정해, 그사이 새로 시작·종료된 주행을 오염시키지 않는다).
     *
     * 후보가 여럿이면 가장 최근에 끝난 기록 하나만 고른다.
     */
    fun selectBatteryEndTarget(
        records: List<TripRecord>,
        nowMillis: Long,
        windowMs: Long = BATTERY_END_WINDOW_MS,
        notAfterMillis: Long? = null
    ): TripRecord? {
        if (windowMs < 0L) return null
        return records
            .filter { record ->
                record.batteryEndPercent == null &&
                    record.endedAtMillis > 0L &&
                    record.endedAtMillis <= nowMillis &&
                    nowMillis - record.endedAtMillis <= windowMs &&
                    (notAfterMillis == null || record.endedAtMillis <= notAfterMillis)
            }
            .maxByOrNull { it.endedAtMillis }
    }

    /**
     * v1.2.2: 기존 `records.first()`를 무조건 덮어쓰지 않고, [selectBatteryEndTarget]가 고른
     * 기록 하나만 종료 배터리%로 보정한다. 대상이 없으면 원본 리스트를 그대로 돌려준다.
     */
    fun withLatestBatteryEnd(
        records: List<TripRecord>,
        batteryEndPercent: Int?,
        nowMillis: Long,
        windowMs: Long = BATTERY_END_WINDOW_MS,
        notAfterMillis: Long? = null
    ): List<TripRecord> {
        if (records.isEmpty() || batteryEndPercent == null) return records
        val target = selectBatteryEndTarget(records, nowMillis, windowMs, notAfterMillis) ?: return records
        val index = records.indexOf(target)
        if (index < 0) return records
        val used = target.batteryStartPercent?.let { start -> max(0, start - batteryEndPercent) }
        val updated = target.copy(
            batteryEndPercent = batteryEndPercent,
            batteryUsedPercent = used
        )
        return records.toMutableList().also { it[index] = updated }
    }
}

/**
 * 한 주행의 거리·속도·배터리를 추적하는 순수 Kotlin 상태 기계.
 *
 * - 이동 거리: 연속 GPS 위치 사이 Haversine 거리 누적(3m 미만 지터·비현실적 튐 무시)
 * - 최고 속도: GPS 속도(km/h) 최댓값
 * - 평균 속도: 누적 거리 ÷ 주행 시간(종료 시 계산)
 * - 너무 짧은 시작/종료 실수(10초 미만이면서 50m 미만)는 기록하지 않는다.
 */
class TripTracker(private val clock: () -> Long = { System.currentTimeMillis() }) {

    private var active = false
    private var startedAtMillis = 0L
    private var lastLat: Double? = null
    private var lastLon: Double? = null
    private var lastFixAtMillis = 0L
    private var distanceM = 0.0
    private var maxSpeedKmh = 0.0
    private var batteryStartPercent: Int? = null
    private var batteryEndPercent: Int? = null

    val isActive: Boolean get() = active
    val startedAt: Long get() = startedAtMillis

    fun start(
        startedAtMillis: Long = clock(),
        batteryStartPercent: Int? = null
    ) {
        resetInternal()
        active = true
        this.startedAtMillis = startedAtMillis
        this.batteryStartPercent = batteryStartPercent?.takeIf { it in 0..100 }
    }

    fun onLocation(
        lat: Double,
        lon: Double,
        speedKmh: Float? = null,
        nowMillis: Long = clock(),
        accuracyMeters: Float? = null
    ) {
        if (!active) return
        // v1.2.2: 정확도가 나쁜(> 50m) 저정밀 좌표는 이동 거리 누적에서 제외한다.
        if (accuracyMeters != null && accuracyMeters.isFinite() && accuracyMeters > MAX_ACCURACY_METERS) return
        val prevLat = lastLat
        val prevLon = lastLon
        if (prevLat == null || prevLon == null) {
            lastLat = lat
            lastLon = lon
            lastFixAtMillis = nowMillis
        } else {
            val delta = haversineMeters(prevLat, prevLon, lat, lon)
            val dtMs = nowMillis - lastFixAtMillis
            if (isPlausibleStep(delta, dtMs)) {
                if (delta >= MIN_STEP_METERS) {
                    distanceM += delta
                    lastLat = lat
                    lastLon = lon
                }
                lastFixAtMillis = nowMillis
            }
        }
        if (speedKmh != null && speedKmh.isFinite() && speedKmh >= 0f && speedKmh <= MAX_RECORDED_SPEED_KMH) {
            if (speedKmh > maxSpeedKmh) maxSpeedKmh = speedKmh.toDouble()
        }
    }

    fun setStartBattery(percent: Int?) {
        if (!active || percent == null || percent !in 0..100) return
        if (batteryStartPercent == null) batteryStartPercent = percent
    }

    fun setEndBattery(percent: Int?) {
        if (!active || percent == null || percent !in 0..100) return
        batteryEndPercent = percent
    }

    fun batteryStart(): Int? = batteryStartPercent

    /** 주행을 마치고 기록을 만든다. 너무 짧은 주행이거나 비활성이면 null. */
    fun finish(nowMillis: Long = clock()): TripRecord? {
        if (!active) return null
        active = false
        val durationMs = max(0L, nowMillis - startedAtMillis)
        val tiny = durationMs < MIN_TRIP_DURATION_MS && distanceM < MIN_TRIP_DISTANCE_M
        val record = if (tiny) {
            null
        } else {
            val distanceKm = distanceM / 1000.0
            val avgKmh = if (durationMs > 0L) distanceKm / (durationMs / 3_600_000.0) else 0.0
            val start = batteryStartPercent
            val end = batteryEndPercent
            TripRecord(
                id = "trip_$startedAtMillis",
                startedAtMillis = startedAtMillis,
                endedAtMillis = nowMillis,
                durationMs = durationMs,
                distanceKm = round(distanceKm, 3),
                maxSpeedKmh = round(maxSpeedKmh, 1),
                avgSpeedKmh = round(avgKmh, 1),
                batteryStartPercent = start,
                batteryEndPercent = end,
                batteryUsedPercent = if (start != null && end != null) max(0, start - end) else null
            )
        }
        resetInternal()
        return record
    }

    fun cancel() {
        active = false
        resetInternal()
    }

    private fun resetInternal() {
        startedAtMillis = 0L
        lastLat = null
        lastLon = null
        lastFixAtMillis = 0L
        distanceM = 0.0
        maxSpeedKmh = 0.0
        batteryStartPercent = null
        batteryEndPercent = null
    }

    private fun isPlausibleStep(deltaM: Double, dtMs: Long): Boolean {
        if (deltaM <= 0.0) return true
        if (dtMs <= 0L) return deltaM <= MAX_UNVERIFIED_STEP_METERS
        val speedMps = deltaM / (dtMs / 1000.0)
        return speedMps <= MAX_PLAUSIBLE_SPEED_MPS
    }

    companion object {
        const val MIN_TRIP_DURATION_MS = 10_000L
        const val MIN_TRIP_DISTANCE_M = 50.0

        /** v1.2.2: 이 값(m)보다 정확도가 나쁜 GPS 좌표는 거리 누적에서 제외한다. */
        const val MAX_ACCURACY_METERS = 50f

        private const val MIN_STEP_METERS = 3.0
        private const val MAX_PLAUSIBLE_SPEED_MPS = 100.0
        private const val MAX_UNVERIFIED_STEP_METERS = 500.0
        private const val MAX_RECORDED_SPEED_KMH = 300.0
        private const val EARTH_RADIUS_M = 6_371_000.0

        private fun round(value: Double, decimals: Int): Double {
            val factor = Math.pow(10.0, decimals.toDouble())
            return Math.round(value * factor) / factor
        }

        /** 두 좌표 사이 거리(미터, Haversine). */
        fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
            return 2 * EARTH_RADIUS_M * atan2(sqrt(a), sqrt(1 - a))
        }

        /** 화면 표시용: "12.4 km" */
        fun formatDistanceKm(km: Double): String = String.format(Locale.US, "%.1f km", km)

        /** 화면 표시용: "18분" / "1시간 5분" / "45초" */
        fun formatDuration(durationMs: Long): String {
            val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return when {
                hours > 0L -> "${hours}시간 ${minutes}분"
                minutes > 0L -> "${minutes}분"
                else -> "${seconds}초"
            }
        }

        /** 화면 표시용 한 줄 요약. 예: `12.4 km · 18분 · 최고 92 km/h · 평균 41 km/h` */
        fun formatRecordLine(record: TripRecord): String {
            val builder = StringBuilder()
            builder.append(formatDistanceKm(record.distanceKm))
            builder.append(" · ").append(formatDuration(record.durationMs))
            builder.append(" · 최고 ").append(record.maxSpeedKmh.roundToInt()).append(" km/h")
            builder.append(" · 평균 ").append(record.avgSpeedKmh.roundToInt()).append(" km/h")
            if (record.batteryUsedPercent != null) {
                builder.append(" · 배터리 ").append(record.batteryUsedPercent).append("% 소모")
            }
            return builder.toString()
        }
    }
}

package com.example.teslacam.tesla

import kotlin.math.abs

/** 폰 GPS 위치 한 건(속도 포함). */
data class PhoneLocationFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float? = null,
    val timeMillis: Long,
    val speedMps: Double? = null
) {
    fun isValid(): Boolean =
        latitude.isFinite() && longitude.isFinite() &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
            !(latitude == 0.0 && longitude == 0.0)
}

/**
 * 주차 위치 선별 로직(순수 Kotlin — JVM 단위 테스트 대상).
 *
 * 실주행 피드백: 블루투스 해제 순간 주행 중 받았던 오래된 캐시(도로 위 좌표)가 주차 위치로 저장되는 문제가 있었다.
 * 그래서 다음 규칙으로만 주차 위치를 저장·보강한다.
 *
 * 1) 폰 위치: **신선(측정 시각 ≤ 60초)하고 정차(speed < 2.0 m/s)** 일 때만 채택한다.
 * 2) 이동 중(speed ≥ 4.0 m/s)이거나 오래된 캐시(> 120초)는 거부하고, 기존 유효 주차 위치를 보존하거나
 *    「정확한 주차 위치 미확인」 상태로 둔다(덮어쓰지 않는다).
 * 3) 테슬라 `drive_state`에 위도·경도가 있고 주차 상태(`shift_state == "P"` 또는 null, `speed == 0` 또는 null)면
 *    차량 실제 좌표로 덮어쓴다(가장 정확하므로 우선).
 */
object ParkingLocationSelector {

    const val FRESH_MAX_AGE_MS = 60_000L
    const val STALE_AGE_MS = 120_000L
    const val STOPPED_SPEED_MAX_MPS = 2.0
    const val MOVING_SPEED_MIN_MPS = 4.0
    const val TESLA_STOPPED_SPEED_EPSILON = 0.1

    enum class Reason {
        ACCEPTED_PHONE_FRESH_STOPPED,
        ACCEPTED_TESLA_PARKED,
        KEPT_PREVIOUS,
        REJECTED_INVALID,
        REJECTED_MOVING,
        REJECTED_NOT_STOPPED,
        REJECTED_STALE,
        REJECTED_NOT_FRESH,
        NONE
    }

    data class Decision(
        val accepted: Boolean,
        val latitude: Double? = null,
        val longitude: Double? = null,
        val accuracyMeters: Float? = null,
        val source: String,
        val reason: Reason
    )

    /** 폰 위치 한 건을 규칙 1·2로 판정한다. */
    fun selectPhoneFix(fix: PhoneLocationFix?, nowMillis: Long): Decision {
        if (fix == null || !fix.isValid()) {
            return Decision(false, source = ParkingSnapshot.LOCATION_SOURCE_NONE, reason = Reason.REJECTED_INVALID)
        }
        val speed = fix.speedMps
        if (speed != null && speed.isFinite()) {
            if (speed >= MOVING_SPEED_MIN_MPS) {
                return Decision(false, source = ParkingSnapshot.LOCATION_SOURCE_NONE, reason = Reason.REJECTED_MOVING)
            }
            if (speed >= STOPPED_SPEED_MAX_MPS) {
                return Decision(false, source = ParkingSnapshot.LOCATION_SOURCE_NONE, reason = Reason.REJECTED_NOT_STOPPED)
            }
        }
        val ageMs = (nowMillis - fix.timeMillis).coerceAtLeast(0L)
        if (ageMs > STALE_AGE_MS) {
            return Decision(false, source = ParkingSnapshot.LOCATION_SOURCE_NONE, reason = Reason.REJECTED_STALE)
        }
        if (ageMs > FRESH_MAX_AGE_MS) {
            return Decision(false, source = ParkingSnapshot.LOCATION_SOURCE_NONE, reason = Reason.REJECTED_NOT_FRESH)
        }
        return Decision(
            accepted = true,
            latitude = fix.latitude,
            longitude = fix.longitude,
            accuracyMeters = fix.accuracyMeters,
            source = ParkingSnapshot.LOCATION_SOURCE_PHONE_FRESH,
            reason = Reason.ACCEPTED_PHONE_FRESH_STOPPED
        )
    }

    /** 규칙 3: 테슬라 차량 데이터가 주차 상태의 실제 좌표를 주면 그것을 채택한다. 아니면 null. */
    fun selectTeslaParked(data: TeslaVehicleData?): Decision? {
        data ?: return null
        val lat = data.driveLatitude ?: return null
        val lon = data.driveLongitude ?: return null
        if (!lat.isFinite() || !lon.isFinite()) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        if (lat == 0.0 && lon == 0.0) return null
        val shift = data.shiftState?.trim()?.uppercase()
        val parkedShift = shift == null || shift.isEmpty() || shift == "P"
        val speed = data.speedMph
        val parkedSpeed = speed == null || !speed.isFinite() || abs(speed) <= TESLA_STOPPED_SPEED_EPSILON
        if (!parkedShift || !parkedSpeed) return null
        return Decision(
            accepted = true,
            latitude = lat,
            longitude = lon,
            accuracyMeters = null,
            source = ParkingSnapshot.LOCATION_SOURCE_TESLA_PARKED,
            reason = Reason.ACCEPTED_TESLA_PARKED
        )
    }

    /**
     * 최종 결정: 테슬라 주차 좌표 우선 → 신선한 폰 정차 좌표 → 기존 유효 주차 위치 보존 → 미확인.
     *
     * @param existingLocation 기존 스냅샷에 저장된 유효한 위도·경도(없으면 null).
     */
    fun decide(
        existingLocation: Pair<Double, Double>?,
        phoneFix: PhoneLocationFix?,
        teslaData: TeslaVehicleData?,
        nowMillis: Long
    ): Decision {
        selectTeslaParked(teslaData)?.let { return it }
        val phone = selectPhoneFix(phoneFix, nowMillis)
        if (phone.accepted) return phone
        val existing = existingLocation
        if (existing != null && isValidCoordinate(existing.first, existing.second)) {
            return Decision(
                accepted = false,
                latitude = existing.first,
                longitude = existing.second,
                source = ParkingSnapshot.LOCATION_SOURCE_PREVIOUS,
                reason = Reason.KEPT_PREVIOUS
            )
        }
        return Decision(
            accepted = false,
            source = ParkingSnapshot.LOCATION_SOURCE_UNCONFIRMED,
            reason = if (phoneFix == null) Reason.NONE else phone.reason
        )
    }

    fun isValidCoordinate(lat: Double?, lon: Double?): Boolean {
        if (lat == null || lon == null) return false
        if (!lat.isFinite() || !lon.isFinite()) return false
        return lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)
    }
}

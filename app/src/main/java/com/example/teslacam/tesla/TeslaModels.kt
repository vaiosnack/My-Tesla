package com.example.teslacam.tesla

import org.json.JSONObject

/**
 * v1.3.0 테슬라 선택 기능에서 쓰는 순수 Kotlin 모델(Android 의존 없음 → JVM 단위 테스트 가능).
 */

/** Tesla Fleet API 리전. 기본값은 한국/북미(na). */
enum class TeslaRegion(val key: String, val label: String, val apiBaseUrl: String) {
    NORTH_AMERICA("na", "한국/북미", "https://fleet-api.prd.na.vn.cloud.tesla.com"),
    EUROPE("eu", "유럽", "https://fleet-api.prd.eu.vn.cloud.tesla.com"),
    CHINA("cn", "중국", "https://fleet-api.prd.cn.vn.cloud.tesla.com");

    companion object {
        fun fromKey(key: String?): TeslaRegion =
            entries.firstOrNull { it.key == key } ?: NORTH_AMERICA
    }
}

/**
 * 차량 제어 명령.
 *
 * - [fixedBody]: `set_temps`처럼 동적으로 만드는 본문이 아니면 그대로 보내는 JSON 본문.
 * - [requiresProxy]: 서명된 차량 명령 프로토콜(Vehicle Command Protocol)이 필요한 명령.
 *   v1.2.0부터는 프록시 URL이 있으면 프록시로, 없으면 저장된 가상 키 개인키(PEM)로
 *   휴대폰 안에서 직접 서명(`/signed_command`)해 보낸다. 둘 다 없으면 보낼 수 없다.
 */
enum class TeslaCommand(
    val apiName: String,
    val fixedBody: String? = "{}",
    val requiresProxy: Boolean = false
) {
    CLIMATE_ON("auto_conditioning_start"),
    CLIMATE_OFF("auto_conditioning_stop"),
    SET_TEMPS("set_temps", fixedBody = null),
    TRUNK_OPEN("actuate_trunk", fixedBody = "{\"which_trunk\":\"rear\"}", requiresProxy = true),
    TRUNK_CLOSE("actuate_trunk", fixedBody = "{\"which_trunk\":\"rear\"}", requiresProxy = true),
    FRUNK_OPEN("actuate_trunk", fixedBody = "{\"which_trunk\":\"front\"}", requiresProxy = true),
    DOOR_UNLOCK("door_unlock", fixedBody = "{}", requiresProxy = true),
    /** v1.2.1: 도어 잠금. Fleet API `door_lock` · VCP `RKE_ACTION_LOCK(1)`. */
    DOOR_LOCK("door_lock", fixedBody = "{}", requiresProxy = true);

    /** 화면 상태 문구에 쓰는 한국어 이름. */
    val labelKo: String
        get() = when (this) {
            CLIMATE_ON -> "공조 예열"
            CLIMATE_OFF -> "공조 끄기"
            SET_TEMPS -> "공조 온도"
            TRUNK_OPEN -> "트렁크 열기"
            TRUNK_CLOSE -> "트렁크 닫기"
            FRUNK_OPEN -> "프렁크 열기"
            DOOR_UNLOCK -> "도어 해제"
            DOOR_LOCK -> "도어 잠금"
        }
}

/** `/api/1/vehicles` 응답의 차량 요약. */
data class TeslaVehicleSummary(
    val id: Long,
    val vin: String,
    val displayName: String,
    val state: String
)

/** 타이어 공기압 4륜(psi 단위로 변환된 값). 값이 없으면 null. */
data class TeslaTirePressures(
    val frontLeftPsi: Double? = null,
    val frontRightPsi: Double? = null,
    val rearLeftPsi: Double? = null,
    val rearRightPsi: Double? = null
) {
    /** 표시 순서: 앞 왼쪽 → 앞 오른쪽 → 뒤 왼쪽 → 뒤 오른쪽. 값이 있는 타이어만 포함. */
    val values: List<Pair<String, Double>>
        get() = listOfNotNull(
            frontLeftPsi?.let { TIRE_FL to it },
            frontRightPsi?.let { TIRE_FR to it },
            rearLeftPsi?.let { TIRE_RL to it },
            rearRightPsi?.let { TIRE_RR to it }
        )

    val minPsi: Double?
        get() = values.minOfOrNull { it.second }

    companion object {
        const val TIRE_FL = "앞 왼쪽"
        const val TIRE_FR = "앞 오른쪽"
        const val TIRE_RL = "뒤 왼쪽"
        const val TIRE_RR = "뒤 오른쪽"
    }
}

/**
 * `vehicle_data` 응답 중 이 앱이 쓰는 필드만 담은 모델.
 * 모든 필드는 누락 응답을 견디기 위해 nullable이다.
 */
data class TeslaVehicleData(
    val batteryPercent: Int? = null,
    val batteryRangeKm: Double? = null,
    val estRangeKm: Double? = null,
    val chargingState: String? = null,
    val chargePortDoorOpen: Boolean? = null,
    val chargeLimitSoc: Int? = null,
    val locked: Boolean? = null,
    val odometerKm: Double? = null,
    val sentryMode: Boolean? = null,
    val insideTempC: Double? = null,
    val outsideTempC: Double? = null,
    val climateOn: Boolean? = null,
    val tirePressuresPsi: TeslaTirePressures? = null,
    val frunkOpen: Boolean? = null,
    val trunkOpen: Boolean? = null,
    val doorOpenFrontLeft: Boolean? = null,
    val doorOpenFrontRight: Boolean? = null,
    val doorOpenRearLeft: Boolean? = null,
    val doorOpenRearRight: Boolean? = null,
    val windowOpenFrontLeft: Boolean? = null,
    val windowOpenFrontRight: Boolean? = null,
    val windowOpenRearLeft: Boolean? = null,
    val windowOpenRearRight: Boolean? = null,
    val carVersion: String? = null,
    val fetchedAtMillis: Long = 0L,
    // drive_state — 주차 상태의 차량 실제 좌표(있을 때만)
    val driveLatitude: Double? = null,
    val driveLongitude: Double? = null,
    val shiftState: String? = null,
    val speedMph: Double? = null,
    // v1.1.0 전체 상태 화면 — 배터리 · 충전
    val minutesToFullCharge: Int? = null,
    val chargerPowerKw: Double? = null,
    val chargerActualCurrentA: Double? = null,
    val chargerVoltageV: Double? = null,
    val batteryHeaterOn: Boolean? = null,
    val chargePortLatch: String? = null,
    // v1.1.0 전체 상태 화면 — 온도 · 공조
    val driverTempSettingC: Double? = null,
    val seatHeaterLeft: Int? = null,
    val seatHeaterRight: Int? = null,
    val steeringWheelHeater: Boolean? = null,
    // v1.1.0 전체 상태 화면 — 열림 · 보안
    val valetMode: Boolean? = null,
    // v1.1.0 전체 상태 화면 — 주행(mph → km/h 변환값)
    val speedKmh: Double? = null
) {
    fun hasAnyValue(): Boolean =
        batteryPercent != null || batteryRangeKm != null || estRangeKm != null ||
            chargingState != null || locked != null || insideTempC != null ||
            outsideTempC != null || tirePressuresPsi?.values?.isNotEmpty() == true
}

/** BT 연결 해제(주차) 시점에 저장하는 스냅샷. 테슬라 연동이 없으면 위치·시각만 채워진다. */
data class ParkingSnapshot(
    val savedAtMillis: Long,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val accuracyMeters: Float? = null,
    val batteryPercent: Int? = null,
    val batteryRangeKm: Double? = null,
    val locked: Boolean? = null,
    val chargingState: String? = null,
    val insideTempC: Double? = null,
    val outsideTempC: Double? = null,
    val note: String = "",
    val chargePortDoorOpen: Boolean? = null,
    // v1.4.1: 주차 위치 저장 진단·테슬라 보강 상태 + 타이어 공기압(PSI)
    val tirePressuresPsi: TeslaTirePressures? = null,
    val btDisconnectedAtMillis: Long? = null,
    val locationSource: String? = null,
    val vehicleMergeStatus: String? = null,
    val vehicleMergeAttemptAtMillis: Long? = null
) {
    fun hasLocation(): Boolean = latitude != null && longitude != null

    fun hasVehicleData(): Boolean =
        batteryPercent != null || batteryRangeKm != null || locked != null ||
            chargingState != null || insideTempC != null || outsideTempC != null ||
            tirePressuresPsi?.values?.isNotEmpty() == true

    /**
     * v1.4.0: 충전 이력/케이블 연결 배지 대상인지.
     * charging_state가 Charging/Complete이거나, 케이블이 연결된 상태(Stopped/Starting/NoPower) 또는
     * 충전구가 열려 있던 경우다. Disconnected/Unknown은 배지 대상이 아니다.
     */
    fun hasChargingBadge(): Boolean {
        val state = chargingState?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
        return state == "charging" || state == "complete" || state in CABLE_CONNECTED_STATES ||
            chargePortDoorOpen == true
    }

    /**
     * 차량 상태 조회 값으로 스냅샷의 차량 필드를 채운 복사본.
     * 위치·시각·메모는 그대로 유지한다.
     * v1.4.1: 타이어 공기압(PSI)도 함께 병합하고 보강 상태를 `merged`로 표시한다.
     */
    fun withVehicleData(
        data: TeslaVehicleData,
        attemptAtMillis: Long = System.currentTimeMillis()
    ): ParkingSnapshot {
        val base = copy(
            batteryPercent = data.batteryPercent,
            batteryRangeKm = data.batteryRangeKm ?: data.estRangeKm,
            locked = data.locked,
            chargingState = data.chargingState,
            insideTempC = data.insideTempC,
            outsideTempC = data.outsideTempC,
            chargePortDoorOpen = data.chargePortDoorOpen ?: chargePortDoorOpen,
            tirePressuresPsi = data.tirePressuresPsi ?: tirePressuresPsi,
            vehicleMergeStatus = VEHICLE_MERGE_MERGED,
            vehicleMergeAttemptAtMillis = attemptAtMillis
        )
        // 규칙 3: 테슬라가 주차 상태의 실제 좌표를 주면 차량 좌표로 덮어쓴다(가장 정확).
        val teslaParked = ParkingLocationSelector.selectTeslaParked(data)
        return if (teslaParked != null && teslaParked.accepted) {
            base.copy(
                latitude = teslaParked.latitude,
                longitude = teslaParked.longitude,
                accuracyMeters = null,
                locationSource = teslaParked.source
            )
        } else {
            base
        }
    }

    /** 테슬라 보강 조회가 실패/절전/미연동으로 끝났을 때 상태만 기록한다. 위치·시각은 절대 바꾸지 않는다. */
    fun withVehicleMergeStatus(status: String, attemptAtMillis: Long): ParkingSnapshot = copy(
        vehicleMergeStatus = status,
        vehicleMergeAttemptAtMillis = attemptAtMillis
    )

    fun toJson(): String {
        val obj = JSONObject()
        obj.put(KEY_SAVED_AT, savedAtMillis)
        putNullable(obj, KEY_LAT, latitude)
        putNullable(obj, KEY_LON, longitude)
        putNullable(obj, KEY_ACCURACY, accuracyMeters?.toDouble())
        putNullable(obj, KEY_BATTERY, batteryPercent)
        putNullable(obj, KEY_RANGE_KM, batteryRangeKm)
        putNullable(obj, KEY_LOCKED, locked)
        putNullable(obj, KEY_CHARGING_STATE, chargingState)
        putNullable(obj, KEY_INSIDE_TEMP, insideTempC)
        putNullable(obj, KEY_OUTSIDE_TEMP, outsideTempC)
        obj.put(KEY_NOTE, note)
        putNullable(obj, KEY_CHARGE_PORT_OPEN, chargePortDoorOpen)
        // v1.4.1 선택 필드
        tirePressuresPsi?.let { tires ->
            val tireObj = JSONObject()
            putNullable(tireObj, KEY_TIRE_FL, tires.frontLeftPsi)
            putNullable(tireObj, KEY_TIRE_FR, tires.frontRightPsi)
            putNullable(tireObj, KEY_TIRE_RL, tires.rearLeftPsi)
            putNullable(tireObj, KEY_TIRE_RR, tires.rearRightPsi)
            obj.put(KEY_TIRES, tireObj)
        }
        putNullable(obj, KEY_BT_DISCONNECTED_AT, btDisconnectedAtMillis)
        putNullable(obj, KEY_LOCATION_SOURCE, locationSource)
        putNullable(obj, KEY_VEHICLE_MERGE_STATUS, vehicleMergeStatus)
        putNullable(obj, KEY_VEHICLE_MERGE_ATTEMPT_AT, vehicleMergeAttemptAtMillis)
        return obj.toString()
    }

    companion object {
        private const val KEY_SAVED_AT = "savedAtMillis"
        private const val KEY_LAT = "latitude"
        private const val KEY_LON = "longitude"
        private const val KEY_ACCURACY = "accuracyMeters"
        private const val KEY_BATTERY = "batteryPercent"
        private const val KEY_RANGE_KM = "batteryRangeKm"
        private const val KEY_LOCKED = "locked"
        private const val KEY_CHARGING_STATE = "chargingState"
        private const val KEY_INSIDE_TEMP = "insideTempC"
        private const val KEY_OUTSIDE_TEMP = "outsideTempC"
        private const val KEY_NOTE = "note"
        private const val KEY_CHARGE_PORT_OPEN = "chargePortDoorOpen"
        private const val KEY_TIRES = "tirePressuresPsi"
        private const val KEY_TIRE_FL = "fl"
        private const val KEY_TIRE_FR = "fr"
        private const val KEY_TIRE_RL = "rl"
        private const val KEY_TIRE_RR = "rr"
        private const val KEY_BT_DISCONNECTED_AT = "btDisconnectedAtMillis"
        private const val KEY_LOCATION_SOURCE = "locationSource"
        private const val KEY_VEHICLE_MERGE_STATUS = "vehicleMergeStatus"
        private const val KEY_VEHICLE_MERGE_ATTEMPT_AT = "vehicleMergeAttemptAtMillis"
        const val MAX_NOTE_LENGTH = 60
        private val CABLE_CONNECTED_STATES = setOf("charging", "complete", "stopped", "starting", "nopower")

        // v1.4.1: 테슬라 보강 상태 값
        const val VEHICLE_MERGE_PENDING = "pending"
        const val VEHICLE_MERGE_MERGED = "merged"
        const val VEHICLE_MERGE_FAILED = "failed"
        const val VEHICLE_MERGE_SKIPPED = "skipped"

        // 폰 GPS 출처 값
        const val LOCATION_SOURCE_BT_CACHE = "bt_disconnect_cache"
        const val LOCATION_SOURCE_BT_FUSED = "bt_disconnect_fused"
        const val LOCATION_SOURCE_SERVICE_CACHE = "service_cache"
        const val LOCATION_SOURCE_PREVIOUS = "previous"
        const val LOCATION_SOURCE_NONE = "none"
        // v1.0.0: 신선한 현재 위치 / 테슬라 주차 좌표 / 정확한 주차 위치 미확인
        const val LOCATION_SOURCE_PHONE_FRESH = "phone_fresh"
        const val LOCATION_SOURCE_TESLA_PARKED = "tesla_parked"
        const val LOCATION_SOURCE_UNCONFIRMED = "unconfirmed"

        /** 한 줄 주차 메모를 정리한다(줄바꿈 → 공백, 길이 제한). */
        fun sanitizeNote(raw: String?): String =
            raw.orEmpty()
                .replace(Regex("[\\r\\n]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(MAX_NOTE_LENGTH)

        private fun putNullable(obj: JSONObject, key: String, value: Any?) {
            if (value == null) obj.put(key, JSONObject.NULL) else obj.put(key, value)
        }

        private fun optDoubleOrNull(obj: JSONObject, key: String): Double? {
            if (!obj.has(key) || obj.isNull(key)) return null
            val value = obj.opt(key) ?: return null
            return when (value) {
                is Number -> value.toDouble()
                is String -> value.trim().toDoubleOrNull()
                else -> null
            }
        }

        private fun optIntOrNull(obj: JSONObject, key: String): Int? {
            if (!obj.has(key) || obj.isNull(key)) return null
            val value = obj.opt(key) ?: return null
            return when (value) {
                is Number -> value.toInt()
                is String -> value.trim().toIntOrNull()
                else -> null
            }
        }

        private fun optBooleanOrNull(obj: JSONObject, key: String): Boolean? {
            if (!obj.has(key) || obj.isNull(key)) return null
            val value = obj.opt(key) ?: return null
            return when (value) {
                is Boolean -> value
                is Number -> value.toInt() != 0
                is String -> value.trim().lowercase().let {
                    when (it) {
                        "true", "1" -> true
                        "false", "0" -> false
                        else -> null
                    }
                }
                else -> null
            }
        }

        private fun optStringOrNull(obj: JSONObject, key: String): String? {
            if (!obj.has(key) || obj.isNull(key)) return null
            val value = obj.optString(key, "")
            return value.takeIf { it.isNotBlank() }
        }

        fun fromJson(json: String?): ParkingSnapshot? {
            if (json.isNullOrBlank()) return null
            return try {
                val obj = JSONObject(json)
                if (!obj.has(KEY_SAVED_AT)) return null
                ParkingSnapshot(
                    savedAtMillis = obj.optLong(KEY_SAVED_AT, 0L),
                    latitude = optDoubleOrNull(obj, KEY_LAT),
                    longitude = optDoubleOrNull(obj, KEY_LON),
                    accuracyMeters = optDoubleOrNull(obj, KEY_ACCURACY)?.toFloat(),
                    batteryPercent = optIntOrNull(obj, KEY_BATTERY),
                    batteryRangeKm = optDoubleOrNull(obj, KEY_RANGE_KM),
                    locked = optBooleanOrNull(obj, KEY_LOCKED),
                    chargingState = optStringOrNull(obj, KEY_CHARGING_STATE),
                    insideTempC = optDoubleOrNull(obj, KEY_INSIDE_TEMP),
                    outsideTempC = optDoubleOrNull(obj, KEY_OUTSIDE_TEMP),
                    note = sanitizeNote(optStringOrNull(obj, KEY_NOTE)),
                    chargePortDoorOpen = optBooleanOrNull(obj, KEY_CHARGE_PORT_OPEN),
                    tirePressuresPsi = parseTires(obj.optJSONObject(KEY_TIRES)),
                    btDisconnectedAtMillis = optLongOrNull(obj, KEY_BT_DISCONNECTED_AT),
                    locationSource = optStringOrNull(obj, KEY_LOCATION_SOURCE),
                    vehicleMergeStatus = optStringOrNull(obj, KEY_VEHICLE_MERGE_STATUS),
                    vehicleMergeAttemptAtMillis = optLongOrNull(obj, KEY_VEHICLE_MERGE_ATTEMPT_AT)
                )
            } catch (e: Exception) {
                null
            }
        }

        private fun parseTires(obj: JSONObject?): TeslaTirePressures? {
            obj ?: return null
            val tires = TeslaTirePressures(
                frontLeftPsi = optDoubleOrNull(obj, KEY_TIRE_FL),
                frontRightPsi = optDoubleOrNull(obj, KEY_TIRE_FR),
                rearLeftPsi = optDoubleOrNull(obj, KEY_TIRE_RL),
                rearRightPsi = optDoubleOrNull(obj, KEY_TIRE_RR)
            )
            return tires.takeIf { it.values.isNotEmpty() }
        }

        private fun optLongOrNull(obj: JSONObject, key: String): Long? {
            if (!obj.has(key) || obj.isNull(key)) return null
            val value = obj.opt(key) ?: return null
            return when (value) {
                is Number -> value.toLong()
                is String -> value.trim().toLongOrNull()
                else -> null
            }
        }
    }
}

package com.example.teslacam.tesla

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Tesla Fleet API 응답(JSON)을 순수 Kotlin 모델로 파싱한다.
 *
 * - 단위 변환: 주행거리 마일 → km (`× 1.609344`), 타이어 공기압 bar → psi (`× 14.5038`)
 * - 응답 누락·형식 오류를 방어한다(예외를 던지지 않고 null/빈 목록 반환).
 */
object TeslaDataParser {

    const val KM_PER_MILE = 1.609344
    const val PSI_PER_BAR = TpmsUnitMigrator.PSI_PER_BAR

    // ---------------------------------------------------------------------
    // vehicles: GET /api/1/vehicles
    // ---------------------------------------------------------------------

    fun parseVehiclesResponse(json: String): List<TeslaVehicleSummary> {
        return try {
            val root = JSONObject(json)
            val array = root.optJSONArray("response") ?: return emptyList()
            parseVehicleArray(array)
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun parseVehicleArray(array: JSONArray): List<TeslaVehicleSummary> {
        val list = ArrayList<TeslaVehicleSummary>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = optLongOrNull(obj, "id") ?: optLongOrNull(obj, "vehicle_id") ?: continue
            val vin = obj.optString("vin", "").trim()
            val displayName = obj.optString("display_name", "").trim()
            val state = obj.optString("state", "").trim()
            list += TeslaVehicleSummary(
                id = id,
                vin = vin,
                displayName = displayName,
                state = state
            )
        }
        return list
    }

    // ---------------------------------------------------------------------
    // vehicle_data: GET /api/1/vehicles/{id}/vehicle_data
    // ---------------------------------------------------------------------

    fun parseVehicleDataResponse(json: String, fetchedAtMillis: Long = 0L): TeslaVehicleData? {
        return try {
            val root = JSONObject(json)
            val response = root.optJSONObject("response") ?: return null
            parseVehicleDataObject(response, fetchedAtMillis)
        } catch (e: Exception) {
            null
        }
    }

    private fun parseVehicleDataObject(response: JSONObject, fetchedAtMillis: Long): TeslaVehicleData {
        val charge = response.optJSONObject("charge_state")
        val climate = response.optJSONObject("climate_state")
        val state = response.optJSONObject("vehicle_state")
        val drive = response.optJSONObject("drive_state")

        val batteryRangeMi = optDoubleOrNull(charge, "battery_range")
        val estRangeMi = optDoubleOrNull(charge, "est_battery_range")
        val odometerMi = optDoubleOrNull(state, "odometer")
        val speedMph = optDoubleOrNull(drive, "speed")

        val tirePressures = parseTirePressures(state)

        return TeslaVehicleData(
            batteryPercent = optIntOrNull(charge, "battery_level")?.coerceIn(0, 100),
            batteryRangeKm = batteryRangeMi?.let { it * KM_PER_MILE },
            estRangeKm = estRangeMi?.let { it * KM_PER_MILE },
            chargingState = optStringOrNull(charge, "charging_state"),
            chargePortDoorOpen = optBooleanOrNull(charge, "charge_port_door_open"),
            chargeLimitSoc = optIntOrNull(charge, "charge_limit_soc"),
            locked = optBooleanOrNull(state, "locked"),
            odometerKm = odometerMi?.let { it * KM_PER_MILE },
            sentryMode = optBooleanOrNull(state, "sentry_mode"),
            insideTempC = optDoubleOrNull(climate, "inside_temp"),
            outsideTempC = optDoubleOrNull(climate, "outside_temp"),
            climateOn = optBooleanOrNull(climate, "is_climate_on"),
            tirePressuresPsi = tirePressures,
            frunkOpen = optBooleanOrNull(state, "ft"),
            trunkOpen = optBooleanOrNull(state, "rt"),
            doorOpenFrontLeft = optBooleanOrNull(state, "df"),
            doorOpenFrontRight = optBooleanOrNull(state, "pf"),
            doorOpenRearLeft = optBooleanOrNull(state, "dr"),
            doorOpenRearRight = optBooleanOrNull(state, "pr"),
            windowOpenFrontLeft = optBooleanOrNull(state, "fd_window"),
            windowOpenFrontRight = optBooleanOrNull(state, "fp_window"),
            windowOpenRearLeft = optBooleanOrNull(state, "rd_window"),
            windowOpenRearRight = optBooleanOrNull(state, "rp_window"),
            carVersion = optStringOrNull(state, "car_version"),
            fetchedAtMillis = fetchedAtMillis,
            driveLatitude = optDoubleOrNull(drive, "latitude"),
            driveLongitude = optDoubleOrNull(drive, "longitude"),
            shiftState = optStringOrNull(drive, "shift_state"),
            speedMph = speedMph,
            minutesToFullCharge = optIntOrNull(charge, "minutes_to_full_charge"),
            chargerPowerKw = optDoubleOrNull(charge, "charger_power"),
            chargerActualCurrentA = optDoubleOrNull(charge, "charger_actual_current"),
            chargerVoltageV = optDoubleOrNull(charge, "charger_voltage"),
            batteryHeaterOn = optBooleanOrNull(charge, "battery_heater_on"),
            chargePortLatch = optStringOrNull(charge, "charge_port_latch"),
            driverTempSettingC = optDoubleOrNull(climate, "driver_temp_setting"),
            seatHeaterLeft = optIntOrNull(climate, "seat_heater_left"),
            seatHeaterRight = optIntOrNull(climate, "seat_heater_right"),
            steeringWheelHeater = optBooleanOrNull(climate, "steering_wheel_heater"),
            valetMode = optBooleanOrNull(state, "valet_mode"),
            speedKmh = speedMph?.let { it * KM_PER_MILE }
        )
    }

    private fun parseTirePressures(state: JSONObject?): TeslaTirePressures? {
        if (state == null) return null
        val fl = barToPsi(optDoubleOrNull(state, "tpms_pressure_fl"))
        val fr = barToPsi(optDoubleOrNull(state, "tpms_pressure_fr"))
        val rl = barToPsi(optDoubleOrNull(state, "tpms_pressure_rl"))
        val rr = barToPsi(optDoubleOrNull(state, "tpms_pressure_rr"))
        if (fl == null && fr == null && rl == null && rr == null) return null
        return TeslaTirePressures(
            frontLeftPsi = fl,
            frontRightPsi = fr,
            rearLeftPsi = rl,
            rearRightPsi = rr
        )
    }

    /** Tesla `tpms_pressure_*`는 bar 단위. 0 이하는 센서 미응답으로 보고 null 처리한다. */
    private fun barToPsi(bar: Double?): Double? {
        if (bar == null || bar <= 0.0) return null
        return bar * PSI_PER_BAR
    }

    // ---------------------------------------------------------------------
    // OAuth token: POST /oauth2/v3/token
    // ---------------------------------------------------------------------

    fun parseTokenResponse(json: String): TeslaTokenResponse? {
        return try {
            val root = JSONObject(json)
            val accessToken = root.optString("access_token", "").trim()
            if (accessToken.isBlank()) return null
            val refresh = root.optString("refresh_token", "").trim().takeIf { it.isNotBlank() }
            val expiresIn = root.optLong("expires_in", 3600L).coerceAtLeast(0L)
            val tokenType = root.optString("token_type", "Bearer").trim().takeIf { it.isNotBlank() }
            TeslaTokenResponse(
                accessToken = accessToken,
                refreshToken = refresh,
                expiresInSeconds = expiresIn,
                tokenType = tokenType
            )
        } catch (e: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------------
    // 오류 응답 해석
    // ---------------------------------------------------------------------

    /** 응답 본문에서 짧은 오류 설명을 뽑는다. 비밀값은 포함되지 않으며 200자로 자른다. */
    fun extractErrorMessage(body: String?): String? {
        if (body.isNullOrBlank()) return null
        val parsed = try {
            val root = JSONObject(body)
            val description = root.optString("error_description", "").trim()
            val error = root.optString("error", "").trim()
            val reason = root.optJSONObject("response")?.optString("reason", "")?.trim().orEmpty()
            when {
                description.isNotEmpty() -> description
                error.isNotEmpty() && reason.isNotEmpty() && !reason.equals(error, true) -> "$error: $reason"
                error.isNotEmpty() -> error
                reason.isNotEmpty() -> reason
                else -> null
            }
        } catch (e: Exception) {
            body.trim().replace(Regex("\\s+"), " ")
        }
        return parsed?.take(200)
    }

    /**
     * 서명된 차량 명령 프로토콜(Vehicle Command Protocol)이 필요하다는 응답인지 판별한다.
     *
     * Fleet API는 HTTP 403(또는 오류 코드 `vehicle_command_protocol_required`)로 알려 준다.
     * HTTP 406은 보통 Content-Type 오류라 문구에 프로토콜 언급이 있을 때만 참으로 본다.
     */
    fun isSignedCommandRequired(httpCode: Int, body: String?): Boolean {
        val lower = body.orEmpty().lowercase(Locale.ROOT)
        if (lower.contains("vehicle_command_protocol_required")) return true
        if (lower.contains("vehicle command protocol required")) return true
        if (lower.contains("command protocol required") && lower.contains("tesla")) return true
        if (lower.contains("signed command") && lower.contains("required")) return true
        return false
    }

    fun isAsleepResponse(httpCode: Int, body: String?): Boolean {
        if (httpCode == 408) return true
        val lower = body.orEmpty().lowercase(Locale.ROOT)
        return lower.contains("vehicle unavailable") || lower.contains("device not available")
    }

    // ---------------------------------------------------------------------
    // 로컬 캐시 직렬화(단위 변환 없이 그대로 보관)
    // ---------------------------------------------------------------------

    fun serializeVehicleData(data: TeslaVehicleData): String {
        val root = JSONObject()
        val obj = JSONObject()
        putNullable(obj, "batteryPercent", data.batteryPercent)
        putNullable(obj, "batteryRangeKm", data.batteryRangeKm)
        putNullable(obj, "estRangeKm", data.estRangeKm)
        putNullable(obj, "chargingState", data.chargingState)
        putNullable(obj, "chargePortDoorOpen", data.chargePortDoorOpen)
        putNullable(obj, "chargeLimitSoc", data.chargeLimitSoc)
        putNullable(obj, "locked", data.locked)
        putNullable(obj, "odometerKm", data.odometerKm)
        putNullable(obj, "sentryMode", data.sentryMode)
        putNullable(obj, "insideTempC", data.insideTempC)
        putNullable(obj, "outsideTempC", data.outsideTempC)
        putNullable(obj, "climateOn", data.climateOn)
        val tires = data.tirePressuresPsi
        if (tires != null) {
            val tireObj = JSONObject()
            putNullable(tireObj, "fl", tires.frontLeftPsi)
            putNullable(tireObj, "fr", tires.frontRightPsi)
            putNullable(tireObj, "rl", tires.rearLeftPsi)
            putNullable(tireObj, "rr", tires.rearRightPsi)
            obj.put("tirePressuresPsi", tireObj)
        }
        putNullable(obj, "frunkOpen", data.frunkOpen)
        putNullable(obj, "trunkOpen", data.trunkOpen)
        putNullable(obj, "doorOpenFrontLeft", data.doorOpenFrontLeft)
        putNullable(obj, "doorOpenFrontRight", data.doorOpenFrontRight)
        putNullable(obj, "doorOpenRearLeft", data.doorOpenRearLeft)
        putNullable(obj, "doorOpenRearRight", data.doorOpenRearRight)
        putNullable(obj, "windowOpenFrontLeft", data.windowOpenFrontLeft)
        putNullable(obj, "windowOpenFrontRight", data.windowOpenFrontRight)
        putNullable(obj, "windowOpenRearLeft", data.windowOpenRearLeft)
        putNullable(obj, "windowOpenRearRight", data.windowOpenRearRight)
        putNullable(obj, "carVersion", data.carVersion)
        putNullable(obj, "driveLatitude", data.driveLatitude)
        putNullable(obj, "driveLongitude", data.driveLongitude)
        putNullable(obj, "shiftState", data.shiftState)
        putNullable(obj, "speedMph", data.speedMph)
        putNullable(obj, "minutesToFullCharge", data.minutesToFullCharge)
        putNullable(obj, "chargerPowerKw", data.chargerPowerKw)
        putNullable(obj, "chargerActualCurrentA", data.chargerActualCurrentA)
        putNullable(obj, "chargerVoltageV", data.chargerVoltageV)
        putNullable(obj, "batteryHeaterOn", data.batteryHeaterOn)
        putNullable(obj, "chargePortLatch", data.chargePortLatch)
        putNullable(obj, "driverTempSettingC", data.driverTempSettingC)
        putNullable(obj, "seatHeaterLeft", data.seatHeaterLeft)
        putNullable(obj, "seatHeaterRight", data.seatHeaterRight)
        putNullable(obj, "steeringWheelHeater", data.steeringWheelHeater)
        putNullable(obj, "valetMode", data.valetMode)
        putNullable(obj, "speedKmh", data.speedKmh)
        obj.put("fetchedAtMillis", data.fetchedAtMillis)
        root.put("response", obj)
        return root.toString()
    }

    fun parseCachedVehicleData(json: String?): TeslaVehicleData? {
        if (json.isNullOrBlank()) return null
        return try {
            val root = JSONObject(json)
            val obj = root.optJSONObject("response") ?: return null
            val tireObj = obj.optJSONObject("tirePressuresPsi")
            val tires = tireObj?.let {
                TeslaTirePressures(
                    frontLeftPsi = optDoubleOrNull(it, "fl"),
                    frontRightPsi = optDoubleOrNull(it, "fr"),
                    rearLeftPsi = optDoubleOrNull(it, "rl"),
                    rearRightPsi = optDoubleOrNull(it, "rr")
                )
            }?.takeIf { it.values.isNotEmpty() }
            TeslaVehicleData(
                batteryPercent = optIntOrNull(obj, "batteryPercent"),
                batteryRangeKm = optDoubleOrNull(obj, "batteryRangeKm"),
                estRangeKm = optDoubleOrNull(obj, "estRangeKm"),
                chargingState = optStringOrNull(obj, "chargingState"),
                chargePortDoorOpen = optBooleanOrNull(obj, "chargePortDoorOpen"),
                chargeLimitSoc = optIntOrNull(obj, "chargeLimitSoc"),
                locked = optBooleanOrNull(obj, "locked"),
                odometerKm = optDoubleOrNull(obj, "odometerKm"),
                sentryMode = optBooleanOrNull(obj, "sentryMode"),
                insideTempC = optDoubleOrNull(obj, "insideTempC"),
                outsideTempC = optDoubleOrNull(obj, "outsideTempC"),
                climateOn = optBooleanOrNull(obj, "climateOn"),
                tirePressuresPsi = tires,
                frunkOpen = optBooleanOrNull(obj, "frunkOpen"),
                trunkOpen = optBooleanOrNull(obj, "trunkOpen"),
                doorOpenFrontLeft = optBooleanOrNull(obj, "doorOpenFrontLeft"),
                doorOpenFrontRight = optBooleanOrNull(obj, "doorOpenFrontRight"),
                doorOpenRearLeft = optBooleanOrNull(obj, "doorOpenRearLeft"),
                doorOpenRearRight = optBooleanOrNull(obj, "doorOpenRearRight"),
                windowOpenFrontLeft = optBooleanOrNull(obj, "windowOpenFrontLeft"),
                windowOpenFrontRight = optBooleanOrNull(obj, "windowOpenFrontRight"),
                windowOpenRearLeft = optBooleanOrNull(obj, "windowOpenRearLeft"),
                windowOpenRearRight = optBooleanOrNull(obj, "windowOpenRearRight"),
                carVersion = optStringOrNull(obj, "carVersion"),
                fetchedAtMillis = obj.optLong("fetchedAtMillis", 0L),
                driveLatitude = optDoubleOrNull(obj, "driveLatitude"),
                driveLongitude = optDoubleOrNull(obj, "driveLongitude"),
                shiftState = optStringOrNull(obj, "shiftState"),
                speedMph = optDoubleOrNull(obj, "speedMph"),
                minutesToFullCharge = optIntOrNull(obj, "minutesToFullCharge"),
                chargerPowerKw = optDoubleOrNull(obj, "chargerPowerKw"),
                chargerActualCurrentA = optDoubleOrNull(obj, "chargerActualCurrentA"),
                chargerVoltageV = optDoubleOrNull(obj, "chargerVoltageV"),
                batteryHeaterOn = optBooleanOrNull(obj, "batteryHeaterOn"),
                chargePortLatch = optStringOrNull(obj, "chargePortLatch"),
                driverTempSettingC = optDoubleOrNull(obj, "driverTempSettingC"),
                seatHeaterLeft = optIntOrNull(obj, "seatHeaterLeft"),
                seatHeaterRight = optIntOrNull(obj, "seatHeaterRight"),
                steeringWheelHeater = optBooleanOrNull(obj, "steeringWheelHeater"),
                valetMode = optBooleanOrNull(obj, "valetMode"),
                speedKmh = optDoubleOrNull(obj, "speedKmh")
            )
        } catch (e: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------------
    // 공용 nullable 파싱 헬퍼
    // ---------------------------------------------------------------------

    private fun putNullable(obj: JSONObject, key: String, value: Any?) {
        if (value == null) obj.put(key, JSONObject.NULL) else obj.put(key, value)
    }

    private fun optIntOrNull(obj: JSONObject?, key: String): Int? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        return when (val value = obj.opt(key)) {
            is Number -> value.toInt()
            is String -> value.trim().toIntOrNull()
            else -> null
        }
    }

    private fun optLongOrNull(obj: JSONObject?, key: String): Long? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        return when (val value = obj.opt(key)) {
            is Number -> value.toLong()
            is String -> value.trim().toLongOrNull()
            else -> null
        }
    }

    private fun optDoubleOrNull(obj: JSONObject?, key: String): Double? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        val number = when (val value = obj.opt(key)) {
            is Number -> value.toDouble()
            is String -> value.trim().toDoubleOrNull() ?: return null
            else -> return null
        }
        return number.takeIf { it.isFinite() }
    }

    /**
     * 불리언 파싱. Tesla Fleet API는 `ft`·`rt`·`df`·`pf`·`dr`·`pr`를 boolean으로 보내기도 하고
     * 예전 구형 API처럼 int(0/1)로 보내기도 한다(v1.2.1). 숫자·문자열 "0"/"1"도 받아들인다.
     */
    private fun optBooleanOrNull(obj: JSONObject?, key: String): Boolean? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        return when (val value = obj.opt(key)) {
            is Boolean -> value
            is Number -> value.toInt() != 0
            is String -> value.trim().lowercase(Locale.ROOT).let {
                when (it) {
                    "true", "1" -> true
                    "false", "0" -> false
                    else -> null
                }
            }
            else -> null
        }
    }

    private fun optStringOrNull(obj: JSONObject?, key: String): String? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        val value = obj.optString(key, "").trim()
        return value.takeIf { it.isNotBlank() }
    }
}

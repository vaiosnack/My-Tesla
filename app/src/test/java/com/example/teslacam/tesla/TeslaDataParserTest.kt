package com.example.teslacam.tesla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeslaDataParserTest {

    private val fullVehicleDataJson = """
        {
          "response": {
            "id": 123456789,
            "state": "online",
            "charge_state": {
              "battery_level": 78,
              "battery_range": 217.5,
              "est_battery_range": 200.0,
              "charging_state": "Disconnected",
              "charge_port_door_open": true,
              "charge_limit_soc": 80
            },
            "climate_state": {
              "inside_temp": 21.5,
              "outside_temp": 8.2,
              "is_climate_on": false
            },
            "vehicle_state": {
              "locked": true,
              "odometer": 10000.0,
              "sentry_mode": false,
              "car_version": "2026.44.1 abc123",
              "tpms_pressure_fl": 2.9,
              "tpms_pressure_fr": 2.9,
              "tpms_pressure_rl": 2.9,
              "tpms_pressure_rr": 2.9,
              "ft": false,
              "rt": false,
              "df": false,
              "pf": false,
              "dr": false,
              "pr": true,
              "fd_window": false,
              "fp_window": false,
              "rd_window": false,
              "rp_window": true
            }
          }
        }
    """.trimIndent()

    // ---------------------------------------------------------------------
    // vehicle_data 파싱
    // ---------------------------------------------------------------------

    @Test
    fun parsesFullVehicleDataResponse() {
        val data = TeslaDataParser.parseVehicleDataResponse(fullVehicleDataJson, fetchedAtMillis = 1234L)
        assertNotNull(data)
        data!!

        assertEquals(78, data.batteryPercent)
        assertEquals(217.5 * 1.609344, data.batteryRangeKm!!, 0.0001)
        assertEquals(200.0 * 1.609344, data.estRangeKm!!, 0.0001)
        assertEquals("Disconnected", data.chargingState)
        assertEquals(true, data.chargePortDoorOpen)
        assertEquals(80, data.chargeLimitSoc)

        assertEquals(true, data.locked)
        assertEquals(10000.0 * 1.609344, data.odometerKm!!, 0.0001)
        assertEquals(false, data.sentryMode)
        assertEquals("2026.44.1 abc123", data.carVersion)

        assertEquals(21.5, data.insideTempC!!, 0.0001)
        assertEquals(8.2, data.outsideTempC!!, 0.0001)
        assertEquals(false, data.climateOn)

        val tires = data.tirePressuresPsi!!
        assertEquals(2.9 * 14.5038, tires.frontLeftPsi!!, 0.0001)
        assertEquals(2.9 * 14.5038, tires.frontRightPsi!!, 0.0001)
        assertEquals(2.9 * 14.5038, tires.rearLeftPsi!!, 0.0001)
        assertEquals(2.9 * 14.5038, tires.rearRightPsi!!, 0.0001)

        assertEquals(false, data.frunkOpen)
        assertEquals(false, data.trunkOpen)
        assertEquals(false, data.doorOpenFrontLeft)
        assertEquals(false, data.doorOpenFrontRight)
        assertEquals(false, data.doorOpenRearLeft)
        assertEquals(true, data.doorOpenRearRight)
        assertEquals(false, data.windowOpenFrontLeft)
        assertEquals(false, data.windowOpenFrontRight)
        assertEquals(false, data.windowOpenRearLeft)
        assertEquals(true, data.windowOpenRearRight)
        assertEquals(1234L, data.fetchedAtMillis)
    }

    @Test
    fun convertsMilesToKmExactly() {
        val json = """{"response":{"charge_state":{"battery_range":100.0,"est_battery_range":50.0}}}"""
        val data = TeslaDataParser.parseVehicleDataResponse(json)!!
        assertEquals(160.9344, data.batteryRangeKm!!, 0.000001)
        assertEquals(80.4672, data.estRangeKm!!, 0.000001)
    }

    @Test
    fun convertsTirePressureBarToPsi() {
        val json = """{"response":{"vehicle_state":{
            "tpms_pressure_fl":2.5,
            "tpms_pressure_fr":2.6,
            "tpms_pressure_rl":2.9,
            "tpms_pressure_rr":3.1
        }}}"""
        val tires = TeslaDataParser.parseVehicleDataResponse(json)!!.tirePressuresPsi!!
        assertEquals(2.5 * 14.5038, tires.frontLeftPsi!!, 0.0001)
        assertEquals(2.6 * 14.5038, tires.frontRightPsi!!, 0.0001)
        assertEquals(2.9 * 14.5038, tires.rearLeftPsi!!, 0.0001)
        assertEquals(3.1 * 14.5038, tires.rearRightPsi!!, 0.0001)
        // 2.6 bar ≈ 37.71 psi → v1.4.1 기본 기준 36.0 psi 이상(정상), 기존 38.0 psi 기준이면 저압
        assertTrue(tires.frontRightPsi!! > TeslaAlertEvaluator.DEFAULT_TPMS_MIN_PSI)
        assertTrue(tires.frontRightPsi!! < 38.0)
    }

    @Test
    fun treatsZeroOrNegativeTirePressureAsMissing() {
        val json = """{"response":{"vehicle_state":{
            "tpms_pressure_fl":0.0,
            "tpms_pressure_fr":-1.0,
            "tpms_pressure_rl":2.9
        }}}"""
        val tires = TeslaDataParser.parseVehicleDataResponse(json)!!.tirePressuresPsi!!
        assertNull(tires.frontLeftPsi)
        assertNull(tires.frontRightPsi)
        assertNotNull(tires.rearLeftPsi)
        assertNull(tires.rearRightPsi)
        assertEquals(1, tires.values.size)
    }

    @Test
    fun returnsNullTirePressuresWhenAllMissing() {
        val json = """{"response":{"vehicle_state":{"locked":true}}}"""
        val data = TeslaDataParser.parseVehicleDataResponse(json)!!
        assertNull(data.tirePressuresPsi)
        assertEquals(true, data.locked)
    }

    @Test
    fun parsesDoorAndWindowFlagsIncludingFalse() {
        val json = """{"response":{"vehicle_state":{
            "ft":true,"rt":false,"df":true,"pf":false,"dr":true,"pr":false,
            "fd_window":true,"fp_window":false,"rd_window":true,"rp_window":false
        }}}"""
        val data = TeslaDataParser.parseVehicleDataResponse(json)!!
        assertEquals(true, data.frunkOpen)
        assertEquals(false, data.trunkOpen)
        assertEquals(true, data.doorOpenFrontLeft)
        assertEquals(false, data.doorOpenFrontRight)
        assertEquals(true, data.doorOpenRearLeft)
        assertEquals(false, data.doorOpenRearRight)
        assertEquals(true, data.windowOpenFrontLeft)
        assertEquals(false, data.windowOpenFrontRight)
        assertEquals(true, data.windowOpenRearLeft)
        assertEquals(false, data.windowOpenRearRight)
    }

    @Test
    fun toleratesMissingSectionsAndFields() {
        val data = TeslaDataParser.parseVehicleDataResponse("""{"response":{}}""")
        assertNotNull(data)
        data!!
        assertNull(data.batteryPercent)
        assertNull(data.batteryRangeKm)
        assertNull(data.chargingState)
        assertNull(data.locked)
        assertNull(data.insideTempC)
        assertNull(data.tirePressuresPsi)
        assertFalse(data.hasAnyValue())
    }

    @Test
    fun toleratesStringNumbersAndBooleans() {
        val json = """{"response":{
            "charge_state":{"battery_level":"82","battery_range":"100.0","charging_state":"Charging"},
            "vehicle_state":{"locked":"true","df":"true"}
        }}"""
        val data = TeslaDataParser.parseVehicleDataResponse(json)!!
        assertEquals(82, data.batteryPercent)
        assertEquals(160.9344, data.batteryRangeKm!!, 0.000001)
        assertEquals("Charging", data.chargingState)
        assertEquals(true, data.locked)
        assertEquals(true, data.doorOpenFrontLeft)
    }

    @Test
    fun returnsNullForInvalidOrMissingResponse() {
        assertNull(TeslaDataParser.parseVehicleDataResponse("not json"))
        assertNull(TeslaDataParser.parseVehicleDataResponse("""{"error":"not_found"}"""))
        assertNull(TeslaDataParser.parseVehicleDataResponse(""))
    }

    // ---------------------------------------------------------------------
    // vehicles 목록 파싱
    // ---------------------------------------------------------------------

    @Test
    fun parsesVehiclesResponse() {
        val json = """
            {"response":[
              {"id":111,"vehicle_id":222,"vin":"5YJ3E1EA7KF123456","display_name":"내 테슬라","state":"online"},
              {"id":333,"vin":"5YJ3E1EA7KF000001","display_name":"","state":"asleep"},
              {"display_name":"id 없음"}
            ]}
        """.trimIndent()
        val vehicles = TeslaDataParser.parseVehiclesResponse(json)
        assertEquals(2, vehicles.size)
        assertEquals(111L, vehicles[0].id)
        assertEquals("5YJ3E1EA7KF123456", vehicles[0].vin)
        assertEquals("내 테슬라", vehicles[0].displayName)
        assertEquals("online", vehicles[0].state)
        assertEquals(333L, vehicles[1].id)
        assertEquals("", vehicles[1].displayName)
        assertEquals("asleep", vehicles[1].state)
    }

    @Test
    fun parsesEmptyOrMalformedVehiclesResponse() {
        assertTrue(TeslaDataParser.parseVehiclesResponse("""{"response":[]}""").isEmpty())
        assertTrue(TeslaDataParser.parseVehiclesResponse("""{"error":"unauthorized"}""").isEmpty())
        assertTrue(TeslaDataParser.parseVehiclesResponse("broken").isEmpty())
        assertTrue(TeslaDataParser.parseVehiclesResponse("").isEmpty())
    }

    // ---------------------------------------------------------------------
    // OAuth 토큰 응답 파싱
    // ---------------------------------------------------------------------

    @Test
    fun parsesTokenResponseWithRotatedRefreshToken() {
        val json = """{"access_token":"a-token","refresh_token":"new-refresh","expires_in":28800,"token_type":"Bearer"}"""
        val token = TeslaDataParser.parseTokenResponse(json)!!
        assertEquals("a-token", token.accessToken)
        assertEquals("new-refresh", token.refreshToken)
        assertEquals(28800L, token.expiresInSeconds)
        assertEquals("Bearer", token.tokenType)
    }

    @Test
    fun parsesTokenResponseWithoutRefreshTokenAndRejectsMissingAccessToken() {
        val token = TeslaDataParser.parseTokenResponse("""{"access_token":"a-token","expires_in":3600}""")!!
        assertEquals("a-token", token.accessToken)
        assertNull(token.refreshToken)
        assertEquals(3600L, token.expiresInSeconds)

        assertNull(TeslaDataParser.parseTokenResponse("""{"refresh_token":"only-refresh"}"""))
        assertNull(TeslaDataParser.parseTokenResponse("bad json"))
    }

    // ---------------------------------------------------------------------
    // 오류 응답 해석
    // ---------------------------------------------------------------------

    @Test
    fun extractsErrorMessageFromVariousShapes() {
        assertEquals(
            "The grant type is unauthorized",
            TeslaDataParser.extractErrorMessage("""{"error":"invalid_grant","error_description":"The grant type is unauthorized"}""")
        )
        assertEquals(
            "invalid_grant",
            TeslaDataParser.extractErrorMessage("""{"error":"invalid_grant"}""")
        )
        assertEquals(
            "not_charging",
            TeslaDataParser.extractErrorMessage("""{"response":{"result":false,"reason":"not_charging"}}""")
        )
        assertEquals(
            "plain error text",
            TeslaDataParser.extractErrorMessage("  plain   error\ntext  ")
        )
        assertNull(TeslaDataParser.extractErrorMessage(null))
        assertNull(TeslaDataParser.extractErrorMessage("   "))
    }

    @Test
    fun detectsSignedCommandRequiredResponses() {
        assertTrue(
            TeslaDataParser.isSignedCommandRequired(
                403,
                """{"error":"vehicle_command_protocol_required"}"""
            )
        )
        assertTrue(
            TeslaDataParser.isSignedCommandRequired(
                403,
                """{"error":"Forbidden","error_description":"Tesla Vehicle Command Protocol required in order to interact with the devices."}"""
            )
        )
        assertTrue(
            TeslaDataParser.isSignedCommandRequired(
                200,
                """{"error":"vehicle_command_protocol_required"}"""
            )
        )
        assertFalse(
            TeslaDataParser.isSignedCommandRequired(
                406,
                """{"error":"invalid_request","error_description":"Content-Type must be application/json"}"""
            )
        )
        assertFalse(
            TeslaDataParser.isSignedCommandRequired(
                403,
                """{"error":"insufficient_scope"}"""
            )
        )
    }

    @Test
    fun detectsAsleepResponses() {
        assertTrue(TeslaDataParser.isAsleepResponse(408, ""))
        assertTrue(TeslaDataParser.isAsleepResponse(400, """{"error":"vehicle unavailable"}"""))
        assertTrue(TeslaDataParser.isAsleepResponse(503, """{"error":"device not available"}"""))
        assertFalse(TeslaDataParser.isAsleepResponse(401, """{"error":"unauthorized"}"""))
        assertFalse(TeslaDataParser.isAsleepResponse(200, """{"response":{}}"""))
    }

    // ---------------------------------------------------------------------
    // 로컬 캐시 · 주차 스냅샷 직렬화
    // ---------------------------------------------------------------------

    @Test
    fun vehicleDataCacheRoundTrip() {
        val original = TeslaDataParser.parseVehicleDataResponse(fullVehicleDataJson, fetchedAtMillis = 999L)!!
        val restored = TeslaDataParser.parseCachedVehicleData(TeslaDataParser.serializeVehicleData(original))!!
        assertEquals(original.batteryPercent, restored.batteryPercent)
        assertEquals(original.batteryRangeKm!!, restored.batteryRangeKm!!, 0.0001)
        assertEquals(original.chargingState, restored.chargingState)
        assertEquals(original.locked, restored.locked)
        assertEquals(original.insideTempC!!, restored.insideTempC!!, 0.0001)
        assertEquals(original.tirePressuresPsi!!.frontLeftPsi!!, restored.tirePressuresPsi!!.frontLeftPsi!!, 0.0001)
        assertEquals(original.doorOpenRearRight, restored.doorOpenRearRight)
        assertEquals(original.windowOpenRearRight, restored.windowOpenRearRight)
        assertEquals(999L, restored.fetchedAtMillis)
        assertNull(TeslaDataParser.parseCachedVehicleData("broken json"))
    }

    @Test
    fun parkingSnapshotJsonRoundTrip() {
        val snapshot = ParkingSnapshot(
            savedAtMillis = 1_790_000_000_000L,
            latitude = 37.5561,
            longitude = 126.8504,
            accuracyMeters = 12.5f,
            batteryPercent = 42,
            batteryRangeKm = 188.4,
            locked = true,
            chargingState = "Disconnected",
            insideTempC = 20.5,
            outsideTempC = 8.0
        )
        val restored = ParkingSnapshot.fromJson(snapshot.toJson())!!
        assertEquals(snapshot.savedAtMillis, restored.savedAtMillis)
        assertEquals(37.5561, restored.latitude!!, 0.000001)
        assertEquals(126.8504, restored.longitude!!, 0.000001)
        assertEquals(12.5f, restored.accuracyMeters!!, 0.001f)
        assertEquals(42, restored.batteryPercent)
        assertEquals(188.4, restored.batteryRangeKm!!, 0.0001)
        assertEquals(true, restored.locked)
        assertEquals("Disconnected", restored.chargingState)
        assertEquals(20.5, restored.insideTempC!!, 0.0001)
        assertEquals(8.0, restored.outsideTempC!!, 0.0001)
        assertTrue(restored.hasLocation())
        assertTrue(restored.hasVehicleData())

        // 위치만 있는 스냅샷(테슬라 연동 없이)
        val phoneOnly = ParkingSnapshot(savedAtMillis = 100L, latitude = 37.5, longitude = 127.0)
        val phoneRestored = ParkingSnapshot.fromJson(phoneOnly.toJson())!!
        assertEquals(100L, phoneRestored.savedAtMillis)
        assertNull(phoneRestored.batteryPercent)
        assertNull(phoneRestored.locked)
        assertFalse(phoneRestored.hasVehicleData())
        assertTrue(phoneRestored.hasLocation())

        assertNull(ParkingSnapshot.fromJson(null))
        assertNull(ParkingSnapshot.fromJson("not json"))
        assertNull(ParkingSnapshot.fromJson("""{"latitude":37.5}"""))
    }

    @Test
    fun parkingSnapshotWithVehicleDataKeepsLocationAndTime() {
        val phoneOnly = ParkingSnapshot(
            savedAtMillis = 555L,
            latitude = 37.5,
            longitude = 127.0,
            accuracyMeters = 8f
        )
        val data = TeslaVehicleData(
            batteryPercent = 25,
            batteryRangeKm = 110.0,
            chargingState = "Disconnected",
            locked = false,
            insideTempC = 18.0,
            outsideTempC = 3.5
        )
        val merged = phoneOnly.withVehicleData(data)
        assertEquals(555L, merged.savedAtMillis)
        assertEquals(37.5, merged.latitude!!, 0.0001)
        assertEquals(127.0, merged.longitude!!, 0.0001)
        assertEquals(25, merged.batteryPercent)
        assertEquals(110.0, merged.batteryRangeKm!!, 0.0001)
        assertEquals(false, merged.locked)
        assertEquals("Disconnected", merged.chargingState)
        assertEquals(18.0, merged.insideTempC!!, 0.0001)
        assertEquals(3.5, merged.outsideTempC!!, 0.0001)
    }
}

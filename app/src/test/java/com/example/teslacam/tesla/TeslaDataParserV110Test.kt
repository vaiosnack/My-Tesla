package com.example.teslacam.tesla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeslaDataParserV110Test {

    private val expandedJson = """
        {
          "response": {
            "charge_state": {
              "battery_level": 72,
              "battery_range": 223.7,
              "est_battery_range": 200.0,
              "charging_state": "Charging",
              "charge_limit_soc": 90,
              "minutes_to_full_charge": 78,
              "charger_power": 11.0,
              "charger_actual_current": 16.0,
              "charger_voltage": 230.0,
              "battery_heater_on": false,
              "charge_port_door_open": true,
              "charge_port_latch": "Engaged"
            },
            "climate_state": {
              "inside_temp": 18.5,
              "outside_temp": 2.0,
              "is_climate_on": true,
              "driver_temp_setting": 21.5,
              "seat_heater_left": 2,
              "seat_heater_right": 0,
              "steering_wheel_heater": true
            },
            "vehicle_state": {
              "locked": true,
              "sentry_mode": true,
              "valet_mode": false,
              "odometer": 12480.0,
              "car_version": "2026.44.1 abc123",
              "tpms_pressure_fl": 2.9,
              "tpms_pressure_fr": 2.9,
              "tpms_pressure_rl": 2.96,
              "tpms_pressure_rr": 2.9,
              "ft": false,
              "rt": false,
              "df": false,
              "pf": false,
              "dr": false,
              "pr": false,
              "fd_window": false,
              "fp_window": false,
              "rd_window": false,
              "rp_window": false
            },
            "drive_state": {
              "shift_state": "D",
              "speed": 30.0,
              "latitude": 37.5,
              "longitude": 127.0
            }
          }
        }
    """.trimIndent()

    @Test
    fun `parses all expanded vehicle data fields and conversions`() {
        val data = TeslaDataParser.parseVehicleDataResponse(expandedJson, fetchedAtMillis = 55L)!!
        assertEquals(72, data.batteryPercent)
        assertEquals(223.7 * 1.609344, data.batteryRangeKm!!, 0.0001)
        assertEquals("Charging", data.chargingState)
        assertEquals(90, data.chargeLimitSoc)
        assertEquals(78, data.minutesToFullCharge)
        assertEquals(11.0, data.chargerPowerKw!!, 0.0001)
        assertEquals(16.0, data.chargerActualCurrentA!!, 0.0001)
        assertEquals(230.0, data.chargerVoltageV!!, 0.0001)
        assertEquals(false, data.batteryHeaterOn)
        assertEquals(true, data.chargePortDoorOpen)
        assertEquals("Engaged", data.chargePortLatch)

        assertEquals(18.5, data.insideTempC!!, 0.0001)
        assertEquals(2.0, data.outsideTempC!!, 0.0001)
        assertEquals(true, data.climateOn)
        assertEquals(21.5, data.driverTempSettingC!!, 0.0001)
        assertEquals(2, data.seatHeaterLeft)
        assertEquals(0, data.seatHeaterRight)
        assertEquals(true, data.steeringWheelHeater)

        assertEquals(true, data.locked)
        assertEquals(true, data.sentryMode)
        assertEquals(false, data.valetMode)
        assertEquals(false, data.trunkOpen)
        assertEquals(false, data.frunkOpen)
        assertEquals(12480.0 * 1.609344, data.odometerKm!!, 0.0001)
        assertEquals("2026.44.1 abc123", data.carVersion)

        // bar → psi
        assertEquals(2.9 * 14.5037738, data.tirePressuresPsi!!.frontLeftPsi!!, 0.001)
        assertEquals(2.96 * 14.5037738, data.tirePressuresPsi!!.rearLeftPsi!!, 0.001)

        // mph → km/h
        assertEquals(30.0, data.speedMph!!, 0.0001)
        assertEquals(30.0 * 1.609344, data.speedKmh!!, 0.0001)
        assertEquals("D", data.shiftState)
        assertEquals(55L, data.fetchedAtMillis)
    }

    @Test
    fun `missing new fields stay null and never throw`() {
        val data = TeslaDataParser.parseVehicleDataResponse("""{"response":{"charge_state":{"battery_level":10}}}""")!!
        assertNull(data.minutesToFullCharge)
        assertNull(data.chargerPowerKw)
        assertNull(data.chargerActualCurrentA)
        assertNull(data.chargerVoltageV)
        assertNull(data.batteryHeaterOn)
        assertNull(data.chargePortLatch)
        assertNull(data.driverTempSettingC)
        assertNull(data.seatHeaterLeft)
        assertNull(data.seatHeaterRight)
        assertNull(data.steeringWheelHeater)
        assertNull(data.valetMode)
        assertNull(data.speedKmh)
        assertEquals(10, data.batteryPercent)
    }

    @Test
    fun `string numbers and booleans are tolerated for expanded fields`() {
        val json = """{"response":{
            "charge_state":{"minutes_to_full_charge":"45","charger_power":"7.2","battery_heater_on":"true","charge_port_latch":"Disengaged"},
            "climate_state":{"driver_temp_setting":"22.5","seat_heater_left":"3","steering_wheel_heater":"false"},
            "vehicle_state":{"valet_mode":"false"},
            "drive_state":{"speed":"60"}
        }}"""
        val data = TeslaDataParser.parseVehicleDataResponse(json)!!
        assertEquals(45, data.minutesToFullCharge)
        assertEquals(7.2, data.chargerPowerKw!!, 0.0001)
        assertEquals(true, data.batteryHeaterOn)
        assertEquals("Disengaged", data.chargePortLatch)
        assertEquals(22.5, data.driverTempSettingC!!, 0.0001)
        assertEquals(3, data.seatHeaterLeft)
        assertEquals(false, data.steeringWheelHeater)
        assertEquals(false, data.valetMode)
        assertEquals(60.0 * 1.609344, data.speedKmh!!, 0.0001)
    }

    @Test
    fun `cache round trip keeps all expanded fields`() {
        val original = TeslaDataParser.parseVehicleDataResponse(expandedJson, fetchedAtMillis = 999L)!!
        val restored = TeslaDataParser.parseCachedVehicleData(TeslaDataParser.serializeVehicleData(original))!!

        assertEquals(original.minutesToFullCharge, restored.minutesToFullCharge)
        assertEquals(original.chargerPowerKw!!, restored.chargerPowerKw!!, 0.0001)
        assertEquals(original.chargerActualCurrentA!!, restored.chargerActualCurrentA!!, 0.0001)
        assertEquals(original.chargerVoltageV!!, restored.chargerVoltageV!!, 0.0001)
        assertEquals(original.batteryHeaterOn, restored.batteryHeaterOn)
        assertEquals(original.chargePortLatch, restored.chargePortLatch)
        assertEquals(original.driverTempSettingC!!, restored.driverTempSettingC!!, 0.0001)
        assertEquals(original.seatHeaterLeft, restored.seatHeaterLeft)
        assertEquals(original.seatHeaterRight, restored.seatHeaterRight)
        assertEquals(original.steeringWheelHeater, restored.steeringWheelHeater)
        assertEquals(original.valetMode, restored.valetMode)
        assertEquals(original.speedKmh!!, restored.speedKmh!!, 0.0001)
        assertEquals(original.chargeLimitSoc, restored.chargeLimitSoc)
        assertEquals(999L, restored.fetchedAtMillis)
    }

    @Test
    fun `vehicle data url includes endpoints query with encoded semicolons`() {
        val url = TeslaHttpClient.vehicleDataUrl("https://fleet-api.prd.na.vn.cloud.tesla.com/", 42L)
        assertEquals(
            "https://fleet-api.prd.na.vn.cloud.tesla.com/api/1/vehicles/42/vehicle_data" +
                "?endpoints=charge_state%3Bclimate_state%3Bvehicle_state%3Bdrive_state",
            url
        )
        assertTrue(url.contains("charge_state"))
        assertTrue(url.contains("climate_state"))
        assertTrue(url.contains("vehicle_state"))
        assertTrue(url.contains("drive_state"))
        // v1.1.1: 기본 요청에서 location_data 제거(vehicle_location 스코프 없는 토큰의 403 방지)
        assertFalse(url.contains("location_data"))
    }

    @Test
    fun `convert 100 miles to km and 2_5 bar to psi`() {
        val json = """{"response":{"charge_state":{"battery_range":100.0},"vehicle_state":{"odometer":100.0,"tpms_pressure_fl":2.5}}}"""
        val data = TeslaDataParser.parseVehicleDataResponse(json)!!
        assertEquals(160.9344, data.batteryRangeKm!!, 0.000001)
        assertEquals(160.9344, data.odometerKm!!, 0.000001)
        assertEquals(2.5 * 14.5037738, data.tirePressuresPsi!!.frontLeftPsi!!, 0.0001)
    }
}

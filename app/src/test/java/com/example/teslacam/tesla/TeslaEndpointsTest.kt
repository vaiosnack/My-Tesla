package com.example.teslacam.tesla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeslaEndpointsTest {

    private val missingLocationBody =
        """{"error":"Unauthorized missing scopes vehicle_location for vehicle data access"}"""

    private val okBody =
        """{"response":{"charge_state":{"battery_level":72,"battery_range":200.0},"climate_state":{"inside_temp":18.5,"outside_temp":8.0},"vehicle_state":{"locked":true,"odometer":12345.0}}}"""

    @Test
    fun `default endpoints are charge climate vehicle drive without location_data`() {
        assertEquals(
            listOf("charge_state", "climate_state", "vehicle_state", "drive_state"),
            TeslaEndpoints.DEFAULT_ENDPOINTS
        )
        assertFalse(TeslaEndpoints.DEFAULT_ENDPOINTS.contains("location_data"))
        assertEquals(
            "charge_state;climate_state;vehicle_state;drive_state",
            TeslaEndpoints.plainValue()
        )
    }

    @Test
    fun `without-location fallback endpoints drop drive_state and location_data`() {
        assertEquals(
            listOf("charge_state", "climate_state", "vehicle_state"),
            TeslaEndpoints.WITHOUT_LOCATION_ENDPOINTS
        )
        assertEquals(
            "charge_state;climate_state;vehicle_state",
            TeslaEndpoints.plainValue(TeslaEndpoints.WITHOUT_LOCATION_ENDPOINTS)
        )
        assertFalse(TeslaEndpoints.WITHOUT_LOCATION_ENDPOINTS.any { TeslaEndpoints.requiresVehicleLocation(it) })
    }

    @Test
    fun `encoded query value uses percent-encoded semicolons in order`() {
        assertEquals(
            "charge_state%3Bclimate_state%3Bvehicle_state%3Bdrive_state",
            TeslaEndpoints.encodedValue()
        )
        assertEquals(
            "charge_state%3Bclimate_state%3Bvehicle_state",
            TeslaEndpoints.encodedValue(TeslaEndpoints.WITHOUT_LOCATION_ENDPOINTS)
        )
    }

    @Test
    fun `vehicle data url builder uses default and fallback endpoints`() {
        val base = "https://fleet-api.prd.na.vn.cloud.tesla.com/"
        assertEquals(
            "https://fleet-api.prd.na.vn.cloud.tesla.com/api/1/vehicles/42/vehicle_data" +
                "?endpoints=charge_state%3Bclimate_state%3Bvehicle_state%3Bdrive_state",
            TeslaEndpoints.vehicleDataUrl(base, 42L)
        )
        assertEquals(
            "https://fleet-api.prd.na.vn.cloud.tesla.com/api/1/vehicles/42/vehicle_data" +
                "?endpoints=charge_state%3Bclimate_state%3Bvehicle_state",
            TeslaEndpoints.vehicleDataUrl(base, 42L, TeslaEndpoints.WITHOUT_LOCATION_ENDPOINTS)
        )
    }

    @Test
    fun `requires vehicle location flags only drive_state and location_data`() {
        assertTrue(TeslaEndpoints.requiresVehicleLocation("drive_state"))
        assertTrue(TeslaEndpoints.requiresVehicleLocation("location_data"))
        assertFalse(TeslaEndpoints.requiresVehicleLocation("charge_state"))
        assertFalse(TeslaEndpoints.requiresVehicleLocation("climate_state"))
        assertFalse(TeslaEndpoints.requiresVehicleLocation("vehicle_state"))
    }

    @Test
    fun `fallback exists for endpoints containing location-dependent sections`() {
        assertEquals(
            TeslaEndpoints.WITHOUT_LOCATION_ENDPOINTS,
            TeslaEndpoints.fallbackFor(TeslaEndpoints.DEFAULT_ENDPOINTS)
        )
        assertEquals(
            TeslaEndpoints.WITHOUT_LOCATION_ENDPOINTS,
            TeslaEndpoints.fallbackFor(listOf("charge_state", "vehicle_state", "location_data"))
        )
        assertNull(TeslaEndpoints.fallbackFor(TeslaEndpoints.WITHOUT_LOCATION_ENDPOINTS))
        assertNull(TeslaEndpoints.fallbackFor(listOf("charge_state", "climate_state")))
    }

    @Test
    fun `missing vehicle_location scope detection matches Tesla 403 error text`() {
        assertTrue(TeslaEndpoints.isMissingVehicleLocationScope(403, missingLocationBody))
        assertTrue(
            TeslaEndpoints.isMissingVehicleLocationScope(
                403,
                """{"error":"Unauthorized missing scopes VEHICLE_LOCATION for vehicle data access"}"""
            )
        )
        assertTrue(
            TeslaEndpoints.isMissingVehicleLocationScope(
                403,
                """{"error":"missing scopes: vehicle_location"}"""
            )
        )
        assertTrue(
            TeslaEndpoints.isMissingVehicleLocationScope(403, "missing scopes for location access")
        )
    }

    @Test
    fun `non-location 403 and other status codes are not treated as location scope error`() {
        assertFalse(
            TeslaEndpoints.isMissingVehicleLocationScope(
                403,
                """{"error":"Unauthorized missing scopes vehicle_device_data for vehicle data access"}"""
            )
        )
        assertFalse(TeslaEndpoints.isMissingVehicleLocationScope(403, """{"error":"Forbidden"}"""))
        assertFalse(TeslaEndpoints.isMissingVehicleLocationScope(403, null))
        assertFalse(TeslaEndpoints.isMissingVehicleLocationScope(401, missingLocationBody))
        assertFalse(TeslaEndpoints.isMissingVehicleLocationScope(200, missingLocationBody))
        assertFalse(TeslaEndpoints.isMissingVehicleLocationScope(0, null))
    }

    @Test
    fun `403 missing scopes vehicle_location retries with reduced endpoints and succeeds`() {
        val calls = mutableListOf<List<String>>()
        val result = TeslaVehicleDataRequest.execute { endpoints ->
            calls.add(endpoints)
            if (calls.size == 1) TeslaHttpResult(403, missingLocationBody)
            else TeslaHttpResult(200, okBody)
        }

        assertEquals(2, calls.size)
        assertEquals(
            "charge_state;climate_state;vehicle_state;drive_state",
            TeslaEndpoints.plainValue(calls[0])
        )
        assertEquals(
            "charge_state;climate_state;vehicle_state",
            TeslaEndpoints.plainValue(calls[1])
        )
        assertEquals(200, result.code)
        val data = TeslaDataParser.parseVehicleDataResponse(result.body, 1L)!!
        assertEquals(72, data.batteryPercent)
        assertEquals(true, data.locked)
        assertEquals(18.5, data.insideTempC!!, 0.0001)
        assertNull(data.speedKmh)
    }

    @Test
    fun `repeated 403 missing location scope retries only once and returns that failure`() {
        val calls = mutableListOf<List<String>>()
        val result = TeslaVehicleDataRequest.execute { endpoints ->
            calls.add(endpoints)
            TeslaHttpResult(403, missingLocationBody)
        }

        assertEquals(2, calls.size)
        assertEquals(TeslaEndpoints.WITHOUT_LOCATION_ENDPOINTS, calls[1])
        assertEquals(403, result.code)
    }

    @Test
    fun `non-location 403 passes through without retry`() {
        val calls = mutableListOf<List<String>>()
        val body = """{"error":"Unauthorized missing scopes vehicle_device_data for vehicle data access"}"""
        val result = TeslaVehicleDataRequest.execute { endpoints ->
            calls.add(endpoints)
            TeslaHttpResult(403, body)
        }

        assertEquals(1, calls.size)
        assertEquals(403, result.code)
        assertEquals(body, result.body)
    }

    @Test
    fun `other http errors and success do not retry`() {
        val calls401 = mutableListOf<List<String>>()
        val r401 = TeslaVehicleDataRequest.execute { endpoints ->
            calls401.add(endpoints)
            TeslaHttpResult(401, """{"error":"unauthorized"}""")
        }
        assertEquals(1, calls401.size)
        assertEquals(401, r401.code)

        val calls500 = mutableListOf<List<String>>()
        val r500 = TeslaVehicleDataRequest.execute { endpoints ->
            calls500.add(endpoints)
            TeslaHttpResult(500, """{"error":"internal"}""")
        }
        assertEquals(1, calls500.size)
        assertEquals(500, r500.code)

        val callsOk = mutableListOf<List<String>>()
        val rOk = TeslaVehicleDataRequest.execute { endpoints ->
            callsOk.add(endpoints)
            TeslaHttpResult(200, okBody)
        }
        assertEquals(1, callsOk.size)
        assertEquals(TeslaEndpoints.DEFAULT_ENDPOINTS, callsOk[0])
        assertEquals(200, rOk.code)
    }

    @Test
    fun `already reduced endpoints do not retry on location 403`() {
        val calls = mutableListOf<List<String>>()
        val result = TeslaVehicleDataRequest.execute(TeslaEndpoints.WITHOUT_LOCATION_ENDPOINTS) { endpoints ->
            calls.add(endpoints)
            TeslaHttpResult(403, missingLocationBody)
        }

        assertEquals(1, calls.size)
        assertEquals(403, result.code)
    }
}

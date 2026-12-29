package com.example.teslacam.data

import com.example.teslacam.service.TripRecord
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCodecTest {

    private fun sampleTrip() = TripRecord(
        id = "trip_1",
        startedAtMillis = 1_800_000_000_000L,
        endedAtMillis = 1_800_003_600_000L,
        durationMs = 3_600_000L,
        distanceKm = 42.5,
        maxSpeedKmh = 100.0,
        avgSpeedKmh = 42.5,
        batteryStartPercent = 80,
        batteryEndPercent = 70,
        batteryUsedPercent = 10
    )

    private fun samplePrefs(): Map<String, Any?> = mapOf(
        "alerts_enabled" to false,
        "auto_start_enabled" to true,
        "tesla_enabled" to true,
        "tesla_start_briefing" to true,
        "weather_briefing_enabled" to true,
        "news_briefing_enabled" to true,
        "news_briefing_count" to 3,
        "economy_briefing_count" to 5,
        "tesla_low_battery_threshold" to 30,
        "ice_warning_threshold_c" to 3.0f,
        "tesla_tpms_min_psi" to 36.0f,
        "tesla_climate_temp" to 22.0f,
        "briefing_trigger_mode" to "drive_start",
        "tesla_client_id" to "client-id",
        "tesla_vehicle_vin" to "DUMMYVIN0000000000",
        "bt_selected_address" to "AA:BB:CC:DD:EE:FF",
        "tesla_client_secret" to "should-not-be-included",
        "tesla_refresh_token" to "should-not-be-included",
        "data_go_kr_api_key" to "old-key",
        "last_departure_briefing_at" to 123L,
        "auto_start_manual_stop" to true
    )

    private fun encode(now: Long = 1_800_000_000_000L) = BackupCodec.encode(
        allPrefs = samplePrefs(),
        trips = listOf(sampleTrip()),
        exportedAtMillis = now,
        appVersion = "1.0.0"
    )

    @Test
    fun `encode then decode round trip keeps allowlisted settings and trips`() {
        val result = BackupCodec.decode(encode())
        assertTrue(result is BackupDecodeResult.Success)
        val data = (result as BackupDecodeResult.Success).data
        assertEquals("1.0.0", data.appVersion)
        assertEquals(1, data.tripRecords.size)
        assertEquals(42.5, data.tripRecords[0].distanceKm, 0.001)
        assertEquals(true, data.settings.booleans["auto_start_enabled"])
        assertEquals(false, data.settings.booleans["alerts_enabled"])
        assertEquals(5, data.settings.ints["economy_briefing_count"])
        assertEquals(3.0f, data.settings.floats["ice_warning_threshold_c"]!!, 0.001f)
        assertEquals("drive_start", data.settings.strings["briefing_trigger_mode"])
    }

    @Test
    fun `secrets and device-only state are never exported`() {
        val json = encode()
        assertFalse(json.contains("should-not-be-included"))
        assertFalse(json.contains("old-key"))
        assertFalse(json.contains("last_departure_briefing_at"))
        assertFalse(json.contains("auto_start_manual_stop"))
        val root = JSONObject(json)
        val settings = root.getJSONObject("settings")
        assertFalse(settings.getJSONObject("strings").has("tesla_client_secret"))
        assertFalse(settings.getJSONObject("strings").has("tesla_refresh_token"))
    }

    @Test
    fun `rejects empty and invalid json`() {
        assertEquals(BackupError.EMPTY, (BackupCodec.decode("") as BackupDecodeResult.Failure).error)
        assertEquals(BackupError.INVALID_JSON, (BackupCodec.decode("{broken") as BackupDecodeResult.Failure).error)
        assertEquals(BackupError.INVALID_FORMAT, (BackupCodec.decode("{\"format\":\"old-backup\",\"schemaVersion\":1}") as BackupDecodeResult.Failure).error)
    }

    @Test
    fun `rejects unsupported schema version`() {
        val root = JSONObject(encode())
        root.put("schemaVersion", 99)
        val failure = BackupCodec.decode(root.toString()) as BackupDecodeResult.Failure
        assertEquals(BackupError.UNSUPPORTED_VERSION, failure.error)
    }

    @Test
    fun `rejects backup file containing secret-like keys`() {
        val root = JSONObject(encode())
        root.getJSONObject("settings").getJSONObject("strings").put("tesla_refresh_token", "leaked")
        val failure = BackupCodec.decode(root.toString()) as BackupDecodeResult.Failure
        assertEquals(BackupError.SECRET_KEY_FOUND, failure.error)
    }

    @Test
    fun `rejects wrong value type without partial restore`() {
        val root = JSONObject(encode())
        root.getJSONObject("settings").getJSONObject("ints").put("news_briefing_count", "three")
        val failure = BackupCodec.decode(root.toString()) as BackupDecodeResult.Failure
        assertEquals(BackupError.INVALID_SCHEMA, failure.error)
    }

    @Test
    fun `rejects corrupted trip record`() {
        val root = JSONObject(encode())
        root.getJSONArray("tripHistory").put(JSONObject().put("id", ""))
        val failure = BackupCodec.decode(root.toString()) as BackupDecodeResult.Failure
        assertEquals(BackupError.INVALID_TRIP, failure.error)
    }

    @Test
    fun `rejects missing settings object`() {
        val root = JSONObject(encode())
        root.remove("settings")
        val failure = BackupCodec.decode(root.toString()) as BackupDecodeResult.Failure
        assertEquals(BackupError.INVALID_SCHEMA, failure.error)
    }

    @Test
    fun `looksLikeSecretKey detects secret-like names`() {
        assertTrue(BackupCodec.looksLikeSecretKey("tesla_client_secret"))
        assertTrue(BackupCodec.looksLikeSecretKey("refresh_token"))
        assertTrue(BackupCodec.looksLikeSecretKey("my_password"))
        assertFalse(BackupCodec.looksLikeSecretKey("news_briefing_count"))
        assertFalse(BackupCodec.looksLikeSecretKey("briefing_trigger_mode"))
    }
}

package com.example.teslacam.tesla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParkingLocationSelectorTest {

    private val now = 1_800_000_000_000L
    private val parkedLat = 37.5561
    private val parkedLon = 126.8504

    @Test
    fun `accepts fresh stopped phone fix`() {
        val fix = PhoneLocationFix(parkedLat, parkedLon, 8f, timeMillis = now - 10_000L, speedMps = 0.0)
        val decision = ParkingLocationSelector.selectPhoneFix(fix, now)
        assertTrue(decision.accepted)
        assertEquals(parkedLat, decision.latitude!!, 1e-9)
        assertEquals(parkedLon, decision.longitude!!, 1e-9)
        assertEquals(ParkingSnapshot.LOCATION_SOURCE_PHONE_FRESH, decision.source)
        assertEquals(ParkingLocationSelector.Reason.ACCEPTED_PHONE_FRESH_STOPPED, decision.reason)
    }

    @Test
    fun `accepts fresh fix with unknown speed`() {
        val fix = PhoneLocationFix(parkedLat, parkedLon, null, timeMillis = now - 30_000L, speedMps = null)
        val decision = ParkingLocationSelector.selectPhoneFix(fix, now)
        assertTrue(decision.accepted)
    }

    @Test
    fun `rejects fresh fix recorded while driving fast`() {
        val roadFix = PhoneLocationFix(37.57, 126.87, 5f, timeMillis = now - 5_000L, speedMps = 4.0)
        val decision = ParkingLocationSelector.selectPhoneFix(roadFix, now)
        assertFalse(decision.accepted)
        assertEquals(ParkingLocationSelector.Reason.REJECTED_MOVING, decision.reason)
        assertNull(decision.latitude)
    }

    @Test
    fun `rejects slow-ish moving speed between 2 and 4 mps`() {
        val fix = PhoneLocationFix(parkedLat, parkedLon, 5f, timeMillis = now - 5_000L, speedMps = 2.5)
        val decision = ParkingLocationSelector.selectPhoneFix(fix, now)
        assertFalse(decision.accepted)
        assertEquals(ParkingLocationSelector.Reason.REJECTED_NOT_STOPPED, decision.reason)
    }

    @Test
    fun `rejects stale cache older than 120 seconds even when stopped`() {
        val stale = PhoneLocationFix(37.57, 126.87, 20f, timeMillis = now - 121_000L, speedMps = 0.0)
        val decision = ParkingLocationSelector.selectPhoneFix(stale, now)
        assertFalse(decision.accepted)
        assertEquals(ParkingLocationSelector.Reason.REJECTED_STALE, decision.reason)
    }

    @Test
    fun `rejects fix older than 60 seconds but not stale yet`() {
        val old = PhoneLocationFix(parkedLat, parkedLon, 10f, timeMillis = now - 90_000L, speedMps = 0.0)
        val decision = ParkingLocationSelector.selectPhoneFix(old, now)
        assertFalse(decision.accepted)
        assertEquals(ParkingLocationSelector.Reason.REJECTED_NOT_FRESH, decision.reason)
    }

    @Test
    fun `rejects invalid coordinates`() {
        assertEquals(ParkingLocationSelector.Reason.REJECTED_INVALID, ParkingLocationSelector.selectPhoneFix(null, now).reason)
        val zero = PhoneLocationFix(0.0, 0.0, 5f, now, 0.0)
        assertEquals(ParkingLocationSelector.Reason.REJECTED_INVALID, ParkingLocationSelector.selectPhoneFix(zero, now).reason)
        val bad = PhoneLocationFix(200.0, 10.0, 5f, now, 0.0)
        assertFalse(ParkingLocationSelector.selectPhoneFix(bad, now).accepted)
    }

    @Test
    fun `moving road coordinate does not overwrite existing valid parking location`() {
        val roadFix = PhoneLocationFix(37.57, 126.87, 5f, timeMillis = now - 2_000L, speedMps = 12.0)
        val decision = ParkingLocationSelector.decide(
            existingLocation = parkedLat to parkedLon,
            phoneFix = roadFix,
            teslaData = null,
            nowMillis = now
        )
        assertFalse(decision.accepted)
        assertEquals(ParkingLocationSelector.Reason.KEPT_PREVIOUS, decision.reason)
        assertEquals(ParkingSnapshot.LOCATION_SOURCE_PREVIOUS, decision.source)
        assertEquals(parkedLat, decision.latitude!!, 1e-9)
        assertEquals(parkedLon, decision.longitude!!, 1e-9)
    }

    @Test
    fun `no valid fix and no previous location gives unconfirmed`() {
        val staleRoad = PhoneLocationFix(37.57, 126.87, 5f, timeMillis = now - 200_000L, speedMps = 15.0)
        val decision = ParkingLocationSelector.decide(
            existingLocation = null,
            phoneFix = staleRoad,
            teslaData = null,
            nowMillis = now
        )
        assertFalse(decision.accepted)
        assertEquals(ParkingSnapshot.LOCATION_SOURCE_UNCONFIRMED, decision.source)
        assertNull(decision.latitude)
    }

    @Test
    fun `tesla parked coordinates override phone fix and previous location`() {
        val fresh = PhoneLocationFix(37.5561, 126.8504, 8f, timeMillis = now - 5_000L, speedMps = 0.0)
        val tesla = TeslaVehicleData(
            driveLatitude = 37.6001,
            driveLongitude = 127.1002,
            shiftState = "P",
            speedMph = 0.0
        )
        val decision = ParkingLocationSelector.decide(
            existingLocation = 37.1 to 126.1,
            phoneFix = fresh,
            teslaData = tesla,
            nowMillis = now
        )
        assertTrue(decision.accepted)
        assertEquals(37.6001, decision.latitude!!, 1e-9)
        assertEquals(127.1002, decision.longitude!!, 1e-9)
        assertEquals(ParkingSnapshot.LOCATION_SOURCE_TESLA_PARKED, decision.source)
        assertEquals(ParkingLocationSelector.Reason.ACCEPTED_TESLA_PARKED, decision.reason)
    }

    @Test
    fun `tesla coordinates accepted when shift and speed are null`() {
        val tesla = TeslaVehicleData(driveLatitude = parkedLat, driveLongitude = parkedLon)
        val decision = ParkingLocationSelector.selectTeslaParked(tesla)
        assertNotNull(decision)
        assertTrue(decision!!.accepted)
    }

    @Test
    fun `tesla coordinates ignored when vehicle is driving or shifted`() {
        val driving = TeslaVehicleData(driveLatitude = parkedLat, driveLongitude = parkedLon, shiftState = "D", speedMph = 0.0)
        assertNull(ParkingLocationSelector.selectTeslaParked(driving))
        val movingInPark = TeslaVehicleData(driveLatitude = parkedLat, driveLongitude = parkedLon, shiftState = "P", speedMph = 2.0)
        assertNull(ParkingLocationSelector.selectTeslaParked(movingInPark))
        val noCoords = TeslaVehicleData(shiftState = "P")
        assertNull(ParkingLocationSelector.selectTeslaParked(noCoords))
    }

    @Test
    fun `snapshot merge overwrites location with tesla parked coordinates`() {
        val existing = ParkingSnapshot(
            savedAtMillis = now - 60_000L,
            latitude = 37.5561,
            longitude = 126.8504,
            btDisconnectedAtMillis = now - 60_000L,
            locationSource = ParkingSnapshot.LOCATION_SOURCE_PHONE_FRESH
        )
        val data = TeslaVehicleData(
            batteryPercent = 77,
            batteryRangeKm = 380.0,
            driveLatitude = 37.6001,
            driveLongitude = 127.1002,
            shiftState = "P",
            speedMph = null
        )
        val merged = ParkingSnapshotMerger.applyVehicleResult(
            existing = existing,
            data = data,
            failureStatus = ParkingSnapshot.VEHICLE_MERGE_FAILED,
            attemptAtMillis = now
        )!!
        assertEquals(37.6001, merged.latitude!!, 1e-9)
        assertEquals(127.1002, merged.longitude!!, 1e-9)
        assertEquals(ParkingSnapshot.LOCATION_SOURCE_TESLA_PARKED, merged.locationSource)
        assertEquals(77, merged.batteryPercent)
        assertEquals(ParkingSnapshot.VEHICLE_MERGE_MERGED, merged.vehicleMergeStatus)
    }

    @Test
    fun `snapshot merge keeps phone location when tesla data has no parked coordinates`() {
        val existing = ParkingSnapshot(
            savedAtMillis = now,
            latitude = parkedLat,
            longitude = parkedLon,
            locationSource = ParkingSnapshot.LOCATION_SOURCE_PHONE_FRESH
        )
        val merged = ParkingSnapshotMerger.applyVehicleResult(
            existing = existing,
            data = TeslaVehicleData(batteryPercent = 50, shiftState = "D"),
            failureStatus = ParkingSnapshot.VEHICLE_MERGE_FAILED,
            attemptAtMillis = now
        )!!
        assertEquals(parkedLat, merged.latitude!!, 1e-9)
        assertEquals(ParkingSnapshot.LOCATION_SOURCE_PHONE_FRESH, merged.locationSource)
    }

    @Test
    fun `snapshot merge failure keeps location and records status`() {
        val existing = ParkingSnapshot(savedAtMillis = now, latitude = parkedLat, longitude = parkedLon)
        val merged = ParkingSnapshotMerger.applyVehicleResult(
            existing = existing,
            data = null,
            failureStatus = ParkingSnapshot.VEHICLE_MERGE_FAILED,
            attemptAtMillis = now + 1000L
        )!!
        assertEquals(parkedLat, merged.latitude!!, 1e-9)
        assertEquals(ParkingSnapshot.VEHICLE_MERGE_FAILED, merged.vehicleMergeStatus)
        assertNull(ParkingSnapshotMerger.applyVehicleResult(null, null, ParkingSnapshot.VEHICLE_MERGE_FAILED, now))
    }

    @Test
    fun `unconfirmed snapshot json round trip keeps unconfirmed source and no coords`() {
        val snapshot = ParkingSnapshot(
            savedAtMillis = now,
            btDisconnectedAtMillis = now,
            locationSource = ParkingSnapshot.LOCATION_SOURCE_UNCONFIRMED
        )
        val restored = ParkingSnapshot.fromJson(snapshot.toJson())!!
        assertFalse(restored.hasLocation())
        assertEquals(ParkingSnapshot.LOCATION_SOURCE_UNCONFIRMED, restored.locationSource)
    }

    @Test
    fun `drive state is parsed from vehicle data response and cached`() {
        val json = """
            {"response":{"charge_state":{"battery_level":64},"vehicle_state":{"locked":true},
             "drive_state":{"latitude":37.5561,"longitude":126.8504,"shift_state":"P","speed":null}}}
        """.trimIndent()
        val parsed = TeslaDataParser.parseVehicleDataResponse(json, 123L)!!
        assertEquals(37.5561, parsed.driveLatitude!!, 1e-9)
        assertEquals(126.8504, parsed.driveLongitude!!, 1e-9)
        assertEquals("P", parsed.shiftState)
        assertNull(parsed.speedMph)

        val cached = TeslaDataParser.parseCachedVehicleData(TeslaDataParser.serializeVehicleData(parsed))!!
        assertEquals(37.5561, cached.driveLatitude!!, 1e-9)
        assertEquals(126.8504, cached.driveLongitude!!, 1e-9)
        assertEquals("P", cached.shiftState)
    }
}

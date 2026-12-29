package com.example.teslacam.tesla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeslaAlertEvaluatorTest {

    private fun psi(bar: Double): Double = bar * TeslaDataParser.PSI_PER_BAR

    private fun normalTires(): TeslaTirePressures = TeslaTirePressures(
        frontLeftPsi = psi(2.9),
        frontRightPsi = psi(2.9),
        rearLeftPsi = psi(2.9),
        rearRightPsi = psi(2.9)
    )

    // ---------------------------------------------------------------------
    // ① 출발 브리핑
    // ---------------------------------------------------------------------

    @Test
    fun formatBriefingWithBatteryRangeAndTires() {
        val data = TeslaVehicleData(
            batteryPercent = 78,
            batteryRangeKm = 350.0,
            tirePressuresPsi = normalTires()
        )
        // v1.2.2: 타이어 공기압은 출발 브리핑 문구에서 제외한다.
        assertEquals(
            "차량 상태를 확인했습니다. 배터리 78퍼센트, 주행 가능 거리 약 350킬로미터입니다.",
            TeslaAlertEvaluator.formatBriefing(data)
        )
    }

    @Test
    fun formatBriefingFromCacheAddsAsleepPrefix() {
        val data = TeslaVehicleData(batteryPercent = 64, batteryRangeKm = 290.4)
        assertEquals(
            "차량이 절전 상태입니다. 마지막으로 확인한 상태 기준입니다. " +
                "배터리 64퍼센트, 주행 가능 거리 약 290킬로미터입니다.",
            TeslaAlertEvaluator.formatBriefing(data, fromCache = true)
        )
    }

    @Test
    fun formatBriefingFallsBackToEstimatedRangeAndPartialTires() {
        val data = TeslaVehicleData(
            batteryPercent = 50,
            estRangeKm = 222.6,
            tirePressuresPsi = TeslaTirePressures(frontLeftPsi = psi(2.8), rearRightPsi = psi(3.0))
        )
        assertEquals(
            "차량 상태를 확인했습니다. 배터리 50퍼센트, 주행 가능 거리 약 223킬로미터입니다.",
            TeslaAlertEvaluator.formatBriefing(data)
        )
    }

    @Test
    fun formatBriefingNeverContainsTirePressureNumbers() {
        val data = TeslaVehicleData(
            batteryPercent = 78,
            batteryRangeKm = 350.0,
            tirePressuresPsi = normalTires()
        )
        val briefing = TeslaAlertEvaluator.formatBriefing(data)!!
        assertTrue(!briefing.contains("타이어"))
        assertTrue(!briefing.contains("psi"))
        assertTrue(!briefing.contains("공기압"))
        // 저압 경고 자체는 안전 경고(푸시 알림용)로는 그대로 유지된다.
        val low = TeslaVehicleData(
            tirePressuresPsi = TeslaTirePressures(frontLeftPsi = 30.0, frontRightPsi = psi(2.9))
        )
        assertTrue(TeslaAlertEvaluator.buildSafetyWarning(low, 36.0)!!.contains("타이어 공기압 경고"))
        assertNull(TeslaAlertEvaluator.buildSafetyWarning(data, 36.0))
    }

    @Test
    fun formatBriefingReturnsNullWhenNothingToAnnounce() {
        assertNull(TeslaAlertEvaluator.formatBriefing(TeslaVehicleData()))
        assertNull(
            TeslaAlertEvaluator.formatBriefing(
                TeslaVehicleData(locked = true, chargingState = "Disconnected", insideTempC = 20.0)
            )
        )
    }

    @Test
    fun formatBriefingRoundsRangeToWholeKilometers() {
        val data = TeslaVehicleData(batteryPercent = 90, batteryRangeKm = 349.6)
        assertEquals(
            "차량 상태를 확인했습니다. 배터리 90퍼센트, 주행 가능 거리 약 350킬로미터입니다.",
            TeslaAlertEvaluator.formatBriefing(data)
        )
    }

    // ---------------------------------------------------------------------
    // ② TPMS 저압 · 열림 상태 경고
    // ---------------------------------------------------------------------

    @Test
    fun buildSafetyWarningForLowTire() {
        val data = TeslaVehicleData(
            tirePressuresPsi = TeslaTirePressures(
                frontLeftPsi = 35.2,
                frontRightPsi = psi(2.9),
                rearLeftPsi = psi(2.9),
                rearRightPsi = psi(2.9)
            )
        )
        assertEquals(1, TeslaAlertEvaluator.findLowTires(data, 38.0).size)
        assertEquals(
            "타이어 공기압 경고. 앞 왼쪽 타이어 35.2 psi. 기준 38.0 psi 미만입니다.",
            TeslaAlertEvaluator.buildSafetyWarning(data, 38.0)
        )
    }

    @Test
    fun buildSafetyWarningCombinesLowTiresAndOpenItems() {
        val data = TeslaVehicleData(
            tirePressuresPsi = TeslaTirePressures(
                frontLeftPsi = 35.2,
                frontRightPsi = 36.0,
                rearLeftPsi = psi(2.9),
                rearRightPsi = psi(2.9)
            ),
            frunkOpen = true,
            doorOpenFrontLeft = true
        )
        assertEquals(
            "타이어 공기압 경고. 앞 왼쪽 타이어 35.2 psi, 앞 오른쪽 타이어 36.0 psi. 기준 38.0 psi 미만입니다. " +
                "차량 열림 경고. 열려 있는 곳: 프렁크, 운전석 문. 확인해 주세요.",
            TeslaAlertEvaluator.buildSafetyWarning(data, 38.0)
        )
    }

    @Test
    fun buildSafetyWarningListsAllOpenDoorsWindowsTrunkFrunkInOrder() {
        val data = TeslaVehicleData(
            frunkOpen = true,
            trunkOpen = true,
            doorOpenFrontLeft = true,
            doorOpenFrontRight = true,
            doorOpenRearLeft = true,
            doorOpenRearRight = true,
            windowOpenFrontLeft = true,
            windowOpenFrontRight = true,
            windowOpenRearLeft = true,
            windowOpenRearRight = true
        )
        assertEquals(
            listOf(
                "프렁크", "트렁크", "운전석 문", "조수석 문", "뒤 왼쪽 문", "뒤 오른쪽 문",
                "앞 왼쪽 창문", "앞 오른쪽 창문", "뒤 왼쪽 창문", "뒤 오른쪽 창문"
            ),
            TeslaAlertEvaluator.findOpenItems(data)
        )
        val warning = TeslaAlertEvaluator.buildSafetyWarning(data, 38.0)!!
        assertTrue(warning.startsWith("차량 열림 경고. 열려 있는 곳: 프렁크, 트렁크, 운전석 문"))
        assertTrue(warning.endsWith("뒤 오른쪽 창문. 확인해 주세요."))
    }

    @Test
    fun buildSafetyWarningIsNullWhenAllClosedAndTiresNormal() {
        val data = TeslaVehicleData(
            tirePressuresPsi = normalTires(),
            frunkOpen = false,
            trunkOpen = false,
            doorOpenFrontLeft = false,
            doorOpenFrontRight = false,
            doorOpenRearLeft = false,
            doorOpenRearRight = false,
            windowOpenFrontLeft = false,
            windowOpenFrontRight = false,
            windowOpenRearLeft = false,
            windowOpenRearRight = false
        )
        assertNull(TeslaAlertEvaluator.buildSafetyWarning(data, 38.0))
        assertTrue(TeslaAlertEvaluator.findLowTires(data, 38.0).isEmpty())
        assertTrue(TeslaAlertEvaluator.findOpenItems(data).isEmpty())
    }

    @Test
    fun buildSafetyWarningIsNullWhenChecksMissing() {
        assertNull(TeslaAlertEvaluator.buildSafetyWarning(TeslaVehicleData(), 38.0))
    }

    @Test
    fun customTireThresholdBoundary() {
        val data = TeslaVehicleData(
            tirePressuresPsi = TeslaTirePressures(
                frontLeftPsi = 39.5,
                frontRightPsi = 40.0,
                rearLeftPsi = 41.0,
                rearRightPsi = 42.0
            )
        )
        // 기본 38.0 기준으로는 모두 정상
        assertTrue(TeslaAlertEvaluator.findLowTires(data, 38.0).isEmpty())
        // 40.0 기준이면 39.5만 미만(40.0은 미만이 아님)
        val low = TeslaAlertEvaluator.findLowTires(data, 40.0)
        assertEquals(1, low.size)
        assertEquals("앞 왼쪽", low[0].first)
        assertEquals(
            "타이어 공기압 경고. 앞 왼쪽 타이어 39.5 psi. 기준 40.0 psi 미만입니다.",
            TeslaAlertEvaluator.buildSafetyWarning(data, 40.0)
        )
    }

    // ---------------------------------------------------------------------
    // ③ 주차 후 충전 미연결 알림
    // ---------------------------------------------------------------------

    @Test
    fun parkingChargeAlertFiresWhenBatteryBelowThresholdAndNotCharging() {
        val data = TeslaVehicleData(batteryPercent = 25, chargingState = "Disconnected")
        assertEquals(
            "배터리 25% · 충전기가 연결되지 않았습니다",
            TeslaAlertEvaluator.evaluateParkingChargeAlert(data, 30)
        )
        assertEquals(
            "배터리 25% · 충전기가 연결되지 않았습니다",
            TeslaAlertEvaluator.evaluateParkingChargeAlert(data.copy(chargingState = "Stopped"), 30)
        )
        assertEquals(
            "배터리 25% · 충전기가 연결되지 않았습니다",
            TeslaAlertEvaluator.evaluateParkingChargeAlert(data.copy(chargingState = "Starting"), 30)
        )
        assertEquals(
            "배터리 25% · 충전기가 연결되지 않았습니다",
            TeslaAlertEvaluator.evaluateParkingChargeAlert(data.copy(chargingState = "NoPower"), 30)
        )
    }

    @Test
    fun parkingChargeAlertSuppressedWhenChargingOrComplete() {
        assertNull(
            TeslaAlertEvaluator.evaluateParkingChargeAlert(
                TeslaVehicleData(batteryPercent = 25, chargingState = "Charging"),
                30
            )
        )
        assertNull(
            TeslaAlertEvaluator.evaluateParkingChargeAlert(
                TeslaVehicleData(batteryPercent = 25, chargingState = "Complete"),
                30
            )
        )
        // 대소문자 무관
        assertNull(
            TeslaAlertEvaluator.evaluateParkingChargeAlert(
                TeslaVehicleData(batteryPercent = 25, chargingState = "charging"),
                30
            )
        )
        assertNull(
            TeslaAlertEvaluator.evaluateParkingChargeAlert(
                TeslaVehicleData(batteryPercent = 25, chargingState = "COMPLETE"),
                30
            )
        )
    }

    @Test
    fun parkingChargeAlertSuppressedAtOrAboveThreshold() {
        assertNull(
            TeslaAlertEvaluator.evaluateParkingChargeAlert(
                TeslaVehicleData(batteryPercent = 30, chargingState = "Disconnected"),
                30
            )
        )
        assertNull(
            TeslaAlertEvaluator.evaluateParkingChargeAlert(
                TeslaVehicleData(batteryPercent = 55, chargingState = "Disconnected"),
                30
            )
        )
        // 임계치 미만 29%는 알림
        assertEquals(
            "배터리 29% · 충전기가 연결되지 않았습니다",
            TeslaAlertEvaluator.evaluateParkingChargeAlert(
                TeslaVehicleData(batteryPercent = 29, chargingState = "Disconnected"),
                30
            )
        )
        // 사용자 지정 임계치 50%
        assertEquals(
            "배터리 45% · 충전기가 연결되지 않았습니다",
            TeslaAlertEvaluator.evaluateParkingChargeAlert(
                TeslaVehicleData(batteryPercent = 45, chargingState = "Disconnected"),
                50
            )
        )
    }

    @Test
    fun parkingChargeAlertTreatsMissingChargingStateAsNotChargingButSkipsMissingBattery() {
        assertEquals(
            "배터리 20% · 충전기가 연결되지 않았습니다",
            TeslaAlertEvaluator.evaluateParkingChargeAlert(
                TeslaVehicleData(batteryPercent = 20, chargingState = null),
                30
            )
        )
        assertNull(
            TeslaAlertEvaluator.evaluateParkingChargeAlert(
                TeslaVehicleData(batteryPercent = null, chargingState = "Disconnected"),
                30
            )
        )
    }

    @Test
    fun constantsHaveExpectedDefaults() {
        // v1.4.1: 기본 저압 기준 36.0 psi (PSI 단위 통일)
        assertEquals(36.0, TeslaAlertEvaluator.DEFAULT_TPMS_MIN_PSI, 0.0001)
        assertEquals(30, TeslaAlertEvaluator.DEFAULT_LOW_BATTERY_THRESHOLD_PERCENT)
    }
}

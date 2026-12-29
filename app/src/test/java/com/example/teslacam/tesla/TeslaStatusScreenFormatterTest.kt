package com.example.teslacam.tesla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeslaStatusScreenFormatterTest {

    private val fullData = TeslaVehicleData(
        batteryPercent = 72,
        batteryRangeKm = 360.0,
        chargingState = "Charging",
        chargeLimitSoc = 90,
        minutesToFullCharge = 78,
        chargerPowerKw = 11.0,
        chargerActualCurrentA = 16.0,
        chargerVoltageV = 230.0,
        batteryHeaterOn = false,
        chargePortDoorOpen = true,
        chargePortLatch = "Engaged",
        insideTempC = 18.5,
        outsideTempC = 2.0,
        climateOn = true,
        driverTempSettingC = 21.5,
        seatHeaterLeft = 2,
        seatHeaterRight = 0,
        steeringWheelHeater = true,
        locked = true,
        sentryMode = true,
        doorOpenFrontLeft = false,
        doorOpenFrontRight = false,
        doorOpenRearLeft = false,
        doorOpenRearRight = false,
        trunkOpen = false,
        frunkOpen = false,
        windowOpenFrontLeft = false,
        windowOpenFrontRight = false,
        windowOpenRearLeft = false,
        windowOpenRearRight = false,
        valetMode = false,
        tirePressuresPsi = TeslaTirePressures(42.0, 42.0, 43.0, 42.0),
        shiftState = "P",
        speedKmh = 0.0,
        odometerKm = 12480.0,
        carVersion = "2026.44.1 abc123"
    )

    @Test
    fun `builds four sections with exact titles`() {
        val sections = TeslaStatusScreenFormatter.buildSections(fullData)
        assertEquals(4, sections.size)
        assertEquals(listOf("배터리 · 충전", "온도 · 공조", "열림 · 보안", "타이어 · 주행 · 차량"), sections.map { it.title })
    }

    @Test
    fun `formats full battery and charging section`() {
        val rows = TeslaStatusScreenFormatter.buildSections(fullData)[0].rows
        assertEquals(
            listOf(
                "잔량 / 주행가능" to "72% · 360 km",
                "충전 상태" to "충전 중 (90% 한도)",
                "남은 시간" to "1시간 18분",
                "충전 출력" to "11 kW · 16 A · 230 V",
                "배터리 히터" to "OFF",
                "충전 포트" to "열림 (잠김)"
            ),
            rows.map { it.label to it.value }
        )
        assertTrue(rows.first { it.label == "충전 상태" }.highlight)
        assertTrue(rows.first { it.label == "충전 포트" }.highlight)
    }

    @Test
    fun `formats full climate section`() {
        val rows = TeslaStatusScreenFormatter.buildSections(fullData)[1].rows
        assertEquals(
            listOf(
                "실내 / 실외 온도" to "18.5°C / 2.0°C",
                "공조 / 목표 온도" to "ON · 21.5°C",
                "시트 열선 (운전/조수)" to "2단 / 0단",
                "핸들 열선" to "ON"
            ),
            rows.map { it.label to it.value }
        )
        assertTrue(rows.first { it.label == "공조 / 목표 온도" }.highlight)
    }

    @Test
    fun `formats full security section`() {
        val rows = TeslaStatusScreenFormatter.buildSections(fullData)[2].rows
        assertEquals(
            listOf(
                "도어 잠금 / 센트리" to "잠금 · ON",
                "도어 (운/조/뒤좌/뒤우)" to "모두 닫힘",
                "트렁크 / 프렁크" to "닫힘 / 닫힘",
                "창문 4개" to "모두 닫힘",
                "발렛 모드" to "OFF"
            ),
            rows.map { it.label to it.value }
        )
        assertTrue(rows.first { it.label == "도어 잠금 / 센트리" }.highlight)
    }

    @Test
    fun `formats full tires drive vehicle section`() {
        val rows = TeslaStatusScreenFormatter.buildSections(fullData)[3].rows
        assertEquals(
            listOf(
                "타이어 (앞좌/앞우)" to "42 psi / 42 psi",
                "타이어 (뒤좌/뒤우)" to "43 psi / 42 psi",
                "기어 / 속도" to "P · 0 km/h",
                "누적 주행거리 / SW" to "12,480 km · 2026.44.1"
            ),
            rows.map { it.label to it.value }
        )
    }

    @Test
    fun `missing data and null snapshot use dash fallbacks everywhere`() {
        val sections = TeslaStatusScreenFormatter.buildSections(null)
        assertEquals(4, sections.size)
        for (section in sections) {
            assertTrue(section.rows.isNotEmpty())
            for (row in section.rows) {
                assertEquals("section ${section.title} row ${row.label}", "-", row.value)
            }
        }
        val partial = TeslaStatusScreenFormatter.buildSections(TeslaVehicleData())
        for (section in partial) {
            for (row in section.rows) {
                assertEquals("-", row.value)
            }
        }
    }

    @Test
    fun `open doors trunks windows and missing values are described`() {
        val data = fullData.copy(
            doorOpenRearRight = true,
            windowOpenFrontLeft = true,
            windowOpenRearRight = true,
            trunkOpen = true,
            frunkOpen = true,
            locked = false,
            sentryMode = false
        )
        val rows = TeslaStatusScreenFormatter.buildSections(data)[2].rows.associate { it.label to it.value }
        assertEquals("잠금 해제 · OFF", rows["도어 잠금 / 센트리"])
        assertEquals("뒤 오른쪽 열림", rows["도어 (운/조/뒤좌/뒤우)"])
        assertEquals("열림 / 열림", rows["트렁크 / 프렁크"])
        assertEquals("운전석 앞, 뒤 오른쪽 열림", rows["창문 4개"])
    }

    @Test
    fun `charging state without limit and disconnected label`() {
        val noLimit = fullData.copy(chargeLimitSoc = null, chargingState = "Disconnected")
        val rows = TeslaStatusScreenFormatter.buildSections(noLimit)[0].rows.associate { it.label to it.value }
        assertEquals("연결 안 됨", rows["충전 상태"])

        val charging = fullData.copy(chargeLimitSoc = null)
        val chargingRows = TeslaStatusScreenFormatter.buildSections(charging)[0].rows.associate { it.label to it.value }
        assertEquals("충전 중", chargingRows["충전 상태"])
    }

    @Test
    fun `minutes to full formats hours and minutes`() {
        assertEquals("1시간 18분", TeslaStatusScreenFormatter.formatMinutesToFull(78))
        assertEquals("1시간", TeslaStatusScreenFormatter.formatMinutesToFull(60))
        assertEquals("45분", TeslaStatusScreenFormatter.formatMinutesToFull(45))
        assertEquals("-", TeslaStatusScreenFormatter.formatMinutesToFull(0))
        assertEquals("-", TeslaStatusScreenFormatter.formatMinutesToFull(null))
    }

    @Test
    fun `charge port formats latch labels`() {
        assertEquals("열림 (잠김)", TeslaStatusScreenFormatter.formatChargePort(true, "Engaged"))
        assertEquals("열림 (풀림)", TeslaStatusScreenFormatter.formatChargePort(true, "Disengaged"))
        assertEquals("닫힘", TeslaStatusScreenFormatter.formatChargePort(false, null))
        assertEquals("풀림", TeslaStatusScreenFormatter.formatChargePort(null, "Disengaged"))
        assertEquals("-", TeslaStatusScreenFormatter.formatChargePort(null, null))
    }

    @Test
    fun `home card badges and lines format safely`() {
        assertEquals("잠금됨", TeslaStatusFormatter.homeLockBadge(true))
        assertEquals("잠금 해제", TeslaStatusFormatter.homeLockBadge(false))
        assertEquals("잠금 -", TeslaStatusFormatter.homeLockBadge(null))
        assertEquals("센트리 ON", TeslaStatusFormatter.homeSentryBadge(true))
        assertEquals("센트리 OFF", TeslaStatusFormatter.homeSentryBadge(false))
        assertEquals("실내 19°", TeslaStatusFormatter.homeInsideBadge(18.5))
        assertEquals("외부 2°", TeslaStatusFormatter.homeOutsideBadge(2.0))
        assertEquals("실내 -", TeslaStatusFormatter.homeInsideBadge(null))
        assertEquals("한도 90%", TeslaStatusFormatter.homeChargeLimitBadge(90))
        assertNull(TeslaStatusFormatter.homeChargeLimitBadge(null))

        val disconnected = fullData.copy(chargingState = "Disconnected", chargeLimitSoc = 80)
        assertEquals("충전 미연결 · 타이어 42/42/43/42 psi", TeslaStatusFormatter.homeChargeTiresLine(disconnected))
        assertEquals("충전 - · 타이어 -/-/-/- psi", TeslaStatusFormatter.homeChargeTiresLine(null))

        assertEquals("실내 19° · 외부 2° · 잠금 · 센트리 ON", TeslaStatusFormatter.simpleStatusLine(fullData))
        assertEquals("타이어 42/42/43/42 psi · 한도 80%", TeslaStatusFormatter.simpleTiresLine(disconnected))
        assertEquals("타이어 -/-/-/- psi", TeslaStatusFormatter.simpleTiresLine(null))
        assertEquals(
            "실내 - · 외부 - · 잠금 - · 센트리 -",
            TeslaStatusFormatter.simpleStatusLine(null)
        )
    }

    @Test
    fun `compact tires handles fractional psi`() {
        val data = fullData.copy(tirePressuresPsi = TeslaTirePressures(41.5, 42.0, 43.0, 42.0))
        assertEquals("타이어 41.5/42/43/42 psi", TeslaStatusFormatter.homeChargeTiresLine(data).substringAfter(" · "))
    }
}

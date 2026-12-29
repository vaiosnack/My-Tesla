package com.example.teslacam.tesla

import java.util.Locale
import kotlin.math.roundToInt

/** 전체 차량 상태 화면의 한 줄. */
data class VehicleStatusRow(
    val label: String,
    val value: String,
    val highlight: Boolean = false
)

/** 전체 차량 상태 화면의 섹션(카드). */
data class VehicleStatusSection(
    val title: String,
    val rows: List<VehicleStatusRow>
)

/**
 * 「② 차량 상태 전체」 화면의 4개 섹션 문구를 만든다(순수 Kotlin).
 * 값이 없는 필드는 모두 `-`로 안전하게 대체한다.
 */
object TeslaStatusScreenFormatter {

    const val TITLE_BATTERY = "배터리 · 충전"
    const val TITLE_CLIMATE = "온도 · 공조"
    const val TITLE_SECURITY = "열림 · 보안"
    const val TITLE_DRIVING = "타이어 · 주행 · 차량"
    const val NONE = "-"

    fun buildSections(data: TeslaVehicleData?): List<VehicleStatusSection> = listOf(
        VehicleStatusSection(TITLE_BATTERY, batteryRows(data)),
        VehicleStatusSection(TITLE_CLIMATE, climateRows(data)),
        VehicleStatusSection(TITLE_SECURITY, securityRows(data)),
        VehicleStatusSection(TITLE_DRIVING, drivingRows(data))
    )

    // ------------------------------------------------------------------
    // 배터리 · 충전
    // ------------------------------------------------------------------
    private fun batteryRows(d: TeslaVehicleData?): List<VehicleStatusRow> {
        val battery = d?.batteryPercent?.let { "$it%" }
        val range = (d?.batteryRangeKm ?: d?.estRangeKm)
            ?.takeIf { it.isFinite() }
            ?.let { "${it.roundToInt().coerceAtLeast(0)} km" }
        val chargeRaw = d?.chargingState?.trim()?.lowercase(Locale.ROOT)
        val chargingLabel = when {
            d == null || d.chargingState.isNullOrBlank() -> NONE
            else -> TeslaStatusFormatter.chargingStateLabel(d.chargingState)
        }
        val limit = d?.chargeLimitSoc?.let { "$it% 한도" }
        val chargeLine = when {
            chargingLabel == NONE -> NONE
            limit != null -> "$chargingLabel ($limit)"
            else -> chargingLabel
        }
        val chargingActive = chargeRaw == "charging" || chargeRaw == "complete" || chargeRaw == "starting"

        val powerParts = listOfNotNull(
            d?.chargerPowerKw?.takeIf { it.isFinite() }?.let { "${compact(it)} kW" },
            d?.chargerActualCurrentA?.takeIf { it.isFinite() }?.let { "${compact(it)} A" },
            d?.chargerVoltageV?.takeIf { it.isFinite() }?.let { "${compact(it)} V" }
        )
        val powerLine = if (powerParts.isEmpty()) NONE else powerParts.joinToString(" · ")

        return listOf(
            VehicleStatusRow("잔량 / 주행가능", joinTwo(battery, range)),
            VehicleStatusRow("충전 상태", chargeLine, highlight = chargingActive),
            VehicleStatusRow("남은 시간", formatMinutesToFull(d?.minutesToFullCharge)),
            VehicleStatusRow("충전 출력", powerLine, highlight = chargingActive && powerParts.isNotEmpty()),
            VehicleStatusRow("배터리 히터", onOff(d?.batteryHeaterOn)),
            VehicleStatusRow(
                "충전 포트",
                formatChargePort(d?.chargePortDoorOpen, d?.chargePortLatch),
                highlight = d?.chargePortDoorOpen == true
            )
        )
    }

    // ------------------------------------------------------------------
    // 온도 · 공조
    // ------------------------------------------------------------------
    private fun climateRows(d: TeslaVehicleData?): List<VehicleStatusRow> {
        val tempLine = joinSlash(temp(d?.insideTempC), temp(d?.outsideTempC))
        val climate = onOff(d?.climateOn)
        val target = temp(d?.driverTempSettingC)
        val climateLine = if (climate == NONE && target == NONE) NONE else "$climate · $target"
        val seats = joinSlash(seatHeater(d?.seatHeaterLeft), seatHeater(d?.seatHeaterRight))
        return listOf(
            VehicleStatusRow("실내 / 실외 온도", tempLine),
            VehicleStatusRow("공조 / 목표 온도", climateLine, highlight = d?.climateOn == true),
            VehicleStatusRow(
                "시트 열선 (운전/조수)",
                seats,
                highlight = (d?.seatHeaterLeft ?: 0) > 0 || (d?.seatHeaterRight ?: 0) > 0
            ),
            VehicleStatusRow("핸들 열선", onOff(d?.steeringWheelHeater), highlight = d?.steeringWheelHeater == true)
        )
    }

    // ------------------------------------------------------------------
    // 열림 · 보안
    // ------------------------------------------------------------------
    private fun securityRows(d: TeslaVehicleData?): List<VehicleStatusRow> {
        val lock = lockShort(d?.locked)
        val sentry = onOff(d?.sentryMode)
        val lockLine = if (lock == NONE && sentry == NONE) NONE else "$lock · $sentry"
        val doors = openSummary(
            listOf(
                "운전석" to d?.doorOpenFrontLeft,
                "조수석" to d?.doorOpenFrontRight,
                "뒤 왼쪽" to d?.doorOpenRearLeft,
                "뒤 오른쪽" to d?.doorOpenRearRight
            )
        )
        val windows = openSummary(
            listOf(
                "운전석 앞" to d?.windowOpenFrontLeft,
                "조수석 앞" to d?.windowOpenFrontRight,
                "뒤 왼쪽" to d?.windowOpenRearLeft,
                "뒤 오른쪽" to d?.windowOpenRearRight
            )
        )
        return listOf(
            VehicleStatusRow("도어 잠금 / 센트리", lockLine, highlight = d?.locked == true),
            VehicleStatusRow("도어 (운/조/뒤좌/뒤우)", doors),
            VehicleStatusRow(
                "트렁크 / 프렁크",
                joinSlash(openClosed(d?.trunkOpen), openClosed(d?.frunkOpen)),
                highlight = d?.trunkOpen == true || d?.frunkOpen == true
            ),
            VehicleStatusRow("창문 4개", windows),
            VehicleStatusRow("발렛 모드", onOff(d?.valetMode), highlight = d?.valetMode == true)
        )
    }

    // ------------------------------------------------------------------
    // 타이어 · 주행 · 차량
    // ------------------------------------------------------------------
    private fun drivingRows(d: TeslaVehicleData?): List<VehicleStatusRow> {
        val tires = d?.tirePressuresPsi
        return listOf(
            VehicleStatusRow("타이어 (앞좌/앞우)", joinSlash(tirePsi(tires?.frontLeftPsi), tirePsi(tires?.frontRightPsi))),
            VehicleStatusRow("타이어 (뒤좌/뒤우)", joinSlash(tirePsi(tires?.rearLeftPsi), tirePsi(tires?.rearRightPsi))),
            VehicleStatusRow(
                "기어 / 속도",
                joinDot(
                    d?.shiftState?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: NONE,
                    speedKmh(d?.speedKmh)
                )
            ),
            VehicleStatusRow(
                "누적 주행거리 / SW",
                joinDot(odometer(d?.odometerKm), software(d?.carVersion))
            )
        )
    }

    // ------------------------------------------------------------------
    // 포맷 도우미
    // ------------------------------------------------------------------

    fun formatMinutesToFull(minutes: Int?): String {
        if (minutes == null || minutes <= 0) return NONE
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h > 0 && m > 0 -> "${h}시간 ${m}분"
            h > 0 -> "${h}시간"
            else -> "${m}분"
        }
    }

    fun formatChargePort(doorOpen: Boolean?, latch: String?): String {
        val door = when (doorOpen) {
            true -> "열림"
            false -> "닫힘"
            null -> null
        }
        val latchLabel = when (latch?.trim()?.lowercase(Locale.ROOT)) {
            null, "" -> null
            "engaged" -> "잠김"
            "disengaged" -> "풀림"
            "open" -> "열림"
            "closed" -> "닫힘"
            else -> latch!!.trim()
        }
        return when {
            door != null && latchLabel != null -> "$door ($latchLabel)"
            door != null -> door
            latchLabel != null -> latchLabel
            else -> NONE
        }
    }

    private fun compact(value: Double): String {
        val rounded = (value * 10.0).roundToInt() / 10.0
        return if (rounded == rounded.roundToInt().toDouble()) rounded.roundToInt().toString()
        else String.format(Locale.US, "%.1f", rounded)
    }

    private fun joinTwo(a: String?, b: String?): String =
        if (a == null && b == null) NONE else "${a ?: NONE} · ${b ?: NONE}"

    private fun joinSlash(a: String, b: String): String =
        if (a == NONE && b == NONE) NONE else "$a / $b"

    private fun joinDot(a: String, b: String): String =
        if (a == NONE && b == NONE) NONE else "$a · $b"

    private fun temp(value: Double?): String {
        if (value == null || !value.isFinite()) return NONE
        return String.format(Locale.US, "%.1f°C", value)
    }

    private fun tirePsi(psi: Double?): String {
        if (psi == null || !psi.isFinite()) return NONE
        return TpmsUnitMigrator.formatTirePsi(psi)
    }

    private fun speedKmh(value: Double?): String {
        if (value == null || !value.isFinite()) return NONE
        return "${value.roundToInt().coerceAtLeast(0)} km/h"
    }

    private fun odometer(km: Double?): String {
        if (km == null || !km.isFinite()) return NONE
        return String.format(Locale.US, "%,d km", km.roundToInt().coerceAtLeast(0))
    }

    private fun software(carVersion: String?): String {
        val token = carVersion?.trim()?.takeIf { it.isNotEmpty() }?.substringBefore(' ')
        return token ?: NONE
    }

    private fun seatHeater(level: Int?): String = level?.let { "${it}단" } ?: NONE

    private fun onOff(value: Boolean?): String = when (value) {
        true -> "ON"
        false -> "OFF"
        null -> NONE
    }

    private fun lockShort(locked: Boolean?): String = when (locked) {
        true -> "잠금"
        false -> "잠금 해제"
        null -> NONE
    }

    private fun openClosed(open: Boolean?): String = when (open) {
        true -> "열림"
        false -> "닫힘"
        null -> NONE
    }

    private fun openSummary(flags: List<Pair<String, Boolean?>>): String {
        if (flags.all { it.second == null }) return NONE
        val opened = flags.filter { it.second == true }.map { it.first }
        return when {
            opened.isNotEmpty() -> opened.joinToString(", ") + " 열림"
            flags.all { it.second != null } -> "모두 닫힘"
            else -> NONE
        }
    }
}

package com.example.teslacam.tesla

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** 화면·알림에 보여 주는 차량 상태/주차 스냅샷 요약 문구(순수 Kotlin). */
object TeslaStatusFormatter {

    fun chargingStateLabel(state: String?): String = when (state?.trim()?.lowercase(Locale.ROOT)) {
        null, "", "unknown" -> "알 수 없음"
        "charging" -> "충전 중"
        "complete" -> "충전 완료"
        "disconnected" -> "연결 안 됨"
        "stopped" -> "충전 중지"
        "starting" -> "충전 시작 중"
        "nopower" -> "전원 없음"
        else -> state!!.trim()
    }

    fun lockedLabel(locked: Boolean?): String = when (locked) {
        true -> "잠김"
        false -> "열림"
        null -> "알 수 없음"
    }

    fun formatTemp(tempC: Double?): String =
        if (tempC == null) "-" else String.format(Locale.US, "%.1f°C", tempC)

    fun formatPsi(psi: Double?): String =
        if (psi == null) "-" else String.format(Locale.US, "%.1f psi", psi)

    /** v1.4.1: 타이어 공기압 표시를 PSI로 통일한다. 예: "42 psi", "41.5 psi". */
    fun formatTirePsi(psi: Double): String = TpmsUnitMigrator.formatTirePsi(psi)

    /** 연결 상태 확인 결과에 붙는 여러 줄 요약. */
    fun formatVehicleDataSummary(data: TeslaVehicleData): String {
        val builder = StringBuilder()
        val battery = data.batteryPercent?.let { "$it%" } ?: "-"
        val rangeKm = data.batteryRangeKm ?: data.estRangeKm
        val range = rangeKm?.let { "${it.roundToInt().coerceAtLeast(0)}km" } ?: "-"
        builder.append("배터리 $battery · 주행가능 약 $range")
        builder.append('\n')
        builder.append("잠금 ${lockedLabel(data.locked)} · 충전 ${chargingStateLabel(data.chargingState)}")
        builder.append('\n')
        builder.append("실내 ${formatTemp(data.insideTempC)} · 실외 ${formatTemp(data.outsideTempC)}")

        val tires = data.tirePressuresPsi?.values.orEmpty()
        if (tires.isNotEmpty()) {
            val tireText = tires.joinToString(" / ") { (label, psi) ->
                "$label ${formatTirePsi(psi)}"
            }
            builder.append('\n').append("타이어: $tireText")
        }
        return builder.toString()
    }

    /**
     * v1.4.0: 주차 스냅샷의 충전 이력/케이블 연결 배지 한 줄. 해당 없으면 null.
     * charging_state가 Charging/Complete이거나 케이블 연결 상태(Stopped/Starting/NoPower) 또는
     * 충전구가 열려 있던 경우다.
     */
    fun formatChargingBadge(snapshot: ParkingSnapshot): String? {
        if (!snapshot.hasChargingBadge()) return null
        val state = snapshot.chargingState?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when (state) {
            "charging" -> "⚡ 충전 이력 · 충전 중이었음"
            "complete" -> "⚡ 충전 이력 · 충전 완료"
            "stopped" -> "🔌 충전 케이블 연결됨 (충전 중지)"
            "starting" -> "🔌 충전 케이블 연결됨 (충전 시작 중)"
            "nopower" -> "🔌 충전 케이블 연결됨 (전원 없음)"
            else -> "🔌 충전구 열림 · 케이블 연결 상태"
        }
    }

    /** v1.4.0: 사용자가 저장한 한 줄 주차 메모. 비어 있으면 null. */
    fun formatParkingNoteLine(snapshot: ParkingSnapshot): String? {
        val note = snapshot.note.trim()
        return if (note.isEmpty()) null else "메모: $note"
    }

    /** 주차 스냅샷 카드에 들어가는 차량 상태 줄. 차량 데이터가 없으면 null. */
    fun formatParkingVehicleLine(snapshot: ParkingSnapshot): String? {
        if (!snapshot.hasVehicleData()) return null
        val battery = snapshot.batteryPercent?.let { "$it%" } ?: "-"
        val range = snapshot.batteryRangeKm?.let { "약 ${it.roundToInt().coerceAtLeast(0)}km" } ?: "-"
        val first = "배터리 $battery · 잠금 ${lockedLabel(snapshot.locked)} · " +
            "충전 ${chargingStateLabel(snapshot.chargingState)}"
        val second = "실내 ${formatTemp(snapshot.insideTempC)} · 실외 ${formatTemp(snapshot.outsideTempC)} · " +
            "주행가능 $range"
        val tires = snapshot.tirePressuresPsi?.values.orEmpty()
        return if (tires.isEmpty()) {
            "$first\n$second"
        } else {
            val tireText = tires.joinToString(" / ") { (label, psi) -> "$label ${formatTirePsi(psi)}" }
            "$first\n$second\n타이어: $tireText"
        }
    }

    /**
     * v1.4.1: 주차 카드 진단 한 줄.
     * 예: `BT 해제 18:55 · 폰 GPS 저장됨 · 테슬라 보강 대기`
     *     `BT 해제 18:55 · 폰 GPS 저장됨 · 테슬라 보강 완료 (배터리 78%)`
     *     `BT 해제 18:55 · 폰 GPS 저장됨 · 테슬라 보강 실패`
     * 스냅샷이 없으면 null.
     */
    fun formatParkingSaveStatusLine(snapshot: ParkingSnapshot?): String? {
        snapshot ?: return null
        val timeMillis = snapshot.btDisconnectedAtMillis ?: snapshot.savedAtMillis
        val time = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(timeMillis))
        val gpsText = if (snapshot.hasLocation()) "폰 GPS 저장됨" else "폰 GPS 미확보"
        val builder = StringBuilder("BT 해제 $time · $gpsText")
        when (snapshot.vehicleMergeStatus) {
            ParkingSnapshot.VEHICLE_MERGE_PENDING -> builder.append(" · 테슬라 보강 대기")
            ParkingSnapshot.VEHICLE_MERGE_MERGED -> {
                val battery = snapshot.batteryPercent?.let { " (배터리 $it%)" } ?: ""
                builder.append(" · 테슬라 보강 완료$battery")
            }
            ParkingSnapshot.VEHICLE_MERGE_FAILED -> builder.append(" · 테슬라 보강 실패")
            ParkingSnapshot.VEHICLE_MERGE_SKIPPED -> Unit
            else -> if (snapshot.hasVehicleData()) builder.append(" · 테슬라 정보 포함") else Unit
        }
        return builder.toString()
    }
}

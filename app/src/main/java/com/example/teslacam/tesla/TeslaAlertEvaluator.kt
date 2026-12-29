package com.example.teslacam.tesla

import java.util.Locale
import kotlin.math.roundToInt

/**
 * v1.3.0 테슬라 선택 기능의 판단·문구 생성 로직(순수 Kotlin, Android 의존 없음).
 *
 * - ① 출발 브리핑: 배터리 잔량(%) · 주행가능거리(km) · 타이어 공기압 요약(bar)
 * - ② 안전 경고: 타이어 저압(psi) · 문/트렁크/프렁크/창문 열림
 * - ③ 주차 후 충전 미연결 알림: 배터리 < 임계치 AND 충전 상태가 Charging/Complete 아님
 */
object TeslaAlertEvaluator {

    const val DEFAULT_TPMS_MIN_PSI = 36.0
    const val DEFAULT_LOW_BATTERY_THRESHOLD_PERCENT = 30

    private val CHARGING_OK_STATES = setOf("charging", "complete")

    // ---------------------------------------------------------------------
    // ① 출발 음성 브리핑
    // ---------------------------------------------------------------------

    /**
     * 출발 브리핑 문장을 만든다. 안내할 값이 하나도 없으면 null.
     *
     * v1.4.1: 타이어 공기압을 PSI로 통일한다.
     * 예: `차량 상태를 확인했습니다. 배터리 78퍼센트, 주행 가능 거리 약 350킬로미터입니다.
     *      타이어 공기압은 앞 왼쪽 42 psi, 앞 오른쪽 42 psi, 뒤 왼쪽 41.5 psi, 뒤 오른쪽 42 psi입니다.`
     *
     * @param fromCache 절전 등으로 새로 조회하지 못하고 마지막 캐시를 안내할 때 true.
     */
    fun formatBriefing(data: TeslaVehicleData, fromCache: Boolean = false): String? {
        val parts = ArrayList<String>()

        val batteryAndRange = ArrayList<String>()
        data.batteryPercent?.let { batteryAndRange += "배터리 ${it}퍼센트" }
        val rangeKm = data.batteryRangeKm ?: data.estRangeKm
        rangeKm?.let { batteryAndRange += "주행 가능 거리 약 ${formatWholeKm(it)}킬로미터" }
        if (batteryAndRange.isNotEmpty()) {
            parts += batteryAndRange.joinToString(", ") + "입니다."
        }

        val tires = data.tirePressuresPsi?.values.orEmpty()
        if (tires.isNotEmpty()) {
            val tireText = tires.joinToString(", ") { (label, psi) ->
                "$label ${formatTirePsi(psi)}"
            }
            parts += "타이어 공기압은 ${tireText}입니다."
        }

        if (parts.isEmpty()) return null
        val prefix = if (fromCache) {
            "차량이 절전 상태입니다. 마지막으로 확인한 상태 기준입니다. "
        } else {
            "차량 상태를 확인했습니다. "
        }
        return prefix + parts.joinToString(" ")
    }

    // ---------------------------------------------------------------------
    // ② TPMS 저압 · 열림 상태 경고
    // ---------------------------------------------------------------------

    /** 기준 psi 미만인 타이어 목록(표시 이름 → psi). */
    fun findLowTires(
        data: TeslaVehicleData,
        tpmsMinPsi: Double = DEFAULT_TPMS_MIN_PSI
    ): List<Pair<String, Double>> {
        return data.tirePressuresPsi?.values.orEmpty().filter { it.second < tpmsMinPsi }
    }

    /** 열려 있는 문·창문·프렁크·트렁크 목록. */
    fun findOpenItems(data: TeslaVehicleData): List<String> {
        val items = ArrayList<String>()
        if (data.frunkOpen == true) items += "프렁크"
        if (data.trunkOpen == true) items += "트렁크"
        if (data.doorOpenFrontLeft == true) items += "운전석 문"
        if (data.doorOpenFrontRight == true) items += "조수석 문"
        if (data.doorOpenRearLeft == true) items += "뒤 왼쪽 문"
        if (data.doorOpenRearRight == true) items += "뒤 오른쪽 문"
        if (data.windowOpenFrontLeft == true) items += "앞 왼쪽 창문"
        if (data.windowOpenFrontRight == true) items += "앞 오른쪽 창문"
        if (data.windowOpenRearLeft == true) items += "뒤 왼쪽 창문"
        if (data.windowOpenRearRight == true) items += "뒤 오른쪽 창문"
        return items
    }

    /**
     * 저압 타이어 또는 열린 문·창문이 있으면 TTS·알림용 경고 문장을, 없으면 null을 돌려준다.
     *
     * 예: `타이어 공기압 경고. 앞 왼쪽 타이어 35.2 psi. 기준 38.0 psi 미만입니다.
     *      차량 열림 경고. 열려 있는 곳: 프렁크, 운전석 문. 확인해 주세요.`
     */
    fun buildSafetyWarning(
        data: TeslaVehicleData,
        tpmsMinPsi: Double = DEFAULT_TPMS_MIN_PSI
    ): String? {
        val sentences = ArrayList<String>()

        val lowTires = findLowTires(data, tpmsMinPsi)
        if (lowTires.isNotEmpty()) {
            val labels = lowTires.joinToString(", ") { (label, psi) ->
                "$label 타이어 ${formatPsi(psi)} psi"
            }
            sentences += "타이어 공기압 경고. $labels. 기준 ${formatThresholdPsi(tpmsMinPsi)} psi 미만입니다."
        }

        val openItems = findOpenItems(data)
        if (openItems.isNotEmpty()) {
            sentences += "차량 열림 경고. 열려 있는 곳: ${openItems.joinToString(", ")}. 확인해 주세요."
        }

        return sentences.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    // ---------------------------------------------------------------------
    // ③ 주차 후 충전 미연결 알림
    // ---------------------------------------------------------------------

    /**
     * 배터리가 임계치 미만이고 충전 상태가 Charging/Complete가 아니면 알림 문구를 돌려준다.
     *
     * 예: `배터리 25% · 충전기가 연결되지 않았습니다`
     */
    fun evaluateParkingChargeAlert(
        data: TeslaVehicleData,
        thresholdPercent: Int = DEFAULT_LOW_BATTERY_THRESHOLD_PERCENT
    ): String? {
        val battery = data.batteryPercent ?: return null
        val state = data.chargingState?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (state in CHARGING_OK_STATES) return null
        if (battery >= thresholdPercent) return null
        return "배터리 ${battery}% · 충전기가 연결되지 않았습니다"
    }

    // ---------------------------------------------------------------------
    // 표시용 포맷 헬퍼
    // ---------------------------------------------------------------------

    fun formatWholeKm(km: Double): String = km.roundToInt().coerceAtLeast(0).toString()

    /** v1.4.1: 표시·브리핑·저압 기준을 모두 PSI로 통일한다. 예: "42 psi", "41.5 psi". */
    fun formatTirePsi(psi: Double): String = TpmsUnitMigrator.formatTirePsi(psi)

    /** @deprecated v1.4.1부터 bar 표시는 쓰지 않는다(PSI 통일). 하위 호환용으로만 남김. */
    @Deprecated("v1.4.1부터 PSI 단위를 사용합니다")
    fun formatBarFromPsi(psi: Double): String = String.format(Locale.US, "%.1f", psi / TeslaDataParser.PSI_PER_BAR)

    /** 저압 경고 문구용: 소수 첫째 자리까지(예: 36.0). 기존 문구 형식 유지. */
    fun formatPsi(psi: Double): String = String.format(Locale.US, "%.1f", psi)

    fun formatThresholdPsi(psi: Double): String = String.format(Locale.US, "%.1f", psi)
}

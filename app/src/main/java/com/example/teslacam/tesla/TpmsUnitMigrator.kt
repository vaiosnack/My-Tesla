package com.example.teslacam.tesla

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * v1.4.1 — 타이어 공기압(TPMS) 단위를 PSI로 통일하면서 기존 저장값을 안전하게 환산한다(순수 Kotlin).
 *
 * 이전 버전 중 일부는 저압 기준을 `bar` 단위(예: 2.6)로 저장했다. 저장값이 6.5 이하이면 bar로 보고
 * `1 bar = 14.5037738 psi`로 환산한다. 이미 psi(20~60 범위)면 그대로 둔다.
 * 환산 결과는 허용 범위(20~60 psi)로 클램프해 이상한 값이 경고 기준을 망가뜨리지 않게 한다.
 */
object TpmsUnitMigrator {

    /** 1 bar = 14.5037738 psi (브리프 지정 환산 계수). */
    const val PSI_PER_BAR = 14.5037738

    const val MIN_PSI = 20.0f
    const val MAX_PSI = 60.0f

    /** v1.4.1 새 기본 저압 기준(psi). */
    const val DEFAULT_MIN_PSI = 36.0f

    /** 이 값 이하이면 bar 단위로 저장된 것으로 본다(2.0~4.1 bar = 29~60 psi). */
    const val BAR_MAX = 6.5f

    fun looksLikeBar(storedValue: Float?): Boolean {
        if (storedValue == null) return false
        if (!storedValue.isFinite()) return false
        return storedValue > 0f && storedValue <= BAR_MAX
    }

    fun barToPsi(bar: Float): Float = (bar * PSI_PER_BAR).toFloat()

    /**
     * 저장값을 PSI 기준값으로 환산한다. null/0 이하/비정상이면 null(저장값 없음으로 보고 기본값 사용).
     */
    fun migrateToPsi(storedValue: Float?): Float? {
        if (storedValue == null) return null
        if (!storedValue.isFinite() || storedValue <= 0f) return null
        val psi = if (looksLikeBar(storedValue)) barToPsi(storedValue) else storedValue
        return psi.coerceIn(MIN_PSI, MAX_PSI)
    }

    /**
     * psi 값을 표시용 문자열로 만든다. 정수에 가까우면 "42 psi", 아니면 "41.5 psi".
     * (예: 41.5 → "41.5 psi", 42.0 → "42 psi", 42.3 → "42.3 psi")
     */
    fun formatTirePsi(psi: Double): String {
        if (!psi.isFinite()) return "-"
        val oneDecimal = (psi * 10.0).roundToInt() / 10.0
        return if (abs(oneDecimal - oneDecimal.roundToInt()) < 0.05) {
            "${oneDecimal.roundToInt()} psi"
        } else {
            String.format(Locale.US, "%.1f psi", oneDecimal)
        }
    }
}

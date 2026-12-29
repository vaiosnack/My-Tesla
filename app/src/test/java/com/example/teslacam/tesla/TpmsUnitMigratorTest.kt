package com.example.teslacam.tesla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.4.1 ⑥ — 타이어 공기압 PSI 통일 · 기존 bar 저장값 자동 환산 단위 테스트. */
class TpmsUnitMigratorTest {

    @Test
    fun barStoredValuesAreConvertedToPsi() {
        assertTrue(TpmsUnitMigrator.looksLikeBar(2.6f))
        assertFalse(TpmsUnitMigrator.looksLikeBar(38f))
        // 2.6 bar × 14.5037738 = 37.7098 psi
        assertEquals(37.71, TpmsUnitMigrator.migrateToPsi(2.6f)!!.toDouble(), 0.01)
        // 2.48 bar ≈ 36.0 psi
        assertEquals(36.0, TpmsUnitMigrator.migrateToPsi(2.48f)!!.toDouble(), 0.05)
        // 3.0 bar = 43.51 psi
        assertEquals(43.5, TpmsUnitMigrator.migrateToPsi(3.0f)!!.toDouble(), 0.05)
    }

    @Test
    fun psiStoredValuesAreKeptWithinRange() {
        assertEquals(42.0f, TpmsUnitMigrator.migrateToPsi(42.0f)!!, 0.001f)
        assertEquals(36.0f, TpmsUnitMigrator.migrateToPsi(36.0f)!!, 0.001f)
        assertEquals(60.0f, TpmsUnitMigrator.migrateToPsi(75.0f)!!, 0.001f)
        assertEquals(20.0f, TpmsUnitMigrator.migrateToPsi(15.0f)!!, 0.001f)
    }

    @Test
    fun invalidOrMissingValuesBecomeNull() {
        assertNull(TpmsUnitMigrator.migrateToPsi(null))
        assertNull(TpmsUnitMigrator.migrateToPsi(0f))
        assertNull(TpmsUnitMigrator.migrateToPsi(-2f))
        assertNull(TpmsUnitMigrator.migrateToPsi(Float.NaN))
        assertFalse(TpmsUnitMigrator.looksLikeBar(null))
        assertFalse(TpmsUnitMigrator.looksLikeBar(Float.NaN))
    }

    @Test
    fun defaultThresholdIs36PsiAndConversionConstantMatchesBrief() {
        assertEquals(36.0f, TpmsUnitMigrator.DEFAULT_MIN_PSI, 0.001f)
        assertEquals(36.0, TeslaAlertEvaluator.DEFAULT_TPMS_MIN_PSI, 0.001)
        assertEquals(14.5037738, TpmsUnitMigrator.PSI_PER_BAR, 1e-7)
        assertEquals(TpmsUnitMigrator.PSI_PER_BAR, TeslaDataParser.PSI_PER_BAR, 1e-12)
    }

    @Test
    fun formatsTirePsiAsWholeOrOneDecimal() {
        assertEquals("42 psi", TpmsUnitMigrator.formatTirePsi(42.0))
        assertEquals("42 psi", TpmsUnitMigrator.formatTirePsi(41.98))
        assertEquals("41.5 psi", TpmsUnitMigrator.formatTirePsi(41.5))
        assertEquals("42.1 psi", TpmsUnitMigrator.formatTirePsi(42.06))
        assertEquals("-", TpmsUnitMigrator.formatTirePsi(Double.NaN))
    }
}

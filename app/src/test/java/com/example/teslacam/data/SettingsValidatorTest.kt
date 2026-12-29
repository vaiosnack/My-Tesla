package com.example.teslacam.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsValidatorTest {

    private fun validInput() = SettingsValidator.SettingsInput(
        newsCountText = "3",
        economyNewsCountText = "4",
        iceThresholdText = "3.0",
        tpmsPsiText = "36",
        chargeThresholdText = "30"
    )

    @Test
    fun `valid settings are accepted`() {
        val result = SettingsValidator.validateSettings(validInput())
        assertTrue(result.isValid)
        val values = result.values!!
        assertEquals(3, values.newsBriefingCount)
        assertEquals(4, values.economyBriefingCount)
        assertEquals(3.0f, values.iceWarningThresholdC, 0.001f)
        assertEquals(36f, values.tpmsMinPsi, 0.001f)
        assertEquals(30, values.chargeAlertThresholdPercent)
    }

    @Test
    fun `comma decimal and negative ice threshold accepted`() {
        val input = validInput().copy(iceThresholdText = "-2,5", tpmsPsiText = "41,5")
        val result = SettingsValidator.validateSettings(input)
        assertTrue(result.isValid)
        assertEquals(-2.5f, result.values!!.iceWarningThresholdC, 0.001f)
        assertEquals(41.5f, result.values!!.tpmsMinPsi, 0.001f)
    }

    @Test
    fun `news counts must be 1 to 10`() {
        assertEquals(setOf(SettingsValidator.Field.NEWS_COUNT), SettingsValidator.validateSettings(validInput().copy(newsCountText = "0")).errors)
        assertEquals(setOf(SettingsValidator.Field.NEWS_COUNT), SettingsValidator.validateSettings(validInput().copy(newsCountText = "11")).errors)
        assertEquals(setOf(SettingsValidator.Field.NEWS_COUNT), SettingsValidator.validateSettings(validInput().copy(newsCountText = "abc")).errors)
        assertEquals(setOf(SettingsValidator.Field.ECONOMY_NEWS_COUNT), SettingsValidator.validateSettings(validInput().copy(economyNewsCountText = "")).errors)
    }

    @Test
    fun `ice threshold range -20 to 10`() {
        assertTrue(SettingsValidator.validateSettings(validInput().copy(iceThresholdText = "-20")).isValid)
        assertTrue(SettingsValidator.validateSettings(validInput().copy(iceThresholdText = "10")).isValid)
        assertEquals(setOf(SettingsValidator.Field.ICE_THRESHOLD), SettingsValidator.validateSettings(validInput().copy(iceThresholdText = "10.1")).errors)
        assertEquals(setOf(SettingsValidator.Field.ICE_THRESHOLD), SettingsValidator.validateSettings(validInput().copy(iceThresholdText = "-20.1")).errors)
        assertEquals(setOf(SettingsValidator.Field.ICE_THRESHOLD), SettingsValidator.validateSettings(validInput().copy(iceThresholdText = "NaN")).errors)
    }

    @Test
    fun `tpms psi range 20 to 60`() {
        assertTrue(SettingsValidator.validateSettings(validInput().copy(tpmsPsiText = "20")).isValid)
        assertTrue(SettingsValidator.validateSettings(validInput().copy(tpmsPsiText = "60")).isValid)
        assertEquals(setOf(SettingsValidator.Field.TPMS_PSI), SettingsValidator.validateSettings(validInput().copy(tpmsPsiText = "19.9")).errors)
        assertEquals(setOf(SettingsValidator.Field.TPMS_PSI), SettingsValidator.validateSettings(validInput().copy(tpmsPsiText = "61")).errors)
    }

    @Test
    fun `charge threshold 1 to 99`() {
        assertTrue(SettingsValidator.validateSettings(validInput().copy(chargeThresholdText = "1")).isValid)
        assertTrue(SettingsValidator.validateSettings(validInput().copy(chargeThresholdText = "99")).isValid)
        assertEquals(setOf(SettingsValidator.Field.CHARGE_THRESHOLD), SettingsValidator.validateSettings(validInput().copy(chargeThresholdText = "0")).errors)
        assertEquals(setOf(SettingsValidator.Field.CHARGE_THRESHOLD), SettingsValidator.validateSettings(validInput().copy(chargeThresholdText = "100")).errors)
    }

    @Test
    fun `all invalid fields reported together and values null`() {
        val input = SettingsValidator.SettingsInput("0", "x", "99", "-5", "100")
        val result = SettingsValidator.validateSettings(input)
        assertFalse(result.isValid)
        assertNull(result.values)
        assertEquals(5, result.errors.size)
    }

    // ---------------------------------------------------------------------
    // 테슬라 API 설정 검증
    // ---------------------------------------------------------------------

    private fun apiInput() = SettingsValidator.ApiConfigInput(
        clientId = "client-id",
        clientSecretInput = "secret",
        hasStoredClientSecret = false,
        refreshTokenInput = "refresh",
        hasStoredRefreshToken = false,
        proxyUrl = ""
    )

    @Test
    fun `valid api config accepted`() {
        val result = SettingsValidator.validateApiConfig(apiInput())
        assertTrue(result.isValid)
        assertEquals("client-id", result.values!!.clientId)
        assertEquals("secret", result.values!!.clientSecretInput)
    }

    @Test
    fun `stored secrets do not need to be re-entered`() {
        val result = SettingsValidator.validateApiConfig(
            apiInput().copy(clientSecretInput = "", hasStoredClientSecret = true, refreshTokenInput = "", hasStoredRefreshToken = true)
        )
        assertTrue(result.isValid)
        assertEquals("", result.values!!.clientSecretInput)
    }

    @Test
    fun `missing client id secret and refresh token reported`() {
        val result = SettingsValidator.validateApiConfig(apiInput().copy(clientId = " ", clientSecretInput = "", refreshTokenInput = ""))
        assertFalse(result.isValid)
        assertNull(result.values)
        assertEquals(
            setOf(SettingsValidator.ApiField.CLIENT_ID, SettingsValidator.ApiField.CLIENT_SECRET, SettingsValidator.ApiField.REFRESH_TOKEN),
            result.apiErrors
        )
    }

    @Test
    fun `proxy url must be https`() {
        val bad = SettingsValidator.validateApiConfig(apiInput().copy(proxyUrl = "http://proxy.example.com"))
        assertFalse(bad.isValid)
        assertEquals(setOf(SettingsValidator.ApiField.PROXY_URL), bad.apiErrors)

        val good = SettingsValidator.validateApiConfig(apiInput().copy(proxyUrl = "https://proxy.example.com"))
        assertTrue(good.isValid)
        assertNotNull(good.values)
    }
}

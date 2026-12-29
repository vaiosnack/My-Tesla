package com.example.teslacam.tesla

import com.example.teslacam.data.SettingsValidator
import com.example.teslacam.tesla.vcp.VcpKeyError
import com.example.teslacam.tesla.vcp.VcpTestVectors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeslaApiConfigTest {

    private val saved = TeslaApiConfig(
        regionKey = "na",
        clientId = "client-1",
        vinInput = "VIN123",
        proxyUrl = "https://proxy.example.com",
        hasClientSecret = true,
        hasRefreshToken = true,
        connectionVerified = true
    )

    private fun draft(
        regionKey: String = "na",
        clientId: String? = "client-1",
        clientSecretInput: String? = "",
        refreshTokenInput: String? = "",
        vinInput: String? = "VIN123",
        proxyUrl: String? = "https://proxy.example.com",
        privateKeyPemInput: String? = null
    ) = TeslaApiDraft(regionKey, clientId, clientSecretInput, refreshTokenInput, vinInput, proxyUrl, privateKeyPemInput)

    @Test
    fun `status reflects stored and verified state`() {
        assertEquals(ApiStatus.UNSET, TeslaApiConfig().status)
        assertEquals(ApiStatus.UNSET, saved.copy(hasClientSecret = false).status)
        assertEquals(ApiStatus.STORED, saved.copy(connectionVerified = false).status)
        assertEquals(ApiStatus.CONNECTED, saved.status)
        assertTrue(saved.hasStoredCredentials)
    }

    @Test
    fun `partial save with blank secrets keeps stored secrets and never overwrites them`() {
        val result = saved.save(draft(clientSecretInput = "", refreshTokenInput = "", proxyUrl = "https://new-proxy.example.com"))
        assertTrue(result.isValid)
        assertNull(result.clientSecretToStore)
        assertNull(result.refreshTokenToStore)
        assertTrue(result.config.hasClientSecret)
        assertTrue(result.config.hasRefreshToken)
        assertEquals("https://new-proxy.example.com", result.config.proxyUrl)
        assertEquals("client-1", result.config.clientId)
        // 인증 정보가 그대로면 연결 확인 상태 유지
        assertTrue(result.config.connectionVerified)
        assertEquals(ApiStatus.CONNECTED, result.config.status)
    }

    @Test
    fun `whitespace-only secret input is treated as unchanged`() {
        val result = saved.save(draft(clientSecretInput = "   ", refreshTokenInput = "\n"))
        assertTrue(result.isValid)
        assertNull(result.clientSecretToStore)
        assertNull(result.refreshTokenToStore)
        assertEquals(ApiStatus.CONNECTED, result.config.status)
    }

    @Test
    fun `typing a new secret returns it for storage and marks it stored`() {
        val result = saved.save(draft(clientSecretInput = " new-secret ", refreshTokenInput = "new-refresh"))
        assertTrue(result.isValid)
        assertEquals("new-secret", result.clientSecretToStore)
        assertEquals("new-refresh", result.refreshTokenToStore)
        assertTrue(result.config.hasClientSecret)
        assertTrue(result.config.hasRefreshToken)
        // 인증 정보가 바뀌면 연결 확인 상태 초기화
        assertFalse(result.config.connectionVerified)
        assertEquals(ApiStatus.STORED, result.config.status)
    }

    @Test
    fun `changing only client id resets verification but keeps secrets`() {
        val result = saved.save(draft(clientId = "client-2"))
        assertTrue(result.isValid)
        assertEquals("client-2", result.config.clientId)
        assertTrue(result.config.hasClientSecret)
        assertTrue(result.config.hasRefreshToken)
        assertFalse(result.config.connectionVerified)
        assertNull(result.clientSecretToStore)
    }

    @Test
    fun `initial save stores both secrets and reports stored not connected`() {
        val empty = TeslaApiConfig()
        val result = empty.save(
            draft(
                clientId = "client-1",
                clientSecretInput = "secret",
                refreshTokenInput = "refresh",
                vinInput = " 5YJ3E1EA7KF123456 ",
                proxyUrl = " https://proxy.example.com "
            )
        )
        assertTrue(result.isValid)
        assertEquals("secret", result.clientSecretToStore)
        assertEquals("refresh", result.refreshTokenToStore)
        assertTrue(result.config.hasStoredCredentials)
        assertFalse(result.config.connectionVerified)
        assertEquals(ApiStatus.STORED, result.config.status)
        assertEquals("5YJ3E1EA7KF123456", result.config.vinInput)
        assertEquals("https://proxy.example.com", result.config.proxyUrl)
    }

    @Test
    fun `missing required values returns validation errors and keeps config untouched`() {
        val empty = TeslaApiConfig()
        val result = empty.save(draft(clientId = " ", clientSecretInput = "", refreshTokenInput = "", vinInput = "VIN"))
        assertFalse(result.isValid)
        assertEquals(
            setOf(SettingsValidator.ApiField.CLIENT_ID, SettingsValidator.ApiField.CLIENT_SECRET, SettingsValidator.ApiField.REFRESH_TOKEN),
            result.errors
        )
        assertNull(result.clientSecretToStore)
        assertNull(result.refreshTokenToStore)
        assertEquals(empty, result.config)
    }

    @Test
    fun `non https proxy is rejected`() {
        val result = saved.save(draft(proxyUrl = "http://proxy.example.com"))
        assertFalse(result.isValid)
        assertEquals(setOf(SettingsValidator.ApiField.PROXY_URL), result.errors)
        assertNull(result.clientSecretToStore)
    }

    @Test
    fun `region and vin and proxy persist through save`() {
        val result = saved.save(
            draft(
                regionKey = "eu",
                clientId = "client-1",
                vinInput = "5YJ3E1EA7KF654321",
                proxyUrl = ""
            )
        )
        assertTrue(result.isValid)
        assertEquals("eu", result.config.regionKey)
        assertEquals("5YJ3E1EA7KF654321", result.config.vinInput)
        assertEquals("", result.config.proxyUrl)
        // 리전이 바뀌면 인증 정보가 바뀐 것으로 보고 다시 연결 테스트 전 상태가 된다.
        assertEquals(ApiStatus.STORED, result.config.status)
    }

    @Test
    fun `withConnectionVerified toggles status`() {
        val unverified = saved.copy(connectionVerified = false)
        assertEquals(ApiStatus.STORED, unverified.status)
        assertEquals(ApiStatus.CONNECTED, unverified.withConnectionVerified(true).status)
        assertEquals(ApiStatus.STORED, saved.withConnectionVerified(false).status)
    }
    // ------------------------------------------------------------------
    // v1.2.0: 가상 키 개인키(PEM) 비파괴 저장·상태
    // ------------------------------------------------------------------

    @Test
    fun `saving a valid pem stores it and marks direct signing ready`() {
        val empty = TeslaApiConfig()
        val result = empty.save(
            draft(
                clientId = "client-1",
                clientSecretInput = "secret",
                refreshTokenInput = "refresh",
                vinInput = "VIN123",
                proxyUrl = "",
                privateKeyPemInput = VcpTestVectors.SEC1_PEM
            )
        )
        assertTrue(result.isValid)
        assertEquals(VcpTestVectors.SEC1_PEM.trim(), result.privateKeyPemToStore)
        assertNull(result.privateKeyError)
        assertTrue(result.config.hasPrivateKeyPem)
        assertEquals(SigningStatus.DIRECT, result.config.signingStatus)
    }

    @Test
    fun `PKCS8 pem is also accepted`() {
        val empty = TeslaApiConfig()
        val result = empty.save(
            draft(
                clientId = "client-1",
                clientSecretInput = "secret",
                refreshTokenInput = "refresh",
                vinInput = "VIN123",
                proxyUrl = "",
                privateKeyPemInput = VcpTestVectors.PKCS8_PEM
            )
        )
        assertTrue(result.isValid)
        assertEquals(VcpTestVectors.PKCS8_PEM.trim(), result.privateKeyPemToStore)
        assertTrue(result.config.hasPrivateKeyPem)
        assertEquals(SigningStatus.DIRECT, result.config.signingStatus)
    }

    @Test
    fun `blank pem keeps the stored key and never returns it for overwrite`() {
        val withPem = saved.copy(proxyUrl = "", hasPrivateKeyPem = true)
        val result = withPem.save(draft(clientId = "client-1", proxyUrl = ""))
        assertTrue(result.isValid)
        assertNull(result.privateKeyPemToStore)
        assertNull(result.privateKeyError)
        assertTrue(result.config.hasPrivateKeyPem)
        assertEquals(SigningStatus.DIRECT, result.config.signingStatus)
        // 인증 정보가 그대로면 연결 확인 상태 유지
        assertTrue(result.config.connectionVerified)
    }

    @Test
    fun `proxy url takes priority over pem in the signing status`() {
        val withBoth = saved.copy(proxyUrl = "https://proxy.example.com", hasPrivateKeyPem = true)
        assertEquals(SigningStatus.PROXY, withBoth.signingStatus)
        assertEquals(SigningStatus.PROXY, saved.signingStatus)
        assertEquals(SigningStatus.NONE, saved.copy(proxyUrl = "", hasPrivateKeyPem = false).signingStatus)
        assertEquals(SigningStatus.DIRECT, saved.copy(proxyUrl = "", hasPrivateKeyPem = true).signingStatus)
    }

    @Test
    fun `invalid pem is rejected without changing anything`() {
        val result = saved.save(draft(privateKeyPemInput = "not a pem"))
        assertFalse(result.isValid)
        assertTrue(SettingsValidator.ApiField.PRIVATE_KEY_PEM in result.errors)
        assertEquals(VcpKeyError.NOT_PEM, result.privateKeyError)
        assertNull(result.privateKeyPemToStore)
        assertEquals(saved, result.config)
    }

    @Test
    fun `saving other fields with an invalid pem keeps existing config untouched`() {
        val withPem = saved.copy(hasPrivateKeyPem = true)
        val result = withPem.save(draft(proxyUrl = "https://new-proxy.example.com", privateKeyPemInput = "junk"))
        assertFalse(result.isValid)
        assertEquals(VcpKeyError.NOT_PEM, result.privateKeyError)
        assertEquals(withPem, result.config)
        assertTrue(result.config.hasPrivateKeyPem)
    }

    @Test
    fun `repasting a valid pem replaces it and keeps connection verified`() {
        val withPem = saved.copy(proxyUrl = "", hasPrivateKeyPem = true)
        val result = withPem.save(draft(privateKeyPemInput = VcpTestVectors.PKCS8_PEM))
        assertTrue(result.isValid)
        assertEquals(VcpTestVectors.PKCS8_PEM.trim(), result.privateKeyPemToStore)
        assertTrue(result.config.hasPrivateKeyPem)
        assertTrue(result.config.connectionVerified)
    }
}

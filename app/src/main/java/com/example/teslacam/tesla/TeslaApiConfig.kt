package com.example.teslacam.tesla

import com.example.teslacam.data.SettingsValidator
import com.example.teslacam.tesla.vcp.VcpKeyError
import com.example.teslacam.tesla.vcp.VcpKeyParseResult
import com.example.teslacam.tesla.vcp.VcpKeyParser

/**
 * 테슬라 API 설정 팝업이 다루는 값(순수 Kotlin, JVM 단위 테스트 대상).
 *
 * 비밀값(Client Secret · Refresh Token · 가상 키 개인키 PEM)은 평문으로 들고 다니지 않고
 * "저장돼 있는지" 여부만 안다.
 * 팝업에서 다른 칸(Client ID · VIN · 프록시 등)만 고치고 저장해도 저장된 비밀값을 덮어쓰지 않는다.
 */
data class TeslaApiConfig(
    val regionKey: String = TeslaRegion.NORTH_AMERICA.key,
    val clientId: String = "",
    val vinInput: String = "",
    val proxyUrl: String = "",
    val hasClientSecret: Boolean = false,
    val hasRefreshToken: Boolean = false,
    val connectionVerified: Boolean = false,
    /** v1.2.0: 가상 키 개인키(PEM)가 암호화 저장돼 있는지. */
    val hasPrivateKeyPem: Boolean = false
) {
    /** Client ID·Client Secret·Refresh Token이 모두 저장돼 있는지. */
    val hasStoredCredentials: Boolean
        get() = clientId.isNotBlank() && hasClientSecret && hasRefreshToken

    /** 팝업 상단 상태 배지. */
    val status: ApiStatus
        get() = when {
            !hasStoredCredentials -> ApiStatus.UNSET
            connectionVerified -> ApiStatus.CONNECTED
            else -> ApiStatus.STORED
        }

    /**
     * 서명 명령(트렁크·프렁크·도어) 전송 방식 안내.
     * 실제 우선순위와 같다: 프록시 URL이 있으면 프록시, 없으면 저장된 PEM으로 직접 서명.
     */
    val signingStatus: SigningStatus
        get() = when {
            proxyUrl.isNotBlank() -> SigningStatus.PROXY
            hasPrivateKeyPem -> SigningStatus.DIRECT
            else -> SigningStatus.NONE
        }

    /**
     * 팝업 입력값을 검증하고 저장 계획을 만든다.
     *
     * - 빈 비밀값 입력은 "기존 값 유지"로 해석한다([clientSecretToStore] · [refreshTokenToStore] ·
     *   [privateKeyPemToStore]가 null). 새 값이 입력된 경우에만 저장할 값을 돌려준다.
     * - 새 PEM은 EC P-256 개인키(PKCS#8/SEC1)로 해석되는지 여기서 검증한다. 실패하면 아무것도 바꾸지 않는다.
     * - 인증 정보(리전 · Client ID · Secret · Refresh Token)가 바뀌면 연결 확인 상태를 초기화한다.
     *   VIN·프록시·PEM만 바뀐 경우에는 이전 연결 확인 상태를 유지한다.
     */
    fun save(draft: TeslaApiDraft): TeslaApiSaveResult {
        val validation = SettingsValidator.validateApiConfig(
            SettingsValidator.ApiConfigInput(
                clientId = draft.clientId,
                clientSecretInput = draft.clientSecretInput,
                hasStoredClientSecret = hasClientSecret,
                refreshTokenInput = draft.refreshTokenInput,
                hasStoredRefreshToken = hasRefreshToken,
                proxyUrl = draft.proxyUrl
            )
        )
        val values = validation.values
        if (!validation.isValid || values == null) {
            return TeslaApiSaveResult(this, null, null, validation.apiErrors)
        }

        val pemInput = draft.privateKeyPemInput?.trim().orEmpty()
        var newPem: String? = null
        if (pemInput.isNotEmpty()) {
            when (val parsed = VcpKeyParser.parsePem(pemInput)) {
                is VcpKeyParseResult.Success -> newPem = pemInput
                is VcpKeyParseResult.Failure -> return TeslaApiSaveResult(
                    config = this,
                    clientSecretToStore = null,
                    refreshTokenToStore = null,
                    errors = validation.apiErrors + SettingsValidator.ApiField.PRIVATE_KEY_PEM,
                    privateKeyError = parsed.error
                )
            }
        }

        val newRegionKey = TeslaRegion.fromKey(draft.regionKey).key
        val newClientSecret = values.clientSecretInput.takeIf { it.isNotEmpty() }
        val newRefreshToken = values.refreshTokenInput.takeIf { it.isNotEmpty() }
        val authChanged = newRegionKey != regionKey ||
            values.clientId != clientId ||
            newClientSecret != null ||
            newRefreshToken != null

        val updated = copy(
            regionKey = newRegionKey,
            clientId = values.clientId,
            vinInput = draft.vinInput?.trim().orEmpty(),
            proxyUrl = values.proxyUrl,
            hasClientSecret = hasClientSecret || newClientSecret != null,
            hasRefreshToken = hasRefreshToken || newRefreshToken != null,
            connectionVerified = if (authChanged) false else connectionVerified,
            hasPrivateKeyPem = hasPrivateKeyPem || newPem != null
        )
        return TeslaApiSaveResult(
            config = updated,
            clientSecretToStore = newClientSecret,
            refreshTokenToStore = newRefreshToken,
            errors = emptySet(),
            privateKeyPemToStore = newPem
        )
    }

    /** 연결 테스트 결과를 반영한 복사본. */
    fun withConnectionVerified(verified: Boolean): TeslaApiConfig = copy(connectionVerified = verified)
}

enum class ApiStatus { UNSET, STORED, CONNECTED, ERROR }

/** 서명 명령 전송 방식(팝업의 상태 안내용). */
enum class SigningStatus { DIRECT, PROXY, NONE }

/** 팝업 입력칸의 현재 문자열 묶음. */
data class TeslaApiDraft(
    val regionKey: String,
    val clientId: String?,
    val clientSecretInput: String?,
    val refreshTokenInput: String?,
    val vinInput: String?,
    val proxyUrl: String?,
    /** v1.2.0: 새로 입력·선택한 가상 키 개인키 PEM(비어 있으면 기존 값 유지). */
    val privateKeyPemInput: String? = null
)

data class TeslaApiSaveResult(
    val config: TeslaApiConfig,
    val clientSecretToStore: String?,
    val refreshTokenToStore: String?,
    val errors: Set<SettingsValidator.ApiField>,
    /** v1.2.0: 새로 저장할 가상 키 개인키 PEM(없으면 기존 값 유지). */
    val privateKeyPemToStore: String? = null,
    /** v1.2.0: 입력한 PEM이 올바르지 않을 때의 이유. */
    val privateKeyError: VcpKeyError? = null
) {
    val isValid: Boolean get() = errors.isEmpty()
}

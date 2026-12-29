package com.example.teslacam.tesla

import com.example.teslacam.data.SettingsValidator

/**
 * 테슬라 API 설정 팝업이 다루는 값(순수 Kotlin, JVM 단위 테스트 대상).
 *
 * 비밀값(Client Secret · Refresh Token)은 평문으로 들고 다니지 않고 "저장돼 있는지" 여부만 안다.
 * 팝업에서 다른 칸(Client ID · VIN · 프록시 등)만 고치고 저장해도 저장된 비밀값을 덮어쓰지 않는다.
 */
data class TeslaApiConfig(
    val regionKey: String = TeslaRegion.NORTH_AMERICA.key,
    val clientId: String = "",
    val vinInput: String = "",
    val proxyUrl: String = "",
    val hasClientSecret: Boolean = false,
    val hasRefreshToken: Boolean = false,
    val connectionVerified: Boolean = false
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
     * 팝업 입력값을 검증하고 저장 계획을 만든다.
     *
     * - 빈 비밀값 입력은 "기존 값 유지"로 해석한다([clientSecretToStore] · [refreshTokenToStore]가 null).
     *   새 비밀값이 입력된 경우에만 저장할 값을 돌려준다.
     * - 인증 정보(리전 · Client ID · Secret · Refresh Token)가 바뀌면 연결 확인 상태를 초기화한다.
     *   VIN·프록시만 바뀐 경우에는 이전 연결 확인 상태를 유지한다.
     * - 검증 실패 시에는 아무것도 바꾸지 않고 오류만 돌려준다.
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
            connectionVerified = if (authChanged) false else connectionVerified
        )
        return TeslaApiSaveResult(
            config = updated,
            clientSecretToStore = newClientSecret,
            refreshTokenToStore = newRefreshToken,
            errors = emptySet()
        )
    }

    /** 연결 테스트 결과를 반영한 복사본. */
    fun withConnectionVerified(verified: Boolean): TeslaApiConfig = copy(connectionVerified = verified)
}

enum class ApiStatus { UNSET, STORED, CONNECTED, ERROR }

/** 팝업 입력칸의 현재 문자열 묶음. */
data class TeslaApiDraft(
    val regionKey: String,
    val clientId: String?,
    val clientSecretInput: String?,
    val refreshTokenInput: String?,
    val vinInput: String?,
    val proxyUrl: String?
)

data class TeslaApiSaveResult(
    val config: TeslaApiConfig,
    val clientSecretToStore: String?,
    val refreshTokenToStore: String?,
    val errors: Set<SettingsValidator.ApiField>
) {
    val isValid: Boolean get() = errors.isEmpty()
}

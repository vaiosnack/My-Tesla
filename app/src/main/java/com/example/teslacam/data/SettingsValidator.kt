package com.example.teslacam.data

/**
 * 설정 화면 「저장」과 테슬라 API 설정 팝업의 입력 검증(순수 Kotlin, JVM 단위 테스트 대상).
 */
object SettingsValidator {

    enum class Field {
        NEWS_COUNT,
        ECONOMY_NEWS_COUNT,
        ICE_THRESHOLD,
        TPMS_PSI,
        CHARGE_THRESHOLD
    }

    data class SettingsInput(
        val newsCountText: String?,
        val economyNewsCountText: String?,
        val iceThresholdText: String?,
        val tpmsPsiText: String?,
        val chargeThresholdText: String?
    )

    data class SettingsValues(
        val newsBriefingCount: Int,
        val economyBriefingCount: Int,
        val iceWarningThresholdC: Float,
        val tpmsMinPsi: Float,
        val chargeAlertThresholdPercent: Int
    )

    data class Result<T>(val values: T?, val errors: Set<Field>) {
        val isValid: Boolean get() = errors.isEmpty() && values != null
    }

    fun validateSettings(input: SettingsInput): Result<SettingsValues> {
        val errors = LinkedHashSet<Field>()

        val newsCount = input.newsCountText?.trim()?.toIntOrNull()
        if (newsCount == null || newsCount !in AppPreferences.MIN_NEWS_COUNT..AppPreferences.MAX_NEWS_COUNT) {
            errors += Field.NEWS_COUNT
        }
        val economyCount = input.economyNewsCountText?.trim()?.toIntOrNull()
        if (economyCount == null || economyCount !in AppPreferences.MIN_NEWS_COUNT..AppPreferences.MAX_NEWS_COUNT) {
            errors += Field.ECONOMY_NEWS_COUNT
        }
        val ice = parseDecimal(input.iceThresholdText)
        if (ice == null || ice < AppPreferences.MIN_ICE_WARNING_THRESHOLD_C ||
            ice > AppPreferences.MAX_ICE_WARNING_THRESHOLD_C
        ) {
            errors += Field.ICE_THRESHOLD
        }
        val tpms = parseDecimal(input.tpmsPsiText)
        if (tpms == null || tpms < AppPreferences.TESLA_TPMS_MIN_PSI_FLOOR ||
            tpms > AppPreferences.TESLA_TPMS_MIN_PSI_CEIL
        ) {
            errors += Field.TPMS_PSI
        }
        val charge = input.chargeThresholdText?.trim()?.toIntOrNull()
        if (charge == null || charge !in 1..99) {
            errors += Field.CHARGE_THRESHOLD
        }

        if (errors.isNotEmpty()) return Result(null, errors)
        return Result(
            SettingsValues(
                newsBriefingCount = newsCount!!,
                economyBriefingCount = economyCount!!,
                iceWarningThresholdC = ice!!.toFloat(),
                tpmsMinPsi = tpms!!.toFloat(),
                chargeAlertThresholdPercent = charge!!
            ),
            emptySet()
        )
    }

    enum class ApiField { CLIENT_ID, CLIENT_SECRET, REFRESH_TOKEN, PROXY_URL, PRIVATE_KEY_PEM }

    data class ApiConfigInput(
        val clientId: String?,
        val clientSecretInput: String?,
        val hasStoredClientSecret: Boolean,
        val refreshTokenInput: String?,
        val hasStoredRefreshToken: Boolean,
        val proxyUrl: String?
    )

    data class ApiConfigValues(
        val clientId: String,
        val clientSecretInput: String,
        val refreshTokenInput: String,
        val proxyUrl: String
    )

    fun validateApiConfig(input: ApiConfigInput): ApiConfigResult {
        val clientId = input.clientId?.trim().orEmpty()
        val secret = input.clientSecretInput?.trim().orEmpty()
        val refresh = input.refreshTokenInput?.trim().orEmpty()
        val proxy = input.proxyUrl?.trim().orEmpty()

        val apiErrors = LinkedHashSet<ApiField>()
        if (clientId.isEmpty()) apiErrors += ApiField.CLIENT_ID
        if (secret.isEmpty() && !input.hasStoredClientSecret) apiErrors += ApiField.CLIENT_SECRET
        if (refresh.isEmpty() && !input.hasStoredRefreshToken) apiErrors += ApiField.REFRESH_TOKEN
        if (proxy.isNotEmpty() && !proxy.startsWith("https://", ignoreCase = true)) apiErrors += ApiField.PROXY_URL

        val values = if (apiErrors.isEmpty()) ApiConfigValues(clientId, secret, refresh, proxy) else null
        return ApiConfigResult(values, apiErrors)
    }

    data class ApiConfigResult(
        val values: ApiConfigValues?,
        val apiErrors: Set<ApiField>
    ) {
        val isValid: Boolean get() = apiErrors.isEmpty() && values != null
    }

    private fun parseDecimal(raw: String?): Double? =
        raw?.trim()?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it.isFinite() }
}

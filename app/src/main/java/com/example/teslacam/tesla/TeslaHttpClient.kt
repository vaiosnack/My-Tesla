package com.example.teslacam.tesla

import com.example.teslacam.tesla.vcp.VcpHttpResponse
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64
import java.util.Locale

/** Tesla Fleet API 호출 실패를 나타내는 예외. 비밀값은 메시지에 넣지 않는다. */
class TeslaApiException(
    message: String,
    val httpCode: Int = 0,
    val errorCode: String? = null
) : Exception(message)

/** 차량 명령 호출 결과. 서명 명령 필요 여부를 별도로 구분한다. */
data class TeslaCommandOutcome(
    val success: Boolean,
    val reason: String? = null,
    val signedCommandRequired: Boolean = false,
    val httpCode: Int = 200,
    val asleep: Boolean = false
)

/**
 * Tesla Fleet API HTTP 클라이언트 (HttpURLConnection + org.json).
 *
 * - OAuth 토큰 갱신: `POST https://fleet-auth.prd.vn.cloud.tesla.com/oauth2/v3/token`
 * - 차량·상태 조회: `GET {base}/api/1/vehicles`, `GET {base}/api/1/vehicles/{id}/vehicle_data`
 * - 깨우기: `POST {base}/api/1/vehicles/{id}/wake_up`
 * - 차량 명령: `POST {base}/api/1/vehicles/{vin}/command/{command}` — 파라미터는 JSON 본문
 *   (Fleet API 규약: `Content-Type: application/json`, POST 파라미터는 JSON 객체 본문)
 *
 * `base`는 리전 URL 또는 사용자가 설정한 차량 명령 프록시 Base URL(https)이다.
 */
class TeslaHttpClient(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 15_000
) {

    private data class HttpResponse(val code: Int, val body: String)

    // ---------------------------------------------------------------------
    // OAuth
    // ---------------------------------------------------------------------

    fun fetchToken(clientId: String, clientSecret: String, refreshToken: String): TeslaTokenResponse {
        val form = "grant_type=refresh_token" +
            "&client_id=" + URLEncoder.encode(clientId, "UTF-8") +
            "&client_secret=" + URLEncoder.encode(clientSecret, "UTF-8") +
            "&refresh_token=" + URLEncoder.encode(refreshToken, "UTF-8")
        val response = execute(
            method = "POST",
            url = TOKEN_URL,
            headers = mapOf(
                "Content-Type" to "application/x-www-form-urlencoded",
                "Accept" to "application/json"
            ),
            body = form.toByteArray(Charsets.UTF_8)
        )
        if (response.code !in 200..299) {
            val errorCode = TeslaDataParser.extractErrorMessage(response.body)
            throw TeslaApiException(
                message = describeTokenError(response.code, errorCode),
                httpCode = response.code,
                errorCode = errorCode
            )
        }
        return TeslaDataParser.parseTokenResponse(response.body)
            ?: throw TeslaApiException("토큰 갱신 응답을 해석하지 못했습니다.", response.code)
    }

    private fun describeTokenError(httpCode: Int, errorCode: String?): String {
        val lower = errorCode.orEmpty().lowercase(Locale.ROOT)
        return when {
            lower.contains("invalid_grant") ->
                "토큰 갱신 실패(HTTP $httpCode): refresh_token이 이미 사용되었거나 만료·철회되었습니다. " +
                    "refresh_token은 갱신마다 1회용으로 회전하므로 별도 OAuth로 새 토큰을 발급해 입력해 주세요."
            lower.contains("unauthorized_client") || lower.contains("invalid_client") ->
                "토큰 갱신 실패(HTTP $httpCode): Client ID/Client Secret이 올바르지 않거나 권한이 없습니다."
            else -> "토큰 갱신 실패(HTTP $httpCode)" + (errorCode?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "")
        }
    }

    // ---------------------------------------------------------------------
    // 차량 조회·상태
    // ---------------------------------------------------------------------

    fun getVehicles(baseUrl: String, accessToken: String): List<TeslaVehicleSummary> {
        val response = execute(
            method = "GET",
            url = "${baseUrl.trimEnd('/')}/api/1/vehicles",
            headers = authHeaders(accessToken),
            body = null
        )
        ensureSuccess(response, "차량 목록 조회")
        return TeslaDataParser.parseVehiclesResponse(response.body)
    }

    /**
     * `vehicle_data` 조회. 기본 엔드포인트에 `drive_state`까지 요청하고, 토큰에 `vehicle_location` 스코프가 없어
     * HTTP 403이 오면 위치 의존 섹션을 뺀 `charge_state;climate_state;vehicle_state`로 자동 재시도한다.
     */
    fun getVehicleData(baseUrl: String, accessToken: String, vehicleId: Long): TeslaVehicleData {
        val response = fetchVehicleDataResponse(baseUrl, accessToken, vehicleId)
        if (TeslaDataParser.isAsleepResponse(response.code, response.body)) {
            throw TeslaApiException("차량이 절전 상태이거나 응답하지 않습니다(HTTP ${response.code}).", response.code, "asleep")
        }
        ensureSuccess(response, "차량 상태 조회")
        return TeslaDataParser.parseVehicleDataResponse(response.body, System.currentTimeMillis())
            ?: throw TeslaApiException("차량 상태 응답을 해석하지 못했습니다.", response.code)
    }

    private fun fetchVehicleDataResponse(baseUrl: String, accessToken: String, vehicleId: Long): HttpResponse {
        val result = TeslaVehicleDataRequest.execute { endpoints ->
            val response = execute(
                method = "GET",
                url = TeslaEndpoints.vehicleDataUrl(baseUrl, vehicleId, endpoints),
                headers = authHeaders(accessToken),
                body = null
            )
            TeslaHttpResult(response.code, response.body)
        }
        return HttpResponse(result.code, result.body)
    }

    fun wakeUp(baseUrl: String, accessToken: String, vehicleId: Long): String {
        val response = execute(
            method = "POST",
            url = "${baseUrl.trimEnd('/')}/api/1/vehicles/$vehicleId/wake_up",
            headers = authHeaders(accessToken) + ("Content-Type" to "application/json"),
            body = "{}".toByteArray(Charsets.UTF_8)
        )
        if (TeslaDataParser.isAsleepResponse(response.code, response.body)) {
            throw TeslaApiException("차량 깨우기 응답 대기 중(HTTP ${response.code}).", response.code, "asleep")
        }
        ensureSuccess(response, "차량 깨우기")
        return try {
            JSONObject(response.body).optJSONObject("response")?.optString("state", "")?.trim().orEmpty()
        } catch (e: Exception) {
            ""
        }
    }

    // ---------------------------------------------------------------------
    // 차량 명령 (공조)
    // ---------------------------------------------------------------------

    fun sendCommand(
        baseUrl: String,
        accessToken: String,
        vehicleIdentifier: String,
        command: TeslaCommand,
        bodyJson: String
    ): TeslaCommandOutcome {
        val response = execute(
            method = "POST",
            url = "${baseUrl.trimEnd('/')}/api/1/vehicles/$vehicleIdentifier/command/${command.apiName}",
            headers = authHeaders(accessToken) + ("Content-Type" to "application/json"),
            body = bodyJson.toByteArray(Charsets.UTF_8)
        )

        if (TeslaDataParser.isSignedCommandRequired(response.code, response.body)) {
            return TeslaCommandOutcome(
                success = false,
                reason = TeslaDataParser.extractErrorMessage(response.body),
                signedCommandRequired = true,
                httpCode = response.code
            )
        }
        if (TeslaDataParser.isAsleepResponse(response.code, response.body)) {
            return TeslaCommandOutcome(
                success = false,
                reason = "차량이 절전 상태이거나 응답하지 않습니다.",
                httpCode = response.code,
                asleep = true
            )
        }
        if (response.code == 401) {
            throw TeslaApiException(
                "인증 실패(HTTP 401): access token이 만료되었거나 권한이 없습니다.",
                response.code,
                "unauthorized"
            )
        }
        if (response.code !in 200..299) {
            val message = TeslaDataParser.extractErrorMessage(response.body)
            throw TeslaApiException(
                "차량 명령 실패(HTTP ${response.code})" + (message?.let { ": $it" } ?: ""),
                response.code,
                message
            )
        }

        return try {
            val root = JSONObject(response.body)
            if (TeslaDataParser.isSignedCommandRequired(response.code, response.body)) {
                return TeslaCommandOutcome(false, signedCommandRequired = true, httpCode = response.code)
            }
            val resultObj = root.optJSONObject("response")
            val result = resultObj?.optBoolean("result", false) ?: root.optBoolean("result", false)
            val reason = resultObj?.optString("reason", "")?.trim()?.takeIf { it.isNotBlank() }
                ?: root.optString("error", "").trim().takeIf { it.isNotBlank() }
            TeslaCommandOutcome(
                success = result,
                reason = reason,
                signedCommandRequired = false,
                httpCode = response.code
            )
        } catch (e: Exception) {
            throw TeslaApiException("차량 명령 응답을 해석하지 못했습니다.", response.code)
        }
    }

    // ---------------------------------------------------------------------
    // v1.2.0 온디바이스 서명 명령 (signed_command)
    // ---------------------------------------------------------------------

    /**
     * 직접 서명한 RoutableMessage를 `POST {base}/api/1/vehicles/{vin}/signed_command`로 보낸다.
     *
     * 본문은 `{"routable_message": "<base64>"}`(Fleet API 규약), 응답은 HTTP 200과
     * `{"response": "<base64 RoutableMessage>"}`다. 200이어도 차량이 명령을 거부했을 수 있으므로
     * 응답 바이트를 그대로 돌려주고 해석은 [com.example.teslacam.tesla.vcp.TeslaVcpSessionClient]가 맡는다.
     * HTTP 401은 토큰 갱신 재시도를 위해 [TeslaApiException]으로 던진다.
     */
    fun sendSignedCommand(
        baseUrl: String,
        accessToken: String,
        vin: String,
        routableMessage: ByteArray
    ): VcpHttpResponse {
        val body = JSONObject()
            .put("routable_message", Base64.getEncoder().encodeToString(routableMessage))
            .toString()
        val response = execute(
            method = "POST",
            url = "${baseUrl.trimEnd('/')}/api/1/vehicles/$vin/signed_command",
            headers = authHeaders(accessToken) + ("Content-Type" to "application/json"),
            body = body.toByteArray(Charsets.UTF_8)
        )
        if (response.code == 401) {
            throw TeslaApiException(
                "인증 실패(HTTP 401): access token이 만료되었거나 권한이 없습니다.",
                response.code,
                "unauthorized"
            )
        }
        if (response.code !in 200..299) {
            return VcpHttpResponse(response.code, null, response.body)
        }
        val decoded = try {
            val encoded = JSONObject(response.body).optString("response", "")
            if (encoded.isBlank()) return VcpHttpResponse(response.code, null, response.body)
            Base64.getDecoder().decode(encoded)
        } catch (e: Exception) {
            return VcpHttpResponse(response.code, null, response.body)
        }
        return VcpHttpResponse(response.code, decoded, null)
    }

    // ---------------------------------------------------------------------
    // HTTP 공통
    // ---------------------------------------------------------------------

    private fun authHeaders(accessToken: String): Map<String, String> = mapOf(
        "Authorization" to "Bearer $accessToken",
        "Accept" to "application/json"
    )

    private fun ensureSuccess(response: HttpResponse, what: String) {
        if (response.code == 401) {
            throw TeslaApiException(
                "인증 실패(HTTP 401): access token이 만료되었거나 권한이 없습니다.",
                response.code,
                "unauthorized"
            )
        }
        if (response.code !in 200..299) {
            val detail = TeslaDataParser.extractErrorMessage(response.body)
            throw TeslaApiException(
                "$what 실패(HTTP ${response.code})" + (detail?.let { ": $it" } ?: ""),
                response.code,
                detail
            )
        }
    }

    private fun execute(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?
    ): HttpResponse {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", USER_AGENT)
                headers.forEach { (key, value) -> setRequestProperty(key, value) }
                if (body != null) {
                    doOutput = true
                    setFixedLengthStreamingMode(body.size)
                }
            }
            if (body != null) {
                connection.outputStream.use { it.write(body) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return HttpResponse(code, text)
        } catch (e: TeslaApiException) {
            throw e
        } catch (e: IOException) {
            val reason = e.message?.take(120)?.replace(Regex("\\s+"), " ") ?: e.javaClass.simpleName
            throw TeslaApiException("네트워크 오류: $reason")
        } catch (e: Exception) {
            throw TeslaApiException("네트워크 오류: ${e.javaClass.simpleName}")
        } finally {
            connection?.disconnect()
        }
    }

    companion object {
        const val USER_AGENT = "MyTesla/1.2.0"
        const val TOKEN_URL = "https://fleet-auth.prd.vn.cloud.tesla.com/oauth2/v3/token"

        /**
         * `vehicle_data` 엔드포인트는 `endpoints` 쿼리로 받을 섹션을 지정한다(Fleet API 규약: 세미콜론 구분).
         * 기본값은 `location_data`를 뺀 [TeslaEndpoints.DEFAULT_ENDPOINTS]다.
         */
        fun vehicleDataUrl(
            baseUrl: String,
            vehicleId: Long,
            endpoints: List<String> = TeslaEndpoints.DEFAULT_ENDPOINTS
        ): String = TeslaEndpoints.vehicleDataUrl(baseUrl, vehicleId, endpoints)
    }
}

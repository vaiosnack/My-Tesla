package com.example.teslacam.tesla

/**
 * OAuth 토큰 저장소 추상화(Android 구현: [TeslaSecureStore] 기반, 테스트: 메모리 구현).
 */
interface TeslaTokenStore {
    var refreshToken: String
    var accessToken: String
    var accessTokenExpiresAtMillis: Long
}

/** OAuth 토큰 응답. `refresh_token`은 갱신 때마다 새 값으로 회전할 수 있다. */
data class TeslaTokenResponse(
    val accessToken: String,
    val refreshToken: String? = null,
    val expiresInSeconds: Long = 3600L,
    val tokenType: String? = "Bearer"
)

data class TeslaAuthResult(
    val accessToken: String,
    val refreshed: Boolean,
    val refreshTokenRotated: Boolean,
    val expiresAtMillis: Long
)

class TeslaAuthException(message: String, val httpCode: Int = 0) : Exception(message)

/**
 * v1.3.0 — Tesla OAuth access token 관리자.
 *
 * - 유효한 access token이 있으면 재사용하고, 만료가 가까우면(기본 60초 전) refresh token으로 갱신한다.
 * - **refresh token 1회용 회전**: 갱신 응답에 새 `refresh_token`이 오면 즉시 [TeslaTokenStore]에 덮어쓴다.
 *   (저장에 실패한 경우를 대비해 응답 처리 직후 저장하고 다음 갱신은 저장된 최신 값으로 요청한다.)
 * - 갱신은 [synchronized]로 직렬화해 여러 스레드(화면·서비스·주차 확인)가 동시에 갱신해
 *   한쪽 토큰이 끊기는 레이스를 막는다.
 */
class TeslaAuthManager(
    private val store: TeslaTokenStore,
    private val fetcher: (clientId: String, clientSecret: String, refreshToken: String) -> TeslaTokenResponse,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val refreshSkewMillis: Long = REFRESH_SKEW_MS
) {
    private val lock = Any()

    fun getAccessToken(
        clientId: String,
        clientSecret: String,
        forceRefresh: Boolean = false
    ): TeslaAuthResult {
        synchronized(lock) {
            val now = clock()
            val cachedAccess = store.accessToken
            val expiresAt = store.accessTokenExpiresAtMillis
            if (!forceRefresh && cachedAccess.isNotBlank() && expiresAt > now + refreshSkewMillis) {
                return TeslaAuthResult(
                    accessToken = cachedAccess,
                    refreshed = false,
                    refreshTokenRotated = false,
                    expiresAtMillis = expiresAt
                )
            }

            val currentRefresh = store.refreshToken
            if (currentRefresh.isBlank()) {
                throw TeslaAuthException("Refresh Token이 저장되어 있지 않습니다.")
            }

            val response = fetcher(clientId, clientSecret, currentRefresh)
            if (response.accessToken.isBlank()) {
                throw TeslaAuthException("토큰 갱신 응답에 access_token이 없습니다.")
            }

            val newExpiresAt = now + response.expiresInSeconds.coerceAtLeast(0L) * 1000L
            store.accessToken = response.accessToken
            store.accessTokenExpiresAtMillis = newExpiresAt

            var rotated = false
            val newRefresh = response.refreshToken
            if (!newRefresh.isNullOrBlank() && newRefresh != currentRefresh) {
                // 회전된 refresh_token은 즉시 저장소에 덮어쓴다.
                store.refreshToken = newRefresh
                rotated = true
            }

            return TeslaAuthResult(
                accessToken = response.accessToken,
                refreshed = true,
                refreshTokenRotated = rotated,
                expiresAtMillis = newExpiresAt
            )
        }
    }

    fun invalidateAccessToken() {
        synchronized(lock) {
            store.accessToken = ""
            store.accessTokenExpiresAtMillis = 0L
        }
    }

    companion object {
        const val REFRESH_SKEW_MS = 60_000L
    }
}

package com.example.teslacam.tesla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class TeslaTokenRotationTest {

    private class FakeTokenStore(
        override var refreshToken: String = "refresh-1",
        override var accessToken: String = "",
        override var accessTokenExpiresAtMillis: Long = 0L
    ) : TeslaTokenStore

    // ---------------------------------------------------------------------
    // refresh_token 1회용 회전 → 즉시 저장소 갱신
    // ---------------------------------------------------------------------

    @Test
    fun refreshRotatesRefreshTokenAndStoresItImmediately() {
        val store = FakeTokenStore(refreshToken = "refresh-old")
        val receivedRefresh = AtomicReference<String>()
        var fetchCount = 0
        val manager = TeslaAuthManager(
            store = store,
            fetcher = { _, _, refreshToken ->
                fetchCount++
                receivedRefresh.set(refreshToken)
                TeslaTokenResponse(
                    accessToken = "access-1",
                    refreshToken = "refresh-new",
                    expiresInSeconds = 3600L
                )
            },
            clock = { 1_000_000L }
        )

        val result = manager.getAccessToken("client-id", "client-secret")

        assertEquals(1, fetchCount)
        assertEquals("refresh-old", receivedRefresh.get())
        assertTrue(result.refreshed)
        assertTrue(result.refreshTokenRotated)
        assertEquals("access-1", result.accessToken)
        // 회전된 refresh token이 즉시 저장소에 덮어쓰기 된다.
        assertEquals("refresh-new", store.refreshToken)
        assertEquals("access-1", store.accessToken)
        assertEquals(1_000_000L + 3_600_000L, store.accessTokenExpiresAtMillis)
        assertEquals(result.expiresAtMillis, store.accessTokenExpiresAtMillis)
    }

    @Test
    fun reusesValidAccessTokenWithoutFetching() {
        val store = FakeTokenStore(
            refreshToken = "refresh-1",
            accessToken = "cached-access",
            accessTokenExpiresAtMillis = 10_000_000L
        )
        val manager = TeslaAuthManager(
            store = store,
            fetcher = { _, _, _ -> throw AssertionError("유효한 토큰이 있는데 갱신하면 안 된다") },
            clock = { 1_000L }
        )

        val result = manager.getAccessToken("client-id", "client-secret")

        assertFalse(result.refreshed)
        assertFalse(result.refreshTokenRotated)
        assertEquals("cached-access", result.accessToken)
        assertEquals("refresh-1", store.refreshToken)
    }

    @Test
    fun expiredTokenRefreshesWithRotatedRefreshToken() {
        var now = 0L
        val store = FakeTokenStore(refreshToken = "refresh-1")
        val tokensSeen = ArrayList<String>()
        val responses = ArrayDeque(
            listOf(
                TeslaTokenResponse(accessToken = "access-1", refreshToken = "refresh-2", expiresInSeconds = 100L),
                TeslaTokenResponse(accessToken = "access-2", refreshToken = "refresh-3", expiresInSeconds = 100L)
            )
        )
        val manager = TeslaAuthManager(
            store = store,
            fetcher = { _, _, refreshToken ->
                tokensSeen += refreshToken
                responses.removeFirst()
            },
            clock = { now }
        )

        manager.getAccessToken("id", "secret")
        assertEquals("refresh-2", store.refreshToken)

        // 만료 60초 전 여유 구간에 들어가면 다시 갱신한다: expiresAt=100_000, now=50_000 → 50_000 <= 50_000+60_000
        now = 50_000L
        val second = manager.getAccessToken("id", "secret")
        assertTrue(second.refreshed)
        assertEquals(listOf("refresh-1", "refresh-2"), tokensSeen)
        assertEquals("access-2", second.accessToken)
        assertEquals("refresh-3", store.refreshToken)
    }

    @Test
    fun forceRefreshIgnoresCachedAccessToken() {
        val store = FakeTokenStore(
            refreshToken = "refresh-1",
            accessToken = "cached-access",
            accessTokenExpiresAtMillis = 9_999_999L
        )
        val manager = TeslaAuthManager(
            store = store,
            fetcher = { _, _, _ ->
                TeslaTokenResponse(accessToken = "fresh-access", refreshToken = "refresh-2", expiresInSeconds = 3600L)
            },
            clock = { 1_000L }
        )

        val result = manager.getAccessToken("id", "secret", forceRefresh = true)

        assertTrue(result.refreshed)
        assertEquals("fresh-access", result.accessToken)
        assertEquals("refresh-2", store.refreshToken)
    }

    @Test
    fun missingRefreshTokenInResponseKeepsExistingValue() {
        val store = FakeTokenStore(refreshToken = "refresh-1")
        val manager = TeslaAuthManager(
            store = store,
            fetcher = { _, _, _ ->
                TeslaTokenResponse(accessToken = "access-1", refreshToken = null, expiresInSeconds = 3600L)
            },
            clock = { 1_000L }
        )

        val result = manager.getAccessToken("id", "secret")

        assertTrue(result.refreshed)
        assertFalse(result.refreshTokenRotated)
        assertEquals("refresh-1", store.refreshToken)
    }

    @Test
    fun sameRefreshTokenInResponseIsNotMarkedRotated() {
        val store = FakeTokenStore(refreshToken = "refresh-1")
        val manager = TeslaAuthManager(
            store = store,
            fetcher = { _, _, _ ->
                TeslaTokenResponse(accessToken = "access-1", refreshToken = "refresh-1", expiresInSeconds = 3600L)
            },
            clock = { 1_000L }
        )

        val result = manager.getAccessToken("id", "secret")

        assertFalse(result.refreshTokenRotated)
        assertEquals("refresh-1", store.refreshToken)
    }

    @Test
    fun invalidateAccessTokenForcesRefreshOnNextCall() {
        val store = FakeTokenStore(
            refreshToken = "refresh-1",
            accessToken = "cached-access",
            accessTokenExpiresAtMillis = 9_999_999L
        )
        var calls = 0
        val manager = TeslaAuthManager(
            store = store,
            fetcher = { _, _, _ ->
                calls++
                TeslaTokenResponse(accessToken = "new-access", refreshToken = "refresh-2", expiresInSeconds = 3600L)
            },
            clock = { 1_000L }
        )

        manager.invalidateAccessToken()
        assertEquals("", store.accessToken)
        assertEquals(0L, store.accessTokenExpiresAtMillis)

        val result = manager.getAccessToken("id", "secret")
        assertEquals(1, calls)
        assertEquals("new-access", result.accessToken)
        assertEquals("refresh-2", store.refreshToken)
    }

    @Test
    fun blankRefreshTokenThrowsAuthException() {
        val store = FakeTokenStore(refreshToken = "")
        val manager = TeslaAuthManager(
            store = store,
            fetcher = { _, _, _ -> throw AssertionError("refresh token이 없으면 호출하면 안 된다") },
            clock = { 1_000L }
        )
        var thrown = false
        try {
            manager.getAccessToken("id", "secret")
        } catch (e: TeslaAuthException) {
            thrown = true
        }
        assertTrue(thrown)
    }

    // ---------------------------------------------------------------------
    // 동시 갱신 직렬화 (Mutex/synchronized)
    // ---------------------------------------------------------------------

    @Test
    fun concurrentCallsRefreshOnlyOnceAndShareRotatedToken() {
        val store = FakeTokenStore(refreshToken = "refresh-old")
        val fetchCount = AtomicInteger(0)
        val manager = TeslaAuthManager(
            store = store,
            fetcher = { _, _, refreshToken ->
                fetchCount.incrementAndGet()
                assertEquals("refresh-old", refreshToken)
                Thread.sleep(80L)
                TeslaTokenResponse(
                    accessToken = "access-shared",
                    refreshToken = "refresh-rotated",
                    expiresInSeconds = 3600L
                )
            },
            clock = { 1_000_000L }
        )

        val threadCount = 4
        val pool = Executors.newFixedThreadPool(threadCount)
        val ready = CountDownLatch(threadCount)
        val go = CountDownLatch(1)
        val done = CountDownLatch(threadCount)
        val results = java.util.Collections.synchronizedList(ArrayList<String>())

        repeat(threadCount) {
            pool.execute {
                ready.countDown()
                go.await(2, TimeUnit.SECONDS)
                try {
                    results += manager.getAccessToken("id", "secret").accessToken
                } finally {
                    done.countDown()
                }
            }
        }
        assertTrue(ready.await(2, TimeUnit.SECONDS))
        go.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        pool.shutdownNow()

        assertEquals("갱신은 한 번만 일어나야 한다", 1, fetchCount.get())
        assertEquals(threadCount, results.size)
        assertTrue(results.all { it == "access-shared" })
        assertEquals("refresh-rotated", store.refreshToken)
    }
}

package com.example.teslacam.briefing

import android.util.Log
import java.net.HttpURLConnection
import java.net.URL

/**
 * Google 뉴스 한국어 RSS를 HTTPS로 읽는 클라이언트(키 없음 · 무료).
 *
 * - 브리핑이 시작되는 그 순간에만 요청하고 결과를 저장(캐시)하지 않는다.
 * - 타임아웃은 짧게(연결 3초 · 읽기 3.5초) 잡고, 오프라인·타임아웃·파싱 실패 시 예외 없이 null(조용히 생략).
 */
object NewsClient {

    private const val TAG = "NewsClient"
    const val CONNECT_TIMEOUT_MS = 3_000
    const val READ_TIMEOUT_MS = 3_500

    /** Google 뉴스 최신 헤드라인(한국어). */
    const val URL_HEADLINES = "https://news.google.com/rss?hl=ko&gl=KR&ceid=KR:ko"

    /** Google 뉴스 비즈니스(경제) 토픽 RSS(한국어). */
    const val URL_ECONOMY_TOPIC =
        "https://news.google.com/rss/topics/CAAqJggKIiBDQkFTRWdvSUwyMHZNRGx6TVdZU0FtdHZHZ0pMVWlnQVAB?hl=ko&gl=KR&ceid=KR:ko"

    /** Google 뉴스 검색 RSS — 토픽 피드가 비어 있을 때 쓰는 경제 뉴스 폴백. */
    const val URL_ECONOMY_SEARCH = "https://news.google.com/rss/search?q=%EA%B2%BD%EC%A0%9C&hl=ko&gl=KR&ceid=KR:ko"

    /** 최신뉴스 제목을 실시간으로 읽어 온다. 실패하면 null. */
    fun fetchHeadlines(limit: Int): List<NewsItem>? = fetch(URL_HEADLINES, limit)

    /** 경제뉴스 제목을 실시간으로 읽어 온다. 토픽 피드가 비거나 실패하면 검색 RSS로 한 번 더 시도한다. */
    fun fetchEconomy(limit: Int): List<NewsItem>? {
        fetch(URL_ECONOMY_TOPIC, limit)?.takeIf { it.isNotEmpty() }?.let { return it }
        return fetch(URL_ECONOMY_SEARCH, limit)
    }

    fun fetch(url: String, limit: Int): List<NewsItem>? {
        if (limit <= 0) return emptyList()
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/rss+xml, application/xml, text/xml")
                setRequestProperty("User-Agent", "MyTesla/1.0.0 (Android)")
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                Log.w(TAG, "뉴스 RSS 응답 코드 $code — 생략")
                return null
            }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            NewsRssParser.parse(body, limit)
        } catch (e: Exception) {
            Log.w(TAG, "뉴스 조회 실패(생략): ${e.javaClass.simpleName}")
            null
        } finally {
            runCatching { connection?.disconnect() }
        }
    }
}

package com.example.teslacam.service

import android.util.Log
import java.net.HttpURLConnection
import java.net.URL

/**
 * v1.5.0 ⑤ — 출발 날씨 한 줄 브리핑용 Open-Meteo 클라이언트(무료 · API 키 없음 · HTTPS).
 *
 * - 요청은 호출자가 넘긴 좌표를 소수 넷째 자리로 낮춰 [WeatherBriefingFormatter.buildUrl]로 만든다.
 * - 타임아웃은 짧게(연결 3초 · 읽기 3.5초) 잡고, 오프라인·타임아웃·파싱 실패 시 **절대 예외를 던지지 않고
 *   null을 돌려준다**(브리핑에서 조용히 생략).
 * - 반드시 백그라운드 실행기에서 호출한다(블로킹).
 */
object WeatherClient {

    private const val TAG = "WeatherClient"
    const val CONNECT_TIMEOUT_MS = 3_000
    const val READ_TIMEOUT_MS = 3_500

    fun fetch(lat: Double, lon: Double): WeatherSnapshot? {
        if (!lat.isFinite() || !lon.isFinite()) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(WeatherBriefingFormatter.buildUrl(lat, lon))
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "MyTesla/1.0.0 (Android)")
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                Log.w(TAG, "Open-Meteo 응답 코드 $code — 날씨 브리핑 생략")
                return null
            }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            WeatherBriefingFormatter.parse(body)
        } catch (e: Exception) {
            Log.w(TAG, "날씨 조회 실패(생략): ${e.javaClass.simpleName}")
            null
        } finally {
            runCatching { connection?.disconnect() }
        }
    }
}

package com.example.teslacam.briefing

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import com.example.teslacam.data.AppPreferences
import com.example.teslacam.service.WeatherBriefingFormatter
import com.example.teslacam.service.WeatherClient
import com.example.teslacam.service.WeatherSnapshot
import com.example.teslacam.tesla.LastLocationCache
import com.example.teslacam.tesla.TeslaAlertEvaluator
import com.example.teslacam.tesla.TeslaFetchResult
import com.example.teslacam.tesla.TeslaRepository
import com.example.teslacam.tesla.TeslaVehicleData
import com.example.teslacam.util.PermissionHelper
import com.google.android.gms.location.LocationServices
import com.google.android.gms.tasks.Tasks
import java.util.concurrent.TimeUnit

/**
 * 브리핑 결과: TTS로 읽을 문장과 별도 알림으로 띄울 안전 경고.
 * v1.2.1: 어떤 항목이 실제로 담겼는지도 남겨 화면 상태 줄·미리보기에 보여 준다.
 */
data class BriefingResult(
    val speech: String,
    val safetyWarning: String?,
    val vehicleIncluded: Boolean = false,
    val iceIncluded: Boolean = false,
    val weatherIncluded: Boolean = false,
    val newsCount: Int = 0,
    val economyCount: Int = 0
) {
    val hasSpeech: Boolean get() = speech.isNotBlank()

    /** 예: `차량 · 날씨 · 뉴스 3 · 경제 3`. 아무것도 없으면 `없음`. */
    val sourceSummary: String
        get() {
            val parts = ArrayList<String>(5)
            if (vehicleIncluded) parts += "차량"
            if (iceIncluded) parts += "결빙"
            if (weatherIncluded) parts += "날씨"
            if (newsCount > 0) parts += "뉴스 $newsCount"
            if (economyCount > 0) parts += "경제 $economyCount"
            return if (parts.isEmpty()) "없음" else parts.joinToString(" · ")
        }
}

/**
 * 브리핑을 **시작되는 그 순간**에만 실시간 HTTPS로 읽어 와 문장을 만든다(블로킹 — 백그라운드 실행기에서 호출).
 *
 * - 어떤 항목도 파일에 저장(캐시)하지 않는다. 읽고 바로 TTS로 읽은 뒤 버린다.
 * - 오프라인·타임아웃·파싱 실패 항목은 예외 없이 조용히 생략하고 성공한 항목만 읽는다.
 * - 순서: ① 차량 상태 → ② 결빙 주의 + 날씨 → ③ 최신뉴스 → ④ 경제뉴스.
 */
object BriefingEngine {

    private const val TAG = "BriefingEngine"
    private const val LOCATION_TIMEOUT_SECONDS = 2L

    fun build(context: Context, prefs: AppPreferences): BriefingResult {
        val app = context.applicationContext
        val repository = TeslaRepository.getInstance(app)

        val wantVehicleData = prefs.vehicleBriefingEnabled || prefs.tpmsWarningEnabled
        val teslaReady = prefs.teslaEnabled && repository.hasStoredCredentials()
        val vehicleData: TeslaVehicleData? = if (teslaReady && wantVehicleData) {
            try {
                when (val result = repository.fetchVehicleData(wakeIfAsleep = prefs.teslaWakeUpOnConnect)) {
                    is TeslaFetchResult.Online -> result.data
                    is TeslaFetchResult.Asleep -> result.cached
                    is TeslaFetchResult.Error -> null
                }
            } catch (e: Exception) {
                Log.w(TAG, "차량 상태 조회 실패(생략): ${e.javaClass.simpleName}")
                null
            }
        } else {
            null
        }

        val vehicleBriefing = if (prefs.vehicleBriefingEnabled && vehicleData != null) {
            TeslaAlertEvaluator.formatBriefing(vehicleData)
        } else {
            null
        }
        val safetyWarning = if (prefs.tpmsWarningEnabled && vehicleData != null) {
            TeslaAlertEvaluator.buildSafetyWarning(vehicleData, prefs.tpmsMinPsi.toDouble())
        } else {
            null
        }

        val teslaOutsideTemp = vehicleData?.outsideTempC
        val needWeather = prefs.weatherBriefingEnabled || (prefs.iceWarningEnabled && teslaOutsideTemp == null)
        val weather: WeatherSnapshot? = if (needWeather) fetchWeather(app) else null

        val iceTemp = teslaOutsideTemp ?: weather?.currentTempC
        val iceWarning = if (prefs.iceWarningEnabled && iceTemp != null) {
            WeatherBriefingFormatter.buildIceWarning(iceTemp, prefs.iceWarningThresholdC.toDouble())
        } else {
            null
        }
        val weatherBriefing = if (prefs.weatherBriefingEnabled && weather != null) {
            WeatherBriefingFormatter.buildBriefing(weather)
        } else {
            null
        }

        val newsTitles = if (prefs.newsBriefingEnabled) {
            NewsClient.fetchHeadlines(prefs.newsBriefingCount)?.map { it.title }.orEmpty()
        } else {
            emptyList()
        }
        val economyTitles = if (prefs.economyBriefingEnabled) {
            NewsClient.fetchEconomy(prefs.economyBriefingCount)?.map { it.title }.orEmpty()
        } else {
            emptyList()
        }

        val speech = BriefingComposer.compose(
            BriefingInput(
                vehicleBriefing = vehicleBriefing,
                safetyWarning = safetyWarning,
                iceWarning = iceWarning,
                weatherBriefing = weatherBriefing,
                newsTitles = newsTitles,
                economyTitles = economyTitles
            )
        )
        return BriefingResult(
            speech = speech,
            safetyWarning = safetyWarning,
            vehicleIncluded = !vehicleBriefing.isNullOrBlank() || !safetyWarning.isNullOrBlank(),
            iceIncluded = !iceWarning.isNullOrBlank(),
            weatherIncluded = !weatherBriefing.isNullOrBlank(),
            newsCount = newsTitles.size,
            economyCount = economyTitles.size
        )
    }

    private fun fetchWeather(context: Context): WeatherSnapshot? {
        val (lat, lon) = currentCoordinates(context) ?: return null
        return WeatherClient.fetch(lat, lon)
    }

    /** 서비스가 마지막으로 받은 위치 → FusedLocation 마지막 위치 순서로 좌표를 찾는다(짧은 타임아웃). */
    @SuppressLint("MissingPermission")
    private fun currentCoordinates(context: Context): Pair<Double, Double>? {
        LastLocationCache.latest()?.let { return it.latitude to it.longitude }
        if (!PermissionHelper.hasFineLocation(context) && !PermissionHelper.hasCoarseLocation(context)) return null
        return try {
            val location = Tasks.await(
                LocationServices.getFusedLocationProviderClient(context).lastLocation,
                LOCATION_TIMEOUT_SECONDS,
                TimeUnit.SECONDS
            )
            if (location != null) location.latitude to location.longitude else null
        } catch (e: Exception) {
            if (e is InterruptedException) Thread.currentThread().interrupt()
            Log.w(TAG, "날씨용 위치 조회 실패: ${e.javaClass.simpleName}")
            null
        }
    }
}

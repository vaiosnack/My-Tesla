package com.example.teslacam.service

import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * v1.5.0 ④⑤ — Open-Meteo(무료·키 불필요·HTTPS) 현재 날씨 응답을 요약한 순수 데이터.
 *
 * @property currentTempC 현재 기온(°C).
 * @property weatherCode 현재 WMO 날씨 코드.
 * @property dailyWeatherCode 오늘 대표 WMO 날씨 코드(없으면 null).
 * @property maxTempC 오늘 최고 기온(°C).
 * @property minTempC 오늘 최저 기온(°C).
 * @property precipitationProbabilityMax 오늘 최대 강수확률(%).
 */
data class WeatherSnapshot(
    val currentTempC: Double,
    val weatherCode: Int,
    val dailyWeatherCode: Int? = null,
    val maxTempC: Double? = null,
    val minTempC: Double? = null,
    val precipitationProbabilityMax: Int? = null
)

/**
 * WMO 날씨 코드 → 한국어 문구(순수 Kotlin, JVM 단위 테스트 대상).
 */
object WeatherCodes {

    /** Open-Meteo가 쓰는 WMO weather_code를 짧은 한국어로 바꾼다. */
    fun describe(code: Int): String = when (code) {
        0 -> "맑음"
        1 -> "대체로 맑음"
        2 -> "구름 조금"
        3 -> "흐림"
        45, 48 -> "안개"
        51, 53, 55 -> "이슬비"
        56, 57 -> "어는 이슬비"
        61, 63, 65 -> "비"
        66, 67 -> "진눈깨비"
        71, 73, 75 -> "눈"
        77 -> "눈 알갱이"
        80, 81, 82 -> "소나기"
        85, 86 -> "눈 소나기"
        95 -> "천둥번개"
        96, 99 -> "우박을 동반한 천둥번개"
        else -> "구름 많음"
    }

    /** 비·눈·소나기 등 강수 계열 코드인지. */
    fun isPrecipitation(code: Int): Boolean =
        code in 51..67 || code in 71..77 || code in 80..86 || code >= 95

    /** 눈 계열 코드인지(진눈깨비 포함). */
    fun isSnow(code: Int): Boolean =
        code in 71..77 || code == 66 || code == 67 || code == 85 || code == 86
}

/**
 * v1.5.0 ④⑤ — 출발 날씨 한 줄 브리핑·결빙 주의 안내·Open-Meteo 요청·응답 파싱(순수 Kotlin).
 * Android 의존이 없어 JVM 단위 테스트로 검증한다.
 */
object WeatherBriefingFormatter {

    const val API_BASE_URL = "https://api.open-meteo.com/v1/forecast"

    /**
     * Open-Meteo 요청 URL. 좌표는 소수 넷째 자리(≈11m)로 낮춰 대략적인 위치만 보낸다.
     * `timezone=Asia/Seoul`, 오늘 하루만(forecast_days=1).
     */
    fun buildUrl(lat: Double, lon: Double): String {
        val latText = String.format(Locale.US, "%.4f", lat)
        val lonText = String.format(Locale.US, "%.4f", lon)
        return "$API_BASE_URL?latitude=$latText&longitude=$lonText" +
            "&current=temperature_2m,weather_code" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&timezone=Asia%2FSeoul&forecast_days=1"
    }

    /** TTS로 읽기 좋은 기온 표현: `2도`, `영하 3도`, `0도`. */
    fun formatTempForSpeech(tempC: Double): String {
        if (!tempC.isFinite()) return "알 수 없음"
        val rounded = tempC.roundToInt()
        return if (rounded < 0) "영하 ${abs(rounded)}도" else "${rounded}도"
    }

    /**
     * 출발 날씨 한 줄 음성 브리핑.
     * 예: `오늘 날씨는 맑음, 최고 5도, 최저 영하 2도입니다. 현재 기온은 1도입니다. 비 소식은 없습니다.`
     */
    fun buildBriefing(snapshot: WeatherSnapshot): String {
        val todayCode = snapshot.dailyWeatherCode ?: snapshot.weatherCode
        val condition = WeatherCodes.describe(todayCode)
        val parts = ArrayList<String>()

        val max = snapshot.maxTempC?.takeIf { it.isFinite() }
        val min = snapshot.minTempC?.takeIf { it.isFinite() }
        val rangeText = if (max != null && min != null) {
            "최고 ${formatTempForSpeech(max)}, 최저 ${formatTempForSpeech(min)}"
        } else {
            ""
        }
        parts += if (rangeText.isEmpty()) {
            "오늘 날씨는 ${condition}입니다."
        } else {
            "오늘 날씨는 ${condition}, ${rangeText}입니다."
        }
        parts += "현재 기온은 ${formatTempForSpeech(snapshot.currentTempC)}입니다."

        val precipitationText = when {
            WeatherCodes.isSnow(todayCode) -> "눈 소식이 있습니다."
            WeatherCodes.isPrecipitation(todayCode) -> "비 소식이 있습니다."
            else -> snapshot.precipitationProbabilityMax?.let { percent ->
                when {
                    percent >= 60 -> "비 올 가능성이 ${percent}퍼센트입니다."
                    percent >= 30 -> "비 올 가능성은 낮지만 ${percent}퍼센트입니다."
                    else -> "비 소식은 없습니다."
                }
            } ?: "비 소식은 없습니다."
        }
        parts += precipitationText
        return parts.joinToString(" ")
    }

    /**
     * v1.5.0 ④ — 기온이 임계치 이하이면 결빙·블랙아이스 주의 문장을 돌려준다. 초과하면 null.
     *
     * 예: `현재 기온 1도입니다. 도로 결빙과 블랙아이스에 주의하세요.`
     */
    fun buildIceWarning(tempC: Double, thresholdC: Double = 3.0): String? {
        if (!tempC.isFinite() || !thresholdC.isFinite()) return null
        if (tempC > thresholdC) return null
        return "현재 기온 ${formatTempForSpeech(tempC)}입니다. 도로 결빙과 블랙아이스에 주의하세요."
    }

    /**
     * Open-Meteo JSON 응답을 [WeatherSnapshot]으로 파싱한다. 형식이 어긋나면 null(크래시 금지).
     */
    fun parse(json: String?): WeatherSnapshot? {
        val text = json?.trim().orEmpty()
        if (text.isEmpty()) return null
        return try {
            val root = JSONObject(text)
            val current = root.optJSONObject("current") ?: return null
            if (!current.has("temperature_2m") || current.isNull("temperature_2m")) return null
            val currentTemp = current.optDouble("temperature_2m", Double.NaN)
            if (!currentTemp.isFinite()) return null
            val currentCode = current.optInt("weather_code", -1).takeIf { it >= 0 } ?: 0
            val daily = root.optJSONObject("daily")
            WeatherSnapshot(
                currentTempC = currentTemp,
                weatherCode = currentCode,
                dailyWeatherCode = firstInt(daily, "weather_code"),
                maxTempC = firstDouble(daily, "temperature_2m_max"),
                minTempC = firstDouble(daily, "temperature_2m_min"),
                precipitationProbabilityMax = firstDouble(daily, "precipitation_probability_max")
                    ?.roundToInt()
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun firstDouble(daily: JSONObject?, key: String): Double? {
        daily ?: return null
        val array = daily.optJSONArray(key) ?: return null
        if (array.length() == 0 || array.isNull(0)) return null
        val value = array.optDouble(0, Double.NaN)
        return value.takeIf { it.isFinite() }
    }

    private fun firstInt(daily: JSONObject?, key: String): Int? =
        firstDouble(daily, key)?.roundToInt()
}

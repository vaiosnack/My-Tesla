package com.example.teslacam.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.5.0 ④⑤ — 출발 날씨 한 줄 · 결빙 주의 · WMO 코드 · Open-Meteo URL/파싱 단위 테스트. */
class WeatherBriefingTest {

    @Test
    fun wmoCodeDescriptionsAndFlags() {
        assertEquals("맑음", WeatherCodes.describe(0))
        assertEquals("흐림", WeatherCodes.describe(3))
        assertEquals("안개", WeatherCodes.describe(45))
        assertEquals("비", WeatherCodes.describe(61))
        assertEquals("눈", WeatherCodes.describe(71))
        assertEquals("소나기", WeatherCodes.describe(80))
        assertEquals("천둥번개", WeatherCodes.describe(95))
        assertEquals("구름 많음", WeatherCodes.describe(999))

        assertTrue(WeatherCodes.isPrecipitation(61))
        assertTrue(WeatherCodes.isPrecipitation(95))
        assertFalse(WeatherCodes.isPrecipitation(0))
        assertFalse(WeatherCodes.isPrecipitation(3))
        assertTrue(WeatherCodes.isSnow(71))
        assertTrue(WeatherCodes.isSnow(85))
        assertFalse(WeatherCodes.isSnow(61))
    }

    @Test
    fun tempSpeechFormatsNegativeAndRounds() {
        assertEquals("2도", WeatherBriefingFormatter.formatTempForSpeech(2.4))
        assertEquals("3도", WeatherBriefingFormatter.formatTempForSpeech(2.6))
        assertEquals("영하 3도", WeatherBriefingFormatter.formatTempForSpeech(-2.6))
        assertEquals("영하 2도", WeatherBriefingFormatter.formatTempForSpeech(-2.4))
        assertEquals("0도", WeatherBriefingFormatter.formatTempForSpeech(-0.4))
        assertEquals("0도", WeatherBriefingFormatter.formatTempForSpeech(0.0))
        assertEquals("알 수 없음", WeatherBriefingFormatter.formatTempForSpeech(Double.NaN))
    }

    @Test
    fun buildsOneLineWeatherBriefing() {
        val rain = WeatherSnapshot(
            currentTempC = 1.2,
            weatherCode = 3,
            dailyWeatherCode = 61,
            maxTempC = 5.4,
            minTempC = -2.4,
            precipitationProbabilityMax = 80
        )
        val text = WeatherBriefingFormatter.buildBriefing(rain)
        assertEquals(
            "오늘 날씨는 비, 최고 5도, 최저 영하 2도입니다. 현재 기온은 1도입니다. 비 소식이 있습니다.",
            text
        )

        val snow = rain.copy(dailyWeatherCode = 71)
        assertTrue(WeatherBriefingFormatter.buildBriefing(snow).contains("눈 소식이 있습니다."))

        val clear = WeatherSnapshot(
            currentTempC = 3.0,
            weatherCode = 0,
            dailyWeatherCode = 0,
            maxTempC = 8.0,
            minTempC = 1.0,
            precipitationProbabilityMax = 10
        )
        assertEquals(
            "오늘 날씨는 맑음, 최고 8도, 최저 1도입니다. 현재 기온은 3도입니다. 비 소식은 없습니다.",
            WeatherBriefingFormatter.buildBriefing(clear)
        )

        val highChance = clear.copy(precipitationProbabilityMax = 60)
        assertTrue(WeatherBriefingFormatter.buildBriefing(highChance).contains("비 올 가능성이 60퍼센트입니다."))

        val minimal = WeatherSnapshot(currentTempC = 3.4, weatherCode = 2)
        assertEquals(
            "오늘 날씨는 구름 조금입니다. 현재 기온은 3도입니다. 비 소식은 없습니다.",
            WeatherBriefingFormatter.buildBriefing(minimal)
        )
    }

    @Test
    fun iceWarningTriggersAtOrBelowThreshold() {
        assertEquals(
            "현재 기온 3도입니다. 도로 결빙과 블랙아이스에 주의하세요.",
            WeatherBriefingFormatter.buildIceWarning(3.0, 3.0)
        )
        assertNotNull(WeatherBriefingFormatter.buildIceWarning(2.9, 3.0))
        assertNull(WeatherBriefingFormatter.buildIceWarning(3.1, 3.0))
        assertEquals(
            "현재 기온 영하 2도입니다. 도로 결빙과 블랙아이스에 주의하세요.",
            WeatherBriefingFormatter.buildIceWarning(-2.0, 3.0)
        )
        // 사용자 조절 임계치
        assertNotNull(WeatherBriefingFormatter.buildIceWarning(4.5, 5.0))
        assertNull(WeatherBriefingFormatter.buildIceWarning(5.5, 5.0))
        assertNotNull(WeatherBriefingFormatter.buildIceWarning(-20.0, -20.0))
        // 비정상 입력은 조용히 null
        assertNull(WeatherBriefingFormatter.buildIceWarning(Double.NaN, 3.0))
        assertNull(WeatherBriefingFormatter.buildIceWarning(1.0, Double.NaN))
    }

    @Test
    fun urlUsesOpenMeteoHttpsAndRoundedCoordinates() {
        val url = WeatherBriefingFormatter.buildUrl(37.61594123, 126.72011234)
        assertTrue(url.startsWith("https://api.open-meteo.com/v1/forecast?"))
        assertTrue(url.contains("latitude=37.6159"))
        assertTrue(url.contains("longitude=126.7201"))
        assertTrue(url.contains("current=temperature_2m,weather_code"))
        assertTrue(url.contains("daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max"))
        assertTrue(url.contains("timezone=Asia%2FSeoul"))
        assertTrue(url.contains("forecast_days=1"))
        assertFalse(url.contains("37.61594123"))
    }

    @Test
    fun parsesOpenMeteoResponse() {
        val json = """
            {"latitude":37.6,"longitude":126.7,"current":{"temperature_2m":1.4,"weather_code":3},
             "daily":{"weather_code":[61],"temperature_2m_max":[5.2],"temperature_2m_min":[-2.1],
                      "precipitation_probability_max":[80]}}
        """.trimIndent()
        val snapshot = WeatherBriefingFormatter.parse(json)
        assertNotNull(snapshot)
        snapshot!!
        assertEquals(1.4, snapshot.currentTempC, 0.001)
        assertEquals(3, snapshot.weatherCode)
        assertEquals(61, snapshot.dailyWeatherCode)
        assertEquals(5.2, snapshot.maxTempC!!, 0.001)
        assertEquals(-2.1, snapshot.minTempC!!, 0.001)
        assertEquals(80, snapshot.precipitationProbabilityMax)
    }

    @Test
    fun parseHandlesMissingDailyAndRejectsInvalid() {
        val minimal = """{"current":{"temperature_2m":-3.2,"weather_code":71}}"""
        val snapshot = WeatherBriefingFormatter.parse(minimal)
        assertNotNull(snapshot)
        assertEquals(-3.2, snapshot!!.currentTempC, 0.001)
        assertNull(snapshot.dailyWeatherCode)
        assertNull(snapshot.maxTempC)
        assertNull(snapshot.minTempC)
        assertNull(snapshot.precipitationProbabilityMax)

        val nullDaily = """{"current":{"temperature_2m":1.0,"weather_code":0},"daily":{"weather_code":[null],"temperature_2m_max":[null],"temperature_2m_min":[null],"precipitation_probability_max":[null]}}"""
        val nullDailySnapshot = WeatherBriefingFormatter.parse(nullDaily)
        assertNotNull(nullDailySnapshot)
        assertNull(nullDailySnapshot!!.maxTempC)
        assertNull(nullDailySnapshot.dailyWeatherCode)

        assertNull(WeatherBriefingFormatter.parse(null))
        assertNull(WeatherBriefingFormatter.parse(""))
        assertNull(WeatherBriefingFormatter.parse("not json"))
        assertNull(WeatherBriefingFormatter.parse("{}"))
        assertNull(WeatherBriefingFormatter.parse("""{"current":{"weather_code":0}}"""))
    }
}

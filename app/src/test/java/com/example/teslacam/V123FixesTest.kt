package com.example.teslacam

import com.example.teslacam.service.TtsEngineGeneration
import com.example.teslacam.service.TtsEnginePolicy
import com.example.teslacam.service.TtsSettings
import com.example.teslacam.service.TtsSettingsChange
import com.example.teslacam.service.TtsSettingsDiff
import com.example.teslacam.service.TtsVoiceCatalog
import com.example.teslacam.service.TtsVoiceSelector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * v1.2.3 회귀 테스트 — 음성 미리듣기 앱 멈춤 수정.
 *
 * 1. 한국어 음성만 먼저 필터링하고 `defaultVoice` 조회는 딱 1회만 한다.
 * 2. 속도·피치만 바뀌면 음성 재선택(engine.voices 조회)을 생략한다.
 * 3. 엔진 세대 번호로 이전 엔진의 늦은 콜백이 무시된다.
 */
class V123FixesTest {

    private fun info(
        name: String,
        lang: String = "ko",
        country: String = "KR",
        quality: Int = TtsVoiceSelector.QUALITY_NORMAL,
        network: Boolean = false
    ) = TtsVoiceCatalog.VoiceInfo(
        name = name,
        language = lang,
        country = country,
        quality = quality,
        requiresNetwork = network
    )

    // ------------------------------------------------------------------
    // 1. 한국어 선행 필터 + defaultVoiceName 1회 조회
    // ------------------------------------------------------------------

    @Test
    fun `korean candidates filter non korean first and query default voice once`() {
        // Google TTS처럼 비한국어 음성이 수백 개인 상황을 흉내 낸다.
        val voices = ArrayList<TtsVoiceCatalog.VoiceInfo>()
        for (i in 0 until 400) {
            voices += info("en-us-x-sfg#local-$i", lang = "en", country = "US")
            voices += info("ja-jp-x-local-$i", lang = "ja", country = "JP")
        }
        voices += info("ko-kr-x-koe#local-h", country = "KR", quality = TtsVoiceSelector.QUALITY_HIGH)
        voices += info("ko-kr-x-koe#network-hm", country = "KR", quality = TtsVoiceSelector.QUALITY_VERY_HIGH, network = true)
        voices += info("ko-kr-x-default", country = "KR")

        val defaultLookups = AtomicInteger(0)
        val candidates = TtsVoiceCatalog.koreanCandidates(voices) {
            defaultLookups.incrementAndGet()
            "ko-kr-x-default"
        }

        // defaultVoice(engine Binder IPC)는 음성 수와 무관하게 딱 한 번만 조회한다.
        assertEquals(1, defaultLookups.get())
        // 비한국어 음성은 변환 전에 먼저 버려진다.
        assertEquals(3, candidates.size)
        assertTrue(candidates.all { it.isKorean })
        assertTrue(candidates.none { it.name.startsWith("en-") || it.name.startsWith("ja-") })
        // defaultVoice와 같은 이름에만 isDefault가 붙는다.
        assertEquals(1, candidates.count { it.isDefault })
        assertTrue(candidates.first { it.isDefault }.name == "ko-kr-x-default")
    }

    @Test
    fun `default voice is not queried when there is no korean voice`() {
        val voices = listOf(
            info("en-us-x-1", lang = "en", country = "US"),
            info("zh-cn-x-1", lang = "zh", country = "CN")
        )
        val defaultLookups = AtomicInteger(0)
        val candidates = TtsVoiceCatalog.koreanCandidates(voices) {
            defaultLookups.incrementAndGet()
            "en-us-x-1"
        }
        assertTrue(candidates.isEmpty())
        assertEquals(0, defaultLookups.get())
    }

    @Test
    fun `display ordering and local fallback pick the best korean voice`() {
        val candidates = TtsVoiceCatalog.koreanCandidates(
            listOf(
                info("ko-kr-x-local-normal", quality = TtsVoiceSelector.QUALITY_NORMAL),
                info("ko-kr-x-local-high", quality = TtsVoiceSelector.QUALITY_HIGH),
                info("ko-kr-x-network-high", quality = TtsVoiceSelector.QUALITY_VERY_HIGH, network = true)
            )
        ) { null }

        // 온라인이면 네트워크 고품질 음성이 목록 맨 위.
        val online = TtsVoiceCatalog.sortedForDisplay(candidates, networkAvailable = true)
        assertEquals("ko-kr-x-network-high", online.first().name)

        // setVoice 실패 시 폴백은 네트워크 음성을 제외한 로컬 한국어 음성 중 최고 품질.
        val local = TtsVoiceCatalog.pickBestLocal(candidates)
        assertNotNull(local)
        assertEquals("ko-kr-x-local-high", local?.name)
        assertFalse(local!!.isNetworkVoice)
    }

    @Test
    fun `local fallback excludes the voice that just failed`() {
        val candidates = TtsVoiceCatalog.koreanCandidates(
            listOf(
                info("ko-kr-x-local-high", quality = TtsVoiceSelector.QUALITY_HIGH),
                info("ko-kr-x-local-normal", quality = TtsVoiceSelector.QUALITY_NORMAL)
            )
        ) { null }
        val fallback = TtsVoiceCatalog.pickBestLocal(candidates, excludedName = "ko-kr-x-local-high")
        assertEquals("ko-kr-x-local-normal", fallback?.name)
        assertNull(TtsVoiceCatalog.pickBestLocal(candidates, excludedName = "ko-kr-x-local-high")?.takeIf { it.name == "ko-kr-x-local-high" })
    }

    // ------------------------------------------------------------------
    // 2. 속도·피치만 바뀌면 음성 재선택 생략
    // ------------------------------------------------------------------

    @Test
    fun `rate or pitch only change skips voice reselection`() {
        val base = TtsSettings(speechRate = 0.96f, pitch = 1.00f, voiceName = "ko-kr-x-local-high")
        val rateChanged = base.copy(speechRate = 1.10f)
        val pitchChanged = base.copy(pitch = 1.05f)

        assertEquals(TtsSettingsChange.TUNING_ONLY, TtsSettingsDiff.classify(base, rateChanged))
        assertEquals(TtsSettingsChange.TUNING_ONLY, TtsSettingsDiff.classify(base, pitchChanged))
        assertEquals(TtsSettingsChange.TUNING_ONLY, TtsSettingsDiff.classify(base, base.copy(speechRate = 1.10f, pitch = 1.05f)))
    }

    @Test
    fun `voice or engine change requires reselect or reinit and identical settings do nothing`() {
        val base = TtsSettings(speechRate = 0.96f, pitch = 1.00f, voiceName = "ko-kr-x-local-high")

        assertEquals(TtsSettingsChange.NONE, TtsSettingsDiff.classify(base, base.copy()))
        assertEquals(
            TtsSettingsChange.VOICE_RESELECT,
            TtsSettingsDiff.classify(base, base.copy(voiceName = "ko-kr-x-network-high"))
        )
        // 음성과 속도가 같이 바뀌면 음성 재선택 한 번으로 둘 다 적용된다.
        assertEquals(
            TtsSettingsChange.VOICE_RESELECT,
            TtsSettingsDiff.classify(base, base.copy(voiceName = "ko-kr-x-network-high", speechRate = 1.05f))
        )
        assertEquals(
            TtsSettingsChange.ENGINE_REINIT,
            TtsSettingsDiff.classify(base, base.copy(enginePreference = TtsEnginePolicy.GOOGLE_TTS_PACKAGE))
        )
        // 엔진이 바뀌면 음성·속도 변경이 함께 있어도 엔진 재초기화 하나로 처리한다.
        assertEquals(
            TtsSettingsChange.ENGINE_REINIT,
            TtsSettingsDiff.classify(
                base,
                base.copy(enginePreference = TtsEnginePolicy.PREF_SYSTEM, voiceName = "x", speechRate = 1.1f)
            )
        )
    }

    @Test
    fun `clamped settings produce no change when out of range values clamp to the same values`() {
        val base = TtsSettings(speechRate = 1.20f, pitch = 0.90f, voiceName = "  ").clamped()
        val clampedSame = TtsSettings(speechRate = 9f, pitch = -3f, voiceName = "").clamped()
        assertEquals(TtsSettingsChange.NONE, TtsSettingsDiff.classify(base, clampedSame))
    }

    // ------------------------------------------------------------------
    // 3. 엔진 세대 번호 — 구버전 콜백 무시
    // ------------------------------------------------------------------

    @Test
    fun `stale engine generation callback is ignored after reinit`() {
        val generation = TtsEngineGeneration()
        val first = generation.next()
        assertTrue(generation.isCurrent(first))

        // 엔진 재초기화(또는 종료)로 세대가 올라가면 이전 세대의 늦은 onInit은 무시된다.
        val second = generation.next()
        assertFalse(generation.isCurrent(first))
        assertTrue(generation.isCurrent(second))
        assertEquals(second, generation.current)
        assertFalse(generation.isCurrent(second - 2))
        assertFalse(generation.isCurrent(0))
    }

    @Test
    fun `generation check is safe under concurrent reinit`() {
        val generation = TtsEngineGeneration()
        val stale = generation.next()
        val threads = 8
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        repeat(threads) {
            Thread {
                start.await()
                repeat(50) { generation.next() }
                done.countDown()
            }.start()
        }
        start.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        // 1 + 8*50 번 증가했고, 처음 세대는 더 이상 현재가 아니다.
        assertEquals(1 + threads * 50, generation.current)
        assertFalse(generation.isCurrent(stale))
        assertTrue(generation.isCurrent(generation.current))
    }
}

package com.example.teslacam.briefing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BriefingComposerTest {

    @Test
    fun `composes in fixed order vehicle ice weather news economy`() {
        val speech = BriefingComposer.compose(
            BriefingInput(
                vehicleBriefing = "차량 상태를 확인했습니다. 배터리 80퍼센트입니다.",
                safetyWarning = "타이어 공기압 경고.",
                iceWarning = "현재 기온 1도입니다. 도로 결빙과 블랙아이스에 주의하세요.",
                weatherBriefing = "오늘 날씨는 맑음입니다.",
                newsTitles = listOf("첫 뉴스", "둘째 뉴스"),
                economyTitles = listOf("경제 뉴스 하나")
            )
        )
        val expected = listOf(
            "차량 상태를 확인했습니다.",
            "타이어 공기압 경고.",
            "도로 결빙",
            "오늘 날씨는 맑음입니다.",
            "최신 뉴스 2건입니다.",
            "경제 뉴스 1건입니다."
        )
        var lastIndex = -1
        for (part in expected) {
            val index = speech.indexOf(part)
            assertTrue("missing: $part", index >= 0)
            assertTrue("order: $part", index > lastIndex)
            lastIndex = index
        }
    }

    @Test
    fun `omits missing sections quietly`() {
        val speech = BriefingComposer.compose(
            BriefingInput(
                vehicleBriefing = null,
                weatherBriefing = "오늘 날씨는 흐림입니다.",
                newsTitles = emptyList(),
                economyTitles = emptyList()
            )
        )
        assertEquals("오늘 날씨는 흐림입니다.", speech)
    }

    @Test
    fun `all empty gives blank speech`() {
        assertEquals("", BriefingComposer.compose(BriefingInput()))
    }

    @Test
    fun `formats numbered news block with ordinal words`() {
        val block = BriefingComposer.formatNewsBlock("최신 뉴스", listOf("가나다", "라마바?", "사아자!"))
        assertEquals("최신 뉴스 3건입니다. 첫째, 가나다. 둘째, 라마바? 셋째, 사아자!", block)
    }

    @Test
    fun `sanitizes quotes and brackets for speech`() {
        assertEquals("속보 대통령 발표", BriefingComposer.sanitizeForSpeech("[속보] \"대통령\" 발표"))
        assertNull(BriefingComposer.sanitizeForSpeech("   "))
        assertNull(BriefingComposer.sanitizeForSpeech(null))
    }

    @Test
    fun `news block skips blank titles and returns null when none`() {
        assertNull(BriefingComposer.formatNewsBlock("최신 뉴스", listOf(" ", "")))
        val block = BriefingComposer.formatNewsBlock("경제 뉴스", listOf(" ", "기사 하나"))
        assertEquals("경제 뉴스 1건입니다. 첫째, 기사 하나.", block)
        assertFalse(block.isNullOrBlank())
    }
}

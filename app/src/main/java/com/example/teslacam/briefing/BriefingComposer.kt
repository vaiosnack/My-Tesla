package com.example.teslacam.briefing

/**
 * 브리핑 문장 조합(순수 Kotlin — JVM 단위 테스트 대상).
 *
 * 순서: ① 차량 상태(배터리·주행가능거리·타이어·열림 경고) → ② 결빙 주의 + 날씨
 *       → ③ 최신뉴스 → ④ 경제뉴스.
 * 비어 있는 항목(오프라인·타임아웃 등으로 얻지 못한 항목)은 조용히 건너뛰고, 남은 항목만 자연스럽게 이어 읽는다.
 */
data class BriefingInput(
    val vehicleBriefing: String? = null,
    val safetyWarning: String? = null,
    val iceWarning: String? = null,
    val weatherBriefing: String? = null,
    val newsTitles: List<String> = emptyList(),
    val economyTitles: List<String> = emptyList()
)

object BriefingComposer {

    private val TTS_STRIP_REGEX = Regex("[\"'“”‘’\\[\\]()<>《》「」『』]")
    private val WHITESPACE_REGEX = Regex("\\s+")

    fun compose(input: BriefingInput): String {
        val parts = ArrayList<String>()
        input.vehicleBriefing?.takeIf { it.isNotBlank() }?.let { parts += it.trim() }
        input.safetyWarning?.takeIf { it.isNotBlank() }?.let { parts += it.trim() }
        input.iceWarning?.takeIf { it.isNotBlank() }?.let { parts += it.trim() }
        input.weatherBriefing?.takeIf { it.isNotBlank() }?.let { parts += it.trim() }
        formatNewsBlock("최신 뉴스", input.newsTitles)?.let { parts += it }
        formatNewsBlock("경제 뉴스", input.economyTitles)?.let { parts += it }
        return parts.joinToString(" ")
    }

    /**
     * 뉴스 제목 묶음을 TTS 문장으로 만든다.
     * 예: `최신 뉴스 2건입니다. 첫째, ○○. 둘째, ○○.`
     */
    fun formatNewsBlock(label: String, titles: List<String>): String? {
        val cleaned = titles.mapNotNull { sanitizeForSpeech(it) }.take(MAX_ITEMS)
        if (cleaned.isEmpty()) return null
        val builder = StringBuilder()
        builder.append("$label ${cleaned.size}건입니다.")
        cleaned.forEachIndexed { index, title ->
            builder.append(' ')
            builder.append(ordinal(index))
            builder.append(", ")
            builder.append(title)
            if (!title.endsWith(".") && !title.endsWith("?") && !title.endsWith("!")) builder.append('.')
        }
        return builder.toString()
    }

    fun sanitizeForSpeech(raw: String?): String? {
        var text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        text = TTS_STRIP_REGEX.replace(text, " ")
        text = WHITESPACE_REGEX.replace(text, " ").trim()
        return text.takeIf { it.isNotEmpty() }
    }

    private fun ordinal(index: Int): String = when (index) {
        0 -> "첫째"
        1 -> "둘째"
        2 -> "셋째"
        3 -> "넷째"
        4 -> "다섯째"
        5 -> "여섯째"
        6 -> "일곱째"
        7 -> "여덟째"
        8 -> "아홉째"
        else -> "열째"
    }

    private const val MAX_ITEMS = 10
}

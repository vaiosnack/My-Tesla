package com.example.teslacam.briefing

import java.util.Locale

/** Google 뉴스 RSS에서 읽은 기사 한 건. */
data class NewsItem(
    val title: String,
    val link: String = ""
)

/**
 * Google 뉴스 RSS(XML)에서 기사 제목을 꺼내 TTS로 읽기 좋게 정제한다(순수 Kotlin — JVM 단위 테스트 대상).
 *
 * - `<item>` 블록의 `<title>` / `<link>`만 읽는다. CDATA 구간도 처리한다.
 * - HTML 엔티티(`&amp;`, `&#39;` 등)를 디코딩하고 공백을 정리한다.
 * - 제목 끝의 언론사 접미사(` - 연합뉴스`, ` | 매일경제` 등)는 짧을 때만 떼어 낸다.
 * - 형식이 어긋나거나 기사가 없으면 예외 없이 빈 목록을 돌려준다.
 */
object NewsRssParser {

    private val ITEM_REGEX = Regex("<item(?:\\s[^>]*)?>(.*?)</item>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val TITLE_REGEX = Regex("<title(?:\\s[^>]*)?>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val LINK_REGEX = Regex("<link(?:\\s[^>]*)?>(.*?)</link>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val CDATA_REGEX = Regex("^\\s*<!\\[CDATA\\[(.*?)]]>\\s*$", setOf(RegexOption.DOT_MATCHES_ALL))
    private val TAG_REGEX = Regex("<[^>]+>")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val ENTITY_REGEX = Regex("&(#[0-9]+|#[xX][0-9a-fA-F]+|[a-zA-Z]+);")
    private val PUBLISHER_SUFFIX_REGEX = Regex("\\s+(?:-|\\||–|—|\\.{3})\\s*([^-|–—]{1,20})$")

    /** RSS XML 전체 문자열에서 상위 [limit]건의 기사 제목을 뽑는다. */
    fun parse(xml: String?, limit: Int = 3): List<NewsItem> {
        val text = xml?.trim().orEmpty()
        if (text.isEmpty() || limit <= 0) return emptyList()
        return try {
            val items = ArrayList<NewsItem>()
            for (match in ITEM_REGEX.findAll(text)) {
                if (items.size >= limit) break
                val block = match.groupValues[1]
                val rawTitle = extractTag(block, TITLE_REGEX) ?: continue
                val title = cleanTitle(rawTitle)
                if (title.isBlank()) continue
                val link = extractTag(block, LINK_REGEX)?.let { decodeEntities(it) }?.trim().orEmpty()
                items += NewsItem(title = title, link = link)
            }
            items
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** 제목 하나를 정제한다: CDATA 해제 → 태그 제거 → 엔티티 디코딩 → 언론사 접미사 제거 → 공백 정리. */
    fun cleanTitle(raw: String?): String {
        var text = raw?.trim().orEmpty()
        CDATA_REGEX.matchEntire(text)?.let { text = it.groupValues[1] }
        text = TAG_REGEX.replace(text, "")
        text = decodeEntities(text)
        text = WHITESPACE_REGEX.replace(text, " ").trim()
        text = stripPublisherSuffix(text)
        return text.trim()
    }

    /**
     * Google 뉴스 제목 끝의 ` - 언론사` 접미사를 떼어 낸다.
     * 접미사가 짧은 언론사 이름처럼 보일 때만 자르고, 문장 속 대시(예: `코로나 - 백신`)는 건드리지 않는다.
     */
    fun stripPublisherSuffix(title: String): String {
        val match = PUBLISHER_SUFFIX_REGEX.find(title) ?: return title
        val suffix = match.groupValues[1].trim()
        if (suffix.isEmpty()) return title
        // 접미사가 너무 길거나 문장부호가 들어 있으면 문장 일부로 보고 유지한다.
        if (suffix.length > 20 || suffix.any { it in "。.!?" }) return title
        val stripped = title.substring(0, match.range.first).trim()
        return if (stripped.length >= 4) stripped else title
    }

    /** HTML 엔티티를 문자로 되돌린다. */
    fun decodeEntities(input: String): String {
        if (!input.contains('&')) return input
        return try {
            ENTITY_REGEX.replace(input) { match ->
                val token = match.groupValues[1]
                when {
                    token.startsWith("#x", ignoreCase = true) -> {
                        token.substring(2).toIntOrNull(16)?.let { codePointToText(it) } ?: match.value
                    }
                    token.startsWith("#") -> {
                        token.substring(1).toIntOrNull()?.let { codePointToText(it) } ?: match.value
                    }
                    else -> when (token.lowercase(Locale.ROOT)) {
                        "amp" -> "&"
                        "lt" -> "<"
                        "gt" -> ">"
                        "quot" -> "\""
                        "apos", "#39" -> "'"
                        "nbsp" -> " "
                        "hellip" -> "…"
                        "middot" -> "·"
                        "lsquo" -> "‘"
                        "rsquo" -> "’"
                        "ldquo" -> "“"
                        "rdquo" -> "”"
                        "ndash" -> "–"
                        "mdash" -> "—"
                        else -> match.value
                    }
                }
            }
        } catch (e: Exception) {
            input
        }
    }

    private fun codePointToText(codePoint: Int): String {
        if (codePoint <= 0 || codePoint > 0x10FFFF) return ""
        return try {
            String(Character.toChars(codePoint))
        } catch (e: Exception) {
            ""
        }
    }

    private fun extractTag(block: String, regex: Regex): String? {
        val match = regex.find(block) ?: return null
        return match.groupValues[1].trim()
    }
}

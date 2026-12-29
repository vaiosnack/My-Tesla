package com.example.teslacam.briefing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewsRssParserTest {

    private val sampleRss = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0"><channel>
          <title>Google 뉴스</title>
          <item>
            <title>한국은행, 기준금리 동결 - 연합뉴스</title>
            <link>https://news.google.com/rss/articles/AAA1</link>
          </item>
          <item>
            <title><![CDATA[코스피 사상 최고치 &amp; 외국인 순매수]]></title>
            <link>https://news.google.com/rss/articles/AAA2</link>
          </item>
          <item>
            <title>내년 경제 전망 &#39;불확실성 확대&#39; | 매일경제</title>
            <link>https://news.google.com/rss/articles/AAA3</link>
          </item>
          <item>
            <title>네 번째 기사 - 한국경제</title>
            <link>https://news.google.com/rss/articles/AAA4</link>
          </item>
        </channel></rss>
    """.trimIndent()

    @Test
    fun `parses items up to limit`() {
        val items = NewsRssParser.parse(sampleRss, limit = 3)
        assertEquals(3, items.size)
        assertEquals("한국은행, 기준금리 동결", items[0].title)
        assertEquals("https://news.google.com/rss/articles/AAA1", items[0].link)
        assertEquals("코스피 사상 최고치 & 외국인 순매수", items[1].title)
        assertEquals("내년 경제 전망 '불확실성 확대'", items[2].title)
    }

    @Test
    fun `strips short publisher suffix only`() {
        assertEquals("기사 제목", NewsRssParser.cleanTitle("기사 제목 - 연합뉴스"))
        assertEquals("기사 제목", NewsRssParser.cleanTitle("기사 제목 | 매일경제"))
        assertEquals("기사 제목", NewsRssParser.cleanTitle("기사 제목 - 한국경제"))
    }

    @Test
    fun `keeps dash inside sentence untouched`() {
        val title = "코로나 - 백신 접종률 발표"
        assertEquals(title, NewsRssParser.cleanTitle(title))
    }

    @Test
    fun `decodes html entities and numeric entities`() {
        assertEquals("A & B < C > D \"E\" 'F'", NewsRssParser.decodeEntities("A &amp; B &lt; C &gt; D &quot;E&quot; &#39;F&#39;"))
        assertEquals("한글 “따옴표”", NewsRssParser.decodeEntities("한글 &ldquo;따옴표&rdquo;"))
        assertEquals("A B", NewsRssParser.decodeEntities("A&nbsp;B"))
    }

    @Test
    fun `invalid xml returns empty without throwing`() {
        assertTrue(NewsRssParser.parse("", 3).isEmpty())
        assertTrue(NewsRssParser.parse(null, 3).isEmpty())
        assertTrue(NewsRssParser.parse("<rss><channel></channel></rss>", 3).isEmpty())
        assertTrue(NewsRssParser.parse("not xml at all", 3).isEmpty())
        assertTrue(NewsRssParser.parse(sampleRss, 0).isEmpty())
    }

    @Test
    fun `title with only whitespace is skipped`() {
        val rss = "<rss><channel><item><title>   </title></item><item><title>좋은 기사 - 연합뉴스</title></item></channel></rss>"
        val items = NewsRssParser.parse(rss, 5)
        assertEquals(1, items.size)
        assertEquals("좋은 기사", items[0].title)
    }

    @Test
    fun `html tags inside title are removed`() {
        assertEquals("속보 주요 뉴스", NewsRssParser.cleanTitle("<b>속보</b> 주요 뉴스"))
        assertFalse(NewsRssParser.cleanTitle("  <i></i>  ").isNotEmpty())
    }
}

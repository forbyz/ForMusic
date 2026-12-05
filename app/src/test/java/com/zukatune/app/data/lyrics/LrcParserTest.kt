package com.zukatune.app.data.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {

    @Test
    fun `parses standard and multi-timestamp LRC lines sorted by time`() {
        val lrc = """
            [ti:Test Song]
            [ar:Test Artist]
            [00:10.50] First line
            [00:05.25] Earlier line
            [00:15.00][01:02.345] Repeated chorus
        """.trimIndent()

        val lines = LrcParser.parse(lrc)
        assertEquals(4, lines.size)
        assertEquals(5_250L, lines[0].timestampMs)
        assertEquals("Earlier line", lines[0].text)
        assertEquals(10_500L, lines[1].timestampMs)
        assertEquals("First line", lines[1].text)
        assertEquals(15_000L, lines[2].timestampMs)
        assertEquals("Repeated chorus", lines[2].text)
        assertEquals(62_345L, lines[3].timestampMs)
        assertEquals("Repeated chorus", lines[3].text)
    }

    @Test
    fun `applies offset tag and finds active line with binary search`() {
        val lrc = """
            [offset:500]
            [00:01.00] Line A
            [00:05.00] Line B
            [00:10.00] Line C
        """.trimIndent()

        val lines = LrcParser.parse(lrc)
        assertEquals(1_500L, lines[0].timestampMs)
        assertEquals(-1, LrcParser.findActiveLineIndex(lines, 1_000L))
        assertEquals(0, LrcParser.findActiveLineIndex(lines, 1_500L))
        assertEquals(0, LrcParser.findActiveLineIndex(lines, 5_499L))
        assertEquals(1, LrcParser.findActiveLineIndex(lines, 5_500L))
        assertEquals(2, LrcParser.findActiveLineIndex(lines, 99_000L))
    }

    @Test
    fun `returns empty list for plain text without LRC timestamps`() {
        val plain = "Just a plain lyric line\nAnother plain lyric line"
        val parsed = LrcParser.parse(plain)
        assertTrue(parsed.isEmpty())
    }

    @Test
    fun `decodes HTML entities in synced and plain lyrics`() {
        val lrc = "[00:02.00] Don&#39;t stop &amp; &quot;sing&quot;"
        val lines = LrcParser.parse(lrc)
        assertEquals(1, lines.size)
        assertEquals("Don't stop & \"sing\"", lines[0].text)
    }
}

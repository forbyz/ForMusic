package com.zukatune.app.playback

import com.zukatune.app.model.EnrichedLyricLine
import com.zukatune.app.model.LyricsEnhancement
import com.zukatune.app.model.LyricsLine
import com.zukatune.app.model.LyricsResult
import com.zukatune.app.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationLyricsFormatterTest {

    private val song = Song(
        videoId = "vid1",
        title = "Hati-Hati di Jalan",
        artist = "Tulus"
    )

    @Test
    fun `formats 1 active synced lyric line and schedules exact next transition delay`() {
        val lyrics = LyricsResult(
            videoId = "vid1",
            syncedLines = listOf(
                LyricsLine(5_000L, "Perjalanan membawamu"),
                LyricsLine(10_000L, "Bertemu denganku"),
                LyricsLine(12_000L, "Ku bertemu kamu"),
                LyricsLine(18_000L, "Sepertimu yang kucari")
            ),
            plainText = "Perjalanan membawamu",
            source = "LrcLib",
            isSynced = true
        )

        val intro = requireNotNull(NotificationLyricsFormatter.format(song, lyrics, positionMs = 1_000L))
        assertEquals(-1, intro.activeIndex)
        assertEquals("♪ Perjalanan membawamu", intro.activeLine)
        assertNull(intro.romajiLine)
        assertEquals(4_000L, intro.nextDelayMs)

        val active = requireNotNull(NotificationLyricsFormatter.format(song, lyrics, positionMs = 10_500L))
        assertEquals(1, active.activeIndex)
        assertEquals("Bertemu denganku", active.activeLine)
        assertNull(active.romajiLine)
        assertEquals("Hati-Hati di Jalan — Tulus", active.songHeader)
        assertFalse(active.isPaused)
        assertEquals(1, active.segmentCount)
        assertEquals(1_500L, active.nextDelayMs)
    }

    @Test
    fun `splits long lines over 34 chars with duration at least 2600ms into scroll segments`() {
        val longLine = "This is a remarkably long lyric line that definitely exceeds thirty four characters on mobile"
        val fortyCharLine = "Maybe you can show me how to love, maybe"
        val exactThresholdLine = "Exactly thirty four characters ok!"
        val lyrics = LyricsResult(
            videoId = "vid_long",
            syncedLines = listOf(
                LyricsLine(0L, longLine),
                LyricsLine(6_000L, "Short next line"),
                LyricsLine(8_000L, longLine),
                LyricsLine(9_800L, "Too short duration line"),
                LyricsLine(12_000L, fortyCharLine),
                LyricsLine(16_000L, exactThresholdLine),
                LyricsLine(20_000L, "End")
            ),
            plainText = longLine,
            source = "LrcLib",
            isSynced = true
        )

        val seg0 = requireNotNull(NotificationLyricsFormatter.format(song, lyrics, positionMs = 200L))
        assertTrue("Expected >= 2 segments for long line, got ${seg0.segmentCount}", seg0.segmentCount >= 2)
        assertEquals(0, seg0.segmentIndex)
        assertTrue(seg0.activeLine.startsWith("This is a"))
        assertNotNull(seg0.nextDelayMs)

        val midPos = (6_000L / seg0.segmentCount) + 100L
        val seg1 = requireNotNull(NotificationLyricsFormatter.format(song, lyrics, positionMs = midPos))
        assertEquals(1, seg1.segmentIndex)
        assertFalse("Second segment should advance beyond start", seg1.activeLine == seg0.activeLine)

        val endPos = 5_200L
        val segLast = requireNotNull(NotificationLyricsFormatter.format(song, lyrics, positionMs = endPos))
        assertEquals(segLast.segmentCount - 1, segLast.segmentIndex)
        assertTrue("Last segment should contain end of line", segLast.activeLine.endsWith("mobile"))
        assertEquals(800L, segLast.nextDelayMs)

        // Short duration (< 2600ms) -> stays as 1 segment without splitting
        val shortDur = requireNotNull(NotificationLyricsFormatter.format(song, lyrics, positionMs = 8_200L))
        assertEquals(1, shortDur.segmentCount)
        assertEquals(longLine, shortDur.activeLine)
        assertEquals(1_600L, shortDur.nextDelayMs)

        // 40-char line (like 720p Blinding Lights) with 4000ms duration -> splits cleanly into 2 balanced segments
        assertEquals(40, fortyCharLine.length)
        val fortySeg0 = requireNotNull(NotificationLyricsFormatter.format(song, lyrics, positionMs = 12_200L))
        assertEquals(2, fortySeg0.segmentCount)
        assertEquals(0, fortySeg0.segmentIndex)
        assertTrue(fortySeg0.activeLine.length <= 34)
        val fortySeg1 = requireNotNull(NotificationLyricsFormatter.format(song, lyrics, positionMs = 14_200L))
        assertEquals(2, fortySeg1.segmentCount)
        assertEquals(1, fortySeg1.segmentIndex)
        assertTrue(fortySeg1.activeLine.endsWith("maybe"))

        // <= 34-char line with 4000ms duration -> stays 1 segment
        assertEquals(34, exactThresholdLine.length)
        val atThreshold = requireNotNull(NotificationLyricsFormatter.format(song, lyrics, positionMs = 16_500L))
        assertEquals(1, atThreshold.segmentCount)
        assertEquals(exactThresholdLine, atThreshold.activeLine)
    }

    @Test
    fun `language rule shows romaji ONLY for Japanese lines and never emits Indonesian translation`() {
        val jpSong = Song(videoId = "ZRtdQ81jPUQ", title = "Idol", artist = "YOASOBI")
        val jpLyrics = LyricsResult(
            videoId = "ZRtdQ81jPUQ",
            syncedLines = listOf(
                LyricsLine(10_000L, "無敵の笑顔で荒らすメディア"),
                LyricsLine(15_000L, "You are my savior, my true savior")
            ),
            plainText = "無敵の笑顔で荒らすメディア",
            source = "LrcLib",
            isSynced = true
        )
        val enhancement = LyricsEnhancement(
            videoId = "ZRtdQ81jPUQ",
            hasJapanese = true,
            lines = listOf(
                EnrichedLyricLine(
                    timestampMs = 10_000L,
                    originalText = "無敵の笑顔で荒らすメディア",
                    romaji = "muteki no egao de arasu media",
                    translationId = "TERJEMAHAN_YANG_TIDAK_BOLEH_MUNCUL"
                ),
                EnrichedLyricLine(
                    timestampMs = 15_000L,
                    originalText = "You are my savior, my true savior",
                    romaji = null,
                    translationId = "TERJEMAHAN_BARAT_YANG_TIDAK_BOLEH_MUNCUL"
                )
            )
        )

        val jpFrame = requireNotNull(NotificationLyricsFormatter.format(jpSong, jpLyrics, positionMs = 11_000L, enhancement = enhancement))
        assertEquals("無敵の笑顔で荒らすメディア", jpFrame.activeLine)
        assertEquals("muteki no egao de arasu media", jpFrame.romajiLine)
        assertFalse(jpFrame.activeLine.contains("TERJEMAHAN"))
        assertFalse(jpFrame.romajiLine!!.contains("TERJEMAHAN"))

        val enLineInSameSong = requireNotNull(NotificationLyricsFormatter.format(jpSong, jpLyrics, positionMs = 16_000L, enhancement = enhancement))
        assertEquals("You are my savior, my true savior", enLineInSameSong.activeLine)
        assertNull(enLineInSameSong.romajiLine)

        // Fallback even when enhancement == null using poetic overrides / kana
        val pureKanaFallback = requireNotNull(NotificationLyricsFormatter.format(jpSong, jpLyrics, positionMs = 11_000L, enhancement = null))
        assertNotNull(pureKanaFallback.romajiLine)
        assertTrue(pureKanaFallback.romajiLine!!.contains("muteki", ignoreCase = true))

        // Western & Indonesian songs must always have romajiLine == null
        val enLyrics = LyricsResult(
            videoId = "fHI8X4OXluQ",
            syncedLines = listOf(LyricsLine(5_000L, "I've been tryna call")),
            plainText = "I've been tryna call",
            source = "LrcLib",
            isSynced = true
        )
        val enFrame = requireNotNull(
            NotificationLyricsFormatter.format(
                Song("fHI8X4OXluQ", "Blinding Lights", "The Weeknd"),
                enLyrics,
                positionMs = 6_000L
            )
        )
        assertEquals("I've been tryna call", enFrame.activeLine)
        assertNull(enFrame.romajiLine)
    }

    @Test
    fun `paused state preserves active line and returns null nextDelayMs for zero CPU wakeups`() {
        val jpSong = Song(videoId = "jp1", title = "Lemon", artist = "Kenshi Yonezu")
        val lyrics = LyricsResult(
            videoId = "jp1",
            syncedLines = listOf(
                LyricsLine(5_000L, "夢ならばどれほどよかったでしょう"),
                LyricsLine(12_000L, "未だにあなたのことを夢にみる")
            ),
            plainText = "夢ならばどれほどよかったでしょう",
            source = "LrcLib",
            isSynced = true
        )
        val enhancement = LyricsEnhancement(
            videoId = "jp1",
            hasJapanese = true,
            lines = listOf(
                EnrichedLyricLine(5_000L, "夢ならばどれほどよかったでしょう", romaji = "yume naraba dorehodo yokatta deshou")
            )
        )

        val paused = requireNotNull(
            NotificationLyricsFormatter.format(
                song = jpSong,
                lyrics = lyrics,
                positionMs = 7_500L,
                isPaused = true,
                enhancement = enhancement
            )
        )
        assertEquals(0, paused.activeIndex)
        assertEquals("夢ならばどれほどよかったでしょう", paused.activeLine)
        assertEquals("yume naraba dorehodo yokatta deshou", paused.romajiLine)
        assertTrue(paused.isPaused)
        assertTrue(paused.songHeader.contains("Dijeda"))
        assertNull(paused.nextDelayMs)
    }

    @Test
    fun `applies manual Sync Offset consistently with LyricsScreen`() {
        val lyrics = LyricsResult(
            videoId = "vid1",
            syncedLines = listOf(
                LyricsLine(5_000L, "Baris 1"),
                LyricsLine(10_000L, "Baris 2"),
                LyricsLine(14_000L, "Baris 3")
            ),
            plainText = "Baris 1",
            source = "LrcLib",
            isSynced = true
        )

        val shiftedAhead = requireNotNull(NotificationLyricsFormatter.format(song, lyrics, positionMs = 9_200L, offsetMs = 1_000L))
        assertEquals(1, shiftedAhead.activeIndex)
        assertEquals("Baris 2", shiftedAhead.activeLine)
        assertEquals(3_800L, shiftedAhead.nextDelayMs)

        val shiftedBehind = requireNotNull(NotificationLyricsFormatter.format(song, lyrics, positionMs = 5_200L, offsetMs = -1_000L))
        assertEquals(-1, shiftedBehind.activeIndex)
        assertEquals("♪ Baris 1", shiftedBehind.activeLine)
        assertEquals(800L, shiftedBehind.nextDelayMs)
    }

    @Test
    fun `returns null and disables notification for unsynced plain lyrics`() {
        val plainLyrics = LyricsResult(
            videoId = "vid1",
            syncedLines = emptyList(),
            plainText = "Baris pertama\nBaris kedua\nBaris ketiga",
            source = "YT Music",
            isSynced = false
        )

        assertFalse(NotificationLyricsFormatter.supportsNotification(plainLyrics))
        assertNull(NotificationLyricsFormatter.format(song, plainLyrics, positionMs = 30_000L))

        val emptySyncedLyrics = plainLyrics.copy(isSynced = true, syncedLines = emptyList())
        assertFalse(NotificationLyricsFormatter.supportsNotification(emptySyncedLyrics))
        assertNull(NotificationLyricsFormatter.format(song, emptySyncedLyrics, positionMs = 30_000L))
    }
}

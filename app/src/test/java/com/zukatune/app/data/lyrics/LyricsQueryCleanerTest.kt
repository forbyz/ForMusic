package com.zukatune.app.data.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsQueryCleanerTest {

    @Test
    fun `strips official video, audio, lyrics, MV, HD tags from title`() {
        assertEquals(
            "Blinding Lights",
            LyricsQueryCleaner.cleanTitle("Blinding Lights (Official Video)")
        )
        assertEquals(
            "Hati-Hati di Jalan",
            LyricsQueryCleaner.cleanTitle("Hati-Hati di Jalan (Official Music Video) [Lyrics]")
        )
        assertEquals(
            "Starboy",
            LyricsQueryCleaner.cleanTitle("Starboy (Official Audio) (Explicit) [HD]")
        )
        assertEquals(
            "Dynamite",
            LyricsQueryCleaner.cleanTitle("Dynamite [Official MV] - 4K Visualizer")
        )
        assertEquals(
            "Fix You",
            LyricsQueryCleaner.cleanTitle("Fix You (Live) (Remastered 2024)")
        )
    }

    @Test
    fun `strips feat clauses from title and artist`() {
        assertEquals(
            "STAY",
            LyricsQueryCleaner.cleanTitle("STAY (feat. Justin Bieber) (Official Video)")
        )
        assertEquals(
            "One Dance",
            LyricsQueryCleaner.cleanTitle("One Dance ft. WizKid & Kyla")
        )
        assertEquals(
            "The Kid LAROI",
            LyricsQueryCleaner.cleanArtist("The Kid LAROI & Justin Bieber")
        )
        assertEquals(
            "Daft Punk",
            LyricsQueryCleaner.cleanArtist("Daft Punk feat. Pharrell Williams")
        )
        assertEquals(
            "Tulus",
            LyricsQueryCleaner.cleanArtist("Tulus - Topic")
        )
        assertEquals(
            "Hindia",
            LyricsQueryCleaner.cleanArtist("Hindia, Nadin Amizah")
        )
    }

    @Test
    fun `cleans redundant artist prefix in youtube upload titles`() {
        val cleaned = LyricsQueryCleaner.clean(
            rawTitle = "Tulus - Hati-Hati di Jalan (Official Lyric Video)",
            rawArtist = "Tulus - Topic"
        )
        assertEquals("Hati-Hati di Jalan", cleaned.title)
        assertEquals("Tulus", cleaned.artist)
    }

    @Test
    fun `separates visual noise from BPM and version tags in versionAwareTitle and versionTags`() {
        val spedUp = LyricsQueryCleaner.clean("Cupid (Sped Up Version) [Official Audio]", "FIFTY FIFTY")
        assertEquals("Cupid", spedUp.title)
        assertEquals("Cupid (Sped Up Version)", spedUp.versionAwareTitle)
        assertTrue(VersionTag.SPED_UP in spedUp.versionTags)

        val live = LyricsQueryCleaner.clean("Fix You (Live) (Remastered 2024)", "Coldplay")
        assertEquals("Fix You", live.title)
        assertEquals("Fix You (Live)", live.versionAwareTitle)
        assertTrue(VersionTag.LIVE in live.versionTags)

        val slowed = LyricsQueryCleaner.clean("After Dark (Slowed + Reverb) [Lyrics]", "Mr.Kitty")
        assertTrue(VersionTag.SLOWED in slowed.versionTags)
        assertEquals("After Dark (Slowed + Reverb)", slowed.versionAwareTitle)

        // Regular song title containing word "Live" ("Live Forever") must NOT trigger LIVE version tag
        val oasis = LyricsQueryCleaner.clean("Live Forever (Remastered)", "Oasis")
        assertFalse(VersionTag.LIVE in oasis.versionTags)
    }

    @Test
    fun `disables auto-lyrics for unofficial remixes, douyin or tiktok edits, and non-original publishers`() {
        assertFalse(LyricsQueryCleaner.checkAutoLyricsEligibility("Toyoki (Douyin Remix)", "DJ Scuba 水猫").eligible)
        assertFalse(LyricsQueryCleaner.checkAutoLyricsEligibility("Toyoki - roi le remix とよき (3D × STEREO)", "Crystal Core CC").eligible)
        assertFalse(LyricsQueryCleaner.checkAutoLyricsEligibility("落淚 - 康熙 / TOYOKI SLOWED X REVERB VIRAL TIKTOK", "112K views").eligible)
        assertFalse(LyricsQueryCleaner.checkAutoLyricsEligibility("Song (Instrumental)", "Artist").eligible)
        assertFalse(LyricsQueryCleaner.checkAutoLyricsEligibility("Song", "Unknown Artist").eligible)
        assertFalse(LyricsQueryCleaner.checkAutoLyricsEligibility("Song", "").eligible)

        assertTrue(LyricsQueryCleaner.checkAutoLyricsEligibility("落泪", "康熙, TOYOKI").eligible)
        assertTrue(LyricsQueryCleaner.checkAutoLyricsEligibility("HEART ATTACK", "Toyoki").eligible)
        assertTrue(LyricsQueryCleaner.checkAutoLyricsEligibility("Cupid (Sped Up Version) [Official Audio]", "FIFTY FIFTY").eligible)
        assertTrue(LyricsQueryCleaner.checkAutoLyricsEligibility("Let Me Love You", "DJ Snake").eligible)
        assertTrue(LyricsQueryCleaner.checkAutoLyricsEligibility("Hati-Hati di Jalan", "Tulus").eligible)
    }
}

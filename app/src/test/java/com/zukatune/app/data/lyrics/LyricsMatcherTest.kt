package com.zukatune.app.data.lyrics

import com.zukatune.app.model.LyricsConfidence
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class LyricsMatcherTest {

    private val sampleLrc = """
        [00:05.00] First line of the song
        [00:12.00] Second line of the song
        [00:25.00] Third line of the song
        [00:40.00] Fourth line of the song
        [01:00.00] Fifth line of the song
        [01:20.00] Sixth line of the song
        [01:40.00] Seventh line of the song
        [02:00.00] Eighth line of the song
        [02:20.00] Ninth line of the song
        [02:45.00] Final line of the song
    """.trimIndent()

    @Test
    fun `rejects homonymous wrong-artist lyrics 100 percent`() {
        val cleaned = LyricsQueryCleaner.clean("Dynamite", "BTS")
        val query = LyricsQuery(
            videoId = "gdZLi9oWNZg",
            rawTitle = "Dynamite",
            rawArtist = "BTS",
            cleanTitle = cleaned.title,
            cleanArtist = cleaned.artist,
            allArtists = cleaned.allArtists,
            durationSeconds = 199
        )

        val taioCruz = LyricsCandidate(
            trackName = "Dynamite",
            artistName = "Taio Cruz",
            durationSeconds = 202,
            syncedLyricsRaw = sampleLrc,
            source = "LrcLib"
        )
        assertFalse(LyricsMatcher.evaluate(query, taioCruz).accepted)

        val rihannaStay = LyricsCandidate(
            trackName = "Stay",
            artistName = "Rihanna",
            durationSeconds = 240,
            syncedLyricsRaw = sampleLrc,
            source = "LrcLib"
        )
        val kidLaroiQuery = LyricsQuery(
            videoId = "kTJczUoc26U",
            rawTitle = "STAY (with Justin Bieber)",
            rawArtist = "The Kid LAROI & Justin Bieber",
            cleanTitle = "STAY",
            cleanArtist = "The Kid LAROI",
            allArtists = listOf("The Kid LAROI", "Justin Bieber"),
            durationSeconds = 141
        )
        assertFalse(LyricsMatcher.evaluate(kidLaroiQuery, rihannaStay).accepted)

        val gitaSempurna = LyricsCandidate(
            trackName = "Sempurna",
            artistName = "Gita Gutawa",
            durationSeconds = 268,
            syncedLyricsRaw = sampleLrc,
            source = "LrcLib"
        )
        val andraQuery = LyricsQuery(
            videoId = "semp1",
            rawTitle = "Sempurna",
            rawArtist = "Andra and The Backbone",
            cleanTitle = "Sempurna",
            cleanArtist = "Andra and The Backbone",
            allArtists = listOf("Andra and The Backbone"),
            durationSeconds = 268
        )
        assertFalse(LyricsMatcher.evaluate(andraQuery, gitaSempurna).accepted)
    }

    @Test
    fun `normalizes ampersand vs and, diacritics, Topic, VEVO, and multi-artist collabs`() {
        assertTrue(LyricsMatcher.artistsMatch(listOf("Andra & The Backbone"), "Andra and The Backbone"))
        assertTrue(LyricsMatcher.artistsMatch(listOf("Beyonce"), "Beyoncé"))
        assertTrue(LyricsMatcher.artistsMatch(listOf("Tulus - Topic"), "Tulus"))
        assertTrue(LyricsMatcher.artistsMatch(listOf("TaylorSwiftVEVO"), "TaylorSwift"))
        assertTrue(LyricsMatcher.artistsMatch(listOf("The Kid LAROI", "Justin Bieber"), "Justin Bieber"))
    }

    @Test
    fun `forbids studio synced LRC on sped-up or live version and downgrades to plain`() {
        val cleaned = LyricsQueryCleaner.clean("Cupid (Sped Up Version) [Official Audio]", "FIFTY FIFTY")
        val spedUpQuery = LyricsQuery(
            videoId = "cupid_sped",
            rawTitle = "Cupid (Sped Up Version) [Official Audio]",
            rawArtist = "FIFTY FIFTY",
            cleanTitle = cleaned.title,
            cleanArtist = cleaned.artist,
            versionAwareTitle = cleaned.versionAwareTitle,
            versionTags = cleaned.versionTags,
            allArtists = cleaned.allArtists,
            durationSeconds = 142
        )

        val studioCandidate = LyricsCandidate(
            trackName = "Cupid",
            artistName = "FIFTY FIFTY",
            durationSeconds = 174,
            syncedLyricsRaw = sampleLrc,
            plainLyricsRaw = "A hopeless romantic all my life",
            source = "LrcLib"
        )
        val eval = LyricsMatcher.evaluate(spedUpQuery, studioCandidate)
        assertTrue(eval.accepted)
        assertFalse("Studio LRC must NOT sync to Sped Up track", eval.allowSynced)
        assertEquals(LyricsConfidence.LOW, eval.confidence)
        assertTrue(eval.plainText.contains("hopeless romantic"))

        // Matching Live version within <=3s IS allowed Synced HIGH
        val liveCleaned = LyricsQueryCleaner.clean("Fix You (Live)", "Coldplay")
        val liveQuery = LyricsQuery(
            videoId = "fix_live",
            rawTitle = "Fix You (Live)",
            rawArtist = "Coldplay",
            cleanTitle = liveCleaned.title,
            cleanArtist = liveCleaned.artist,
            versionAwareTitle = liveCleaned.versionAwareTitle,
            versionTags = liveCleaned.versionTags,
            allArtists = liveCleaned.allArtists,
            durationSeconds = 290
        )
        val matchingLive = LyricsCandidate(
            trackName = "Fix You (Live)",
            artistName = "Coldplay",
            durationSeconds = 291,
            syncedLyricsRaw = "[00:10.00] When you try your best",
            source = "LrcLib"
        )
        val liveEval = LyricsMatcher.evaluate(liveQuery, matchingLive)
        assertTrue(liveEval.accepted && liveEval.allowSynced)
        assertEquals(LyricsConfidence.HIGH, liveEval.confidence)
    }

    @Test
    fun `enforces duration gates and LRC span sanity`() {
        val studioQuery = LyricsQuery(
            videoId = "v1",
            rawTitle = "Blinding Lights",
            rawArtist = "The Weeknd",
            cleanTitle = "Blinding Lights",
            cleanArtist = "The Weeknd",
            allArtists = listOf("The Weeknd"),
            durationSeconds = 200
        )

        val highEval = LyricsMatcher.evaluate(
            studioQuery,
            LyricsCandidate("Blinding Lights", "The Weeknd", durationSeconds = 201, syncedLyricsRaw = "[00:15.00] Yeah\n[03:10.00] End")
        )
        assertEquals(LyricsConfidence.HIGH, highEval.confidence)
        assertTrue(highEval.allowSynced)

        val medEval = LyricsMatcher.evaluate(
            studioQuery,
            LyricsCandidate("Blinding Lights", "The Weeknd", durationSeconds = 204, syncedLyricsRaw = "[00:15.00] Yeah\n[03:10.00] End")
        )
        assertEquals(LyricsConfidence.MEDIUM, medEval.confidence)
        assertTrue(medEval.allowSynced)

        val over6s = LyricsMatcher.evaluate(
            studioQuery,
            LyricsCandidate("Blinding Lights", "The Weeknd", durationSeconds = 212, syncedLyricsRaw = "[00:15.00] Yeah", plainLyricsRaw = "Yeah")
        )
        assertFalse("Duration diff >6s must forbid synced", over6s.allowSynced)

        // LRC last timestamp extends >8s past song duration -> forbid synced
        val tooLongSpan = LyricsMatcher.evaluate(
            studioQuery,
            LyricsCandidate("Blinding Lights", "The Weeknd", durationSeconds = 200, syncedLyricsRaw = "[00:10.00] Line 1\n[03:35.00] Beyond end")
        )
        assertFalse("LRC extending >8s past duration must forbid synced", tooLongSpan.allowSynced)

        // >= 10 lines ending at < 45% duration (e.g. 60s out of 200s = 30%) -> forbid synced
        val tenShortLines = (1..10).joinToString("\n") { i -> "[00:%02d.00] Line $i".format(i * 5) }
        val tooShortSpan = LyricsMatcher.evaluate(
            studioQuery,
            LyricsCandidate("Blinding Lights", "The Weeknd", durationSeconds = 200, syncedLyricsRaw = tenShortLines)
        )
        assertFalse("10+ line LRC ending <45% duration must forbid synced", tooShortSpan.allowSynced)
    }

    @Test
    fun `LrcLibProvider sends duration and album_name and falls back cleanly on empty search array`() = runBlocking {
        val pathsRequested = CopyOnWriteArrayList<String>()
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val running = AtomicBoolean(true)
        val serverThread = thread(isDaemon = true) {
            while (running.get()) {
                val sock = try { server.accept() } catch (_: Exception) { break }
                sock.use { s ->
                    val input = BufferedInputStream(s.getInputStream())
                    val firstLine = readLine(input) ?: return@use
                    while (true) {
                        val l = readLine(input) ?: break
                        if (l.isEmpty()) break
                    }
                    val path = firstLine.substringAfter(" ").substringBefore(" ")
                    pathsRequested.add(path)

                    val body = when {
                        path.startsWith("/api/get") -> """{"statusCode":404}"""
                        path.startsWith("/api/search?track_name=") -> "[]"
                        path.startsWith("/api/search?q=") -> """[
                            {"trackName":"Hati-Hati di Jalan","artistName":"Tulus","albumName":"Manusia","duration":242.0,"syncedLyrics":"[00:10.00] Perjalanan membawamu\n[03:50.00] Akhir"}
                        ]"""
                        else -> "[]"
                    }
                    val status = if (path.startsWith("/api/get")) "404 Not Found" else "200 OK"
                    val resp = "HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"
                    s.getOutputStream().write(resp.toByteArray())
                    s.getOutputStream().flush()
                }
            }
        }

        try {
            val client = OkHttpClient.Builder().connectionPool(ConnectionPool(2, 1, TimeUnit.MINUTES)).build()
            val provider = LrcLibProvider(httpClient = client, baseUrl = "http://127.0.0.1:${server.localPort}")
            val query = LyricsQuery(
                videoId = "tulus1",
                rawTitle = "Hati-Hati di Jalan",
                rawArtist = "Tulus",
                cleanTitle = "Hati-Hati di Jalan",
                cleanArtist = "Tulus",
                allArtists = listOf("Tulus"),
                album = "Manusia",
                durationSeconds = 242
            )

            val res = provider.fetch(query)
            assertNotNull(res)
            assertTrue(res!!.isSynced)
            assertEquals(LyricsConfidence.HIGH, res.confidence)

            val getReq = pathsRequested.first { it.startsWith("/api/get") }
            assertTrue("Should send duration to /api/get", getReq.contains("duration=242"))
            assertTrue("Should send album_name to /api/get", getReq.contains("album_name=Manusia"))
            assertTrue("Empty [] from /api/search?track_name= must trigger q= fallback", pathsRequested.any { it.startsWith("/api/search?q=") })
        } finally {
            running.set(false)
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun `SimpMusicProvider evaluates all data entries and skips mismatched index 0`() = runBlocking {
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val running = AtomicBoolean(true)
        val serverThread = thread(isDaemon = true) {
            while (running.get()) {
                val sock = try { server.accept() } catch (_: Exception) { break }
                sock.use { s ->
                    val input = BufferedInputStream(s.getInputStream())
                    while (true) {
                        val l = readLine(input) ?: break
                        if (l.isEmpty()) break
                    }
                    val body = """
                        {
                          "data": [
                            {
                              "songTitle": "Dynamite",
                              "artistName": "Taio Cruz",
                              "durationSeconds": 202,
                              "syncedLyrics": "[00:05.00] I throw my hands up"
                            },
                            {
                              "songTitle": "Dynamite",
                              "artistName": "BTS",
                              "durationSeconds": 199,
                              "syncedLyrics": "[00:08.00] Shoes on get up in the morn\n[03:10.00] Light it up like dynamite"
                            }
                          ]
                        }
                    """.trimIndent()
                    val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"
                    s.getOutputStream().write(resp.toByteArray())
                    s.getOutputStream().flush()
                }
            }
        }

        try {
            val client = OkHttpClient.Builder().connectionPool(ConnectionPool(2, 1, TimeUnit.MINUTES)).build()
            val provider = SimpMusicProvider(httpClient = client, baseUrl = "http://127.0.0.1:${server.localPort}")
            val res = provider.fetch(
                LyricsQuery(
                    videoId = "gdZLi9oWNZg",
                    rawTitle = "Dynamite",
                    rawArtist = "BTS",
                    cleanTitle = "Dynamite",
                    cleanArtist = "BTS",
                    allArtists = listOf("BTS"),
                    durationSeconds = 199
                )
            )
            assertNotNull(res)
            assertTrue(res!!.isSynced)
            assertTrue(res.plainText.contains("Shoes on get up in the morn"))
        } finally {
            running.set(false)
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun `rejects SimpMusic 9pqw42lCWxc Toyoki Douyin Remix duration-contradicting lyrics instead of downgrading to plain`() {
        val cleaned = LyricsQueryCleaner.clean("Toyoki (Douyin Remix)", "DJ Scuba 水猫")
        val query = LyricsQuery(
            videoId = "9pqw42lCWxc",
            rawTitle = "Toyoki (Douyin Remix)",
            rawArtist = "DJ Scuba 水猫",
            cleanTitle = cleaned.title,
            cleanArtist = cleaned.artist,
            versionAwareTitle = cleaned.versionAwareTitle,
            versionTags = cleaned.versionTags,
            allArtists = cleaned.allArtists,
            durationSeconds = 99
        )
        val simpCandidate = LyricsCandidate(
            trackName = "Toyoki (Douyin Remix)",
            artistName = "DJ Scuba 水猫",
            albumName = "Toyoki (Douyin Remix)",
            durationSeconds = 99,
            syncedLyricsRaw = "[00:05.00] Первая всегда топовая, бля\n[00:12.00] Big city life, қызық өмірім ай\n[03:59.47] Сағынамын Алматынымның көк-төбесін",
            plainLyricsRaw = "Первая всегда топовая, бля\nBig city life, қызық өмірім ай",
            source = "SimpMusic",
            isVideoIdMatch = true
        )
        val eval = LyricsMatcher.evaluate(query, simpCandidate)
        assertFalse("Contradictory 239s LRC on 99s remix MUST be rejected, never plain-downgraded", eval.accepted)

        // Even when title has no Remix tag, a 99s candidate with a 239s LRC contradicts itself and must be rejected
        val plainTitleQuery = LyricsQuery(
            videoId = "9pqw42lCWxc",
            rawTitle = "Toyoki",
            rawArtist = "DJ Scuba 水猫",
            cleanTitle = "Toyoki",
            cleanArtist = "DJ Scuba 水猫",
            allArtists = listOf("DJ Scuba 水猫"),
            durationSeconds = 99
        )
        val plainTitleEval = LyricsMatcher.evaluate(
            plainTitleQuery,
            simpCandidate.copy(trackName = "Toyoki")
        )
        assertFalse("Self-contradicting LRC span must be rejected", plainTitleEval.accepted)
    }

    @Test
    fun `rejects YouTube auto-caption noise, missing metadata on videoId matches, and unverified remix plain lyrics`() {
        val validQuery = LyricsQuery(
            videoId = "vid_test",
            rawTitle = "Blinding Lights",
            rawArtist = "The Weeknd",
            cleanTitle = "Blinding Lights",
            cleanArtist = "The Weeknd",
            allArtists = listOf("The Weeknd"),
            durationSeconds = 200
        )

        assertFalse(
            LyricsMatcher.evaluate(
                validQuery,
                LyricsCandidate(
                    trackName = "Blinding Lights",
                    artistName = "The Weeknd",
                    durationSeconds = 200,
                    plainLyricsRaw = "(\"Blinding Lights\")\n(upbeat music)",
                    source = "SimpMusic",
                    isVideoIdMatch = true
                )
            ).accepted
        )
        assertFalse(
            LyricsMatcher.evaluate(
                validQuery,
                LyricsCandidate(
                    trackName = "Blinding Lights",
                    artistName = "The Weeknd",
                    durationSeconds = 200,
                    syncedLyricsRaw = "[00:05.00] Sorry.\n[02:15.58] [music]",
                    plainLyricsRaw = "Sorry.\n[music]",
                    source = "SimpMusic",
                    isVideoIdMatch = true
                )
            ).accepted
        )

        // Missing artist/track on videoId match must still be rejected
        assertFalse(
            LyricsMatcher.evaluate(
                validQuery,
                LyricsCandidate(
                    trackName = "Blinding Lights",
                    artistName = "",
                    durationSeconds = 200,
                    plainLyricsRaw = "I've been tryna call",
                    source = "SimpMusic",
                    isVideoIdMatch = true
                )
            ).accepted
        )
        assertFalse(
            LyricsMatcher.evaluate(
                validQuery,
                LyricsCandidate(
                    trackName = "",
                    artistName = "The Weeknd",
                    durationSeconds = 200,
                    plainLyricsRaw = "I've been tryna call",
                    source = "SimpMusic",
                    isVideoIdMatch = true
                )
            ).accepted
        )
        assertFalse(
            LyricsMatcher.evaluate(
                validQuery.copy(cleanArtist = "", allArtists = emptyList()),
                LyricsCandidate(
                    trackName = "Blinding Lights",
                    artistName = "The Weeknd",
                    durationSeconds = 200,
                    plainLyricsRaw = "I've been tryna call",
                    source = "SimpMusic",
                    isVideoIdMatch = true
                )
            ).accepted
        )

        // Studio duration mismatch > 25s must be rejected
        assertFalse(
            LyricsMatcher.evaluate(
                validQuery,
                LyricsCandidate(
                    trackName = "Blinding Lights",
                    artistName = "The Weeknd",
                    durationSeconds = 240,
                    plainLyricsRaw = "I've been tryna call",
                    source = "LrcLib"
                )
            ).accepted
        )

        // Plain-only SimpMusic match on REMIX query must be rejected
        val remixQuery = LyricsQuery(
            videoId = "remix1",
            rawTitle = "Blinding Lights (Remix)",
            rawArtist = "The Weeknd",
            cleanTitle = "Blinding Lights",
            cleanArtist = "The Weeknd",
            versionAwareTitle = "Blinding Lights (Remix)",
            versionTags = setOf(VersionTag.REMIX),
            allArtists = listOf("The Weeknd"),
            durationSeconds = 180
        )
        assertFalse(
            LyricsMatcher.evaluate(
                remixQuery,
                LyricsCandidate(
                    trackName = "Blinding Lights (Remix)",
                    artistName = "The Weeknd",
                    durationSeconds = 180,
                    plainLyricsRaw = "I've been tryna call",
                    source = "SimpMusic",
                    isVideoIdMatch = true
                )
            ).accepted
        )
    }

    @Test
    fun `accepts legitimate CJK original track and tightens title matching`() {
        val originalQuery = LyricsQuery(
            videoId = "_RC9rJnhfy8",
            rawTitle = "落泪",
            rawArtist = "康熙, TOYOKI",
            cleanTitle = "落泪",
            cleanArtist = "康熙",
            allArtists = listOf("康熙", "TOYOKI"),
            durationSeconds = 205
        )
        val originalCand = LyricsCandidate(
            trackName = "落泪",
            artistName = "康熙, TOYOKI",
            durationSeconds = 205,
            syncedLyricsRaw = "[00:12.00] 我真的特别爱你\n[02:53.04] 为什么你会落泪",
            source = "SimpMusic",
            isVideoIdMatch = true
        )
        val eval = LyricsMatcher.evaluate(originalQuery, originalCand)
        assertTrue(eval.accepted)
        assertTrue(eval.allowSynced)
        assertEquals(LyricsConfidence.HIGH, eval.confidence)

        assertFalse(LyricsMatcher.titlesMatch("Love", "I Love You Forever"))
        assertFalse(LyricsMatcher.titlesMatch("", "Blinding Lights"))
        assertFalse(LyricsMatcher.titlesMatch("Blinding Lights", ""))
        assertTrue(LyricsMatcher.titlesMatch("Hati-Hati di Jalan", "Hati Hati di Jalan"))
        assertTrue(LyricsMatcher.titlesMatch("STAY", "Stay (with Justin Bieber)"))
    }

    private fun readLine(input: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toString("US-ASCII")
            if (b == '\n'.code) return buf.toString("US-ASCII").trimEnd('\r')
            buf.write(b)
        }
    }
}

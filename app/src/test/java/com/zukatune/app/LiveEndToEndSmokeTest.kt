package com.zukatune.app

import com.zukatune.app.data.innertube.InnerTubeClient
import com.zukatune.app.data.lyrics.JapaneseRomajiEngine
import com.zukatune.app.data.lyrics.LrcLibProvider
import com.zukatune.app.data.lyrics.LyricsMatcher
import com.zukatune.app.data.lyrics.LyricsQuery
import com.zukatune.app.data.lyrics.LyricsQueryCleaner
import com.zukatune.app.data.lyrics.LyricsRepository
import com.zukatune.app.data.lyrics.LyricsTranslator
import com.zukatune.app.data.lyrics.NetEaseRomajiProvider
import com.zukatune.app.data.lyrics.SimpMusicProvider
import com.zukatune.app.data.lyrics.YouTubeMusicLyricsProvider
import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.data.stream.ChunkedAudioDataSource
import com.zukatune.app.data.stream.ChunkedHttpStatusException
import com.zukatune.app.data.stream.ChunkedStreamSession
import com.zukatune.app.data.stream.StreamResolver
import com.zukatune.app.model.AudioQuality
import com.zukatune.app.model.LyricsLine
import com.zukatune.app.model.LyricsResult
import com.zukatune.app.model.RomajiLongVowelMode
import com.zukatune.app.model.Song
import com.zukatune.app.playback.NotificationLyricsFormatter
import com.zukatune.app.playback.RadioQueueEngine
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * Optional live Lapis-2 pipeline verification test across all 4 PRD v2.0 pillars.
 * Run with: .\gradlew.bat testDebugUnitTest -DrunLiveTests=true
 */
class LiveEndToEndSmokeTest {

    @Test
    fun `verifies live multi-chunk streaming, artist resolution, 4-scene radio queue, and precision lyrics`() = runBlocking {
        assumeTrue(
            "Skipping live network test (set -DrunLiveTests=true to run)",
            System.getProperty("runLiveTests") == "true"
        )

        val innerTube = InnerTubeClient(NetworkClient.okHttpClient)
        val resolver = StreamResolver(innerTube, NetworkClient.okHttpClient)

        // 1. Streaming Multi-Chunk (>= 2.5 MB sequential read via ChunkedStreamSession -> googlevideo.com)
        val idSongs = innerTube.searchSongs("Tulus Hati Hati di Jalan")
        assertFalse("Search returned empty", idSongs.isEmpty())
        val tulusSong = idSongs.first()
        println("LIVE_CHECK Search '${tulusSong.title} - ${tulusSong.artist}' (${tulusSong.videoId}, browseId=${tulusSong.artistBrowseId})")
        assertNotNull("Expected artistBrowseId for official Tulus search hit", tulusSong.artistBrowseId)

        val excludedClients = mutableSetOf<String>()
        var succeededClient: String? = null
        var succeededBytes = 0
        var lastError: Throwable? = null

        for (attempt in 1..3) {
            val tStream = System.currentTimeMillis()
            val resolved = resolver.resolve(
                tulusSong.videoId,
                AudioQuality.HIGH,
                excludeClients = excludedClients
            )
            val resolveMs = System.currentTimeMillis() - tStream
            assertNotNull("StreamResolver returned null on attempt $attempt (excluded=$excludedClients)", resolved)
            val current = resolved!!
            println(
                "LIVE_CHECK Attempt $attempt stream resolved via ${current.sourceClient} " +
                    "(${current.mimeType}, ${current.bitrate / 1000}kbps, len=${current.contentLength}) in ${resolveMs}ms"
            )

            val session = ChunkedStreamSession(callFactory = NetworkClient.streamingOkHttpClient)
            val headers = buildMap {
                put("User-Agent", current.userAgent)
                if (current.contentLength > 0L) {
                    put(ChunkedAudioDataSource.HEADER_CONTENT_LENGTH_HINT, current.contentLength.toString())
                }
            }
            val tMulti = System.currentTimeMillis()
            val targetBytes = 2_600_000
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            try {
                session.open(current.url, position = 0L, length = ChunkedStreamSession.LENGTH_UNSET, headers = headers)
                while (out.size() < targetBytes) {
                    val r = session.read(buf, 0, buf.size)
                    if (r == -1) break
                    out.write(buf, 0, r)
                }
                println(
                    "LIVE_CHECK Multi-chunk (${current.sourceClient}) read=${out.size()} bytes " +
                        "in ${System.currentTimeMillis() - tMulti}ms"
                )
                succeededClient = current.sourceClient
                succeededBytes = out.size()
                break
            } catch (e: ChunkedHttpStatusException) {
                println(
                    "LIVE_CHECK Client ${current.sourceClient} HTTP ${e.code} at " +
                        "readPosition=${session.readPosition} outSize=${out.size()}: ${e.message}"
                )
                lastError = e
                if (e.code == 403 || e.code == 410) {
                    excludedClients.add(current.sourceClient)
                } else {
                    throw e
                }
            } catch (t: Throwable) {
                println(
                    "LIVE_CHECK Multi-chunk (${current.sourceClient}) failed at " +
                        "readPosition=${session.readPosition} outSize=${out.size()} msg=${t.message}"
                )
                throw t
            } finally {
                session.close()
            }
        }

        assertNotNull("All InnerTube streaming clients failed HTTP 403/410: $excludedClients (${lastError?.message})", succeededClient)
        assertTrue("Expected >= 2.5 MB sequential read from $succeededClient, got $succeededBytes", succeededBytes >= 2_500_000)

        val fallbackResolved = resolver.resolve(
            tulusSong.videoId,
            AudioQuality.MEDIUM,
            excludeClients = excludedClients + succeededClient!!
        )
        if (fallbackResolved != null) {
            assertFalse("Fallback client must differ from $succeededClient", fallbackResolved.sourceClient == succeededClient)
            println("LIVE_CHECK Cross-client fallback resolved via ${fallbackResolved.sourceClient}")
        } else {
            println("LIVE_CHECK No additional non-excluded client left after excluding ${excludedClients + succeededClient}")
        }

        // 2. Artist Resolution (Official artist with browseId + fallback lookup without browseId)
        val tulusPage = innerTube.getArtistPage(tulusSong.artistBrowseId, tulusSong.artist)
        println("LIVE_CHECK ArtistPage[Tulus]: topSongs=${tulusPage.topSongs.size} albums=${tulusPage.albums.size} singles=${tulusPage.singles.size} related=${tulusPage.relatedArtists.size}")
        assertTrue("Expected Tulus topSongs", tulusPage.topSongs.isNotEmpty())
        assertTrue("Expected Tulus relatedArtists", tulusPage.relatedArtists.isNotEmpty())

        val weekndSearch = innerTube.searchSongs("The Weeknd Blinding Lights").first()
        val weekndPage = innerTube.getArtistPage(weekndSearch.artistBrowseId, weekndSearch.artist)
        println("LIVE_CHECK ArtistPage[The Weeknd]: topSongs=${weekndPage.topSongs.size} albums=${weekndPage.albums.size} related=${weekndPage.relatedArtists.size}")
        assertTrue("Expected The Weeknd topSongs", weekndPage.topSongs.isNotEmpty())
        assertTrue("Expected The Weeknd relatedArtists", weekndPage.relatedArtists.isNotEmpty())

        val fallbackArtistPage = innerTube.getArtistPage(browseId = null, artistName = "Nadin Amizah")
        println("LIVE_CHECK ArtistPage[Fallback Nadin Amizah]: topSongs=${fallbackArtistPage.topSongs.size}")
        assertTrue("Expected fallback artist page to contain songs", fallbackArtistPage.topSongs.isNotEmpty())

        // 3. Non-Playlist Genre-Aware Queue across 4 scenes
        val scenes = listOf(
            "Indo Pop/Indie" to "Tulus Hati Hati di Jalan",
            "Western Synth-Pop" to "The Weeknd Blinding Lights",
            "J-Pop/Anime" to "YOASOBI Idol",
            "Lo-Fi/Instrumental" to "Lofi Hip Hop Beats"
        )
        for ((sceneLabel, queryText) in scenes) {
            val seed = innerTube.searchSongs(queryText).firstOrNull()
            assertNotNull("Seed search empty for $sceneLabel ($queryText)", seed)
            val next = innerTube.getNextQueueAndLyricsId(seed!!.videoId, includeRadio = true)
            val related = next.relatedBrowseId?.let { innerTube.getRelatedContext(it) }
            val candidates = buildList {
                addAll(next.songs)
                related?.songs?.let { addAll(it) }
            }
            val selected = RadioQueueEngine.selectNextBatch(
                seedSong = seed,
                lastTrack = seed,
                candidates = candidates,
                relatedContext = related,
                existingQueue = listOf(seed),
                maxCount = 10
            )
            println("LIVE_CHECK Radio[$sceneLabel]: raw=${next.songs.size} relatedSongs=${related?.songs?.size ?: 0} selected=${selected.size} cont=${next.continuationToken != null} relatedId=${next.relatedBrowseId}")

            // Assert 0 semantic duplicates, 0 consecutive same artist, 0 karaoke / >10m on studio seed, continuation/related present
            val semKeys = selected.map { RadioQueueEngine.semanticKey(it) }
            assertEquals("Semantic duplicates found in $sceneLabel", semKeys.size, semKeys.toSet().size)
            for (i in 1 until selected.size) {
                val prevA = selected[i - 1].resolvedArtists().firstOrNull()?.name ?: selected[i - 1].artist
                val curA = selected[i].resolvedArtists().firstOrNull()?.name ?: selected[i].artist
                assertFalse("Consecutive same artist in $sceneLabel: $curA", prevA.equals(curA, ignoreCase = true))
            }
            assertTrue("Expected >0 selected tracks in $sceneLabel", selected.isNotEmpty())
            assertTrue("Expected continuationToken or relatedBrowseId in $sceneLabel", next.continuationToken != null || next.relatedBrowseId != null)
        }

        // 4. Adversarial Live Lyrics
        val providers = listOf(
            LrcLibProvider(NetworkClient.okHttpClient),
            SimpMusicProvider(NetworkClient.okHttpClient),
            YouTubeMusicLyricsProvider(innerTube)
        )

        // 4a. Studio Indonesian (Tulus) & Studio Intl (Blinding Lights)
        val cleanedTulus = LyricsQueryCleaner.clean(tulusSong.title, tulusSong.artist)
        val tulusLyrics = LyricsRepository.fetchParallel(
            query = LyricsQuery(
                videoId = tulusSong.videoId,
                rawTitle = tulusSong.title,
                rawArtist = tulusSong.artist,
                cleanTitle = cleanedTulus.title,
                cleanArtist = cleanedTulus.artist,
                versionAwareTitle = cleanedTulus.versionAwareTitle,
                versionTags = cleanedTulus.versionTags,
                allArtists = cleanedTulus.allArtists,
                album = tulusSong.album,
                durationSeconds = tulusSong.durationSeconds
            ),
            activeProviders = providers
        )
        println("LIVE_CHECK Lyrics[Tulus]: hit=${tulusLyrics != null} source=${tulusLyrics?.source} synced=${tulusLyrics?.isSynced}")
        assertNotNull("Expected lyrics for Tulus", tulusLyrics)

        val blindingLyrics = LyricsRepository.fetchParallel(
            query = LyricsQuery(
                videoId = "fHI8X4OXluQ",
                rawTitle = "Blinding Lights (Official Audio)",
                rawArtist = "The Weeknd - Topic",
                cleanTitle = "Blinding Lights",
                cleanArtist = "The Weeknd",
                allArtists = listOf("The Weeknd"),
                durationSeconds = 200
            ),
            activeProviders = providers
        )
        println("LIVE_CHECK Lyrics[Blinding Lights]: hit=${blindingLyrics != null} source=${blindingLyrics?.source} synced=${blindingLyrics?.isSynced}")
        assertNotNull("Expected synced lyrics for Blinding Lights", blindingLyrics)
        assertTrue("Expected synced lyrics for Blinding Lights", blindingLyrics!!.isSynced)

        // 4b. Homonymous title: Dynamite (BTS) vs Dynamite (Taio Cruz) -> 0% wrong artist
        val btsDynamite = LyricsRepository.fetchParallel(
            query = LyricsQuery(
                videoId = "gdZLi9oWNZg",
                rawTitle = "Dynamite",
                rawArtist = "BTS",
                cleanTitle = "Dynamite",
                cleanArtist = "BTS",
                allArtists = listOf("BTS"),
                durationSeconds = 199
            ),
            activeProviders = providers
        )
        println("LIVE_CHECK Lyrics[Dynamite BTS]: hit=${btsDynamite != null} source=${btsDynamite?.source} synced=${btsDynamite?.isSynced}")
        assertNotNull("Expected lyrics for BTS Dynamite", btsDynamite)
        assertFalse(
            "BTS Dynamite must NOT return Taio Cruz lyrics",
            btsDynamite!!.plainText.contains("throw my hands up in the air sometimes", ignoreCase = true)
        )

        // 4c. BPM / Version: Sped Up Cupid (142s) must NOT sync studio LRC (174s)
        val spedUpCleaned = LyricsQueryCleaner.clean("Cupid (Sped Up Version)", "FIFTY FIFTY")
        val cupidSpedUp = LyricsRepository.fetchParallel(
            query = LyricsQuery(
                videoId = "cupid_sped_live_test",
                rawTitle = "Cupid (Sped Up Version)",
                rawArtist = "FIFTY FIFTY",
                cleanTitle = spedUpCleaned.title,
                cleanArtist = spedUpCleaned.artist,
                versionAwareTitle = spedUpCleaned.versionAwareTitle,
                versionTags = spedUpCleaned.versionTags,
                allArtists = spedUpCleaned.allArtists,
                durationSeconds = 142
            ),
            activeProviders = listOf(LrcLibProvider(NetworkClient.okHttpClient))
        )
        println("LIVE_CHECK Lyrics[Cupid Sped Up]: hit=${cupidSpedUp != null} synced=${cupidSpedUp?.isSynced}")
        if (cupidSpedUp != null && cupidSpedUp.isSynced) {
            // If synced, last timestamp must respect 142s + 8s span sanity (not 174s studio LRC)
            assertTrue(cupidSpedUp.syncedLines.last().timestampMs <= 150_000L)
        }
        assertTrue(LyricsMatcher.artistsMatch(listOf("BTS"), "BTS"))

        // 5. Opsi A Live Japanese Romaji, Ruby/Ateji, Batch Indonesian Translation, & NetEase romalrc check
        val translator = LyricsTranslator(NetworkClient.okHttpClient)
        val sampleLines = listOf("無敵の笑顔で荒らすメディア", "一番星の生まれ変わり")
        val translationResult = translator.translateAndRomaji(
            lines = sampleLines,
            hasJapanese = true,
            needTranslation = true,
            needRomaji = true
        )
        println("LIVE_CHECK LyricsTranslator: id[0]=${translationResult.translationsId[0]} | romaji[0]=${translationResult.googleRomaji[0]} | romaji[1]=${translationResult.googleRomaji[1]}")
        assertFalse("Expected non-blank Indonesian translation for line 0", translationResult.translationsId[0].isNullOrBlank())
        assertFalse("Expected non-blank Indonesian translation for line 1", translationResult.translationsId[1].isNullOrBlank())
        assertFalse("Expected non-blank Google dt=rm romaji for line 0", translationResult.googleRomaji[0].isNullOrBlank())
        assertFalse("Expected non-blank Google dt=rm romaji for line 1", translationResult.googleRomaji[1].isNullOrBlank())
        assertFalse("Google dt=rm line 0 must not leak [1 marker", translationResult.googleRomaji[0]!!.contains("[1"))

        val processedLine = JapaneseRomajiEngine.processLine(
            text = sampleLines[0],
            phoneticRomaji = translationResult.googleRomaji[0],
            mode = RomajiLongVowelMode.DIGRAPH
        )
        println("LIVE_CHECK ProcessedJapaneseLine: romaji='${processedLine.romaji}' ruby=${processedLine.rubySegments.joinToString { "${it.surface}[${it.readingHiragana.orEmpty()}]" }}")
        assertTrue("Expected non-blank processed romaji", processedLine.romaji.isNotBlank())
        val mutekiSeg = processedLine.rubySegments.firstOrNull { it.surface == "無敵" }
        assertNotNull("Expected ruby segment for 無敵", mutekiSeg)
        assertEquals("むてき", mutekiSeg!!.readingHiragana)

        val netEaseRomaji = runCatching {
            NetEaseRomajiProvider(NetworkClient.okHttpClient).fetchNativeRomaji(
                song = Song(
                    videoId = "ZRtdQ81jPUQ",
                    title = "アイドル",
                    artist = "YOASOBI",
                    durationSeconds = 213
                ),
                lyrics = LyricsResult(
                    videoId = "ZRtdQ81jPUQ",
                    syncedLines = listOf(
                        LyricsLine(15_000L, sampleLines[0]),
                        LyricsLine(19_000L, sampleLines[1])
                    ),
                    plainText = sampleLines.joinToString("\n"),
                    source = "LiveSmoke",
                    isSynced = true
                )
            )
        }.getOrElse { e ->
            println("LIVE_CHECK NetEase romalrc graceful error: ${e.message}")
            emptyMap()
        }
        println("LIVE_CHECK NetEase romalrc matchedLines=${netEaseRomaji.size}")

        // 6. ZukaTune v2.2: Thumbnail fallback HTTP 200 valid image & Notification 1-line lyrics JP vs EN
        val tulusThumbUrls = tulusSong.thumbnailFallbackUrls(512)
        assertTrue("Expected thumbnail fallback URLs", tulusThumbUrls.isNotEmpty())
        val nonOfficialSong = Song(
            videoId = "fHI8X4OXluQ",
            title = "Blinding Lights",
            artist = "The Weeknd",
            thumbnailUrl = ""
        )
        val nonOfficialUrls = nonOfficialSong.thumbnailFallbackUrls(512)
        assertTrue("Expected sddefault/hqdefault fallbacks", nonOfficialUrls.size >= 2)

        for ((label, candidates) in listOf("Official" to tulusThumbUrls, "NonOfficial" to nonOfficialUrls)) {
            var validImageUrl: String? = null
            for (url in candidates) {
                val req = Request.Builder().url(url).get().build()
                runCatching {
                    NetworkClient.okHttpClient.newCall(req).execute().use { resp ->
                        val ct = resp.header("Content-Type").orEmpty()
                        val bytes = resp.body?.bytes()
                        if (resp.isSuccessful && ct.startsWith("image/") && bytes != null && bytes.isNotEmpty()) {
                            validImageUrl = "$url (${resp.code}, $ct, ${bytes.size}B)"
                        }
                    }
                }
                if (validImageUrl != null) break
            }
            println("LIVE_CHECK Thumbnail[$label]: $validImageUrl")
            assertNotNull("Expected HTTP 200 valid image for $label thumbnail candidates=$candidates", validImageUrl)
        }

        // Notification 1-line formatting: YOASOBI Idol (JP -> Romaji) vs Blinding Lights (EN -> no Romaji)
        val idolSong = Song(videoId = "ZRtdQ81jPUQ", title = "Idol", artist = "YOASOBI", durationSeconds = 213)
        val idolLyrics = LyricsResult(
            videoId = "ZRtdQ81jPUQ",
            syncedLines = listOf(LyricsLine(15_000L, sampleLines[0])),
            plainText = sampleLines[0],
            source = "LiveSmoke",
            isSynced = true
        )
        val idolEnhancement = com.zukatune.app.model.LyricsEnhancement(
            videoId = "ZRtdQ81jPUQ",
            hasJapanese = true,
            lines = listOf(
                com.zukatune.app.model.EnrichedLyricLine(
                    timestampMs = 15_000L,
                    originalText = sampleLines[0],
                    romaji = processedLine.romaji
                )
            )
        )
        val jpNotifFrame = requireNotNull(
            NotificationLyricsFormatter.format(
                song = idolSong,
                lyrics = idolLyrics,
                positionMs = 16_000L,
                enhancement = idolEnhancement
            )
        )
        println("LIVE_CHECK NotifLyrics[JP]: line='${jpNotifFrame.activeLine}' romaji='${jpNotifFrame.romajiLine}'")
        assertNotNull("Expected Romaji on Japanese notification lyric", jpNotifFrame.romajiLine)

        val enNotifFrame = requireNotNull(
            NotificationLyricsFormatter.format(
                song = nonOfficialSong,
                lyrics = blindingLyrics,
                positionMs = (blindingLyrics.syncedLines.firstOrNull()?.timestampMs ?: 10_000L) + 500L
            )
        )
        println("LIVE_CHECK NotifLyrics[EN]: line='${enNotifFrame.activeLine}' romaji=${enNotifFrame.romajiLine}")
        assertNull("Western song must NOT show Romaji in notification", enNotifFrame.romajiLine)
    }
}

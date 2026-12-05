package com.zukatune.app.data.lyrics

import com.zukatune.app.model.LyricsConfidence
import com.zukatune.app.model.LyricsLine
import com.zukatune.app.model.LyricsResult
import com.zukatune.app.model.Song
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class LyricsRepositoryRaceTest {

    private val sampleQuery = LyricsQuery(
        videoId = "vid123",
        rawTitle = "Test Song",
        rawArtist = "Test Artist",
        cleanTitle = "Test Song",
        cleanArtist = "Test Artist"
    )

    @Test
    fun `continues waiting when first provider returns null and prefers synced within grace window`() = runBlocking {
        val nullFast = object : LyricsProvider {
            override val name = "NullFast"
            override suspend fun fetch(query: LyricsQuery): LyricsResult? = null
        }
        val plainFast = object : LyricsProvider {
            override val name = "PlainFast"
            override suspend fun fetch(query: LyricsQuery): LyricsResult {
                delay(40)
                return LyricsResult(query.videoId, emptyList(), "Plain line", name, isSynced = false)
            }
        }
        val syncedWithinGrace = object : LyricsProvider {
            override val name = "SyncedWinner"
            override suspend fun fetch(query: LyricsQuery): LyricsResult {
                delay(150)
                return LyricsResult(
                    query.videoId,
                    listOf(LyricsLine(1000L, "Synced line")),
                    "Synced line",
                    name,
                    isSynced = true,
                    confidence = LyricsConfidence.HIGH
                )
            }
        }

        val res = LyricsRepository.fetchParallel(
            query = sampleQuery,
            activeProviders = listOf(nullFast, plainFast, syncedWithinGrace),
            providerTimeoutMs = 2_000L,
            syncedGraceMs = 600L
        )
        assertNotNull(res)
        assertTrue(res!!.isSynced)
        assertEquals("SyncedWinner", res.source)
    }

    @Test
    fun `returns plain lyrics once synced grace period expires`() = runBlocking {
        val plainFast = object : LyricsProvider {
            override val name = "PlainFast"
            override suspend fun fetch(query: LyricsQuery): LyricsResult {
                delay(20)
                return LyricsResult(query.videoId, emptyList(), "Plain line", name, isSynced = false)
            }
        }
        val syncedTooSlow = object : LyricsProvider {
            override val name = "SyncedSlow"
            override suspend fun fetch(query: LyricsQuery): LyricsResult {
                delay(1_000)
                return LyricsResult(
                    query.videoId,
                    listOf(LyricsLine(1000L, "Too late")),
                    "Too late",
                    name,
                    isSynced = true,
                    confidence = LyricsConfidence.HIGH
                )
            }
        }

        val res = LyricsRepository.fetchParallel(
            query = sampleQuery,
            activeProviders = listOf(plainFast, syncedTooSlow),
            providerTimeoutMs = 2_000L,
            syncedGraceMs = 250L
        )
        assertNotNull(res)
        assertEquals("PlainFast", res!!.source)
    }

    @Test
    fun `medium confidence synced waits up to 700ms grace for high confidence winner`() = runBlocking {
        val mediumFast = object : LyricsProvider {
            override val name = "MediumFast"
            override suspend fun fetch(query: LyricsQuery): LyricsResult {
                delay(20)
                return LyricsResult(
                    query.videoId,
                    listOf(LyricsLine(1000L, "Med line")),
                    "Med line",
                    name,
                    isSynced = true,
                    confidence = LyricsConfidence.MEDIUM
                )
            }
        }
        val highWithinGrace = object : LyricsProvider {
            override val name = "HighWinner"
            override suspend fun fetch(query: LyricsQuery): LyricsResult {
                delay(120)
                return LyricsResult(
                    query.videoId,
                    listOf(LyricsLine(1000L, "High line")),
                    "High line",
                    name,
                    isSynced = true,
                    confidence = LyricsConfidence.HIGH
                )
            }
        }

        val res = LyricsRepository.fetchParallel(
            query = sampleQuery,
            activeProviders = listOf(mediumFast, highWithinGrace),
            providerTimeoutMs = 2_000L,
            mediumSyncedGraceMs = 700L
        )
        assertNotNull(res)
        assertEquals("HighWinner", res!!.source)
        assertEquals(LyricsConfidence.HIGH, res.confidence)
    }

    @Test
    fun `disables auto-lyrics, evicts stale non-manual cache, and preserves manual searches`() = runBlocking {
        val store = InMemoryLyricsCacheStore()
        val providerCalls = AtomicInteger(0)
        val dummyProvider = object : LyricsProvider {
            override val name = "Dummy"
            override suspend fun fetch(query: LyricsQuery): LyricsResult? {
                providerCalls.incrementAndGet()
                return LyricsResult(
                    videoId = query.videoId,
                    syncedLines = emptyList(),
                    plainText = "Valid line of lyrics",
                    source = name,
                    isSynced = false
                )
            }
        }
        val repo = LyricsRepository(store, listOf(dummyProvider))

        val remixSong = Song(
            videoId = "9pqw42lCWxc",
            title = "Toyoki (Douyin Remix)",
            artist = "DJ Scuba 水猫",
            durationSeconds = 99
        )

        // Seed stale auto-cached bad lyrics
        store.upsert(
            LyricsCacheRecord(
                videoId = remixSong.videoId,
                syncedLrc = null,
                plainText = "Wrong cached lyrics",
                source = "SimpMusic",
                updatedAt = 100L
            )
        )

        val autoResult = repo.getLyrics(remixSong, forceRefresh = false)
        assertNull("Ineligible remix must return null and evict stale non-manual cache", autoResult)
        assertEquals("Providers must not be called for ineligible track", 0, providerCalls.get())
        assertNull("Stale non-manual cache should be deleted", store.get(remixSong.videoId))

        // Manual search is preserved even for ineligible track
        val manualResult = repo.searchManual(
            videoId = remixSong.videoId,
            customTitle = "落泪",
            customArtist = "康熙",
            durationSeconds = 205
        )
        assertNotNull(manualResult)
        assertTrue(manualResult!!.source.startsWith(LyricsRepository.MANUAL_SOURCE_PREFIX))
        assertEquals(1, providerCalls.get())

        val persistedManual = repo.getLyrics(remixSong, forceRefresh = false)
        assertNotNull("Explicit manual lyrics must remain accessible on auto-load", persistedManual)
        assertEquals(manualResult.source, persistedManual!!.source)
    }

    @Test
    fun `forceRefresh evicts stale cache when providers return null`() = runBlocking {
        val store = InMemoryLyricsCacheStore()
        val nullProvider = object : LyricsProvider {
            override val name = "NullProvider"
            override suspend fun fetch(query: LyricsQuery): LyricsResult? = null
        }
        val repo = LyricsRepository(store, listOf(nullProvider))
        val song = Song(
            videoId = "valid123",
            title = "Hati-Hati di Jalan",
            artist = "Tulus",
            durationSeconds = 242
        )

        store.upsert(
            LyricsCacheRecord(
                videoId = song.videoId,
                syncedLrc = null,
                plainText = "Stale wrong lyrics",
                source = "SimpMusic",
                updatedAt = 100L
            )
        )

        val refreshed = repo.getLyrics(song, forceRefresh = true)
        assertNull(refreshed)
        assertNull("Stale cache should be evicted when forceRefresh finds nothing", store.get(song.videoId))
    }

    private class InMemoryLyricsCacheStore : LyricsCacheStore {
        private val map = linkedMapOf<String, LyricsCacheRecord>()

        override suspend fun get(videoId: String): LyricsCacheRecord? = map[videoId]

        override suspend fun upsert(record: LyricsCacheRecord) {
            map[record.videoId] = record
        }

        override suspend fun getOffset(videoId: String): Long? = map[videoId]?.offsetMs

        override suspend fun updateOffset(videoId: String, offsetMs: Long) {
            val cur = map[videoId] ?: return
            map[videoId] = cur.copy(offsetMs = offsetMs)
        }

        override suspend fun delete(videoId: String) {
            map.remove(videoId)
        }

        override suspend fun clearAll() {
            map.clear()
        }
    }
}

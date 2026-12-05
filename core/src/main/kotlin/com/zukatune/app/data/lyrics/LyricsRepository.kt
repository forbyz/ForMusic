package com.zukatune.app.data.lyrics

import com.zukatune.app.model.LyricsConfidence
import com.zukatune.app.model.LyricsResult
import com.zukatune.app.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Parallel 3-provider lyrics repository (v2.0).
 *
 * - Runs LrcLib, SimpMusic, and YT Music simultaneously (6s timeout/provider).
 * - Confidence-aware race: `HIGH`-confidence synced wins immediately; `MEDIUM`-confidence
 *   synced waits up to 700ms for a `HIGH` result; plain waits up to 1.2s for synced.
 * - Preserves per-song `offsetMs` across cache reads & refreshes.
 * - NEVER persists LYRICS_NOT_FOUND on errors/timeouts.
 */
class LyricsRepository(
    private val lyricsStore: LyricsCacheStore,
    private val providers: List<LyricsProvider>
) {
    private val cacheLock = Any()
    private var memoryCacheBytes = 0
    private val memoryCache = object : LinkedHashMap<String, LyricsResult>(32, 0.75f, true) {}

    suspend fun getLyrics(
        song: Song,
        knownLyricsBrowseId: String? = null,
        forceRefresh: Boolean = false,
        actualDurationSeconds: Int = 0
    ): LyricsResult? = withContext(Dispatchers.IO) {
        val effectiveDuration = if (actualDurationSeconds > 0) actualDurationSeconds else song.durationSeconds
        val eligibility = LyricsQueryCleaner.checkAutoLyricsEligibility(song.title, song.artist)

        if (!forceRefresh) {
            getFromMemory(song.videoId)?.let { cached ->
                val isManual = cached.source.startsWith(MANUAL_SOURCE_PREFIX)
                if (isManual || (eligibility.eligible && LyricsMatcher.isMeaningfulLyricsContent(cached.plainText))) {
                    val offsetMs = runCatching { lyricsStore.getOffset(song.videoId) }.getOrNull() ?: cached.offsetMs
                    return@withContext cached.copy(offsetMs = offsetMs)
                }
                removeFromMemory(song.videoId)
                runCatching { lyricsStore.delete(song.videoId) }
            }

            lyricsStore.get(song.videoId)?.let { cached ->
                val result = entityToResult(cached)
                if (result != null) {
                    val isManual = cached.source.startsWith(MANUAL_SOURCE_PREFIX)
                    if (isManual || (eligibility.eligible && LyricsMatcher.isMeaningfulLyricsContent(result.plainText))) {
                        putInMemory(song.videoId, result)
                        return@withContext result
                    }
                }
                removeFromMemory(song.videoId)
                runCatching { lyricsStore.delete(song.videoId) }
            }
        }

        if (!eligibility.eligible) {
            if (forceRefresh) {
                removeFromMemory(song.videoId)
                runCatching { lyricsStore.delete(song.videoId) }
            }
            return@withContext null
        }

        val cleaned = LyricsQueryCleaner.clean(song.title, song.artist)
        val query = LyricsQuery(
            videoId = song.videoId,
            rawTitle = song.title,
            rawArtist = song.artist,
            cleanTitle = cleaned.title,
            cleanArtist = cleaned.artist,
            versionAwareTitle = cleaned.versionAwareTitle,
            versionTags = cleaned.versionTags,
            allArtists = cleaned.allArtists,
            album = song.album,
            durationSeconds = effectiveDuration,
            knownLyricsBrowseId = knownLyricsBrowseId
        )

        val fetched = fetchParallel(query, providers)
        if (fetched != null) {
            val savedOffset = runCatching { lyricsStore.getOffset(fetched.videoId) }.getOrNull() ?: 0L
            val withOffset = fetched.copy(offsetMs = savedOffset)
            saveValidLyrics(withOffset)
            withOffset
        } else {
            if (forceRefresh) {
                removeFromMemory(song.videoId)
                runCatching { lyricsStore.delete(song.videoId) }
            }
            null
        }
    }

    suspend fun searchManual(
        videoId: String,
        customTitle: String,
        customArtist: String,
        durationSeconds: Int = 0
    ): LyricsResult? = withContext(Dispatchers.IO) {
        val cleaned = LyricsQueryCleaner.clean(customTitle, customArtist)
        val query = LyricsQuery(
            videoId = videoId,
            rawTitle = customTitle.trim(),
            rawArtist = customArtist.trim(),
            cleanTitle = cleaned.title,
            cleanArtist = cleaned.artist,
            versionAwareTitle = cleaned.versionAwareTitle,
            versionTags = cleaned.versionTags,
            allArtists = cleaned.allArtists,
            durationSeconds = durationSeconds,
            knownLyricsBrowseId = null
        )

        val manualProviders = providers.filterIsInstance<LrcLibProvider>().ifEmpty { providers }
        val fetched = fetchParallel(query, manualProviders)
        if (fetched != null) {
            val manualSource = if (fetched.source.startsWith(MANUAL_SOURCE_PREFIX)) {
                fetched.source
            } else {
                "$MANUAL_SOURCE_PREFIX${fetched.source}"
            }
            val savedOffset = runCatching { lyricsStore.getOffset(fetched.videoId) }.getOrNull() ?: 0L
            val withOffset = fetched.copy(source = manualSource, offsetMs = savedOffset)
            saveValidLyrics(withOffset)
            withOffset
        } else {
            null
        }
    }

    fun clearMemoryCache() {
        synchronized(cacheLock) {
            memoryCache.clear()
            memoryCacheBytes = 0
        }
    }

    private fun getFromMemory(videoId: String): LyricsResult? =
        synchronized(cacheLock) { memoryCache[videoId] }

    private fun removeFromMemory(videoId: String) {
        synchronized(cacheLock) {
            memoryCache.remove(videoId)?.let { old ->
                memoryCacheBytes = (memoryCacheBytes - estimateBytes(old)).coerceAtLeast(0)
            }
        }
    }

    private fun putInMemory(videoId: String, result: LyricsResult) {
        synchronized(cacheLock) {
            memoryCache.remove(videoId)?.let { old ->
                memoryCacheBytes -= estimateBytes(old)
            }
            memoryCache[videoId] = result
            memoryCacheBytes += estimateBytes(result)

            val iterator = memoryCache.entries.iterator()
            while (memoryCacheBytes > MAX_MEMORY_CACHE_BYTES && iterator.hasNext()) {
                val eldest = iterator.next()
                memoryCacheBytes -= estimateBytes(eldest.value)
                iterator.remove()
            }
        }
    }

    private fun estimateBytes(value: LyricsResult): Int {
        val syncedBytes = value.syncedLines.sumOf { it.text.length * 2 + 16 }
        val plainBytes = value.plainText.length * 2
        return (syncedBytes + plainBytes + 128).coerceAtLeast(128)
    }

    private suspend fun saveValidLyrics(result: LyricsResult) {
        if (!result.isSynced && result.plainText.isBlank()) return
        val existingOffset = runCatching { lyricsStore.getOffset(result.videoId) }.getOrNull() ?: result.offsetMs
        val finalResult = result.copy(offsetMs = existingOffset)
        putInMemory(finalResult.videoId, finalResult)
        val lrcString = if (finalResult.isSynced && finalResult.syncedLines.isNotEmpty()) {
            LrcParser.toLrcString(finalResult.syncedLines)
        } else {
            null
        }
        lyricsStore.upsert(
            LyricsCacheRecord(
                videoId = finalResult.videoId,
                syncedLrc = lrcString,
                plainText = finalResult.plainText,
                source = finalResult.source,
                updatedAt = System.currentTimeMillis(),
                offsetMs = existingOffset
            )
        )
    }

    private fun entityToResult(entity: LyricsCacheRecord): LyricsResult? {
        val syncedLines = entity.syncedLrc?.let(LrcParser::parse).orEmpty()
        if (syncedLines.isEmpty() && entity.plainText.isBlank()) return null
        return LyricsResult(
            videoId = entity.videoId,
            syncedLines = syncedLines,
            plainText = entity.plainText,
            source = entity.source,
            isSynced = syncedLines.isNotEmpty(),
            confidence = LyricsConfidence.HIGH,
            offsetMs = entity.offsetMs
        )
    }

    private data class ProviderOutcome(val result: LyricsResult?)

    companion object {
        const val MANUAL_SOURCE_PREFIX = "Manual · "
        private const val MAX_MEMORY_CACHE_BYTES = 512 * 1024 // 512 KB
        const val PROVIDER_TIMEOUT_MS = 6_000L
        const val SYNCED_WAIT_GRACE_MS = 1_200L
        const val MEDIUM_SYNCED_GRACE_MS = 700L

        suspend fun fetchParallel(
            query: LyricsQuery,
            activeProviders: List<LyricsProvider>,
            providerTimeoutMs: Long = PROVIDER_TIMEOUT_MS,
            syncedGraceMs: Long = SYNCED_WAIT_GRACE_MS,
            mediumSyncedGraceMs: Long = MEDIUM_SYNCED_GRACE_MS
        ): LyricsResult? = coroutineScope {
            if (activeProviders.isEmpty()) return@coroutineScope null

            val resultsChannel = Channel<ProviderOutcome>(capacity = activeProviders.size)

            val jobs = activeProviders.map { provider ->
                launch {
                    val res = withTimeoutOrNull(providerTimeoutMs) {
                        runCatching { provider.fetch(query) }.getOrNull()
                    }
                    resultsChannel.trySend(ProviderOutcome(res))
                }
            }

            var completed = 0
            var bestSynced: LyricsResult? = null
            var firstNonHighSyncedAtMs = 0L
            var bestPlain: LyricsResult? = null
            var firstPlainAtMs = 0L

            while (completed < activeProviders.size) {
                val now = System.currentTimeMillis()
                val remainingWait = when {
                    bestSynced != null -> {
                        val elapsed = now - firstNonHighSyncedAtMs
                        (mediumSyncedGraceMs - elapsed).coerceAtLeast(0L)
                    }
                    bestPlain != null -> {
                        val elapsed = now - firstPlainAtMs
                        (syncedGraceMs - elapsed).coerceAtLeast(0L)
                    }
                    else -> providerTimeoutMs + 500L
                }

                if ((bestSynced != null || bestPlain != null) && remainingWait == 0L) {
                    break
                }

                val outcome = withTimeoutOrNull(remainingWait) {
                    resultsChannel.receive()
                } ?: break

                completed++
                val next = outcome.result
                if (next != null) {
                    if (next.isSynced && next.syncedLines.isNotEmpty()) {
                        if (next.confidence == LyricsConfidence.HIGH) {
                            jobs.forEach { it.cancel() }
                            return@coroutineScope next
                        }
                        if (bestSynced == null || next.confidence.ordinal < bestSynced.confidence.ordinal) {
                            if (bestSynced == null) {
                                firstNonHighSyncedAtMs = System.currentTimeMillis()
                            }
                            bestSynced = next
                        }
                    } else if (next.plainText.isNotBlank() && bestPlain == null) {
                        bestPlain = next
                        firstPlainAtMs = System.currentTimeMillis()
                    }
                }
            }

            jobs.forEach { it.cancel() }
            bestSynced ?: bestPlain
        }
    }
}

package com.zukatune.desktop

import com.zukatune.app.data.innertube.InnerTubeClient
import com.zukatune.app.model.ArtistSummary
import com.zukatune.app.model.QueueMode
import com.zukatune.app.model.RelatedContext
import com.zukatune.app.model.RelatedPlaylistRef
import com.zukatune.app.model.Song
import com.zukatune.app.playback.CandidateSource
import com.zukatune.app.playback.GenreProfile
import com.zukatune.app.playback.RadioCandidate
import com.zukatune.app.playback.RadioQueueEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * Port of Android `PlaybackService` v2.1 Auto-Radio state machine for Desktop PC:
 * - YT Music-first `AUTOMIX_SETTING_NORMAL` queue + `sessionCandidateBuffer`
 * - `RadioQueueEngine` v2.1 genre-coherent Seed-Anchor (80%) + Continuity (20%) scoring
 * - Seed-anchored expansion via `similarArtists`, compatible playlists, and verified re-anchor
 */
class DesktopRadioController(
    private val innerTube: InnerTubeClient,
    private val db: DesktopDatabase,
    private val rememberLyricsBrowseId: (videoId: String, browseId: String) -> Unit
) {
    private val stateLock = Any()
    private val sessionCounter = AtomicLong(0L)

    private var activeSessionId: Long = 0L
    private var sessionMode: QueueMode = QueueMode.NON_PLAYLIST_RADIO
    private var sessionSeedSong: Song? = null
    private var sessionContinuationToken: String? = null
    private var sessionAutomixPlaylistId: String? = null
    private var sessionRelatedContext: RelatedContext? = null
    private var sessionRelatedFetched: Boolean = false
    private var sessionInitialSeedFetched: Boolean = false
    private val sessionFetchedKeys = HashSet<String>()
    private val sessionCandidateBuffer = mutableListOf<RadioCandidate>()
    private val sessionFetchedArtistIds = HashSet<String>()
    private val sessionFetchedPlaylistIds = HashSet<String>()
    private val sessionReanchoredVideoIds = HashSet<String>()
    private val sessionVerifiedAnchorSongs = ArrayDeque<Song>()

    suspend fun startSession(
        mode: QueueMode,
        seedSong: Song,
        existingQueue: List<Song>
    ): RadioSessionResponseDto {
        val newId = sessionCounter.incrementAndGet()
        synchronized(stateLock) {
            resetSessionLocked(newId, mode, seedSong)
        }
        if (mode != QueueMode.NON_PLAYLIST_RADIO) {
            return RadioSessionResponseDto(sessionId = newId, songs = emptyList())
        }
        val songs = fetchMore(newId, existingQueue)
        return RadioSessionResponseDto(sessionId = newId, songs = songs)
    }

    suspend fun fetchMore(
        sessionId: Long,
        existingQueue: List<Song>
    ): List<Song> = withContext(Dispatchers.IO) {
        val seedSong: Song
        val initialFetched: Boolean
        val bufferedSnapshot: List<RadioCandidate>
        val relCtxSnapshot: RelatedContext?

        synchronized(stateLock) {
            if (sessionId != activeSessionId || sessionMode != QueueMode.NON_PLAYLIST_RADIO) {
                return@withContext emptyList()
            }
            seedSong = sessionSeedSong ?: return@withContext emptyList()
            initialFetched = sessionInitialSeedFetched
            relCtxSnapshot = sessionRelatedContext
            bufferedSnapshot = sessionCandidateBuffer.toList()
        }

        val recentHistoryIds = runCatching { db.getRecentHistoryIds(30) }.getOrDefault(emptySet())
        val initialExcludedIds = existingQueue.mapTo(HashSet()) { it.videoId }.apply { add(seedSong.videoId) }
        val initialLastTrack = existingQueue.lastOrNull() ?: seedSong

        // Fast path: serve clean buffered candidates before calling continuation
        if (bufferedSnapshot.isNotEmpty()) {
            val cleanBuffered = bufferedSnapshot.filter { it.song.videoId !in initialExcludedIds }
            val bufferedBatch = RadioQueueEngine.selectNextBatchFromCandidates(
                seedSong = seedSong,
                lastTrack = initialLastTrack,
                candidates = cleanBuffered,
                relatedContext = relCtxSnapshot,
                existingQueue = existingQueue,
                recentHistoryIds = recentHistoryIds,
                maxCount = RADIO_BATCH_SIZE
            )
            if (bufferedBatch.size >= MIN_HEALTHY_BATCH) {
                val pickedIds = bufferedBatch.mapTo(HashSet()) { it.videoId }
                synchronized(stateLock) {
                    if (sessionId != activeSessionId) return@withContext emptyList()
                    sessionCandidateBuffer.removeAll { it.song.videoId in initialExcludedIds || it.song.videoId in pickedIds }
                    recordVerifiedAnchorsLocked(bufferedBatch)
                }
                return@withContext bufferedBatch.map { it.copy(isAutoRadio = true) }
            }
        }

        val incomingCandidates = mutableListOf<RadioCandidate>()

        if (!initialFetched) {
            val nextResult = runCatching {
                innerTube.getNextQueueAndLyricsId(videoId = seedSong.videoId, includeRadio = true)
            }.getOrNull()

            val relatedCtx = if (!nextResult?.relatedBrowseId.isNullOrBlank()) {
                runCatching { innerTube.getRelatedContext(nextResult!!.relatedBrowseId!!) }.getOrNull()
            } else {
                null
            }

            synchronized(stateLock) {
                if (sessionId != activeSessionId) return@withContext emptyList()
                if (nextResult != null) {
                    sessionInitialSeedFetched = true
                    sessionReanchoredVideoIds.add(seedSong.videoId)
                    nextResult.lyricsBrowseId?.let { rememberLyricsBrowseId(seedSong.videoId, it) }
                    sessionContinuationToken = nextResult.continuationToken?.takeIf { it.isNotBlank() }
                    nextResult.automixPlaylistId?.takeIf { it.isNotBlank() }?.let { sessionAutomixPlaylistId = it }
                    if (relatedCtx != null) {
                        sessionRelatedContext = relatedCtx
                        sessionRelatedFetched = true
                    }
                }
            }

            nextResult?.songs?.forEachIndexed { idx, s ->
                incomingCandidates.add(RadioCandidate(s, CandidateSource.SEED_RADIO_INITIAL, idx))
            }
            relatedCtx?.songs?.forEachIndexed { idx, s ->
                incomingCandidates.add(RadioCandidate(s, CandidateSource.RELATED_TAB_SONG, idx))
            }
        } else {
            val contToken: String?
            val automixId: String?
            synchronized(stateLock) {
                if (sessionId != activeSessionId) return@withContext emptyList()
                val rawToken = sessionContinuationToken?.takeIf { it.isNotBlank() }
                contToken = if (rawToken != null && sessionFetchedKeys.add("cont:$rawToken")) rawToken else null
                automixId = sessionAutomixPlaylistId
            }

            if (contToken != null) {
                val nextResult = runCatching {
                    innerTube.getNextQueueAndLyricsId(
                        videoId = seedSong.videoId,
                        includeRadio = true,
                        playlistIdOverride = automixId,
                        continuationToken = contToken
                    )
                }.getOrNull()

                synchronized(stateLock) {
                    if (sessionId != activeSessionId) return@withContext emptyList()
                    sessionContinuationToken = nextResult?.continuationToken?.takeIf { it.isNotBlank() }
                }

                nextResult?.songs?.forEachIndexed { idx, s ->
                    incomingCandidates.add(RadioCandidate(s, CandidateSource.RADIO_CONTINUATION, idx))
                }
            }
        }

        val currentBuffer: List<RadioCandidate>
        val currentRelCtx: RelatedContext?
        synchronized(stateLock) {
            if (sessionId != activeSessionId) return@withContext emptyList()
            currentBuffer = sessionCandidateBuffer.toList()
            currentRelCtx = sessionRelatedContext
        }

        val seedProfile = RadioQueueEngine.extractProfile(seedSong, currentRelCtx)
        var combinedPool = mergeRadioCandidates(currentBuffer, incomingCandidates, initialExcludedIds)
        var chosenSongs = RadioQueueEngine.selectNextBatchFromCandidates(
            seedSong = seedSong,
            lastTrack = initialLastTrack,
            candidates = combinedPool,
            relatedContext = currentRelCtx,
            existingQueue = existingQueue,
            recentHistoryIds = recentHistoryIds,
            maxCount = RADIO_BATCH_SIZE
        )

        // Seed-anchored expansion if continuation drifted or yielded too few clean tracks
        if (chosenSongs.size < MIN_HEALTHY_BATCH) {
            val artistsToFetch: List<ArtistSummary>
            val playlistToFetch: RelatedPlaylistRef?
            val reanchorSong: Song?

            synchronized(stateLock) {
                if (sessionId != activeSessionId) return@withContext emptyList()
                val rel = sessionRelatedContext
                artistsToFetch = rel?.similarArtists
                    .orEmpty()
                    .sortedByDescending { !it.browseId.isNullOrBlank() }
                    .filter { a ->
                        val key = a.browseId?.takeIf { it.isNotBlank() } ?: a.name.lowercase()
                        key !in sessionFetchedArtistIds
                    }
                    .take(2)
                    .onEach { a ->
                        val key = a.browseId?.takeIf { it.isNotBlank() } ?: a.name.lowercase()
                        sessionFetchedArtistIds.add(key)
                    }

                playlistToFetch = rel?.playlists
                    .orEmpty()
                    .firstOrNull { pl ->
                        pl.browseId.isNotBlank() &&
                            pl.browseId !in sessionFetchedPlaylistIds &&
                            RadioQueueEngine.isSeedPlaylistCompatible(seedProfile, pl.title, seedSong.artist)
                    }
                    ?.also { sessionFetchedPlaylistIds.add(it.browseId) }

                reanchorSong = sessionVerifiedAnchorSongs
                    .firstOrNull { it.videoId.isNotBlank() && it.videoId !in sessionReanchoredVideoIds }
                    ?.also { sessionReanchoredVideoIds.add(it.videoId) }
            }

            if (artistsToFetch.isNotEmpty() || playlistToFetch != null || reanchorSong != null) {
                val expanded = expandSeedAnchoredCandidates(
                    seedProfile = seedProfile,
                    relatedCtx = currentRelCtx,
                    artistsToFetch = artistsToFetch,
                    playlistToFetch = playlistToFetch,
                    reanchorSong = reanchorSong
                )
                if (expanded.isNotEmpty()) {
                    incomingCandidates.addAll(expanded)
                    combinedPool = mergeRadioCandidates(currentBuffer, incomingCandidates, initialExcludedIds)
                    chosenSongs = RadioQueueEngine.selectNextBatchFromCandidates(
                        seedSong = seedSong,
                        lastTrack = initialLastTrack,
                        candidates = combinedPool,
                        relatedContext = currentRelCtx,
                        existingQueue = existingQueue,
                        recentHistoryIds = recentHistoryIds,
                        maxCount = RADIO_BATCH_SIZE
                    )
                }
            }
        }

        val chosenIds = chosenSongs.mapTo(HashSet()) { it.videoId }
        val latestExcluded = HashSet(initialExcludedIds).apply { addAll(chosenIds) }

        synchronized(stateLock) {
            if (sessionId != activeSessionId) return@withContext emptyList()
            sessionCandidateBuffer.clear()
            for (cand in combinedPool) {
                if (cand.song.videoId in latestExcluded) continue
                val candProfile = RadioQueueEngine.extractProfile(cand.song, null)
                if (!RadioQueueEngine.isHardContrast(seedProfile, candProfile)) {
                    sessionCandidateBuffer.add(cand)
                    if (sessionCandidateBuffer.size >= MAX_CANDIDATE_BUFFER) break
                }
            }
            recordVerifiedAnchorsLocked(chosenSongs)
        }

        chosenSongs.map { it.copy(isAutoRadio = true) }
    }

    private fun resetSessionLocked(sessionId: Long, mode: QueueMode, seedSong: Song) {
        activeSessionId = sessionId
        sessionMode = mode
        sessionSeedSong = seedSong
        sessionContinuationToken = null
        sessionAutomixPlaylistId = null
        sessionRelatedContext = null
        sessionRelatedFetched = false
        sessionInitialSeedFetched = false
        sessionFetchedKeys.clear()
        sessionCandidateBuffer.clear()
        sessionFetchedArtistIds.clear()
        sessionFetchedPlaylistIds.clear()
        sessionReanchoredVideoIds.clear()
        sessionVerifiedAnchorSongs.clear()
    }

    private fun recordVerifiedAnchorsLocked(songs: List<Song>) {
        for (song in songs) {
            if (song.videoId.isNotBlank() && sessionVerifiedAnchorSongs.none { it.videoId == song.videoId }) {
                sessionVerifiedAnchorSongs.addLast(song)
                while (sessionVerifiedAnchorSongs.size > MAX_VERIFIED_ANCHORS) {
                    sessionVerifiedAnchorSongs.removeFirst()
                }
            }
        }
    }

    private fun mergeRadioCandidates(
        existingBuffer: List<RadioCandidate>,
        incoming: List<RadioCandidate>,
        excludedVideoIds: Set<String>
    ): List<RadioCandidate> {
        val byId = LinkedHashMap<String, RadioCandidate>(existingBuffer.size + incoming.size)
        for (cand in existingBuffer) {
            val vid = cand.song.videoId
            if (vid.isNotBlank() && vid !in excludedVideoIds) byId[vid] = cand
        }
        for (cand in incoming) {
            val vid = cand.song.videoId
            if (vid.isBlank() || vid in excludedVideoIds) continue
            val prev = byId[vid]
            if (prev == null || cand.source.ordinal < prev.source.ordinal) {
                byId[vid] = cand
            }
        }
        return byId.values.toList()
    }

    private suspend fun expandSeedAnchoredCandidates(
        seedProfile: GenreProfile,
        relatedCtx: RelatedContext?,
        artistsToFetch: List<ArtistSummary>,
        playlistToFetch: RelatedPlaylistRef?,
        reanchorSong: Song?
    ): List<RadioCandidate> {
        val expanded = mutableListOf<RadioCandidate>()
        for (artist in artistsToFetch) {
            val page = runCatching {
                innerTube.getArtistPage(artist.browseId, artist.name)
            }.getOrNull() ?: continue
            page.topSongs.take(8).forEachIndexed { idx, song ->
                expanded.add(RadioCandidate(song, CandidateSource.SIMILAR_ARTIST_TOP, idx))
            }
        }
        if (expanded.size < 8 && playlistToFetch != null) {
            val plSongs = runCatching {
                innerTube.getPlaylistSongs(playlistToFetch.browseId)
            }.getOrNull().orEmpty()
            plSongs.take(20).forEachIndexed { idx, song ->
                expanded.add(RadioCandidate(song, CandidateSource.RELATED_PLAYLIST, idx))
            }
        }
        if (expanded.size < 6 && reanchorSong != null && reanchorSong.videoId.isNotBlank()) {
            val reanchored = runCatching {
                innerTube.getNextQueueAndLyricsId(videoId = reanchorSong.videoId, includeRadio = true)
            }.getOrNull()
            reanchored?.songs?.forEachIndexed { idx, song ->
                expanded.add(RadioCandidate(song, CandidateSource.REANCHORED_RADIO, idx))
            }
        }
        if (expanded.isEmpty() && relatedCtx != null && relatedCtx.songs.isNotEmpty() && seedProfile.buckets.isNotEmpty()) {
            relatedCtx.songs.forEachIndexed { idx, song ->
                expanded.add(RadioCandidate(song, CandidateSource.RELATED_TAB_SONG, idx))
            }
        }
        return expanded
    }

    companion object {
        private const val RADIO_BATCH_SIZE = 8
        private const val MIN_HEALTHY_BATCH = 4
        private const val MAX_CANDIDATE_BUFFER = 60
        private const val MAX_VERIFIED_ANCHORS = 8
    }
}

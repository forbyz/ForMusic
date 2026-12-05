package com.zukatune.app.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.zukatune.app.ZukaTuneApp
import com.zukatune.app.MainActivity
import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.data.stream.ChunkedAudioDataSource
import com.zukatune.app.model.ArtistSummary
import com.zukatune.app.model.QueueMode
import com.zukatune.app.model.RelatedContext
import com.zukatune.app.model.RelatedPlaylistRef
import com.zukatune.app.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Low-RAM Media3 Foreground Playback Service (v2.1).
 *
 * - Balanced DefaultLoadControl: 30s minBuffer / 60s maxBuffer / 1s playback / 2.5s rebuffer / 15s backBuffer
 * - KeyInjecting ResolvingDataSource -> SimpleCache (100 MB LRU, FLAG_IGNORE_CACHE_ON_ERROR)
 *   -> StreamResolver ResolvingDataSource -> ChunkedAudioDataSource (Keep-Alive + 512KB->2MB + Retry)
 * - Cross-client fallback (403/410/429), transient IO/5xx recovery, NetworkCallback auto-resume,
 *   shuffle-aware preload, session-scoped genre-coherent Auto-Radio, and offset-aware Notification Lyrics.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private var notificationLyricsManager: NotificationLyricsManager? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Session-scoped Auto-Radio state (reset whenever QueueSession.sessionId changes)
    private var radioJob: Job? = null
    private var activeSessionId: Long = -1L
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

    // Track last resolved source client + clients excluded due to CDN 403/410/429 errors per track
    private val lastSourceClientByVideo = ConcurrentHashMap<String, String>()
    private val failedClientsByVideo = ConcurrentHashMap<String, MutableSet<String>>()
    private val transientRetriesByVideo = ConcurrentHashMap<String, Int>()
    private var recoveryJob: Job? = null
    private var pendingNetworkRecovery: Boolean = false
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var transitionTimestampMs: Long = 0L

    // Thread-safe playback tracking anchor so Dispatchers.IO never accesses ExoPlayer off main thread
    @Volatile private var trackedVideoId: String? = null
    @Volatile private var trackedAnchorPosMs: Long = 0L
    @Volatile private var trackedAnchorWallMs: Long = 0L
    @Volatile private var trackedIsPlaying: Boolean = false
    @Volatile private var trackedDurationMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        val container = (application as ZukaTuneApp).container
        val lyricsNotifier = NotificationLyricsManager(this, container, serviceScope)
        notificationLyricsManager = lyricsNotifier

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 30_000,
                /* maxBufferMs = */ 60_000,
                /* bufferForPlaybackMs = */ 1_000,
                /* bufferForPlaybackAfterRebufferMs = */ 2_500
            )
            .setBackBuffer(
                /* backBufferDurationMs = */ 15_000,
                /* retainBackBufferFromKeyframe = */ false
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val chunkedFactory = ChunkedAudioDataSource.Factory(
            callFactory = NetworkClient.streamingOkHttpClient
        )

        val resolvingUpstreamFactory = ResolvingDataSource.Factory(chunkedFactory) { dataSpec: DataSpec ->
            val uri = dataSpec.uri
            if (uri.scheme != MediaItemMapper.STREAM_SCHEME) {
                return@Factory dataSpec
            }
            val videoId = uri.lastPathSegment?.takeIf { it.isNotBlank() }
                ?: throw IOException("Video ID kosong")

            val quality = container.audioQuality.value
            val excluded = failedClientsByVideo[videoId]?.toSet().orEmpty()
            val resolved = runBlocking {
                container.streamResolver.resolve(videoId, quality, excludeClients = excluded)
            } ?: throw IOException("Gagal memuat stream audio untuk $videoId")

            lastSourceClientByVideo[videoId] = resolved.sourceClient
            val headers = buildMap {
                put("User-Agent", resolved.userAgent)
                if (resolved.contentLength > 0L) {
                    put(ChunkedAudioDataSource.HEADER_CONTENT_LENGTH_HINT, resolved.contentLength.toString())
                }
            }
            dataSpec.buildUpon()
                .setUri(Uri.parse(resolved.url))
                .setHttpRequestHeaders(headers)
                .build()
        }

        val cacheFactory = CacheDataSource.Factory()
            .setCache(container.audioCache)
            .setUpstreamDataSourceFactory(resolvingUpstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val keyInjectingFactory = ResolvingDataSource.Factory(cacheFactory) { dataSpec: DataSpec ->
            val uri = dataSpec.uri
            if (uri.scheme != MediaItemMapper.STREAM_SCHEME) {
                return@Factory dataSpec
            }
            val videoId = uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: return@Factory dataSpec
            val quality = container.audioQuality.value
            // Utamakan versi yang sudah tersimpan utuh di cache supaya bisa diputar offline.
            val key = container.fullyCachedKeyFor(videoId) ?: "${videoId}_${quality.name}"
            dataSpec.buildUpon()
                .setKey(key)
                .build()
        }

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(keyInjectingFactory))
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        fun refreshNotificationLyrics() {
            val item = player.currentMediaItem
            val song = item?.let(MediaItemMapper::toSong)
            val isActiveTrack = player.playbackState != Player.STATE_IDLE &&
                player.playbackState != Player.STATE_ENDED
            lyricsNotifier.update(
                enabled = container.notificationLyricsEnabled.value,
                song = song,
                isPlaying = player.isPlaying,
                isActiveTrack = isActiveTrack,
                positionProvider = { player.currentPosition },
                durationSecProvider = {
                    val durMs = player.duration
                    if (durMs > 0L) (durMs / 1000L).toInt() else (song?.durationSeconds ?: 0)
                }
            )
        }

        // Observe QueueSession changes to immediately cancel stale Auto-Radio fetches on rapid track switches
        serviceScope.launch {
            container.queueSession.collectLatest { session ->
                syncRadioSession(session.sessionId)
            }
        }

        // React immediately whenever the user toggles "Lirik di Notifikasi" ON or OFF
        serviceScope.launch {
            container.notificationLyricsEnabled.collectLatest {
                refreshNotificationLyrics()
            }
        }

        // React immediately whenever user adjusts Sync Offset in LyricsScreen
        serviceScope.launch {
            container.lyricsOffsets.collectLatest {
                val song = player.currentMediaItem?.let(MediaItemMapper::toSong)
                lyricsNotifier.onOffsetChanged(
                    enabled = container.notificationLyricsEnabled.value,
                    song = song,
                    isPlaying = player.isPlaying,
                    positionProvider = { player.currentPosition }
                )
            }
        }

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                transitionTimestampMs = System.currentTimeMillis()
                recoveryJob?.cancel()
                pendingNetworkRecovery = false
                val item = mediaItem ?: run {
                    container.playbackHistoryReporter.onTrackEnded(
                        player.currentPosition.coerceAtLeast(0L)
                    )
                    trackedVideoId = null
                    lyricsNotifier.clear()
                    return
                }
                val song = MediaItemMapper.toSong(item)
                if (song.videoId.isBlank()) return

                failedClientsByVideo.remove(song.videoId)
                transientRetriesByVideo.remove(song.videoId)
                container.coilBitmapLoader.registerSongArtwork(song)

                val trackDurationMs = resolveTrackDurationMs(player, song)
                val startPosMs = player.currentPosition.coerceAtLeast(0L)
                trackedVideoId = song.videoId
                trackedAnchorPosMs = startPosMs
                trackedAnchorWallMs = SystemClock.elapsedRealtime()
                trackedIsPlaying = player.isPlaying
                trackedDurationMs = trackDurationMs

                container.playbackHistoryReporter.onTrackStarted(
                    videoId = song.videoId,
                    durationMs = trackDurationMs,
                    isPlaying = player.isPlaying,
                    positionProvider = { currentTrackedPositionMs(song.videoId) },
                    durationProvider = {
                        currentTrackedDurationMs(song.videoId, song.durationSeconds * 1000L)
                    }
                )

                // Record play history
                serviceScope.launch(Dispatchers.IO) {
                    runCatching { container.database.songDao().recordPlay(song) }
                }

                // Preload next item in queue immediately (shuffle-aware)
                preloadUpcoming(player)

                // Trigger Genre-Coherent Auto-Radio if in NON_PLAYLIST_RADIO mode near end of queue
                maybeAppendAutoRadio(player, song)

                refreshNotificationLyrics()
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                preloadUpcoming(player)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                val posMs = player.currentPosition.coerceAtLeast(0L)
                trackedAnchorPosMs = posMs
                trackedAnchorWallMs = SystemClock.elapsedRealtime()
                trackedIsPlaying = isPlaying
                if (player.duration > 0L) {
                    trackedDurationMs = player.duration
                }
                container.playbackHistoryReporter.onIsPlayingChanged(isPlaying, posMs)
                refreshNotificationLyrics()
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                val oldVideoId = oldPosition.mediaItem?.mediaId
                val newVideoId = newPosition.mediaItem?.mediaId
                if (!oldVideoId.isNullOrBlank() && oldVideoId != newVideoId) {
                    container.playbackHistoryReporter.onTrackEnded(
                        oldPosition.positionMs.coerceAtLeast(0L)
                    )
                } else if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    val oldPos = oldPosition.positionMs.coerceAtLeast(0L)
                    val newPos = newPosition.positionMs.coerceAtLeast(0L)
                    trackedAnchorPosMs = newPos
                    trackedAnchorWallMs = SystemClock.elapsedRealtime()
                    container.playbackHistoryReporter.onSeeked(oldPos, newPos)
                    val song = player.currentMediaItem?.let(MediaItemMapper::toSong)
                    lyricsNotifier.onSeeked(
                        enabled = container.notificationLyricsEnabled.value,
                        song = song,
                        isPlaying = player.isPlaying,
                        positionProvider = { player.currentPosition }
                    )
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    pendingNetworkRecovery = false
                    player.currentMediaItem?.mediaId?.let { transientRetriesByVideo.remove(it) }
                    if (player.currentMediaItem?.mediaId == trackedVideoId) {
                        trackedAnchorPosMs = player.currentPosition.coerceAtLeast(0L)
                        trackedAnchorWallMs = SystemClock.elapsedRealtime()
                        if (player.duration > 0L) {
                            trackedDurationMs = player.duration
                        }
                    }
                    if (transitionTimestampMs > 0L) {
                        val elapsed = System.currentTimeMillis() - transitionTimestampMs
                        val currentId = player.currentMediaItem?.mediaId.orEmpty()
                        Log.i(TAG, "Audio READY for $currentId in ${elapsed}ms")
                        transitionTimestampMs = 0L
                    }
                    preloadUpcoming(player)
                }
                if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
                    container.playbackHistoryReporter.onTrackEnded(
                        player.currentPosition.coerceAtLeast(0L)
                    )
                    lyricsNotifier.clear()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val videoId = player.currentMediaItem?.mediaId ?: return
                val currentIndex = player.currentMediaItemIndex
                if (currentIndex == C.INDEX_UNSET) return
                val resumePos = player.currentPosition.coerceAtLeast(0L)

                val httpErr = findHttpStatusException(error)
                val statusCode = httpErr?.responseCode
                val isForbiddenOrGone = statusCode == 403 || statusCode == 410
                val isRateLimited = statusCode == 429
                val isTransient = isRateLimited ||
                    (statusCode != null && statusCode in 500..599) ||
                    (statusCode == null && hasCause<IOException>(error))

                val failedSet = failedClientsByVideo.computeIfAbsent(videoId) {
                    ConcurrentHashMap.newKeySet()
                }
                val lastClient = lastSourceClientByVideo[videoId]

                if ((isForbiddenOrGone || isRateLimited) && failedSet.size < 4) {
                    if (lastClient != null) failedSet.add(lastClient)
                    Log.w(
                        TAG,
                        "CDN HTTP $statusCode for $videoId via $lastClient; excluding $failedSet and retrying"
                    )
                    container.streamResolver.invalidate(videoId)
                    if (isRateLimited) {
                        scheduleDelayedRecovery(player, videoId, currentIndex, resumePos, delayMs = 1_000L)
                    } else {
                        resumePlaybackAt(player, currentIndex, resumePos)
                    }
                    return
                }

                if (isTransient) {
                    if (!isNetworkConnected() && player.playWhenReady) {
                        pendingNetworkRecovery = true
                        Log.w(TAG, "Playback stalled offline for $videoId; awaiting network recovery")
                        return
                    }
                    val attempt = transientRetriesByVideo[videoId] ?: 0
                    if (attempt < TRANSIENT_RECOVERY_DELAYS_MS.size) {
                        transientRetriesByVideo[videoId] = attempt + 1
                        val delayMs = TRANSIENT_RECOVERY_DELAYS_MS[attempt]
                        Log.w(
                            TAG,
                            "Transient playback error ($statusCode) for $videoId; retry #${attempt + 1} in ${delayMs}ms"
                        )
                        scheduleDelayedRecovery(player, videoId, currentIndex, resumePos, delayMs)
                        return
                    }
                }

                Log.e(TAG, "Playback error for $videoId: ${error.errorCodeName}", error)
                lyricsNotifier.clear()
            }
        })

        registerNetworkCallback(player)

        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        exoPlayer = player
        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivityIntent)
            .setBitmapLoader(CacheBitmapLoader(container.coilBitmapLoader))
            .build()
    }

    private fun resolveTrackDurationMs(player: ExoPlayer, song: Song): Long {
        val playerDur = player.duration
        if (playerDur > 0L) return playerDur
        return (song.durationSeconds * 1000L).coerceAtLeast(0L)
    }

    private fun currentTrackedPositionMs(expectedVideoId: String): Long {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            val player = exoPlayer
            if (player != null && player.currentMediaItem?.mediaId == expectedVideoId) {
                return player.currentPosition.coerceAtLeast(0L)
            }
        }
        if (trackedVideoId != expectedVideoId) return trackedAnchorPosMs
        val delta = if (trackedIsPlaying) {
            (SystemClock.elapsedRealtime() - trackedAnchorWallMs).coerceAtLeast(0L)
        } else {
            0L
        }
        val pos = trackedAnchorPosMs + delta
        val dur = trackedDurationMs
        return if (dur > 0L) pos.coerceAtMost(dur) else pos
    }

    private fun currentTrackedDurationMs(expectedVideoId: String, fallbackMs: Long): Long {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            val player = exoPlayer
            if (player != null && player.currentMediaItem?.mediaId == expectedVideoId && player.duration > 0L) {
                return player.duration
            }
        }
        return trackedDurationMs.takeIf { it > 0L } ?: fallbackMs.coerceAtLeast(0L)
    }

    private fun resumePlaybackAt(player: ExoPlayer, index: Int, positionMs: Long) {
        if (index < 0 || index >= player.mediaItemCount) return
        player.seekTo(index, positionMs.coerceAtLeast(0L))
        player.prepare()
        player.play()
    }

    private fun scheduleDelayedRecovery(
        player: ExoPlayer,
        expectedVideoId: String,
        expectedIndex: Int,
        resumePos: Long,
        delayMs: Long
    ) {
        recoveryJob?.cancel()
        recoveryJob = serviceScope.launch {
            delay(delayMs)
            val currentItem = player.currentMediaItem
            if (currentItem?.mediaId == expectedVideoId && player.currentMediaItemIndex == expectedIndex) {
                resumePlaybackAt(player, expectedIndex, resumePos)
            }
        }
    }

    private fun registerNetworkCallback(player: ExoPlayer) {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        connectivityManager = cm
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                serviceScope.launch {
                    if (pendingNetworkRecovery && player.playWhenReady && player.mediaItemCount > 0) {
                        pendingNetworkRecovery = false
                        val idx = player.currentMediaItemIndex
                        if (idx in 0 until player.mediaItemCount) {
                            val pos = player.currentPosition.coerceAtLeast(0L)
                            Log.i(TAG, "Network restored; auto-resuming playback at idx=$idx pos=${pos}ms")
                            resumePlaybackAt(player, idx, pos)
                        }
                    }
                }
            }
        }
        networkCallback = callback
        runCatching { cm.registerDefaultNetworkCallback(callback) }
    }

    private fun isNetworkConnected(): Boolean {
        val cm = connectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISABLE_NOTIFICATION_LYRICS) {
            (application as ZukaTuneApp).container.setNotificationLyricsEnabled(false)
            notificationLyricsManager?.clear()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun findHttpStatusException(error: Throwable): HttpDataSource.InvalidResponseCodeException? =
        generateSequence(error) { it.cause }
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
            .firstOrNull()

    private inline fun <reified T : Throwable> hasCause(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.any { it is T }

    private fun preloadUpcoming(player: ExoPlayer) {
        val container = (application as ZukaTuneApp).container
        val nextIndex = player.nextMediaItemIndex
        if (nextIndex != C.INDEX_UNSET && nextIndex in 0 until player.mediaItemCount) {
            val nextItem = player.getMediaItemAt(nextIndex)
            val nextSong = MediaItemMapper.toSong(nextItem)
            if (nextSong.videoId.isNotBlank()) {
                container.streamResolver.preloadNext(nextSong.videoId, container.audioQuality.value)
                container.coilBitmapLoader.preloadArtwork(nextSong)
            }
        }
    }

    private fun syncRadioSession(sessionId: Long) {
        if (sessionId == activeSessionId) return
        activeSessionId = sessionId
        radioJob?.cancel()
        radioJob = null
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

    private fun readPlayerQueue(player: ExoPlayer): List<Song> =
        buildList(player.mediaItemCount) {
            for (i in 0 until player.mediaItemCount) {
                add(MediaItemMapper.toSong(player.getMediaItemAt(i)))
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
            if (vid.isNotBlank() && vid !in excludedVideoIds) {
                byId[vid] = cand
            }
        }
        for (cand in incoming) {
            val vid = cand.song.videoId
            if (vid.isBlank() || vid in excludedVideoIds) continue
            val prev = byId[vid]
            // Prefer stronger initial/seed-anchored sources over raw continuation
            if (prev == null || cand.source.ordinal < prev.source.ordinal) {
                byId[vid] = cand
            }
        }
        return byId.values.toList()
    }

    private suspend fun expandSeedAnchoredCandidates(
        container: com.zukatune.app.AppContainer,
        seedSong: Song,
        seedProfile: GenreProfile,
        relatedCtx: RelatedContext?,
        artistsToFetch: List<ArtistSummary>,
        playlistToFetch: RelatedPlaylistRef?,
        reanchorSong: Song?
    ): List<RadioCandidate> = withContext(Dispatchers.IO) {
        val expanded = mutableListOf<RadioCandidate>()

        for (artist in artistsToFetch) {
            val page = runCatching {
                container.innerTube.getArtistPage(artist.browseId, artist.name)
            }.getOrNull() ?: continue
            page.topSongs.take(8).forEachIndexed { idx, song ->
                expanded.add(
                    RadioCandidate(
                        song = song,
                        source = CandidateSource.SIMILAR_ARTIST_TOP,
                        sourceRank = idx
                    )
                )
            }
        }

        if (expanded.size < 8 && playlistToFetch != null) {
            val plSongs = runCatching {
                container.innerTube.getPlaylistSongs(playlistToFetch.browseId)
            }.getOrNull().orEmpty()
            plSongs.take(20).forEachIndexed { idx, song ->
                expanded.add(
                    RadioCandidate(
                        song = song,
                        source = CandidateSource.RELATED_PLAYLIST,
                        sourceRank = idx
                    )
                )
            }
        }

        if (expanded.size < 6 && reanchorSong != null && reanchorSong.videoId.isNotBlank()) {
            val reanchoredNext = runCatching {
                container.innerTube.getNextQueueAndLyricsId(
                    videoId = reanchorSong.videoId,
                    includeRadio = true
                )
            }.getOrNull()
            reanchoredNext?.songs?.forEachIndexed { idx, song ->
                expanded.add(
                    RadioCandidate(
                        song = song,
                        source = CandidateSource.REANCHORED_RADIO,
                        sourceRank = idx
                    )
                )
            }
        }

        // Preserve relatedContext reference usage cleanly for callers inspecting log/profile
        if (expanded.isEmpty() && relatedCtx != null && relatedCtx.songs.isNotEmpty() && seedProfile.buckets.isNotEmpty()) {
            relatedCtx.songs.forEachIndexed { idx, song ->
                expanded.add(
                    RadioCandidate(
                        song = song,
                        source = CandidateSource.RELATED_TAB_SONG,
                        sourceRank = idx
                    )
                )
            }
        }

        expanded
    }

    private fun maybeAppendAutoRadio(player: ExoPlayer, currentSong: Song) {
        val container = (application as ZukaTuneApp).container
        val session = container.queueSession.value
        if (session.mode != QueueMode.NON_PLAYLIST_RADIO) return

        val remaining = player.mediaItemCount - 1 - player.currentMediaItemIndex
        if (remaining > 4) return

        syncRadioSession(session.sessionId)
        val capturedSessionId = session.sessionId
        if (radioJob?.isActive == true) return

        val seedSong = session.seedSong ?: currentSong

        radioJob = serviceScope.launch {
            val recentHistoryIds = withContext(Dispatchers.IO) {
                runCatching {
                    container.database.songDao().getRecentHistory(30).mapTo(HashSet()) { it.videoId }
                }.getOrDefault(emptySet())
            }

            if (capturedSessionId != activeSessionId || container.queueSession.value.sessionId != capturedSessionId) {
                return@launch
            }

            val initialQueue = readPlayerQueue(player)
            val initialExcludedIds = initialQueue.mapTo(HashSet()) { it.videoId }.apply {
                add(seedSong.videoId)
            }
            val initialLastTrack = initialQueue.lastOrNull() ?: currentSong

            // Fast path: consume clean buffered YT Music RDAMVM / related candidates before calling continuation
            if (sessionCandidateBuffer.isNotEmpty()) {
                sessionCandidateBuffer.removeAll { it.song.videoId in initialExcludedIds }
                val bufferedBatch = RadioQueueEngine.selectNextBatchFromCandidates(
                    seedSong = seedSong,
                    lastTrack = initialLastTrack,
                    candidates = sessionCandidateBuffer,
                    relatedContext = sessionRelatedContext,
                    existingQueue = initialQueue,
                    recentHistoryIds = recentHistoryIds,
                    maxCount = RADIO_BATCH_SIZE
                )
                if (bufferedBatch.size >= MIN_HEALTHY_BATCH) {
                    val pickedIds = bufferedBatch.mapTo(HashSet()) { it.videoId }
                    sessionCandidateBuffer.removeAll { it.song.videoId in pickedIds }
                    appendRadioSongs(
                        player = player,
                        songs = bufferedBatch,
                        sessionId = capturedSessionId,
                        seedSong = seedSong,
                        poolSummary = "buffer-only(${sessionCandidateBuffer.size} left)"
                    )
                    return@launch
                }
            }

            val incomingCandidates = mutableListOf<RadioCandidate>()

            if (!sessionInitialSeedFetched) {
                val (nextResult, relatedCtx) = withContext(Dispatchers.IO) {
                    val next = runCatching {
                        container.innerTube.getNextQueueAndLyricsId(
                            videoId = seedSong.videoId,
                            includeRadio = true
                        )
                    }.getOrNull()

                    val related = if (!sessionRelatedFetched && !next?.relatedBrowseId.isNullOrBlank()) {
                        runCatching {
                            container.innerTube.getRelatedContext(next!!.relatedBrowseId!!)
                        }.getOrNull()
                    } else {
                        null
                    }
                    next to related
                }

                if (capturedSessionId != activeSessionId || container.queueSession.value.sessionId != capturedSessionId) {
                    return@launch
                }

                if (nextResult != null) {
                    sessionInitialSeedFetched = true
                    sessionReanchoredVideoIds.add(seedSong.videoId)
                    if (currentSong.videoId == seedSong.videoId) {
                        nextResult.lyricsBrowseId?.let { browseId ->
                            container.rememberLyricsBrowseId(currentSong.videoId, browseId)
                        }
                    }
                    sessionContinuationToken = nextResult.continuationToken?.takeIf { it.isNotBlank() }
                    nextResult.automixPlaylistId?.takeIf { it.isNotBlank() }?.let {
                        sessionAutomixPlaylistId = it
                    }
                    if (relatedCtx != null) {
                        sessionRelatedContext = relatedCtx
                        sessionRelatedFetched = true
                    }
                    nextResult.songs.forEachIndexed { idx, s ->
                        incomingCandidates.add(
                            RadioCandidate(
                                song = s,
                                source = CandidateSource.SEED_RADIO_INITIAL,
                                sourceRank = idx
                            )
                        )
                    }
                    relatedCtx?.songs?.forEachIndexed { idx, s ->
                        incomingCandidates.add(
                            RadioCandidate(
                                song = s,
                                source = CandidateSource.RELATED_TAB_SONG,
                                sourceRank = idx
                            )
                        )
                    }
                }
            } else {
                val contToken = sessionContinuationToken?.takeIf { it.isNotBlank() }
                if (contToken != null && sessionFetchedKeys.add("cont:$contToken")) {
                    val nextResult = withContext(Dispatchers.IO) {
                        runCatching {
                            container.innerTube.getNextQueueAndLyricsId(
                                videoId = seedSong.videoId,
                                includeRadio = true,
                                playlistIdOverride = sessionAutomixPlaylistId,
                                continuationToken = contToken
                            )
                        }.getOrNull()
                    }

                    if (capturedSessionId != activeSessionId || container.queueSession.value.sessionId != capturedSessionId) {
                        return@launch
                    }

                    // Always refresh token (clears exhausted tokens so we do not stall)
                    sessionContinuationToken = nextResult?.continuationToken?.takeIf { it.isNotBlank() }
                    nextResult?.songs?.forEachIndexed { idx, s ->
                        incomingCandidates.add(
                            RadioCandidate(
                                song = s,
                                source = CandidateSource.RADIO_CONTINUATION,
                                sourceRank = idx
                            )
                        )
                    }
                }
            }

            val currentQueue = readPlayerQueue(player)
            val currentExcludedIds = currentQueue.mapTo(HashSet()) { it.videoId }.apply {
                add(seedSong.videoId)
            }
            val currentLastTrack = currentQueue.lastOrNull() ?: currentSong
            val seedProfile = RadioQueueEngine.extractProfile(seedSong, sessionRelatedContext)

            var combinedPool = mergeRadioCandidates(
                existingBuffer = sessionCandidateBuffer,
                incoming = incomingCandidates,
                excludedVideoIds = currentExcludedIds
            )

            var chosenSongs = RadioQueueEngine.selectNextBatchFromCandidates(
                seedSong = seedSong,
                lastTrack = currentLastTrack,
                candidates = combinedPool,
                relatedContext = sessionRelatedContext,
                existingQueue = currentQueue,
                recentHistoryIds = recentHistoryIds,
                maxCount = RADIO_BATCH_SIZE
            )

            // Seed-Anchored Expansion if continuation drifted or initial pool had too few genre-clean tracks
            if (chosenSongs.size < MIN_HEALTHY_BATCH) {
                val relCtx = sessionRelatedContext
                val artistsToFetch = relCtx?.similarArtists
                    .orEmpty()
                    .sortedByDescending { !it.browseId.isNullOrBlank() }
                    .filter { artist ->
                        val key = artist.browseId?.takeIf { it.isNotBlank() } ?: artist.name.lowercase()
                        key !in sessionFetchedArtistIds
                    }
                    .take(2)
                    .onEach { artist ->
                        val key = artist.browseId?.takeIf { it.isNotBlank() } ?: artist.name.lowercase()
                        sessionFetchedArtistIds.add(key)
                    }

                val playlistToFetch = relCtx?.playlists
                    .orEmpty()
                    .firstOrNull { pl ->
                        pl.browseId.isNotBlank() &&
                            pl.browseId !in sessionFetchedPlaylistIds &&
                            RadioQueueEngine.isSeedPlaylistCompatible(seedProfile, pl.title, seedSong.artist)
                    }
                    ?.also { sessionFetchedPlaylistIds.add(it.browseId) }

                val reanchorSong = sessionVerifiedAnchorSongs
                    .firstOrNull { it.videoId.isNotBlank() && it.videoId !in sessionReanchoredVideoIds }
                    ?.also { sessionReanchoredVideoIds.add(it.videoId) }

                if (artistsToFetch.isNotEmpty() || playlistToFetch != null || reanchorSong != null) {
                    val expanded = expandSeedAnchoredCandidates(
                        container = container,
                        seedSong = seedSong,
                        seedProfile = seedProfile,
                        relatedCtx = relCtx,
                        artistsToFetch = artistsToFetch,
                        playlistToFetch = playlistToFetch,
                        reanchorSong = reanchorSong
                    )

                    if (capturedSessionId != activeSessionId || container.queueSession.value.sessionId != capturedSessionId) {
                        return@launch
                    }

                    if (expanded.isNotEmpty()) {
                        incomingCandidates.addAll(expanded)
                        val refreshedQueue = readPlayerQueue(player)
                        val refreshedExcluded = refreshedQueue.mapTo(HashSet()) { it.videoId }.apply {
                            add(seedSong.videoId)
                        }
                        combinedPool = mergeRadioCandidates(
                            existingBuffer = sessionCandidateBuffer,
                            incoming = incomingCandidates,
                            excludedVideoIds = refreshedExcluded
                        )
                        chosenSongs = RadioQueueEngine.selectNextBatchFromCandidates(
                            seedSong = seedSong,
                            lastTrack = refreshedQueue.lastOrNull() ?: currentSong,
                            candidates = combinedPool,
                            relatedContext = sessionRelatedContext,
                            existingQueue = refreshedQueue,
                            recentHistoryIds = recentHistoryIds,
                            maxCount = RADIO_BATCH_SIZE
                        )
                    }
                }
            }

            if (capturedSessionId != activeSessionId || container.queueSession.value.sessionId != capturedSessionId) {
                return@launch
            }

            // Retain clean unused candidates in buffer for next turn before hitting continuation again
            val chosenIds = chosenSongs.mapTo(HashSet()) { it.videoId }
            val latestExcluded = readPlayerQueue(player).mapTo(HashSet()) { it.videoId }.apply {
                add(seedSong.videoId)
                addAll(chosenIds)
            }
            sessionCandidateBuffer.clear()
            for (cand in combinedPool) {
                if (cand.song.videoId in latestExcluded) continue
                val candProfile = RadioQueueEngine.extractProfile(cand.song, null)
                if (!RadioQueueEngine.isHardContrast(seedProfile, candProfile)) {
                    sessionCandidateBuffer.add(cand)
                    if (sessionCandidateBuffer.size >= MAX_CANDIDATE_BUFFER) break
                }
            }

            val sourceSummary = combinedPool.groupingBy { it.source }.eachCount()
            if (chosenSongs.isNotEmpty()) {
                appendRadioSongs(
                    player = player,
                    songs = chosenSongs,
                    sessionId = capturedSessionId,
                    seedSong = seedSong,
                    poolSummary = "sources=$sourceSummary buckets=${seedProfile.buckets} scene=${seedProfile.scene} buffer=${sessionCandidateBuffer.size}"
                )
            } else {
                Log.i(
                    TAG,
                    "Auto-Radio session=$capturedSessionId found 0 clean tracks (sources=$sourceSummary buckets=${seedProfile.buckets})"
                )
            }
        }
    }

    private fun appendRadioSongs(
        player: ExoPlayer,
        songs: List<Song>,
        sessionId: Long,
        seedSong: Song,
        poolSummary: String
    ) {
        val toAdd = songs.map { MediaItemMapper.toMediaItem(it.copy(isAutoRadio = true)) }
        player.addMediaItems(toAdd)
        for (song in songs) {
            if (song.videoId.isNotBlank() && sessionVerifiedAnchorSongs.none { it.videoId == song.videoId }) {
                sessionVerifiedAnchorSongs.addLast(song)
                while (sessionVerifiedAnchorSongs.size > MAX_VERIFIED_ANCHORS) {
                    sessionVerifiedAnchorSongs.removeFirst()
                }
            }
        }
        preloadUpcoming(player)
        Log.i(
            TAG,
            "Auto-Radio session=$sessionId appended ${toAdd.size} tracks for seed=${seedSong.videoId} ($poolSummary)"
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            notificationLyricsManager?.clear()
            stopSelf()
        }
    }

    override fun onDestroy() {
        radioJob?.cancel()
        recoveryJob?.cancel()
        networkCallback?.let { cb ->
            runCatching { connectivityManager?.unregisterNetworkCallback(cb) }
        }
        networkCallback = null
        connectivityManager = null
        notificationLyricsManager?.clear()
        notificationLyricsManager = null
        exoPlayer?.let { player ->
            val container = (application as ZukaTuneApp).container
            container.playbackHistoryReporter.onTrackEnded(player.currentPosition.coerceAtLeast(0L))
        }
        serviceScope.cancel()
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        exoPlayer = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PlaybackService"
        const val ACTION_DISABLE_NOTIFICATION_LYRICS = "com.zukatune.app.action.DISABLE_NOTIFICATION_LYRICS"
        private val TRANSIENT_RECOVERY_DELAYS_MS = longArrayOf(1_000L, 2_500L)
        private const val RADIO_BATCH_SIZE = 8
        private const val MIN_HEALTHY_BATCH = 4
        private const val MAX_CANDIDATE_BUFFER = 60
        private const val MAX_VERIFIED_ANCHORS = 15
    }
}

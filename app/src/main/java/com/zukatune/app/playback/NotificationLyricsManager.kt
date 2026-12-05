package com.zukatune.app.playback

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.zukatune.app.AppContainer
import com.zukatune.app.MainActivity
import com.zukatune.app.R
import com.zukatune.app.data.lyrics.JapaneseRomajiEngine
import com.zukatune.app.model.LyricsDisplayPrefs
import com.zukatune.app.model.LyricsEnhancement
import com.zukatune.app.model.LyricsResult
import com.zukatune.app.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Manages a minimalist, low-RAM 1-line live lyrics companion notification.
 *
 * - Uses `DecoratedCustomViewStyle` + lightweight 3-view `RemoteViews` with 0 action buttons.
 * - Shows Romaji ONLY for Japanese tracks (non-Japanese tracks keep `View.GONE` with no translation).
 * - On Pause (`isPlaying == false` with active track), cancels `tickerJob` (0 CPU wakeups)
 *   and holds the current lyric line with `setOngoing(false)` and `"Dijeda"` status.
 */
class NotificationLyricsManager(
    private val context: Context,
    private val container: AppContainer,
    private val scope: CoroutineScope
) {
    private val notificationManager = NotificationManagerCompat.from(context)

    private var fetchJob: Job? = null
    private var enhanceJob: Job? = null
    private var tickerJob: Job? = null

    private var currentSong: Song? = null
    private var currentLyrics: LyricsResult? = null
    private var currentEnhancement: LyricsEnhancement? = null
    private var lastPostedKey: String? = null
    private var channelCreated = false
    private var isCurrentlyPlaying = false
    private var latestPositionProvider: (() -> Long)? = null

    private val openLyricsPendingIntent: PendingIntent by lazy {
        val openLyricsIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_LYRICS, true)
        }
        PendingIntent.getActivity(
            context,
            REQ_OPEN_LYRICS,
            openLyricsIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    fun update(
        enabled: Boolean,
        song: Song?,
        isPlaying: Boolean,
        isActiveTrack: Boolean = true,
        positionProvider: () -> Long,
        durationSecProvider: () -> Int = { song?.durationSeconds ?: 0 }
    ) {
        if (!enabled || song == null || !isActiveTrack || !canPostNotifications()) {
            stopAndDismiss(clearCachedData = !enabled || song == null || !isActiveTrack)
            return
        }

        ensureChannel()
        isCurrentlyPlaying = isPlaying
        latestPositionProvider = positionProvider

        val cachedForSong = currentLyrics?.takeIf { it.videoId == song.videoId }
        if (currentSong?.videoId == song.videoId && cachedForSong != null) {
            if (!NotificationLyricsFormatter.supportsNotification(cachedForSong)) {
                tickerJob?.cancel()
                tickerJob = null
                lastPostedKey = null
                dismissNotificationOnly()
                return
            }
            if (isPlaying) {
                startTickerIfNeeded(song, cachedForSong, positionProvider)
            } else {
                tickerJob?.cancel()
                tickerJob = null
                postStaticFrame(
                    song = song,
                    lyrics = cachedForSong,
                    enhancement = currentEnhancement?.takeIf { it.videoId == song.videoId },
                    positionProvider = positionProvider,
                    isPaused = true
                )
            }
            return
        }

        if (!isPlaying && currentSong?.videoId == song.videoId && fetchJob?.isActive == true) {
            tickerJob?.cancel()
            tickerJob = null
            return
        }

        if (!isPlaying) {
            // Do not fetch fresh lyrics if playback has not started yet
            tickerJob?.cancel()
            tickerJob = null
            return
        }

        val isSwitchingTrack = currentSong?.videoId != song.videoId
        currentSong = song
        currentLyrics = null
        currentEnhancement = null
        lastPostedKey = null
        tickerJob?.cancel()
        tickerJob = null
        fetchJob?.cancel()
        fetchJob = null
        enhanceJob?.cancel()
        enhanceJob = null
        if (isSwitchingTrack) {
            dismissNotificationOnly()
        }

        fetchJob = scope.launch {
            val browseId = container.getRememberedLyricsBrowseId(song.videoId)
            val actualDur = durationSecProvider()
            val lyrics = runCatching {
                container.lyricsRepository.getLyrics(
                    song = song,
                    knownLyricsBrowseId = browseId,
                    forceRefresh = false,
                    actualDurationSeconds = actualDur
                )
            }.getOrNull()

            container.loadLyricsOffsetMs(song.videoId)

            if (!isActive) return@launch
            if (currentSong?.videoId != song.videoId || !container.notificationLyricsEnabled.value) {
                return@launch
            }

            if (lyrics == null) {
                dismissNotificationOnly()
                return@launch
            }

            currentLyrics = lyrics
            if (!NotificationLyricsFormatter.supportsNotification(lyrics)) {
                currentEnhancement = null
                lastPostedKey = null
                tickerJob?.cancel()
                tickerJob = null
                dismissNotificationOnly()
                return@launch
            }

            prepareJapaneseRomajiIfNeeded(song, lyrics)

            val posProvider = latestPositionProvider ?: positionProvider
            if (isCurrentlyPlaying) {
                startTickerIfNeeded(song, lyrics, posProvider)
            } else {
                postStaticFrame(
                    song = song,
                    lyrics = lyrics,
                    enhancement = currentEnhancement?.takeIf { it.videoId == song.videoId },
                    positionProvider = posProvider,
                    isPaused = true
                )
            }
        }
    }

    fun onSeeked(
        enabled: Boolean,
        song: Song?,
        isPlaying: Boolean,
        positionProvider: () -> Long
    ) {
        refreshSyncedFrame(enabled, song, isPlaying, positionProvider)
    }

    fun onOffsetChanged(
        enabled: Boolean,
        song: Song?,
        isPlaying: Boolean,
        positionProvider: () -> Long
    ) {
        refreshSyncedFrame(enabled, song, isPlaying, positionProvider)
    }

    fun clear() {
        stopAndDismiss(clearCachedData = true)
    }

    private fun refreshSyncedFrame(
        enabled: Boolean,
        song: Song?,
        isPlaying: Boolean,
        positionProvider: () -> Long
    ) {
        if (!enabled || song == null) return
        val lyrics = currentLyrics?.takeIf { it.videoId == song.videoId } ?: return
        if (!NotificationLyricsFormatter.supportsNotification(lyrics)) {
            dismissNotificationOnly()
            return
        }
        isCurrentlyPlaying = isPlaying
        latestPositionProvider = positionProvider
        lastPostedKey = null
        if (isPlaying) {
            startTickerIfNeeded(song, lyrics, positionProvider, restart = true)
        } else {
            tickerJob?.cancel()
            tickerJob = null
            postStaticFrame(
                song = song,
                lyrics = lyrics,
                enhancement = currentEnhancement?.takeIf { it.videoId == song.videoId },
                positionProvider = positionProvider,
                isPaused = true
            )
        }
    }

    private fun prepareJapaneseRomajiIfNeeded(song: Song, lyrics: LyricsResult) {
        if (!lyricsContainsJapanese(lyrics)) {
            currentEnhancement = null
            return
        }

        val romajiPrefs = LyricsDisplayPrefs(
            showFurigana = false,
            showRomaji = true,
            showTranslationId = false,
            romajiMode = container.lyricsEnhancer.prefs.value.romajiMode
        )

        val initial = container.lyricsEnhancer.buildInitialEnhancement(lyrics, romajiPrefs)
        currentEnhancement = initial
        if (!initial.isLoading) return

        enhanceJob?.cancel()
        enhanceJob = scope.launch {
            val enhanced = runCatching {
                container.lyricsEnhancer.enhanceLyrics(song, lyrics, romajiPrefs)
            }.getOrNull() ?: return@launch

            if (!isActive || currentSong?.videoId != song.videoId || !container.notificationLyricsEnabled.value) {
                return@launch
            }
            currentEnhancement = enhanced
            lastPostedKey = null
            val posProvider = latestPositionProvider ?: return@launch
            if (isCurrentlyPlaying) {
                startTickerIfNeeded(song, lyrics, posProvider, restart = true)
            } else {
                postStaticFrame(
                    song = song,
                    lyrics = lyrics,
                    enhancement = enhanced,
                    positionProvider = posProvider,
                    isPaused = true
                )
            }
        }
    }

    private fun lyricsContainsJapanese(lyrics: LyricsResult): Boolean {
        if (lyrics.isSynced && lyrics.syncedLines.isNotEmpty()) {
            return lyrics.syncedLines.any { JapaneseRomajiEngine.containsJapanese(it.text) }
        }
        return JapaneseRomajiEngine.containsJapanese(lyrics.plainText)
    }

    private fun startTickerIfNeeded(
        song: Song,
        lyrics: LyricsResult,
        positionProvider: () -> Long,
        restart: Boolean = false
    ) {
        if (restart) {
            tickerJob?.cancel()
            tickerJob = null
        } else if (tickerJob?.isActive == true) {
            return
        }

        tickerJob = scope.launch(Dispatchers.Main.immediate) {
            while (isActive) {
                val posMs = positionProvider().coerceAtLeast(0L)
                val offsetMs = container.getLyricsOffsetMs(song.videoId)
                val enhancement = currentEnhancement?.takeIf { it.videoId == song.videoId }
                val frame = NotificationLyricsFormatter.format(
                    song = song,
                    lyrics = lyrics,
                    positionMs = posMs,
                    offsetMs = offsetMs,
                    isPaused = false,
                    enhancement = enhancement
                )
                if (frame == null) {
                    lastPostedKey = null
                    dismissNotificationOnly()
                    break
                }
                val key = buildFrameKey(song.videoId, frame, offsetMs)
                if (key != lastPostedKey) {
                    postFrame(frame)
                    lastPostedKey = key
                }
                val delayMs = frame.nextDelayMs ?: break
                delay(delayMs)
            }
        }
    }

    private fun postStaticFrame(
        song: Song,
        lyrics: LyricsResult,
        enhancement: LyricsEnhancement?,
        positionProvider: () -> Long,
        isPaused: Boolean
    ) {
        val posMs = positionProvider().coerceAtLeast(0L)
        val offsetMs = container.getLyricsOffsetMs(song.videoId)
        val frame = NotificationLyricsFormatter.format(
            song = song,
            lyrics = lyrics,
            positionMs = posMs,
            offsetMs = offsetMs,
            isPaused = isPaused,
            enhancement = enhancement
        ) ?: run {
            lastPostedKey = null
            dismissNotificationOnly()
            return
        }
        val key = buildFrameKey(song.videoId, frame, offsetMs)
        if (key != lastPostedKey) {
            postFrame(frame)
            lastPostedKey = key
        }
    }

    private fun buildFrameKey(
        videoId: String,
        frame: NotificationLyricsFrame,
        offsetMs: Long
    ): String = "$videoId:${frame.activeIndex}:${frame.segmentIndex}:${frame.activeLine}:${frame.romajiLine.orEmpty()}:${frame.isPaused}:$offsetMs"

    private fun postFrame(frame: NotificationLyricsFrame) {
        if (!canPostNotifications()) return

        val remoteViews = RemoteViews(context.packageName, R.layout.notification_lyrics_single_line).apply {
            setTextViewText(R.id.tv_lyric_line, frame.activeLine)
            if (!frame.romajiLine.isNullOrBlank()) {
                setTextViewText(R.id.tv_lyric_romaji, frame.romajiLine)
                setViewVisibility(R.id.tv_lyric_romaji, View.VISIBLE)
            } else {
                setViewVisibility(R.id.tv_lyric_romaji, View.GONE)
            }
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_lyrics)
            .setContentTitle(frame.songHeader)
            .setContentText(frame.activeLine)
            .setCustomContentView(remoteViews)
            .setCustomBigContentView(remoteViews)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setOngoing(!frame.isPaused)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openLyricsPendingIntent)

        if (frame.isPaused) {
            builder.setSubText("Dijeda")
        }

        try {
            notificationManager.notify(NOTIFICATION_ID, builder.build())
        } catch (_: SecurityException) {
            // Permission may have been revoked at runtime; fail silently without crashing playback
        }
    }

    private fun stopAndDismiss(clearCachedData: Boolean) {
        fetchJob?.cancel()
        fetchJob = null
        enhanceJob?.cancel()
        enhanceJob = null
        tickerJob?.cancel()
        tickerJob = null
        lastPostedKey = null
        isCurrentlyPlaying = false
        if (clearCachedData) {
            currentSong = null
            currentLyrics = null
            currentEnhancement = null
            latestPositionProvider = null
        }
        dismissNotificationOnly()
    }

    private fun dismissNotificationOnly() {
        runCatching { notificationManager.cancel(NOTIFICATION_ID) }
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun ensureChannel() {
        if (channelCreated) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Lirik Berjalan",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menampilkan lirik lagu berjalan secara langsung di notifikasi"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            manager?.createNotificationChannel(channel)
        }
        channelCreated = true
    }

    companion object {
        private const val CHANNEL_ID = "zukatune_lyrics_live"
        private const val NOTIFICATION_ID = 2042
        private const val REQ_OPEN_LYRICS = 2043
    }
}

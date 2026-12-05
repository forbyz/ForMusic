package com.zukatune.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import com.zukatune.app.data.stream.AdjustableCacheEvictor
import com.zukatune.app.data.auth.AccountStore
import com.zukatune.app.data.db.AppDatabase
import com.zukatune.app.data.db.LyricsCacheEntity
import com.zukatune.app.data.db.LyricsDao
import com.zukatune.app.data.db.SongEntity
import com.zukatune.app.data.stream.SongDownloader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import com.zukatune.app.data.innertube.InnerTubeClient
import com.zukatune.app.data.innertube.PlaybackHistoryReporter
import com.zukatune.app.data.lyrics.LrcLibProvider
import com.zukatune.app.data.lyrics.LyricsCacheRecord
import com.zukatune.app.data.lyrics.LyricsCacheStore
import com.zukatune.app.data.lyrics.LyricsEnhancerRepository
import com.zukatune.app.data.lyrics.LyricsRepository
import com.zukatune.app.data.lyrics.SimpMusicProvider
import com.zukatune.app.data.lyrics.YouTubeMusicLyricsProvider
import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.data.stream.StreamResolver
import com.zukatune.app.model.AudioQuality
import com.zukatune.app.model.QueueMode
import com.zukatune.app.model.Song
import com.zukatune.app.playback.CoilBitmapLoader
import com.zukatune.app.playback.PlayerController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

data class QueueSession(
    val sessionId: Long = 0L,
    val mode: QueueMode = QueueMode.NON_PLAYLIST_RADIO,
    val seedSong: Song? = null
)

/**
 * Manual Dependency Injection container — zero reflection, zero codegen DI overhead.
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("zukatune_prefs", Context.MODE_PRIVATE)

    private val _audioQuality = MutableStateFlow(
        AudioQuality.fromName(prefs.getString(KEY_AUDIO_QUALITY, AudioQuality.HIGH.name))
    )
    val audioQuality: StateFlow<AudioQuality> = _audioQuality.asStateFlow()

    private val _notificationLyricsEnabled = MutableStateFlow(
        prefs.getBoolean(KEY_NOTIFICATION_LYRICS, false)
    )
    val notificationLyricsEnabled: StateFlow<Boolean> = _notificationLyricsEnabled.asStateFlow()

    private val _ytHistorySyncEnabled = MutableStateFlow(
        prefs.getBoolean(KEY_YT_HISTORY_SYNC, true)
    )
    val ytHistorySyncEnabled: StateFlow<Boolean> = _ytHistorySyncEnabled.asStateFlow()

    private val _authSessionExpired = MutableStateFlow(false)
    val authSessionExpired: StateFlow<Boolean> = _authSessionExpired.asStateFlow()

    private val _lyricsOffsets = MutableStateFlow<Map<String, Long>>(emptyMap())
    val lyricsOffsets: StateFlow<Map<String, Long>> = _lyricsOffsets.asStateFlow()

    private val sessionCounter = AtomicLong(0L)
    private val _queueSession = MutableStateFlow(QueueSession())
    val queueSession: StateFlow<QueueSession> = _queueSession.asStateFlow()

    val accountStore: AccountStore by lazy { AccountStore(appContext) }

    val database: AppDatabase by lazy { AppDatabase.build(appContext) }

    private val cacheEvictor = AdjustableCacheEvictor(
        prefs.getInt(KEY_CACHE_LIMIT_MB, DEFAULT_CACHE_LIMIT_MB) * BYTES_PER_MB
    )

    private val _audioCacheLimitMb = MutableStateFlow(
        prefs.getInt(KEY_CACHE_LIMIT_MB, DEFAULT_CACHE_LIMIT_MB)
    )
    val audioCacheLimitMb: StateFlow<Int> = _audioCacheLimitMb.asStateFlow()

    private val _audioCacheUsageBytes = MutableStateFlow(0L)
    val audioCacheUsageBytes: StateFlow<Long> = _audioCacheUsageBytes.asStateFlow()

    @OptIn(UnstableApi::class)
    val audioCache: SimpleCache by lazy {
        val cacheDir = File(appContext.cacheDir, "audio_cache")
        SimpleCache(
            cacheDir,
            cacheEvictor,
            StandaloneDatabaseProvider(appContext)
        )
    }

    private fun cacheKey(videoId: String, quality: AudioQuality) = "${videoId}_${quality.name}"

    @OptIn(UnstableApi::class)
    private fun isFullyCached(key: String): Boolean {
        val length = ContentMetadata.getContentLength(audioCache.getContentMetadata(key))
        return length > 0L && audioCache.isCached(key, 0L, length)
    }

    /** Key cache audio yang sudah utuh (kualitas apa pun), atau null jika belum tersimpan penuh. */
    @OptIn(UnstableApi::class)
    fun fullyCachedKeyFor(videoId: String): String? {
        val preferred = _audioQuality.value
        val order = listOf(preferred) + AudioQuality.entries.filter { it != preferred }
        return order.map { cacheKey(videoId, it) }.firstOrNull { isFullyCached(it) }
    }

    /** Lagu (yang pernah diputar) yang audionya sudah utuh di cache dan bisa diputar offline. */
    suspend fun loadCachedSongs(): List<Song> = withContext(Dispatchers.IO) {
        runCatching {
            database.songDao().getAllSongs()
                .filter { fullyCachedKeyFor(it.videoId) != null }
                .sortedByDescending { it.lastPlayedAt }
                .map { it.toSong() }
        }.getOrDefault(emptyList())
    }

    @OptIn(UnstableApi::class)
    suspend fun refreshAudioCacheUsage() = withContext(Dispatchers.IO) {
        _audioCacheUsageBytes.value = runCatching { audioCache.cacheSpace }.getOrDefault(0L)
    }

    @OptIn(UnstableApi::class)
    suspend fun setAudioCacheLimitMb(limitMb: Int) = withContext(Dispatchers.IO) {
        _audioCacheLimitMb.value = limitMb
        prefs.edit().putInt(KEY_CACHE_LIMIT_MB, limitMb).apply()
        runCatching { cacheEvictor.setMaxBytes(audioCache, limitMb.toLong() * BYTES_PER_MB) }
        refreshAudioCacheUsage()
    }

    @OptIn(UnstableApi::class)
    suspend fun clearAudioCache() = withContext(Dispatchers.IO) {
        runCatching {
            audioCache.keys.toList().forEach { key ->
                runCatching { audioCache.removeResource(key) }
            }
        }
        refreshAudioCacheUsage()
    }

    @OptIn(UnstableApi::class)
    suspend fun removeSongFromCache(videoId: String) = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) return@withContext
        AudioQuality.entries.forEach { q ->
            runCatching { audioCache.removeResource(cacheKey(videoId, q)) }
        }
        refreshAudioCacheUsage()
    }

    /** Hapus lirik, terjemahan, dan romaji yang tersimpan (DB + memori). */
    suspend fun clearLyricsCache() = withContext(Dispatchers.IO) {
        runCatching { database.lyricsDao().clearAll() }
        runCatching { database.lyricsExtraDao().clearAll() }
        lyricsRepository.clearMemoryCache()
        lyricsEnhancer.clearMemoryCache()
        _lyricsOffsets.value = emptyMap()
    }

    val innerTube: InnerTubeClient by lazy {
        InnerTubeClient(
            httpClient = NetworkClient.okHttpClient,
            sessionProvider = { accountStore.currentSession() },
            onInvalidDataSyncId = { accountStore.clearDataSyncId() },
            onAuthExpired = { markAuthSessionExpired() }
        )
    }

    private val connectivityManager: ConnectivityManager? by lazy {
        appContext.getSystemService(ConnectivityManager::class.java)
    }

    fun isNetworkOnline(): Boolean {
        val cm = connectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private val historyReporterScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val playbackHistoryReporter: PlaybackHistoryReporter by lazy {
        PlaybackHistoryReporter(
            gateway = innerTube,
            isLoggedInProvider = { accountStore.isLoggedIn },
            isEnabledProvider = { _ytHistorySyncEnabled.value },
            isOnlineProvider = { isNetworkOnline() },
            scope = historyReporterScope,
            logger = { msg -> Log.i("PlaybackHistory", msg) }
        )
    }

    val coilBitmapLoader: CoilBitmapLoader by lazy { CoilBitmapLoader(appContext) }

    val streamResolver: StreamResolver by lazy {
        StreamResolver(innerTube = innerTube, httpClient = NetworkClient.okHttpClient)
    }

    val lyricsRepository: LyricsRepository by lazy {
        LyricsRepository(
            lyricsStore = RoomLyricsCacheStore(database.lyricsDao()),
            providers = listOf(
                LrcLibProvider(NetworkClient.okHttpClient),
                SimpMusicProvider(NetworkClient.okHttpClient),
                YouTubeMusicLyricsProvider(innerTube)
            )
        )
    }

    private class RoomLyricsCacheStore(
        private val dao: LyricsDao
    ) : LyricsCacheStore {
        override suspend fun get(videoId: String): LyricsCacheRecord? =
            dao.get(videoId)?.let {
                LyricsCacheRecord(
                    videoId = it.videoId,
                    syncedLrc = it.syncedLrc,
                    plainText = it.plainText,
                    source = it.source,
                    updatedAt = it.updatedAt,
                    offsetMs = it.offsetMs
                )
            }

        override suspend fun upsert(record: LyricsCacheRecord) {
            dao.upsert(
                LyricsCacheEntity(
                    videoId = record.videoId,
                    syncedLrc = record.syncedLrc,
                    plainText = record.plainText,
                    source = record.source,
                    updatedAt = record.updatedAt,
                    offsetMs = record.offsetMs
                )
            )
        }

        override suspend fun getOffset(videoId: String): Long? = dao.getOffset(videoId)

        override suspend fun updateOffset(videoId: String, offsetMs: Long) {
            dao.updateOffset(videoId, offsetMs)
        }

        override suspend fun delete(videoId: String) {
            dao.delete(videoId)
        }

        override suspend fun clearAll() {
            dao.clearAll()
        }
    }

    val lyricsEnhancer: LyricsEnhancerRepository by lazy {
        LyricsEnhancerRepository(appContext, extraDao = database.lyricsExtraDao())
    }

    val playerController: PlayerController by lazy { PlayerController(appContext, this) }

    private val downloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val songDownloader: SongDownloader by lazy {
        SongDownloader(
            cache = audioCache,
            streamResolver = streamResolver,
            qualityProvider = { _audioQuality.value },
            isCached = { videoId -> fullyCachedKeyFor(videoId) != null },
            onSongDownloaded = { song ->
                // Simpan metadata lagu (tanpa menimpa like/riwayat) + lirik & terjemahan untuk offline.
                runCatching {
                    if (database.songDao().getById(song.videoId) == null) {
                        database.songDao().upsert(SongEntity.fromSong(song))
                    }
                }
                runCatching {
                    lyricsRepository.getLyrics(song)?.let { lyricsEnhancer.enhanceLyrics(song, it) }
                }
                refreshAudioCacheUsage()
            },
            scope = downloadScope
        )
    }

    // Tiny cache mapping videoId -> YT Music MPLYt_* lyrics browseId discovered during /next
    private val lyricsBrowseIdCache = LruCache<String, String>(64)

    fun rememberLyricsBrowseId(videoId: String, browseId: String) {
        if (videoId.isNotBlank() && browseId.isNotBlank()) {
            synchronized(lyricsBrowseIdCache) {
                lyricsBrowseIdCache.put(videoId, browseId)
            }
        }
    }

    fun getRememberedLyricsBrowseId(videoId: String): String? =
        synchronized(lyricsBrowseIdCache) { lyricsBrowseIdCache.get(videoId) }

    fun startQueueSession(mode: QueueMode, seedSong: Song?): QueueSession {
        val next = QueueSession(
            sessionId = sessionCounter.incrementAndGet(),
            mode = mode,
            seedSong = seedSong
        )
        _queueSession.value = next
        return next
    }

    fun getLyricsOffsetMs(videoId: String): Long =
        _lyricsOffsets.value[videoId] ?: 0L

    suspend fun loadLyricsOffsetMs(videoId: String): Long {
        if (videoId.isBlank()) return 0L
        _lyricsOffsets.value[videoId]?.let { return it }
        val dbOffset = withContext(Dispatchers.IO) {
            runCatching { database.lyricsDao().getOffset(videoId) }.getOrNull() ?: 0L
        }
        val clamped = dbOffset.coerceIn(-MAX_LYRICS_OFFSET_MS, MAX_LYRICS_OFFSET_MS)
        _lyricsOffsets.update { it + (videoId to clamped) }
        return clamped
    }

    suspend fun setLyricsOffsetMs(videoId: String, offsetMs: Long) {
        if (videoId.isBlank()) return
        val clamped = offsetMs.coerceIn(-MAX_LYRICS_OFFSET_MS, MAX_LYRICS_OFFSET_MS)
        _lyricsOffsets.update { it + (videoId to clamped) }
        withContext(Dispatchers.IO) {
            runCatching { database.lyricsDao().updateOffset(videoId, clamped) }
        }
    }

    fun setAudioQuality(quality: AudioQuality) {
        _audioQuality.value = quality
        prefs.edit().putString(KEY_AUDIO_QUALITY, quality.name).apply()
    }

    fun setNotificationLyricsEnabled(enabled: Boolean) {
        _notificationLyricsEnabled.value = enabled
        prefs.edit().putBoolean(KEY_NOTIFICATION_LYRICS, enabled).apply()
    }

    fun setYtHistorySyncEnabled(enabled: Boolean) {
        _ytHistorySyncEnabled.value = enabled
        prefs.edit().putBoolean(KEY_YT_HISTORY_SYNC, enabled).apply()
    }

    fun markAuthSessionExpired() {
        if (accountStore.isLoggedIn) {
            _authSessionExpired.value = true
        }
    }

    fun clearAuthSessionExpired() {
        _authSessionExpired.value = false
    }

    companion object {
        private const val KEY_AUDIO_QUALITY = "audio_quality"
        private const val KEY_NOTIFICATION_LYRICS = "notification_lyrics_enabled"
        private const val KEY_YT_HISTORY_SYNC = "yt_history_sync_enabled"
        private const val KEY_CACHE_LIMIT_MB = "audio_cache_limit_mb"
        const val DEFAULT_CACHE_LIMIT_MB = 500
        val CACHE_LIMIT_OPTIONS_MB = listOf(100, 250, 500, 1024, 2048, 5120)
        private const val BYTES_PER_MB = 1024L * 1024L
        const val MAX_LYRICS_OFFSET_MS = 10_000L
    }
}

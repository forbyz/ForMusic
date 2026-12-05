package com.zukatune.desktop

import com.zukatune.app.data.innertube.InnerTubeClient
import com.zukatune.app.data.lyrics.LrcLibProvider
import com.zukatune.app.data.lyrics.LyricsRepository
import com.zukatune.app.data.lyrics.SimpMusicProvider
import com.zukatune.app.data.lyrics.YouTubeMusicLyricsProvider
import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.data.stream.StreamResolver
import com.zukatune.app.model.AudioQuality
import com.zukatune.app.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.Closeable
import java.util.Collections

/**
 * Dependency injection container for the portable Desktop PC backend.
 */
class DesktopContainer(
    val paths: PortablePaths
) : Closeable {

    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database = DesktopDatabase(paths.dbFile)
    val accountStore = DesktopAccountStore(database)

    val innerTube = InnerTubeClient(
        httpClient = NetworkClient.okHttpClient,
        sessionProvider = { accountStore.currentSession() },
        onInvalidDataSyncId = { accountStore.clearDataSyncId() }
    )

    val googleLoginManager = DesktopGoogleLoginManager(
        paths = paths,
        accountStore = accountStore,
        innerTube = innerTube,
        scope = backgroundScope
    )

    @Volatile
    var audioQuality: AudioQuality = AudioQuality.fromName(database.getSetting(KEY_AUDIO_QUALITY))
        private set

    @Volatile
    var minimizeToTray: Boolean = database.getSetting(KEY_MINIMIZE_TO_TRAY)?.toBooleanStrictOrNull() ?: false
        private set

    val audioCache = DesktopAudioCache(
        cacheDir = paths.audioCacheDir,
        initialLimitMb = database.getSetting(KEY_CACHE_LIMIT_MB)?.toIntOrNull()
            ?: DesktopAudioCache.DEFAULT_CACHE_LIMIT_MB
    )

    val streamResolver = StreamResolver(
        innerTube = innerTube,
        httpClient = NetworkClient.okHttpClient
    )

    val audioStreamProxy = DesktopAudioStreamProxy(
        streamResolver = streamResolver,
        audioCache = audioCache,
        qualityProvider = { audioQuality }
    )

    val lyricsRepository = LyricsRepository(
        lyricsStore = database,
        providers = listOf(
            LrcLibProvider(NetworkClient.okHttpClient),
            SimpMusicProvider(NetworkClient.okHttpClient),
            YouTubeMusicLyricsProvider(innerTube)
        )
    )

    val lyricsEnhancer = DesktopLyricsEnhancer(db = database)

    val songDownloader = DesktopSongDownloader(
        db = database,
        audioCache = audioCache,
        streamResolver = streamResolver,
        lyricsRepository = lyricsRepository,
        lyricsEnhancer = lyricsEnhancer,
        qualityProvider = { audioQuality },
        scope = backgroundScope
    )

    private val lyricsBrowseIdCache = Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
                size > 64
        }
    )

    fun rememberLyricsBrowseId(videoId: String, browseId: String) {
        if (videoId.isNotBlank() && browseId.isNotBlank()) {
            lyricsBrowseIdCache[videoId] = browseId
        }
    }

    fun getRememberedLyricsBrowseId(videoId: String): String? =
        lyricsBrowseIdCache[videoId]

    val radioController = DesktopRadioController(
        innerTube = innerTube,
        db = database,
        rememberLyricsBrowseId = ::rememberLyricsBrowseId
    )

    fun setAudioQuality(quality: AudioQuality) {
        audioQuality = quality
        database.setSetting(KEY_AUDIO_QUALITY, quality.name)
    }

    fun setCacheLimitMb(limitMb: Int) {
        val clamped = limitMb.coerceIn(100, 5120)
        audioCache.setLimitMb(clamped)
        database.setSetting(KEY_CACHE_LIMIT_MB, clamped.toString())
    }

    fun setMinimizeToTray(enabled: Boolean) {
        minimizeToTray = enabled
        database.setSetting(KEY_MINIMIZE_TO_TRAY, enabled.toString())
    }

    fun loadOfflineSongs(): List<Song> {
        val cachedIds = audioCache.listCachedVideoIds()
        if (cachedIds.isEmpty()) return emptyList()
        return database.getAllSongs()
            .filter { it.videoId in cachedIds }
            .sortedByDescending { it.lastPlayedAt }
            .map { it.toSong() }
    }

    fun buildSettingsDto(): SettingsDto = SettingsDto(
        audioQuality = audioQuality.name,
        cacheLimitMb = audioCache.limitMb,
        cacheUsageBytes = audioCache.getUsageBytes(),
        cacheLimitOptionsMb = DesktopAudioCache.CACHE_LIMIT_OPTIONS_MB,
        minimizeToTray = minimizeToTray,
        appVersion = APP_VERSION,
        dataDir = paths.dataDir.absolutePath
    )

    override fun close() {
        runCatching { googleLoginManager.close() }
        runCatching { songDownloader.cancelAll() }
        backgroundScope.cancel()
        database.close()
    }

    companion object {
        const val APP_VERSION = "2.1.0"
        const val MAX_LYRICS_OFFSET_MS = 10_000L
        private const val KEY_AUDIO_QUALITY = "audio_quality"
        private const val KEY_CACHE_LIMIT_MB = "audio_cache_limit_mb"
        private const val KEY_MINIMIZE_TO_TRAY = "minimize_to_tray"
    }
}

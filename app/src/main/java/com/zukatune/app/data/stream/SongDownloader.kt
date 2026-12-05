package com.zukatune.app.data.stream

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.SimpleCache
import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.model.AudioQuality
import com.zukatune.app.model.Song
import com.zukatune.app.playback.MediaItemMapper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.coroutineContext

data class DownloadProgress(
    val total: Int = 0,
    val done: Int = 0,
    val failed: Int = 0,
    val currentVideoId: String? = null,
    val currentTitle: String? = null,
    val currentPercent: Int = 0,
    val queuedVideoIds: Set<String> = emptySet(),
    val finished: Boolean = false
) {
    val activeVideoIds: Set<String>
        get() = if (finished) emptySet() else buildSet {
            currentVideoId?.let(::add)
            addAll(queuedVideoIds)
        }
}

/**
 * Mengunduh audio lagu penuh ke SimpleCache yang sama dengan pemutar, sehingga lagu
 * langsung tersedia offline. Antrean diproses satu per satu selama proses aplikasi hidup.
 */
@OptIn(UnstableApi::class)
class SongDownloader(
    cache: SimpleCache,
    private val streamResolver: StreamResolver,
    private val qualityProvider: () -> AudioQuality,
    private val isCached: (videoId: String) -> Boolean,
    private val onSongDownloaded: suspend (Song) -> Unit,
    private val scope: CoroutineScope
) {
    private val lock = Any()
    private val pending = ArrayDeque<Song>()
    private var currentVideoId: String? = null
    private var running = false
    private var job: Job? = null

    private val _progress = MutableStateFlow<DownloadProgress?>(null)
    val progress: StateFlow<DownloadProgress?> = _progress.asStateFlow()

    private val dataSourceFactory: DataSource.Factory

    init {
        val chunked = ChunkedAudioDataSource.Factory(callFactory = NetworkClient.streamingOkHttpClient)
        val resolving = ResolvingDataSource.Factory(chunked) { dataSpec: DataSpec ->
            val uri = dataSpec.uri
            if (uri.scheme != MediaItemMapper.STREAM_SCHEME) {
                return@Factory dataSpec
            }
            val videoId = uri.lastPathSegment?.takeIf { it.isNotBlank() }
                ?: throw IOException("Video ID kosong")
            val resolved = runBlocking {
                streamResolver.resolve(videoId, qualityProvider())
            } ?: throw IOException("Gagal memuat stream audio untuk $videoId")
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
        dataSourceFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(resolving)
    }

    fun enqueue(songs: List<Song>) {
        synchronized(lock) {
            val known = pending.mapTo(HashSet()) { it.videoId }
            currentVideoId?.let { known.add(it) }
            val fresh = songs.filter { it.videoId.isNotBlank() && known.add(it.videoId) }
            if (fresh.isEmpty()) return
            pending.addAll(fresh)
            val pendingIds = pending.mapTo(HashSet()) { it.videoId }
            _progress.update { old ->
                val base = if (old == null || old.finished) DownloadProgress() else old
                base.copy(
                    total = base.total + fresh.size,
                    queuedVideoIds = pendingIds,
                    finished = false
                )
            }
            if (!running) {
                running = true
                job = scope.launch { runQueue() }
            }
        }
    }

    fun cancelAll() {
        synchronized(lock) {
            pending.clear()
            running = false
            currentVideoId = null
        }
        job?.cancel()
        job = null
        _progress.value = null
    }

    fun dismissStatus() {
        if (_progress.value?.finished == true) _progress.value = null
    }

    private suspend fun runQueue() {
        while (true) {
            var remainingIds: Set<String> = emptySet()
            val song = synchronized(lock) {
                val next = pending.removeFirstOrNull()
                if (next == null) {
                    running = false
                    currentVideoId = null
                } else {
                    currentVideoId = next.videoId
                    remainingIds = pending.mapTo(HashSet()) { it.videoId }
                }
                next
            }
            if (song == null) {
                _progress.update {
                    it?.copy(
                        currentVideoId = null,
                        currentTitle = null,
                        currentPercent = 0,
                        queuedVideoIds = emptySet(),
                        finished = true
                    )
                }
                return
            }
            _progress.update {
                it?.copy(
                    currentVideoId = song.videoId,
                    currentTitle = song.title,
                    currentPercent = 0,
                    queuedVideoIds = remainingIds
                )
            }
            val ok = try {
                download(song)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (ok) {
                runCatching { onSongDownloaded(song) }
            }
            _progress.update { p ->
                p?.copy(done = p.done + if (ok) 1 else 0, failed = p.failed + if (ok) 0 else 1)
            }
        }
    }

    private suspend fun download(song: Song): Boolean {
        if (isCached(song.videoId)) return true
        val key = "${song.videoId}_${qualityProvider().name}"
        repeat(2) {
            try {
                writeToCache(song, key)
                return true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                streamResolver.invalidate(song.videoId)
            }
        }
        return false
    }

    private suspend fun writeToCache(song: Song, key: String) = withContext(Dispatchers.IO) {
        val dataSource = dataSourceFactory.createDataSource() as CacheDataSource
        val spec = DataSpec.Builder()
            .setUri(Uri.parse("${MediaItemMapper.STREAM_SCHEME}://${MediaItemMapper.STREAM_HOST}/${song.videoId}"))
            .setKey(key)
            .build()
        val writer = CacheWriter(dataSource, spec, ByteArray(64 * 1024)) { requestLength, bytesCached, _ ->
            if (requestLength > 0L) {
                val pct = (bytesCached * 100L / requestLength).toInt().coerceIn(0, 100)
                _progress.update { it?.copy(currentPercent = pct) }
            }
        }
        val handle = coroutineContext.job.invokeOnCompletion { writer.cancel() }
        try {
            writer.cache()
        } finally {
            handle.dispose()
        }
    }
}

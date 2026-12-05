package com.zukatune.desktop

import com.zukatune.app.data.lyrics.LyricsRepository
import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.data.stream.ChunkedHttpStatusException
import com.zukatune.app.data.stream.ChunkedStreamSession
import com.zukatune.app.data.stream.StreamResolver
import com.zukatune.app.model.AudioQuality
import com.zukatune.app.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.min

/**
 * Sequential background song downloader for offline desktop cache (`<dataDir>/audio_cache`).
 * Also caches song metadata + lyrics + translations for offline use.
 */
class DesktopSongDownloader(
    private val db: DesktopDatabase,
    private val audioCache: DesktopAudioCache,
    private val streamResolver: StreamResolver,
    private val lyricsRepository: LyricsRepository,
    private val lyricsEnhancer: DesktopLyricsEnhancer,
    private val qualityProvider: () -> AudioQuality,
    private val scope: CoroutineScope
) {
    private val pendingQueue = ConcurrentLinkedQueue<Song>()
    private val queuedIds = HashSet<String>()
    private val queueLock = Any()

    private var workerJob: Job? = null
    private val _status = MutableStateFlow<DownloadStatusDto?>(null)
    val status: StateFlow<DownloadStatusDto?> = _status.asStateFlow()

    fun currentStatus(): DownloadStatusDto =
        _status.value ?: DownloadStatusDto(finished = true)

    fun enqueue(songs: List<Song>) {
        if (songs.isEmpty()) return
        val quality = qualityProvider()
        val added = mutableListOf<Song>()
        synchronized(queueLock) {
            for (s in songs) {
                if (s.videoId.isBlank()) continue
                if (audioCache.hasCompleteEntry(s.videoId)) continue
                if (queuedIds.add(s.videoId)) {
                    pendingQueue.add(s)
                    added.add(s)
                }
            }
            if (added.isEmpty()) return
            val prev = _status.value
            val baseTotal = if (prev == null || prev.finished) 0 else prev.total
            val baseDone = if (prev == null || prev.finished) 0 else prev.done
            val baseFailed = if (prev == null || prev.finished) 0 else prev.failed
            _status.value = DownloadStatusDto(
                total = baseTotal + added.size,
                done = baseDone,
                failed = baseFailed,
                currentTitle = prev?.takeIf { !it.finished }?.currentTitle ?: added.first().title,
                activeVideoIds = queuedIds.toList(),
                finished = false
            )
            if (workerJob?.isActive != true) {
                workerJob = scope.launch(Dispatchers.IO) { runWorker(quality) }
            }
        }
    }

    fun cancelAll() {
        synchronized(queueLock) {
            pendingQueue.clear()
            queuedIds.clear()
            workerJob?.cancel()
            workerJob = null
            _status.value = null
        }
    }

    fun dismissStatus() {
        if (_status.value?.finished == true) {
            _status.value = null
        }
    }

    private suspend fun runWorker(initialQuality: AudioQuality) {
        try {
            while (true) {
                val song = pendingQueue.poll() ?: break
                val quality = qualityProvider()
                updateCurrentTitle(song.title)
                val ok = runCatching { downloadSingleSong(song, quality) }.getOrDefault(false)
                synchronized(queueLock) {
                    queuedIds.remove(song.videoId)
                    val cur = _status.value
                    if (cur != null) {
                        _status.value = cur.copy(
                            done = cur.done + if (ok) 1 else 0,
                            failed = cur.failed + if (ok) 0 else 1,
                            activeVideoIds = queuedIds.toList()
                        )
                    }
                }
            }
            synchronized(queueLock) {
                val cur = _status.value
                if (cur != null) {
                    _status.value = cur.copy(
                        activeVideoIds = emptyList(),
                        finished = true,
                        currentTitle = ""
                    )
                }
            }
        } catch (_: CancellationException) {
            synchronized(queueLock) {
                queuedIds.clear()
                _status.value = null
            }
        }
        // Keep compiler happy if initialQuality is unused
        @Suppress("UNUSED_EXPRESSION")
        initialQuality
    }

    private fun updateCurrentTitle(title: String) {
        synchronized(queueLock) {
            val cur = _status.value ?: return
            _status.value = cur.copy(currentTitle = title)
        }
    }

    private suspend fun downloadSingleSong(song: Song, quality: AudioQuality): Boolean {
        if (audioCache.hasCompleteEntry(song.videoId)) {
            cacheMetadataAndLyrics(song)
            return true
        }

        val key = audioCache.cacheKey(song.videoId, quality)
        if (!audioCache.tryAcquireWriteLock(key)) {
            return audioCache.hasCompleteEntry(song.videoId)
        }

        val excludeClients = mutableSetOf<String>()
        var tempFile: File? = null
        try {
            for (attempt in 1..4) {
                val resolved = streamResolver.resolve(song.videoId, quality, excludeClients) ?: break
                val session = ChunkedStreamSession(callFactory = NetworkClient.streamingOkHttpClient)
                val part = audioCache.createPartFile(key)
                tempFile = part
                try {
                    val headers = buildMap {
                        put("User-Agent", resolved.userAgent)
                        if (resolved.contentLength > 0L) {
                            put(ChunkedStreamSession.HEADER_CONTENT_LENGTH_HINT, resolved.contentLength.toString())
                        }
                    }
                    session.open(resolved.url, position = 0L, length = ChunkedStreamSession.LENGTH_UNSET, headers = headers)
                    var written = 0L
                    val buf = ByteArray(32 * 1024)
                    FileOutputStream(part).use { fos ->
                        while (true) {
                            val r = session.read(buf, 0, buf.size)
                            if (r == -1) break
                            fos.write(buf, 0, r)
                            written += r
                        }
                        fos.flush()
                    }
                    val expectedTotal = resolved.contentLength.takeIf { it > 0L }
                        ?: session.totalLength.takeIf { it > 0L }
                        ?: written
                    val committed = audioCache.commitTempFile(
                        tempFile = part,
                        quality = quality,
                        meta = DesktopAudioCache.CacheMeta(
                            videoId = song.videoId,
                            quality = quality.name,
                            mimeType = resolved.mimeType.ifBlank { "audio/webm" },
                            contentLength = expectedTotal,
                            bitrate = resolved.bitrate
                        )
                    )
                    if (committed) {
                        cacheMetadataAndLyrics(song)
                        return true
                    }
                    part.delete()
                    return false
                } catch (e: ChunkedHttpStatusException) {
                    part.delete()
                    if (e.code in setOf(403, 410, 429)) {
                        streamResolver.invalidate(song.videoId)
                        excludeClients.add(resolved.sourceClient)
                        continue
                    }
                    return false
                } catch (t: Throwable) {
                    part.delete()
                    if (t is CancellationException) throw t
                    streamResolver.invalidate(song.videoId)
                    excludeClients.add(resolved.sourceClient)
                } finally {
                    session.close()
                }
            }
            return false
        } finally {
            tempFile?.takeIf { it.exists() }?.delete()
            audioCache.releaseWriteLock(key)
        }
    }

    private suspend fun cacheMetadataAndLyrics(song: Song) {
        runCatching { db.upsertSongIfMissing(song) }
        runCatching {
            lyricsRepository.getLyrics(song)?.let { lyricsEnhancer.enhanceLyrics(song, it) }
        }
    }
}

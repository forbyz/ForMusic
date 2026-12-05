package com.zukatune.desktop

import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.data.stream.ChunkedHttpStatusException
import com.zukatune.app.data.stream.ChunkedStreamSession
import com.zukatune.app.data.stream.StreamResolver
import com.zukatune.app.model.AudioQuality
import com.zukatune.app.model.ResolvedStream
import com.sun.net.httpserver.HttpExchange
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.min

/**
 * Cache-first + chunked-Range audio proxy for `<audio src="/api/stream/{videoId}">`.
 *
 * - Serves fully cached audio directly from `<dataDir>/audio_cache` with HTTP 206 Range seeking.
 * - On cache miss, resolves stream via [StreamResolver] with 4-client fallback (`VISIONOS` ->
 *   `ANDROID_VR` -> `IOS` -> `TV_EMBEDDED` -> `NEWPIPE_LAZY`) and streams via [ChunkedStreamSession].
 * - Sequentially playing a song from byte 0 automatically caches it to disk with zero duplicate downloads.
 */
class DesktopAudioStreamProxy(
    private val streamResolver: StreamResolver,
    private val audioCache: DesktopAudioCache,
    private val qualityProvider: () -> AudioQuality
) {
    private data class ByteRange(
        val start: Long?,
        val end: Long?
    )

    fun handle(exchange: HttpExchange, videoId: String) {
        val method = exchange.requestMethod.uppercase()
        if (method != "GET" && method != "HEAD") {
            exchange.sendResponseHeaders(405, -1)
            exchange.close()
            return
        }
        val cleanId = videoId.trim()
        if (cleanId.isEmpty()) {
            exchange.sendResponseHeaders(400, -1)
            exchange.close()
            return
        }

        val quality = qualityProvider()
        val rangeHeader = exchange.requestHeaders.getFirst("Range")
        val parsedRange = parseRangeHeader(rangeHeader)

        val cached = audioCache.findCached(cleanId, quality)
        if (cached != null && cached.file.isFile) {
            serveCachedFile(exchange, method == "HEAD", cached, parsedRange, rangeHeader != null)
            return
        }

        serveOnlineStream(exchange, method == "HEAD", cleanId, quality, parsedRange, rangeHeader != null)
    }

    private fun serveCachedFile(
        exchange: HttpExchange,
        isHead: Boolean,
        entry: DesktopAudioCache.CachedEntry,
        parsedRange: ByteRange?,
        hasRangeHeader: Boolean
    ) {
        val total = entry.file.length()
        if (total <= 0L) {
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
            return
        }
        audioCache.touch(entry)

        val (start, end) = resolveRangeBounds(parsedRange, total) ?: run {
            exchange.responseHeaders.set("Content-Range", "bytes */$total")
            exchange.sendResponseHeaders(416, -1)
            exchange.close()
            return
        }
        val len = end - start + 1L

        val mime = entry.meta.mimeType.ifBlank { "audio/webm" }
        exchange.responseHeaders.set("Content-Type", mime)
        exchange.responseHeaders.set("Accept-Ranges", "bytes")
        exchange.responseHeaders.set("Cache-Control", "no-store")
        if (hasRangeHeader) {
            exchange.responseHeaders.set("Content-Range", "bytes $start-$end/$total")
        }

        val status = if (hasRangeHeader) 206 else 200
        if (isHead) {
            exchange.responseHeaders.set("Content-Length", len.toString())
            exchange.sendResponseHeaders(status, -1)
            exchange.close()
            return
        }

        exchange.sendResponseHeaders(status, len)
        RandomAccessFile(entry.file, "r").use { raf ->
            raf.seek(start)
            val buf = ByteArray(32 * 1024)
            var remaining = len
            exchange.responseBody.use { out ->
                while (remaining > 0L) {
                    val toRead = min(buf.size.toLong(), remaining).toInt()
                    val r = raf.read(buf, 0, toRead)
                    if (r == -1) break
                    out.write(buf, 0, r)
                    remaining -= r
                }
                out.flush()
            }
        }
    }

    private fun serveOnlineStream(
        exchange: HttpExchange,
        isHead: Boolean,
        videoId: String,
        quality: AudioQuality,
        parsedRange: ByteRange?,
        hasRangeHeader: Boolean
    ) {
        val excludeClients = mutableSetOf<String>()
        var session: ChunkedStreamSession? = null
        var resolved: ResolvedStream? = null
        var initialStart = 0L

        for (attempt in 1..4) {
            val candidate = runBlocking {
                streamResolver.resolve(videoId, quality, excludeClients)
            } ?: break

            val candidateSession = ChunkedStreamSession(callFactory = NetworkClient.streamingOkHttpClient)
            val probeStart = when {
                parsedRange?.start != null -> parsedRange.start.coerceAtLeast(0L)
                parsedRange?.end != null && candidate.contentLength > 0L ->
                    (candidate.contentLength - parsedRange.end).coerceAtLeast(0L)
                else -> 0L
            }
            initialStart = probeStart

            if (candidate.contentLength > 0L && probeStart >= candidate.contentLength) {
                exchange.responseHeaders.set("Content-Range", "bytes */${candidate.contentLength}")
                exchange.sendResponseHeaders(416, -1)
                exchange.close()
                return
            }

            val reqLen = if (parsedRange?.end != null && parsedRange.start != null && candidate.contentLength > 0L) {
                (min(parsedRange.end, candidate.contentLength - 1L) - probeStart + 1L).coerceAtLeast(1L)
            } else if (parsedRange?.end != null && parsedRange.start != null) {
                (parsedRange.end - probeStart + 1L).coerceAtLeast(1L)
            } else {
                ChunkedStreamSession.LENGTH_UNSET
            }

            val headers = buildMap {
                put("User-Agent", candidate.userAgent)
                if (candidate.contentLength > 0L) {
                    put(ChunkedStreamSession.HEADER_CONTENT_LENGTH_HINT, candidate.contentLength.toString())
                }
            }

            try {
                candidateSession.open(
                    url = candidate.url,
                    position = probeStart,
                    length = if (isHead) 1L else reqLen,
                    headers = headers
                )
                session = candidateSession
                resolved = candidate
                break
            } catch (e: ChunkedHttpStatusException) {
                candidateSession.close()
                if (e.code == 416) {
                    val totalLen = candidate.contentLength
                    if (totalLen > 0L) {
                        exchange.responseHeaders.set("Content-Range", "bytes */$totalLen")
                    }
                    exchange.sendResponseHeaders(416, -1)
                    exchange.close()
                    return
                }
                if (e.code in setOf(403, 410, 429)) {
                    streamResolver.invalidate(videoId)
                    excludeClients.add(candidate.sourceClient)
                    continue
                }
                sendError(exchange, 502)
                return
            } catch (_: IOException) {
                candidateSession.close()
                streamResolver.invalidate(videoId)
                excludeClients.add(candidate.sourceClient)
            }
        }

        val activeSession = session
        val activeStream = resolved
        if (activeSession == null || activeStream == null) {
            sendError(exchange, 502)
            return
        }

        val knownTotal = activeStream.contentLength.takeIf { it > 0L }
            ?: activeSession.totalLength.takeIf { it > 0L }
            ?: -1L

        val end = when {
            knownTotal > 0L && parsedRange?.start != null && parsedRange.end != null ->
                min(parsedRange.end, knownTotal - 1L)
            knownTotal > 0L -> knownTotal - 1L
            parsedRange?.start != null && parsedRange.end != null -> parsedRange.end
            else -> -1L
        }

        val responseLen = when {
            end >= initialStart -> end - initialStart + 1L
            else -> -1L
        }

        if (knownTotal > 0L && initialStart >= knownTotal) {
            activeSession.close()
            exchange.responseHeaders.set("Content-Range", "bytes */$knownTotal")
            exchange.sendResponseHeaders(416, -1)
            exchange.close()
            return
        }

        val mime = activeStream.mimeType.ifBlank { "audio/webm" }
        exchange.responseHeaders.set("Content-Type", mime)
        exchange.responseHeaders.set("Accept-Ranges", "bytes")
        exchange.responseHeaders.set("Cache-Control", "no-store")
        val status = if (hasRangeHeader && (knownTotal > 0L || responseLen > 0L)) 206 else 200
        if (status == 206) {
            val rangeTotal = if (knownTotal > 0L) knownTotal.toString() else "*"
            val rangeEnd = if (end >= initialStart) end else (initialStart + responseLen - 1L)
            exchange.responseHeaders.set("Content-Range", "bytes $initialStart-$rangeEnd/$rangeTotal")
        }

        if (isHead) {
            if (responseLen > 0L) {
                exchange.responseHeaders.set("Content-Length", responseLen.toString())
            }
            activeSession.close()
            exchange.sendResponseHeaders(status, -1)
            exchange.close()
            return
        }

        val cacheKey = audioCache.cacheKey(videoId, quality)
        val shouldTeeToCache = initialStart == 0L &&
            knownTotal > 0L &&
            (end == knownTotal - 1L) &&
            audioCache.findCached(videoId, quality) == null &&
            audioCache.tryAcquireWriteLock(cacheKey)

        var tempFile: File? = null
        var tempOut: FileOutputStream? = null
        var bytesWritten = 0L

        try {
            if (shouldTeeToCache) {
                tempFile = audioCache.createPartFile(cacheKey)
                tempOut = FileOutputStream(tempFile)
            }

            exchange.sendResponseHeaders(status, if (responseLen > 0L) responseLen else 0L)
            val buf = ByteArray(32 * 1024)
            exchange.responseBody.use { respOut ->
                while (true) {
                    val maxRead = if (responseLen > 0L) {
                        min(buf.size.toLong(), responseLen - bytesWritten).toInt()
                    } else {
                        buf.size
                    }
                    if (maxRead <= 0) break
                    val r = activeSession.read(buf, 0, maxRead)
                    if (r == -1) break
                    respOut.write(buf, 0, r)
                    tempOut?.write(buf, 0, r)
                    bytesWritten += r
                }
                respOut.flush()
            }

            if (shouldTeeToCache && tempFile != null) {
                tempOut?.close()
                tempOut = null
                if (bytesWritten == knownTotal) {
                    audioCache.commitTempFile(
                        tempFile = tempFile,
                        quality = quality,
                        meta = DesktopAudioCache.CacheMeta(
                            videoId = videoId,
                            quality = quality.name,
                            mimeType = mime,
                            contentLength = knownTotal,
                            bitrate = activeStream.bitrate
                        )
                    )
                } else {
                    tempFile.delete()
                }
            }
        } catch (_: IOException) {
            // Browser aborted connection (seek/pause/skip) — clean partial cache file
            runCatching { tempOut?.close() }
            tempOut = null
            tempFile?.delete()
        } finally {
            runCatching { tempOut?.close() }
            if (shouldTeeToCache) {
                audioCache.releaseWriteLock(cacheKey)
            }
            activeSession.close()
            runCatching { exchange.close() }
        }
    }

    private fun resolveRangeBounds(range: ByteRange?, total: Long): Pair<Long, Long>? {
        if (range == null) return 0L to (total - 1L)
        val start: Long
        val end: Long
        when {
            range.start != null -> {
                start = range.start
                end = min(range.end ?: (total - 1L), total - 1L)
            }
            range.end != null -> {
                val suffix = range.end.coerceAtMost(total)
                start = (total - suffix).coerceAtLeast(0L)
                end = total - 1L
            }
            else -> return 0L to (total - 1L)
        }
        if (start < 0L || start >= total || end < start) return null
        return start to end
    }

    private fun parseRangeHeader(header: String?): ByteRange? {
        if (header.isNullOrBlank()) return null
        val spec = header.trim().removePrefix("bytes=").substringBefore(',').trim()
        val dash = spec.indexOf('-')
        if (dash == -1) return null
        val startPart = spec.substring(0, dash).trim()
        val endPart = spec.substring(dash + 1).trim()
        val start = startPart.toLongOrNull()
        val end = endPart.toLongOrNull()
        if (start == null && end == null) return null
        return ByteRange(start, end)
    }

    private fun sendError(exchange: HttpExchange, code: Int) {
        runCatching {
            exchange.sendResponseHeaders(code, -1)
            exchange.close()
        }
    }
}

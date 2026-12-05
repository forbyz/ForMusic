package com.zukatune.app.data.stream

import okhttp3.Call
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import kotlin.math.min

class ChunkedHttpStatusException(
    val code: Int,
    override val message: String,
    val headers: Map<String, List<String>>
) : IOException("HTTP $code: $message")

/**
 * Pure-Kotlin/OkHttp chunked Range session for YouTube googlevideo.com audio streams.
 *
 * - First chunk is 512 KB for fast TTFA; subsequent chunks are 2 MB to reduce request round-trips.
 * - Normal chunk completion closes stream/response WITHOUT calling Call.cancel() so HTTP keep-alive
 *   connections return to the ConnectionPool cleanly.
 * - Reads internal `X-ZukaTune-Content-Length` hint (and strips it before sending HTTP headers) to
 *   stop cleanly at exact EOF without triggering HTTP 416.
 * - Retries transient IOExceptions and HTTP 5xx up to 2x with backoff from exact `readPosition`.
 */
class ChunkedStreamSession(
    private val callFactory: Call.Factory,
    private val initialChunkSizeBytes: Long = INITIAL_CHUNK_SIZE_BYTES,
    private val steadyChunkSizeBytes: Long = STEADY_CHUNK_SIZE_BYTES,
    private val maxTransientRetries: Int = MAX_TRANSIENT_RETRIES,
    private val retryDelaysMs: LongArray = DEFAULT_RETRY_DELAYS_MS
) {
    private var currentUrl: String = ""
    private var userAgent: String = DEFAULT_USER_AGENT
    private var requestHeaders: Map<String, String> = emptyMap()

    var readPosition: Long = 0L
        private set
    private var bytesRemainingTotal: Long = LENGTH_UNSET
    private var totalResourceLength: Long = LENGTH_UNSET
    val totalLength: Long
        get() = totalResourceLength
    private var chunksOpenedCount: Int = 0
    private var effectiveSteadyChunkSizeBytes: Long = steadyChunkSizeBytes

    @Volatile
    private var activeCall: Call? = null
    private var activeResponse: Response? = null
    private var activeStream: InputStream? = null
    private var chunkBytesRemaining: Long = 0L
    private var lastOpenRetryCount: Int = 0

    fun open(
        url: String,
        position: Long,
        length: Long,
        headers: Map<String, String>
    ): Long {
        closeActiveChunk(cancelCall = true)
        currentUrl = url
        requestHeaders = headers
        userAgent = headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
            ?: DEFAULT_USER_AGENT

        readPosition = position
        bytesRemainingTotal = length
        totalResourceLength = headers.entries
            .firstOrNull { it.key.equals(HEADER_CONTENT_LENGTH_HINT, ignoreCase = true) }
            ?.value
            ?.trim()
            ?.toLongOrNull()
            ?.takeIf { it > 0L }
            ?: LENGTH_UNSET
        chunksOpenedCount = 0
        effectiveSteadyChunkSizeBytes = steadyChunkSizeBytes

        if (totalResourceLength != LENGTH_UNSET && bytesRemainingTotal == LENGTH_UNSET) {
            bytesRemainingTotal = (totalResourceLength - readPosition).coerceAtLeast(0L)
        }

        if (totalResourceLength != LENGTH_UNSET && readPosition >= totalResourceLength) {
            bytesRemainingTotal = 0L
            return 0L
        }

        val hasChunk = openNextChunkWithRetry()
        return if (!hasChunk) 0L else bytesRemainingTotal
    }

    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemainingTotal == 0L) return -1
        if (totalResourceLength != LENGTH_UNSET && readPosition >= totalResourceLength) {
            bytesRemainingTotal = 0L
            return -1
        }
        if (currentUrl.isEmpty()) return -1

        var readRetries = 0
        while (true) {
            if (activeStream == null || chunkBytesRemaining == 0L) {
                closeActiveChunk(cancelCall = false)
                if (totalResourceLength != LENGTH_UNSET && readPosition >= totalResourceLength) {
                    bytesRemainingTotal = 0L
                    return -1
                }
                if (bytesRemainingTotal == 0L) {
                    return -1
                }
                if (!openNextChunkWithRetry()) {
                    return -1
                }
            }

            val stream = activeStream ?: return -1
            val maxToRead = if (chunkBytesRemaining != LENGTH_UNSET) {
                min(length.toLong(), chunkBytesRemaining).toInt()
            } else {
                length
            }

            val bytesRead = try {
                stream.read(buffer, offset, maxToRead)
            } catch (e: IOException) {
                closeActiveChunk(cancelCall = true)
                val isCancelledByInterrupt = Thread.currentThread().isInterrupted ||
                    (e is InterruptedIOException && e !is SocketTimeoutException)
                if (!isCancelledByInterrupt && readRetries < maxTransientRetries) {
                    sleepBackoff(readRetries)
                    readRetries++
                    continue
                }
                throw e
            }

            if (bytesRead == -1) {
                closeActiveChunk(cancelCall = false)
                if (totalResourceLength != LENGTH_UNSET && readPosition < totalResourceLength && bytesRemainingTotal != 0L) {
                    continue
                }
                return -1
            }

            readPosition += bytesRead
            if (chunkBytesRemaining != LENGTH_UNSET) {
                chunkBytesRemaining -= bytesRead
            }
            if (bytesRemainingTotal != LENGTH_UNSET) {
                bytesRemainingTotal -= bytesRead
            }
            if (chunkBytesRemaining == 0L) {
                closeActiveChunk(cancelCall = false)
            }
            return bytesRead
        }
    }

    fun close() {
        closeActiveChunk(cancelCall = true)
        currentUrl = ""
        chunksOpenedCount = 0
        effectiveSteadyChunkSizeBytes = steadyChunkSizeBytes
    }

    private fun openNextChunkWithRetry(): Boolean {
        var retry = 0
        while (true) {
            try {
                lastOpenRetryCount = retry
                return openSingleChunk()
            } catch (e: ChunkedHttpStatusException) {
                if (e.code == 403 && chunksOpenedCount > 0 && effectiveSteadyChunkSizeBytes > initialChunkSizeBytes) {
                    // Some googlevideo.com edge nodes cap Range sizes below 2 MB; downshift cleanly to 512 KB.
                    effectiveSteadyChunkSizeBytes = initialChunkSizeBytes
                    closeActiveChunk(cancelCall = true)
                    continue
                }
                if (e.code in 500..599 && retry < maxTransientRetries && !Thread.currentThread().isInterrupted) {
                    closeActiveChunk(cancelCall = true)
                    sleepBackoff(retry)
                    retry++
                    continue
                }
                throw e
            } catch (e: IOException) {
                closeActiveChunk(cancelCall = true)
                val isCancelledByInterrupt = Thread.currentThread().isInterrupted ||
                    (e is InterruptedIOException && e !is SocketTimeoutException)
                if (!isCancelledByInterrupt && retry < maxTransientRetries) {
                    sleepBackoff(retry)
                    retry++
                    continue
                }
                throw e
            }
        }
    }

    private fun openSingleChunk(): Boolean {
        if (totalResourceLength != LENGTH_UNSET && readPosition >= totalResourceLength) {
            bytesRemainingTotal = 0L
            return false
        }

        val targetChunkSize = if (chunksOpenedCount == 0) initialChunkSizeBytes else effectiveSteadyChunkSizeBytes
        val chunkLength = when {
            bytesRemainingTotal != LENGTH_UNSET -> min(targetChunkSize, bytesRemainingTotal)
            totalResourceLength != LENGTH_UNSET ->
                min(targetChunkSize, (totalResourceLength - readPosition).coerceAtLeast(1L))
            else -> targetChunkSize
        }
        if (chunkLength <= 0L) {
            bytesRemainingTotal = 0L
            return false
        }

        val rangeStart = readPosition
        val rangeEnd = rangeStart + chunkLength - 1L

        val reqBuilder = Request.Builder()
            .url(currentUrl)
            .header("User-Agent", userAgent)
            .header("Range", "bytes=$rangeStart-$rangeEnd")
            .header("Accept-Encoding", "identity")

        requestHeaders.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true) &&
                !k.equals("User-Agent", ignoreCase = true) &&
                !k.equals(HEADER_CONTENT_LENGTH_HINT, ignoreCase = true)
            ) {
                reqBuilder.header(k, v)
            }
        }

        val call = callFactory.newCall(reqBuilder.build())
        activeCall = call

        val response = try {
            call.execute()
        } catch (e: IOException) {
            activeCall = null
            throw e
        }

        val code = response.code
        if (code == 416 && readPosition > 0L) {
            response.close()
            activeCall = null
            bytesRemainingTotal = 0L
            return false
        }
        if (code !in 200..299) {
            val headers = response.headers.toMultimap()
            val message = response.message
            response.close()
            activeCall = null
            throw ChunkedHttpStatusException(code, message, headers)
        }

        val body = response.body ?: run {
            response.close()
            activeCall = null
            throw IOException("Empty HTTP response body")
        }

        val contentRange = response.header("Content-Range")
        if (contentRange != null) {
            val slashIdx = contentRange.lastIndexOf('/')
            if (slashIdx != -1) {
                val total = contentRange.substring(slashIdx + 1).trim().toLongOrNull()
                if (total != null && total > 0L) {
                    totalResourceLength = total
                    if (bytesRemainingTotal == LENGTH_UNSET) {
                        bytesRemainingTotal = (total - readPosition).coerceAtLeast(0L)
                    }
                }
            }
        } else if (code == 200) {
            val contentLength = body.contentLength()
            if (contentLength > 0L) {
                totalResourceLength = contentLength
                if (bytesRemainingTotal == LENGTH_UNSET) {
                    bytesRemainingTotal = (contentLength - readPosition).coerceAtLeast(0L)
                }
            }
        }

        val respLen = body.contentLength()
        chunkBytesRemaining = if (respLen >= 0L) respLen else LENGTH_UNSET
        activeResponse = response
        activeStream = body.byteStream()
        chunksOpenedCount++
        return true
    }

    private fun closeActiveChunk(cancelCall: Boolean) {
        if (cancelCall) {
            runCatching { activeCall?.cancel() }
        }
        activeCall = null
        try {
            activeStream?.close()
        } catch (_: IOException) {
        }
        try {
            activeResponse?.close()
        } catch (_: IOException) {
        }
        activeStream = null
        activeResponse = null
        chunkBytesRemaining = 0L
    }

    private fun sleepBackoff(retryIndex: Int) {
        if (retryDelaysMs.isEmpty()) return
        val delayMs = retryDelaysMs[retryIndex.coerceAtMost(retryDelaysMs.lastIndex)]
        if (delayMs <= 0L) return
        try {
            Thread.sleep(delayMs)
        } catch (ie: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Retry interrupted").apply { initCause(ie) }
        }
    }

    companion object {
        const val LENGTH_UNSET = -1L
        const val INITIAL_CHUNK_SIZE_BYTES: Long = 512L * 1024L // 512 KB initial chunk for fast TTFA
        const val STEADY_CHUNK_SIZE_BYTES: Long = 2L * 1024L * 1024L // 2 MB steady chunks
        const val MAX_TRANSIENT_RETRIES: Int = 2
        val DEFAULT_RETRY_DELAYS_MS: LongArray = longArrayOf(250L, 750L)
        const val HEADER_CONTENT_LENGTH_HINT = "X-ZukaTune-Content-Length"
        const val DEFAULT_USER_AGENT =
            "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
    }
}

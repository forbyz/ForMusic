package com.zukatune.app.data.stream

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import okhttp3.Call
import java.io.IOException

/**
 * Chunked HTTP Range DataSource for YouTube googlevideo.com audio streams.
 *
 * Delegates range chunking, keep-alive connection reuse, adaptive 512KB->2MB chunk sizing,
 * Content-Length EOF protection, and chunk-level transient retries to [ChunkedStreamSession].
 */
@OptIn(UnstableApi::class)
class ChunkedAudioDataSource(
    callFactory: Call.Factory,
    initialChunkSizeBytes: Long = INITIAL_CHUNK_SIZE_BYTES,
    steadyChunkSizeBytes: Long = STEADY_CHUNK_SIZE_BYTES
) : BaseDataSource(/* isNetwork = */ true) {

    private val session = ChunkedStreamSession(
        callFactory = callFactory,
        initialChunkSizeBytes = initialChunkSizeBytes,
        steadyChunkSizeBytes = steadyChunkSizeBytes
    )

    private var currentDataSpec: DataSpec? = null
    private var currentUri: Uri? = null
    private var opened: Boolean = false

    override fun open(dataSpec: DataSpec): Long {
        currentDataSpec = dataSpec
        currentUri = dataSpec.uri
        transferInitializing(dataSpec)

        val remaining = try {
            session.open(
                url = dataSpec.uri.toString(),
                position = dataSpec.position,
                length = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
                    ChunkedStreamSession.LENGTH_UNSET
                } else {
                    dataSpec.length
                },
                headers = dataSpec.httpRequestHeaders
            )
        } catch (e: ChunkedHttpStatusException) {
            throw HttpDataSource.InvalidResponseCodeException(
                e.code,
                e.message,
                null,
                e.headers,
                dataSpec,
                ByteArray(0)
            )
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                dataSpec,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN
            )
        }

        opened = true
        transferStarted(dataSpec)
        return if (remaining == ChunkedStreamSession.LENGTH_UNSET) {
            C.LENGTH_UNSET.toLong()
        } else {
            remaining
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val spec = currentDataSpec ?: return C.RESULT_END_OF_INPUT
        val bytesRead = try {
            session.read(buffer, offset, length)
        } catch (e: ChunkedHttpStatusException) {
            throw HttpDataSource.InvalidResponseCodeException(
                e.code,
                e.message,
                null,
                e.headers,
                spec,
                ByteArray(0)
            )
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                spec,
                HttpDataSource.HttpDataSourceException.TYPE_READ
            )
        }

        if (bytesRead == -1) return C.RESULT_END_OF_INPUT
        bytesTransferred(bytesRead)
        return bytesRead
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        session.close()
        if (opened) {
            opened = false
            transferEnded()
        }
        currentDataSpec = null
        currentUri = null
    }

    class Factory(
        private val callFactory: Call.Factory,
        private val initialChunkSizeBytes: Long = INITIAL_CHUNK_SIZE_BYTES,
        private val steadyChunkSizeBytes: Long = STEADY_CHUNK_SIZE_BYTES
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            ChunkedAudioDataSource(callFactory, initialChunkSizeBytes, steadyChunkSizeBytes)
    }

    companion object {
        const val INITIAL_CHUNK_SIZE_BYTES: Long = ChunkedStreamSession.INITIAL_CHUNK_SIZE_BYTES
        const val STEADY_CHUNK_SIZE_BYTES: Long = ChunkedStreamSession.STEADY_CHUNK_SIZE_BYTES
        const val MAX_TRANSIENT_RETRIES: Int = ChunkedStreamSession.MAX_TRANSIENT_RETRIES
        val DEFAULT_RETRY_DELAYS_MS: LongArray = ChunkedStreamSession.DEFAULT_RETRY_DELAYS_MS
        const val HEADER_CONTENT_LENGTH_HINT: String = ChunkedStreamSession.HEADER_CONTENT_LENGTH_HINT
        internal const val DEFAULT_USER_AGENT: String = ChunkedStreamSession.DEFAULT_USER_AGENT
    }
}

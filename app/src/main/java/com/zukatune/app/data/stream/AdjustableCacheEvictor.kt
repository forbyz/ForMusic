package com.zukatune.app.data.stream

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import java.util.TreeSet

/**
 * LRU evictor seperti [androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor],
 * tetapi batas ukurannya bisa diubah saat runtime lewat [setMaxBytes].
 */
@OptIn(UnstableApi::class)
class AdjustableCacheEvictor(initialMaxBytes: Long) : CacheEvictor {

    @Volatile
    private var maxBytes: Long = initialMaxBytes
    private var currentSize: Long = 0L
    private val spans = TreeSet<CacheSpan> { a, b ->
        val diff = a.lastTouchTimestamp - b.lastTouchTimestamp
        when {
            diff == 0L -> a.compareTo(b)
            diff < 0L -> -1
            else -> 1
        }
    }

    /** Ubah batas lalu langsung buang span terlama bila melebihi batas baru. */
    @Synchronized
    fun setMaxBytes(cache: Cache, newMaxBytes: Long) {
        maxBytes = newMaxBytes
        evict(cache, 0L)
    }

    override fun requiresCacheSpanTouches(): Boolean = true

    override fun onCacheInitialized() = Unit

    @Synchronized
    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        if (length != -1L) evict(cache, length)
    }

    @Synchronized
    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        spans.add(span)
        currentSize += span.length
        evict(cache, 0L)
    }

    @Synchronized
    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        spans.remove(span)
        currentSize -= span.length
    }

    @Synchronized
    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        onSpanRemoved(cache, oldSpan)
        onSpanAdded(cache, newSpan)
    }

    private fun evict(cache: Cache, requiredSpace: Long) {
        while (currentSize + requiredSpace > maxBytes && spans.isNotEmpty()) {
            val oldest = spans.first()
            runCatching { cache.removeSpan(oldest) }.onFailure {
                // Span sedang dipakai/terkunci: hentikan agar tidak loop tanpa akhir.
                spans.remove(oldest)
                currentSize -= oldest.length
            }
        }
    }
}

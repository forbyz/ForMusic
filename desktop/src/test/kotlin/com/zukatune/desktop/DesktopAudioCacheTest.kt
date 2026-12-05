package com.zukatune.desktop

import com.zukatune.app.model.AudioQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopAudioCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `commits complete audio entries, resolves fallback quality, and evicts cleanly`() {
        val cacheDir = tempFolder.newFolder("audio-cache")
        val cache = DesktopAudioCache(cacheDir, initialLimitMb = 100)

        val keyHigh = cache.cacheKey("song1", AudioQuality.HIGH)
        val part = cache.createPartFile(keyHigh)
        val bytes = ByteArray(4096) { 0x2A }
        part.writeBytes(bytes)

        val committed = cache.commitTempFile(
            tempFile = part,
            quality = AudioQuality.HIGH,
            meta = DesktopAudioCache.CacheMeta(
                videoId = "song1",
                quality = AudioQuality.HIGH.name,
                mimeType = "audio/webm",
                contentLength = bytes.size.toLong(),
                bitrate = 160_000
            )
        )
        assertTrue(committed)
        assertTrue(cache.hasCompleteEntry("song1"))
        assertEquals(bytes.size.toLong(), cache.getUsageBytes())
        assertTrue("song1" in cache.listCachedVideoIds())

        val hit = cache.findCached("song1", AudioQuality.MEDIUM)
        assertNotNull(hit)
        assertEquals(AudioQuality.HIGH.name, hit!!.meta.quality)

        cache.removeSong("song1")
        assertFalse(cache.hasCompleteEntry("song1"))
        assertNull(cache.findCached("song1", AudioQuality.HIGH))
        assertEquals(0L, cache.getUsageBytes())
    }
}

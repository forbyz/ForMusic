package com.zukatune.desktop

import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.model.AudioQuality
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

/**
 * File-based LRU audio cache inside `<dataDir>/audio_cache/`.
 * Each entry has `<videoId>_<QUALITY>.bin` + `<videoId>_<QUALITY>.meta` JSON.
 */
class DesktopAudioCache(
    private val cacheDir: File,
    initialLimitMb: Int = DEFAULT_CACHE_LIMIT_MB
) {
    @Serializable
    data class CacheMeta(
        val videoId: String,
        val quality: String,
        val mimeType: String,
        val contentLength: Long,
        val bitrate: Int = 0,
        val lastAccessedAt: Long = System.currentTimeMillis()
    )

    data class CachedEntry(
        val key: String,
        val file: File,
        val meta: CacheMeta
    )

    private val lock = Any()
    private val activeWriters = ConcurrentHashMap<String, Boolean>()

    @Volatile
    var limitMb: Int = initialLimitMb.coerceIn(100, 5120)
        private set

    init {
        cacheDir.mkdirs()
        cleanStaleTempFiles()
    }

    fun cacheKey(videoId: String, quality: AudioQuality): String = "${sanitizeId(videoId)}_${quality.name}"

    fun tryAcquireWriteLock(key: String): Boolean = activeWriters.putIfAbsent(key, true) == null

    fun releaseWriteLock(key: String) {
        activeWriters.remove(key)
    }

    fun isBeingWritten(key: String): Boolean = activeWriters.containsKey(key)

    fun findCached(videoId: String, preferredQuality: AudioQuality): CachedEntry? {
        if (videoId.isBlank()) return null
        val order = listOf(preferredQuality) + AudioQuality.entries.filter { it != preferredQuality }
        synchronized(lock) {
            for (q in order) {
                val key = cacheKey(videoId, q)
                val binFile = File(cacheDir, "$key.bin")
                val metaFile = File(cacheDir, "$key.meta")
                if (!binFile.isFile || !metaFile.isFile) continue
                val meta = readMeta(metaFile) ?: continue
                if (meta.contentLength > 0L && binFile.length() == meta.contentLength) {
                    return CachedEntry(key = key, file = binFile, meta = meta)
                }
            }
            return null
        }
    }

    fun hasCompleteEntry(videoId: String): Boolean {
        if (videoId.isBlank()) return false
        synchronized(lock) {
            return AudioQuality.entries.any { q ->
                val key = cacheKey(videoId, q)
                val binFile = File(cacheDir, "$key.bin")
                val metaFile = File(cacheDir, "$key.meta")
                if (!binFile.isFile || !metaFile.isFile) return@any false
                val meta = readMeta(metaFile) ?: return@any false
                meta.contentLength > 0L && binFile.length() == meta.contentLength
            }
        }
    }

    fun touch(entry: CachedEntry) {
        synchronized(lock) {
            val metaFile = File(cacheDir, "${entry.key}.meta")
            if (!metaFile.isFile) return
            val updated = entry.meta.copy(lastAccessedAt = System.currentTimeMillis())
            runCatching {
                metaFile.writeText(NetworkClient.json.encodeToString(updated), Charsets.UTF_8)
            }
        }
    }

    fun commitTempFile(tempFile: File, quality: AudioQuality, meta: CacheMeta): Boolean {
        if (!tempFile.isFile || meta.contentLength <= 0L || tempFile.length() != meta.contentLength) {
            tempFile.delete()
            return false
        }
        val key = cacheKey(meta.videoId, quality)
        synchronized(lock) {
            val binFile = File(cacheDir, "$key.bin")
            val metaFile = File(cacheDir, "$key.meta")
            val tempMeta = File(cacheDir, "$key.meta.part")
            return try {
                Files.move(
                    tempFile.toPath(),
                    binFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
                tempMeta.writeText(
                    NetworkClient.json.encodeToString(meta.copy(lastAccessedAt = System.currentTimeMillis())),
                    Charsets.UTF_8
                )
                Files.move(
                    tempMeta.toPath(),
                    metaFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
                evictToLimitInternal()
                true
            } catch (_: Exception) {
                runCatching { tempFile.delete() }
                runCatching { tempMeta.delete() }
                false
            }
        }
    }

    fun createPartFile(key: String): File {
        cacheDir.mkdirs()
        return File(cacheDir, "$key.${System.nanoTime()}.part")
    }

    fun getUsageBytes(): Long = synchronized(lock) {
        cacheDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".bin") }
            ?.sumOf { it.length() }
            ?: 0L
    }

    fun listCachedVideoIds(): Set<String> = synchronized(lock) {
        val result = LinkedHashSet<String>()
        cacheDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".meta") }
            ?.forEach { metaFile ->
                val meta = readMeta(metaFile) ?: return@forEach
                val key = metaFile.name.removeSuffix(".meta")
                val binFile = File(cacheDir, "$key.bin")
                if (binFile.isFile && meta.contentLength > 0L && binFile.length() == meta.contentLength) {
                    result.add(meta.videoId)
                }
            }
        result
    }

    fun setLimitMb(newLimitMb: Int) {
        synchronized(lock) {
            limitMb = newLimitMb.coerceIn(100, 5120)
            evictToLimitInternal()
        }
    }

    fun removeSong(videoId: String) {
        if (videoId.isBlank()) return
        synchronized(lock) {
            AudioQuality.entries.forEach { q ->
                val key = cacheKey(videoId, q)
                File(cacheDir, "$key.bin").delete()
                File(cacheDir, "$key.meta").delete()
            }
        }
    }

    fun clearAll() {
        synchronized(lock) {
            cacheDir.listFiles()?.forEach { f ->
                if (f.isFile) f.delete()
            }
        }
    }

    private fun evictToLimitInternal() {
        val maxBytes = limitMb.toLong() * BYTES_PER_MB
        val entries = mutableListOf<Triple<File, File, Long>>()
        var totalBytes = 0L

        cacheDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".bin") }
            ?.forEach { bin ->
                val key = bin.name.removeSuffix(".bin")
                val metaFile = File(cacheDir, "$key.meta")
                val lastAccess = readMeta(metaFile)?.lastAccessedAt ?: bin.lastModified()
                val size = bin.length()
                totalBytes += size
                entries.add(Triple(bin, metaFile, lastAccess))
            }

        if (totalBytes <= maxBytes) return
        entries.sortBy { it.third } // LRU oldest first
        for ((bin, meta, _) in entries) {
            if (totalBytes <= maxBytes) break
            val sz = bin.length()
            bin.delete()
            meta.delete()
            totalBytes -= sz
        }
    }

    private fun readMeta(file: File): CacheMeta? {
        if (!file.isFile) return null
        return runCatching {
            NetworkClient.json.decodeFromString<CacheMeta>(file.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    private fun cleanStaleTempFiles() {
        cacheDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".part") }
            ?.forEach { it.delete() }
    }

    private fun sanitizeId(videoId: String): String =
        videoId.replace(Regex("[^A-Za-z0-9_-]"), "_")

    companion object {
        const val DEFAULT_CACHE_LIMIT_MB = 500
        val CACHE_LIMIT_OPTIONS_MB = listOf(100, 250, 500, 1024, 2048, 5120)
        private const val BYTES_PER_MB = 1024L * 1024L
    }
}

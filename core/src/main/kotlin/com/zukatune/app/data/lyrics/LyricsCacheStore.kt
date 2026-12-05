package com.zukatune.app.data.lyrics

data class LyricsCacheRecord(
    val videoId: String,
    val syncedLrc: String?,
    val plainText: String,
    val source: String,
    val updatedAt: Long,
    val offsetMs: Long = 0L
)

/**
 * Platform-agnostic persistence interface for cached lyrics and per-song sync offsets.
 * Implemented by Room on Android (`:app`) and SQLite JDBC on PC (`:desktop`).
 */
interface LyricsCacheStore {
    suspend fun get(videoId: String): LyricsCacheRecord?
    suspend fun upsert(record: LyricsCacheRecord)
    suspend fun getOffset(videoId: String): Long?
    suspend fun updateOffset(videoId: String, offsetMs: Long)
    suspend fun delete(videoId: String)
    suspend fun clearAll()
}

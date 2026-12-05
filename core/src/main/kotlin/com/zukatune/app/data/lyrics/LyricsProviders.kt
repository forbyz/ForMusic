package com.zukatune.app.data.lyrics

import com.zukatune.app.data.innertube.InnerTubeClient
import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.data.network.awaitResponse
import com.zukatune.app.model.LyricsConfidence
import com.zukatune.app.model.LyricsResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.math.roundToInt

data class LyricsQuery(
    val videoId: String,
    val rawTitle: String,
    val rawArtist: String,
    val cleanTitle: String,
    val cleanArtist: String,
    val versionAwareTitle: String = cleanTitle,
    val versionTags: Set<VersionTag> = emptySet(),
    val allArtists: List<String> = listOfNotNull(cleanArtist.takeIf { it.isNotBlank() }),
    val album: String = "",
    val durationSeconds: Int = 0,
    val knownLyricsBrowseId: String? = null
)

interface LyricsProvider {
    val name: String
    suspend fun fetch(query: LyricsQuery): LyricsResult?
}

/**
 * Provider 1: LRCLIB (https://lrclib.net)
 * Sends duration + album_name to `/api/get`, fixes empty array `[]` fallback in `/api/search`,
 * and validates every candidate via [LyricsMatcher].
 */
class LrcLibProvider(
    private val httpClient: OkHttpClient = NetworkClient.okHttpClient,
    private val baseUrl: String = "https://lrclib.net"
) : LyricsProvider {
    override val name: String = "LrcLib"

    override suspend fun fetch(query: LyricsQuery): LyricsResult? = withContext(Dispatchers.IO) {
        if (query.cleanTitle.isBlank()) return@withContext null

        val primaryTitle = query.versionAwareTitle.ifBlank { query.cleanTitle }
        val scoredResults = mutableListOf<Pair<LyricsResult, Int>>()

        // 1. Direct lookup via /api/get (with duration & album_name)
        val getUrl = "$baseUrl/api/get".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", primaryTitle)
            .apply {
                if (query.cleanArtist.isNotBlank()) {
                    addQueryParameter("artist_name", query.cleanArtist)
                }
                if (query.album.isNotBlank()) {
                    addQueryParameter("album_name", query.album)
                }
                if (query.durationSeconds > 0) {
                    addQueryParameter("duration", query.durationSeconds.toString())
                }
            }
            .build()

        val exactObj = executeJson(getUrl.toString()) as? JsonObject
        if (exactObj != null) {
            evaluateItem(exactObj, query)?.let { (res, score) ->
                if (res.isSynced && res.confidence == LyricsConfidence.HIGH) {
                    return@withContext res
                }
                scoredResults.add(res to score)
            }
        }

        // 2. Search with empty-array fallback chain
        var searchArray = searchTracks(trackName = primaryTitle, artistName = query.cleanArtist)

        if (searchArray.isNullOrEmpty() && !primaryTitle.equals(query.cleanTitle, ignoreCase = true)) {
            searchArray = searchTracks(trackName = query.cleanTitle, artistName = query.cleanArtist)
        }

        if (searchArray.isNullOrEmpty() && query.cleanArtist.isNotBlank()) {
            val looseUrl = "$baseUrl/api/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", "${query.cleanTitle} ${query.cleanArtist}")
                .build()
            searchArray = executeJson(looseUrl.toString()) as? JsonArray
        }

        searchArray
            ?.mapNotNull { it as? JsonObject }
            ?.forEach { obj ->
                evaluateItem(obj, query)?.let { scoredResults.add(it) }
            }

        scoredResults.maxByOrNull { it.second }?.first
    }

    private suspend fun searchTracks(trackName: String, artistName: String): JsonArray? {
        val url = "$baseUrl/api/search".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", trackName)
            .apply {
                if (artistName.isNotBlank()) {
                    addQueryParameter("artist_name", artistName)
                }
            }
            .build()
        return executeJson(url.toString()) as? JsonArray
    }

    private fun evaluateItem(obj: JsonObject, query: LyricsQuery): Pair<LyricsResult, Int>? {
        val candidate = LyricsCandidate(
            trackName = (obj["trackName"] ?: obj["name"])?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
            artistName = (obj["artistName"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            albumName = (obj["albumName"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            durationSeconds = (obj["duration"] as? JsonPrimitive)?.doubleOrNull?.roundToInt() ?: 0,
            syncedLyricsRaw = (obj["syncedLyrics"] as? JsonPrimitive)?.contentOrNull,
            plainLyricsRaw = (obj["plainLyrics"] as? JsonPrimitive)?.contentOrNull,
            source = name,
            isVideoIdMatch = false
        )
        val eval = LyricsMatcher.evaluate(query, candidate)
        val result = LyricsMatcher.toLyricsResult(query.videoId, candidate, eval) ?: return null
        return result to eval.score
    }

    private suspend fun executeJson(url: String) = try {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "ZukaTune/2.3.1 (Android)")
            .get()
            .build()
        httpClient.newCall(req).awaitResponse().use { resp ->
            if (!resp.isSuccessful) return null
            val raw = resp.body?.string() ?: return null
            NetworkClient.json.parseToJsonElement(raw)
        }
    } catch (_: Exception) {
        null
    }
}

/**
 * Provider 2: YouTube Music native lyrics (WEB_REMIX /next -> /browse MPLYt_...).
 * High coverage for Indonesian/regional songs and YouTube Music tracks.
 */
class YouTubeMusicLyricsProvider(
    private val innerTube: InnerTubeClient
) : LyricsProvider {
    override val name: String = "YT Music"

    override suspend fun fetch(query: LyricsQuery): LyricsResult? = withContext(Dispatchers.IO) {
        if (query.videoId.isBlank()) return@withContext null

        val browseId = query.knownLyricsBrowseId
            ?: innerTube.getNextQueueAndLyricsId(query.videoId, includeRadio = false).lyricsBrowseId
            ?: return@withContext null

        val (lyricsText, footer) = innerTube.getYouTubeLyrics(browseId) ?: return@withContext null
        if (!LyricsMatcher.isMeaningfulLyricsContent(lyricsText)) return@withContext null

        val sourceLabel = when {
            footer.isNullOrBlank() -> name
            footer.contains("Musixmatch", ignoreCase = true) -> "YT Music · Musixmatch"
            footer.contains("LyricFind", ignoreCase = true) -> "YT Music · LyricFind"
            else -> name
        }

        LyricsResult(
            videoId = query.videoId,
            syncedLines = emptyList(),
            plainText = lyricsText,
            source = sourceLabel,
            isSynced = false,
            confidence = LyricsConfidence.HIGH
        )
    }
}

/**
 * Provider 3: SimpMusic Lyrics API (videoId-indexed, returns synced & plain lyrics).
 * Evaluates ALL items in `data` through [LyricsMatcher] instead of blindly taking index 0.
 */
class SimpMusicProvider(
    private val httpClient: OkHttpClient = NetworkClient.okHttpClient,
    private val baseUrl: String = "https://api-lyrics.simpmusic.org"
) : LyricsProvider {
    override val name: String = "SimpMusic"

    override suspend fun fetch(query: LyricsQuery): LyricsResult? = withContext(Dispatchers.IO) {
        if (query.videoId.isBlank()) return@withContext null

        val url = "$baseUrl/v1/${query.videoId}"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "SimpMusicLyrics/1.0")
            .header("Accept", "application/json")
            .get()
            .build()

        val root = try {
            httpClient.newCall(req).awaitResponse().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val raw = resp.body?.string() ?: return@withContext null
                NetworkClient.json.parseToJsonElement(raw) as? JsonObject
            }
        } catch (_: Exception) {
            return@withContext null
        } ?: return@withContext null

        val items: List<JsonObject> = when (val dataEl = root["data"]) {
            is JsonArray -> dataEl.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(dataEl)
            else -> listOf(root)
        }

        var bestResult: LyricsResult? = null
        var bestScore = Int.MIN_VALUE

        for (item in items) {
            val candidate = LyricsCandidate(
                trackName = (item["songTitle"] ?: item["trackName"] ?: item["title"])
                    ?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                artistName = (item["artistName"] ?: item["artist"])
                    ?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                albumName = (item["albumName"] ?: item["album"])
                    ?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                durationSeconds = (item["durationSeconds"] ?: item["duration"])
                    ?.let { (it as? JsonPrimitive)?.doubleOrNull?.roundToInt() } ?: 0,
                syncedLyricsRaw = (item["syncedLyrics"] ?: item["syncedLyric"] ?: item["syncLyric"])
                    ?.let { (it as? JsonPrimitive)?.contentOrNull },
                plainLyricsRaw = (item["plainLyric"] ?: item["plainLyrics"])
                    ?.let { (it as? JsonPrimitive)?.contentOrNull },
                source = name,
                isVideoIdMatch = true
            )

            val eval = LyricsMatcher.evaluate(query, candidate)
            val result = LyricsMatcher.toLyricsResult(query.videoId, candidate, eval) ?: continue
            if (eval.score > bestScore) {
                bestScore = eval.score
                bestResult = result
            }
        }

        bestResult
    }
}

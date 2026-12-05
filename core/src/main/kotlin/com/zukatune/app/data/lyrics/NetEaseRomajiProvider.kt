package com.zukatune.app.data.lyrics

import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.data.network.awaitResponse
import com.zukatune.app.model.LyricsResult
import com.zukatune.app.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Optional NetEase `romalrc` fetcher for Japanese songs.
 * Provides human-curated phonetic singing readings so ateji like `明日`->`asu` or `時代`->`toki`
 * align accurately with what the vocalist actually sings.
 */
class NetEaseRomajiProvider(
    private val httpClient: OkHttpClient = NetworkClient.okHttpClient,
    private val baseUrl: String = "https://music.163.com"
) {
    private data class NetEaseLyricPair(
        val rawLrc: String?,
        val rawRoma: String
    )

    private data class NetEasePairedLine(
        val timestampMs: Long,
        val normText: String,
        val roma: String
    )

    suspend fun fetchNativeRomaji(
        song: Song,
        lyrics: LyricsResult
    ): Map<Int, String> = withContext(Dispatchers.IO) {
        val cleaned = LyricsQueryCleaner.clean(song.title, song.artist)
        if (cleaned.title.isBlank()) return@withContext emptyMap()

        val searchTerm = if (cleaned.artist.isNotBlank()) {
            "${cleaned.artist} ${cleaned.title}"
        } else {
            cleaned.title
        }

        val searchUrl = "$baseUrl/api/search/get".toHttpUrl().newBuilder()
            .addQueryParameter("s", searchTerm)
            .addQueryParameter("type", "1")
            .addQueryParameter("limit", "8")
            .build()

        val searchReq = Request.Builder()
            .url(searchUrl)
            .header("Referer", "https://music.163.com")
            .header("User-Agent", "Mozilla/5.0")
            .post(ByteArray(0).toRequestBody(null))
            .build()

        val searchRoot = try {
            httpClient.newCall(searchReq).awaitResponse().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyMap()
                val raw = resp.body?.string() ?: return@withContext emptyMap()
                NetworkClient.json.parseToJsonElement(raw) as? JsonObject
            }
        } catch (_: Exception) {
            return@withContext emptyMap()
        } ?: return@withContext emptyMap()

        val songsArr = (searchRoot["result"] as? JsonObject)?.get("songs") as? JsonArray
            ?: return@withContext emptyMap()

        val targetDur = song.durationSeconds
        val queryArtists = cleaned.allArtists
        val scoredCandidates = songsArr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = (obj["id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
            val candTitle = (obj["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val artistsJson = (obj["artists"] as? JsonArray) ?: (obj["ar"] as? JsonArray)
            val candArtist = artistsJson
                ?.mapNotNull { (it as? JsonObject)?.get("name")?.let { p -> (p as? JsonPrimitive)?.contentOrNull } }
                ?.joinToString(", ")
                .orEmpty()
            val durMs = (obj["duration"] as? JsonPrimitive)?.doubleOrNull
                ?: (obj["dt"] as? JsonPrimitive)?.doubleOrNull
                ?: 0.0
            val durSec = (durMs / 1000.0).roundToInt()

            if (queryArtists.isNotEmpty() && candArtist.isNotBlank() &&
                !LyricsMatcher.artistsMatch(queryArtists, candArtist)
            ) {
                return@mapNotNull null
            }
            if (candTitle.isNotBlank() && !LyricsMatcher.titlesMatch(cleaned.title, candTitle)) {
                return@mapNotNull null
            }
            val diff = if (targetDur > 0 && durSec > 0) abs(durSec - targetDur) else 0
            if (targetDur > 0 && durSec > 0 && diff > 6) {
                return@mapNotNull null
            }
            id to (100 - diff * 10)
        }.sortedByDescending { it.second }

        for ((songId, _) in scoredCandidates.take(2)) {
            val pair = fetchLyricPair(songId) ?: continue
            val mapped = mapRomaToLyrics(pair.rawRoma, lyrics, pair.rawLrc)
            if (mapped.isNotEmpty()) return@withContext mapped
        }

        emptyMap()
    }

    private suspend fun fetchLyricPair(songId: Long): NetEaseLyricPair? {
        val url = "$baseUrl/api/song/lyric?id=$songId&lv=1&kv=1&tv=-1&rv=1"
        val req = Request.Builder()
            .url(url)
            .header("Referer", "https://music.163.com")
            .header("User-Agent", "Mozilla/5.0")
            .get()
            .build()

        return try {
            httpClient.newCall(req).awaitResponse().use { resp ->
                if (!resp.isSuccessful) return null
                val raw = resp.body?.string() ?: return null
                val root = NetworkClient.json.parseToJsonElement(raw) as? JsonObject ?: return null
                val rawRoma = (root["romalrc"] as? JsonObject)
                    ?.get("lyric")
                    ?.let { (it as? JsonPrimitive)?.contentOrNull }
                    ?.takeIf { it.isNotBlank() }
                    ?: return null
                val rawLrc = (root["lrc"] as? JsonObject)
                    ?.get("lyric")
                    ?.let { (it as? JsonPrimitive)?.contentOrNull }
                    ?.takeIf { it.isNotBlank() }
                NetEaseLyricPair(rawLrc = rawLrc, rawRoma = rawRoma)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun mapRomaToLyrics(
        rawRoma: String,
        lyrics: LyricsResult,
        rawLrc: String? = null
    ): Map<Int, String> {
        val romaParsed = LrcParser.parse(rawRoma)
        val out = LinkedHashMap<Int, String>()

        if (!rawLrc.isNullOrBlank()) {
            val lrcParsed = LrcParser.parse(rawLrc)
            val pairedEntries = buildPairedEntries(lrcParsed, romaParsed, rawLrc, rawRoma)
            if (pairedEntries.isNotEmpty()) {
                if (lyrics.isSynced && lyrics.syncedLines.isNotEmpty()) {
                    lyrics.syncedLines.forEachIndexed { idx, line ->
                        val targetNorm = normalizeForCompare(line.text)
                        if (targetNorm.isEmpty()) return@forEachIndexed
                        val nextTargetTs = lyrics.syncedLines.getOrNull(idx + 1)?.timestampMs
                        val candidates = pairedEntries.indices
                            .filter { abs(pairedEntries[it].timestampMs - line.timestampMs) <= 2_000L }
                            .sortedBy { abs(pairedEntries[it].timestampMs - line.timestampMs) }

                        outer@ for (k in candidates) {
                            for (span in 1..3) {
                                if (k + span > pairedEntries.size) break
                                if (span > 1 && nextTargetTs != null &&
                                    pairedEntries[k + span - 1].timestampMs > nextTargetTs + 600L
                                ) {
                                    break
                                }
                                val combinedNorm = buildString {
                                    for (m in k until (k + span)) {
                                        append(pairedEntries[m].normText)
                                    }
                                }
                                if (combinedNorm == targetNorm) {
                                    out[idx] = (k until (k + span)).joinToString(" ") { pairedEntries[it].roma }
                                    break@outer
                                }
                                if (combinedNorm.length >= targetNorm.length) break
                            }
                        }
                    }
                    return out
                }

                val targetLines = lyrics.plainText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                var scanCursor = 0
                targetLines.forEachIndexed { idx, targetLine ->
                    val targetNorm = normalizeForCompare(targetLine)
                    if (targetNorm.isEmpty()) return@forEachIndexed
                    val searchOrder = (scanCursor until pairedEntries.size) + (0 until scanCursor)
                    outer@ for (k in searchOrder) {
                        for (span in 1..3) {
                            if (k + span > pairedEntries.size) break
                            val combinedNorm = buildString {
                                for (m in k until (k + span)) {
                                    append(pairedEntries[m].normText)
                                }
                            }
                            if (combinedNorm == targetNorm) {
                                out[idx] = (k until (k + span)).joinToString(" ") { pairedEntries[it].roma }
                                scanCursor = k + span
                                break@outer
                            }
                            if (combinedNorm.length >= targetNorm.length) break
                        }
                    }
                }
                return out
            }
        }

        // Legacy fallback when NetEase lrc text is unavailable: gate every candidate on alignment quality
        if (lyrics.isSynced && lyrics.syncedLines.isNotEmpty() && romaParsed.isNotEmpty()) {
            lyrics.syncedLines.forEachIndexed { idx, line ->
                val match = romaParsed.minByOrNull { abs(it.timestampMs - line.timestampMs) }
                if (match != null && abs(match.timestampMs - line.timestampMs) <= 600L) {
                    val clean = match.text.trim()
                    if (clean.isNotEmpty() && clean != "♪" &&
                        JapaneseRomajiEngine.processLine(line.text, clean, isNativeSungRomaji = true).isPhoneticAligned
                    ) {
                        out[idx] = clean
                    }
                }
            }
            if (out.isEmpty() && romaParsed.size == lyrics.syncedLines.size) {
                romaParsed.forEachIndexed { idx, r ->
                    val clean = r.text.trim()
                    if (clean.isNotEmpty() && clean != "♪" &&
                        JapaneseRomajiEngine.processLine(lyrics.syncedLines[idx].text, clean, isNativeSungRomaji = true).isPhoneticAligned
                    ) {
                        out[idx] = clean
                    }
                }
            }
            return out
        }

        val targetLines = lyrics.plainText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val romaPlain = if (romaParsed.isNotEmpty()) {
            romaParsed.map { it.text.trim() }.filter { it.isNotEmpty() && it != "♪" }
        } else {
            rawRoma.lines().map { it.trim() }.filter { it.isNotEmpty() }
        }
        if (targetLines.isNotEmpty() && targetLines.size == romaPlain.size) {
            romaPlain.forEachIndexed { idx, r ->
                if (JapaneseRomajiEngine.processLine(targetLines[idx], r, isNativeSungRomaji = true).isPhoneticAligned) {
                    out[idx] = r
                }
            }
        }
        return out
    }

    private fun buildPairedEntries(
        lrcParsed: List<com.zukatune.app.model.LyricsLine>,
        romaParsed: List<com.zukatune.app.model.LyricsLine>,
        rawLrc: String,
        rawRoma: String
    ): List<NetEasePairedLine> {
        if (lrcParsed.isNotEmpty() && romaParsed.isNotEmpty()) {
            val paired = ArrayList<NetEasePairedLine>(lrcParsed.size)
            for (lrcLine in lrcParsed) {
                val normText = normalizeForCompare(lrcLine.text)
                if (normText.isEmpty()) continue
                val romaMatch = romaParsed
                    .filter { abs(it.timestampMs - lrcLine.timestampMs) <= 250L }
                    .minByOrNull { abs(it.timestampMs - lrcLine.timestampMs) }
                    ?: continue
                val cleanRoma = romaMatch.text.trim()
                if (cleanRoma.isEmpty() || cleanRoma == "♪") continue
                paired.add(NetEasePairedLine(lrcLine.timestampMs, normText, cleanRoma))
            }
            if (paired.isNotEmpty()) return paired
        }

        val lrcLines = rawLrc.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val romaLines = rawRoma.lines().map { it.trim() }.filter { it.isNotEmpty() && it != "♪" }
        if (lrcLines.isNotEmpty() && lrcLines.size == romaLines.size) {
            return lrcLines.mapIndexedNotNull { idx, text ->
                val normText = normalizeForCompare(text)
                if (normText.isEmpty()) null else NetEasePairedLine(0L, normText, romaLines[idx])
            }
        }
        return emptyList()
    }

    internal fun normalizeForCompare(text: String): String =
        text.trim().lowercase().replace(COMPARE_STRIP_REGEX, "")

    companion object {
        private val COMPARE_STRIP_REGEX = Regex(
            """[\s、。，．・！？!?,.;:\-—–()（）\[\]「」『』【】《》"'’“”♪♫〜~]+"""
        )
    }
}

package com.zukatune.app.data.lyrics

import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.data.network.awaitResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

data class BatchTranslationResult(
    val translationsId: Map<Int, String> = emptyMap(),
    val googleRomaji: Map<Int, String> = emptyMap()
)

/**
 * Lightweight zero-config batch Indonesian translator & Japanese Romaji fetcher (Opsi A).
 *
 * - Deduplicates repeated chorus lines so a 60-line song translates only unique lines (~1-2 batches).
 * - For Japanese lyrics, uses Google `gtx` `dt=t&dt=rm` POST to get Indonesian translations AND
 *   phonetic Romaji in a single HTTP request!
 * - For non-Japanese lyrics, uses `clients5.google.com` -> `translate.googleapis.com` fallback.
 */
class LyricsTranslator(
    private val httpClient: OkHttpClient = NetworkClient.okHttpClient,
    private val clients5BaseUrl: String = "https://clients5.google.com",
    private val gtxBaseUrl: String = "https://translate.googleapis.com"
) {

    suspend fun translateAndRomaji(
        lines: List<String>,
        hasJapanese: Boolean,
        needTranslation: Boolean = true,
        needRomaji: Boolean = hasJapanese
    ): BatchTranslationResult = withContext(Dispatchers.IO) {
        if (lines.isEmpty() || (!needTranslation && !needRomaji)) {
            return@withContext BatchTranslationResult()
        }

        val uniqueTextToIndices = LinkedHashMap<String, MutableList<Int>>()
        val uniqueBatch = mutableListOf<IndexedValue<String>>()

        lines.forEachIndexed { idx, raw ->
            val clean = raw.trim()
            if (clean.isEmpty() || SYMBOL_ONLY_REGEX.matches(clean)) return@forEachIndexed
            val list = uniqueTextToIndices[clean]
            if (list != null) {
                list.add(idx)
            } else {
                uniqueTextToIndices[clean] = mutableListOf(idx)
                uniqueBatch.add(IndexedValue(idx, clean))
            }
        }

        if (uniqueBatch.isEmpty()) return@withContext BatchTranslationResult()

        val uniqueTransMap = HashMap<Int, String>()
        val uniqueRomajiMap = HashMap<Int, String>()

        for (start in uniqueBatch.indices step MAX_LINES_PER_BATCH) {
            val chunk = uniqueBatch.subList(start, minOf(start + MAX_LINES_PER_BATCH, uniqueBatch.size))
            val payloadText = chunk.mapIndexed { localIdx, item -> "[$localIdx] ${item.value}" }.joinToString("\n")

            if (hasJapanese) {
                // Pivot ja -> en -> id: Inggris jauh lebih akurat dari Jepang langsung ke Indonesia.
                // Request pertama (ja -> en) sekaligus mengambil romaji, jadi tanpa request tambahan.
                val enRes = fetchGtx(
                    payloadText = payloadText,
                    chunk = chunk,
                    sourceLang = "ja",
                    targetLang = "en",
                    includeRomaji = needRomaji
                )
                uniqueRomajiMap.putAll(enRes.googleRomaji)

                var ranJaToIdFallback = false
                if (needTranslation) {
                    val enChunk = chunk.mapNotNull { item ->
                        enRes.translationsId[item.index]?.takeIf { it.isNotBlank() }
                            ?.let { IndexedValue(item.index, it) }
                    }
                    var pivot: Map<Int, String> = emptyMap()
                    if (enChunk.isNotEmpty()) {
                        val enPayload = enChunk.mapIndexed { i, item -> "[$i] ${item.value}" }.joinToString("\n")
                        pivot = fetchGtx(
                            payloadText = enPayload,
                            chunk = enChunk,
                            sourceLang = "en",
                            targetLang = "id",
                            includeRomaji = false
                        ).translationsId
                    }
                    if (pivot.isEmpty()) {
                        // Fallback: terjemah langsung ja -> id (sekalian isi romaji jika ada yang kurang)
                        ranJaToIdFallback = true
                        val directRes = fetchGtx(
                            payloadText = payloadText,
                            chunk = chunk,
                            sourceLang = "ja",
                            targetLang = "id",
                            includeRomaji = needRomaji && enRes.googleRomaji.size < chunk.size
                        )
                        for ((k, v) in directRes.googleRomaji) {
                            uniqueRomajiMap.putIfAbsent(k, v)
                        }
                        pivot = directRes.translationsId
                        if (pivot.isEmpty()) pivot = fetchClients5(payloadText, chunk)
                    }
                    uniqueTransMap.putAll(pivot)
                }

                if (needRomaji && !ranJaToIdFallback && enRes.googleRomaji.size < chunk.size) {
                    val missingChunk = chunk.filter { !uniqueRomajiMap.containsKey(it.index) }
                    if (missingChunk.isNotEmpty()) {
                        val missingPayload = missingChunk
                            .mapIndexed { localIdx, item -> "[$localIdx] ${item.value}" }
                            .joinToString("\n")
                        val retryRes = fetchGtx(
                            payloadText = missingPayload,
                            chunk = missingChunk,
                            sourceLang = "ja",
                            targetLang = "id",
                            includeRomaji = true
                        )
                        for ((k, v) in retryRes.googleRomaji) {
                            uniqueRomajiMap.putIfAbsent(k, v)
                        }
                    }
                }
            } else if (needTranslation) {
                val c5 = fetchClients5(payloadText, chunk)
                if (c5.isNotEmpty()) {
                    uniqueTransMap.putAll(c5)
                } else {
                    val gtxRes = fetchGtx(
                        payloadText = payloadText,
                        chunk = chunk,
                        sourceLang = "auto",
                        includeRomaji = false
                    )
                    uniqueTransMap.putAll(gtxRes.translationsId)
                }
            }
        }

        // Fan out deduplicated results back to every matching line index (chorus lines included)
        val outTrans = HashMap<Int, String>()
        val outRomaji = HashMap<Int, String>()

        for (item in uniqueBatch) {
            val targets = uniqueTextToIndices[item.value] ?: listOf(item.index)
            val trans = uniqueTransMap[item.index]?.let { if (hasJapanese) fixJapaneseReligiousTerms(it) else it }
            if (!trans.isNullOrBlank() && !isSameMeaningText(item.value, trans)) {
                for (targetIdx in targets) {
                    outTrans[targetIdx] = trans
                }
            }
            val rom = uniqueRomajiMap[item.index]
            if (!rom.isNullOrBlank()) {
                for (targetIdx in targets) {
                    outRomaji[targetIdx] = rom
                }
            }
        }

        BatchTranslationResult(
            translationsId = outTrans,
            googleRomaji = outRomaji
        )
    }

    private suspend fun fetchClients5(
        payloadText: String,
        chunk: List<IndexedValue<String>>
    ): Map<Int, String> {
        val form = FormBody.Builder().add("q", payloadText).build()
        val req = Request.Builder()
            .url("$clients5BaseUrl/translate_a/t?client=dict-chrome-ex&sl=auto&tl=id")
            .header("User-Agent", "Mozilla/5.0")
            .post(form)
            .build()

        return try {
            httpClient.newCall(req).awaitResponse().use { resp ->
                if (!resp.isSuccessful) return emptyMap()
                val raw = resp.body?.string() ?: return emptyMap()
                val arr = NetworkClient.json.parseToJsonElement(raw) as? JsonArray ?: return emptyMap()
                val first = arr.firstOrNull()
                val fullText = when (first) {
                    is JsonArray -> (first.firstOrNull() as? JsonPrimitive)?.contentOrNull.orEmpty()
                    is JsonPrimitive -> first.contentOrNull.orEmpty()
                    else -> ""
                }
                if (fullText.isBlank()) emptyMap() else extractLinesFromBlock(fullText, chunk)
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private suspend fun fetchGtx(
        payloadText: String,
        chunk: List<IndexedValue<String>>,
        sourceLang: String,
        targetLang: String = "id",
        includeRomaji: Boolean
    ): BatchTranslationResult {
        val dtParams = if (includeRomaji) "dt=t&dt=rm" else "dt=t"
        val form = FormBody.Builder().add("q", payloadText).build()
        val req = Request.Builder()
            .url("$gtxBaseUrl/translate_a/single?client=gtx&sl=$sourceLang&tl=$targetLang&$dtParams")
            .header("User-Agent", "Mozilla/5.0")
            .post(form)
            .build()

        return try {
            httpClient.newCall(req).awaitResponse().use { resp ->
                if (!resp.isSuccessful) return BatchTranslationResult()
                val raw = resp.body?.string() ?: return BatchTranslationResult()
                val root = NetworkClient.json.parseToJsonElement(raw) as? JsonArray
                    ?: return BatchTranslationResult()
                val segments = root.firstOrNull() as? JsonArray ?: return BatchTranslationResult()

                val transBuilder = StringBuilder()
                val romajiBuilder = StringBuilder()

                for (segEl in segments) {
                    val seg = segEl as? JsonArray ?: continue
                    val transPiece = (seg.getOrNull(0) as? JsonPrimitive)?.contentOrNull
                    if (!transPiece.isNullOrEmpty()) {
                        transBuilder.append(transPiece)
                    }
                    if (includeRomaji) {
                        val romPiece = (seg.getOrNull(3) as? JsonPrimitive)?.contentOrNull
                        if (!romPiece.isNullOrEmpty()) {
                            romajiBuilder.append(romPiece)
                        }
                    }
                }

                val transMap = if (transBuilder.isNotEmpty()) {
                    extractLinesFromBlock(transBuilder.toString(), chunk)
                } else {
                    emptyMap()
                }
                val romMap = if (romajiBuilder.isNotEmpty()) {
                    extractLinesFromBlock(romajiBuilder.toString(), chunk)
                } else {
                    emptyMap()
                }

                BatchTranslationResult(
                    translationsId = transMap,
                    googleRomaji = romMap
                )
            }
        } catch (_: Exception) {
            BatchTranslationResult()
        }
    }

    fun extractLinesFromBlock(
        fullBlock: String,
        chunk: List<IndexedValue<String>>
    ): Map<Int, String> {
        val out = HashMap<Int, String>()
        val validMatches = MARKER_GLOBAL_REGEX.findAll(fullBlock)
            .mapNotNull { match ->
                val localIdx = match.groupValues[1].toIntOrNull()
                if (localIdx != null && localIdx in chunk.indices) {
                    localIdx to match
                } else {
                    null
                }
            }
            .toList()

        for (k in validMatches.indices) {
            val (localIdx, match) = validMatches[k]
            val bodyStart = match.range.last + 1
            val bodyEnd = if (k + 1 < validMatches.size) {
                validMatches[k + 1].second.range.first
            } else {
                fullBlock.length
            }
            if (bodyStart <= bodyEnd) {
                val body = fullBlock.substring(bodyStart, bodyEnd)
                    .replace(COLLAPSE_WS_REGEX, " ")
                    .trim()
                val targetIndex = chunk[localIdx].index
                if (body.isNotEmpty() && !out.containsKey(targetIndex)) {
                    out[targetIndex] = body
                }
            }
        }

        if (out.size < chunk.size) {
            val splitLines = fullBlock
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toList()
            if (splitLines.size == chunk.size) {
                for (i in chunk.indices) {
                    if (!out.containsKey(chunk[i].index)) {
                        val cleaned = MARKER_PREFIX_ONLY.replace(splitLines[i], "")
                            .replace(COLLAPSE_WS_REGEX, " ")
                            .trim()
                        if (cleaned.isNotEmpty()) {
                            out[chunk[i].index] = cleaned
                        }
                    }
                }
            }
        }

        return out
    }

    /**
     * Google sering salah menerjemahkan istilah Jepang ke istilah Islam (mis. 祈り/inori -> "shalat").
     * Lirik Jepang hampir tidak pernah merujuk ibadah Islam, jadi dinetralkan ke padanan umum.
     */
    fun fixJapaneseReligiousTerms(text: String): String =
        text
            .replace(SALAT_REGEX) { m ->
                val base = if (m.value.first().isUpperCase()) "Doa" else "doa"
                base + m.groupValues[1].lowercase()
            }
            .replace(ALLAH_REGEX, "Tuhan")

    private fun isSameMeaningText(original: String, translated: String): Boolean {
        val a = original.lowercase().replace(PUNCT_OR_SPACE, "")
        val b = translated.lowercase().replace(PUNCT_OR_SPACE, "")
        return a.isNotEmpty() && a == b
    }

    companion object {
        private const val MAX_LINES_PER_BATCH = 25
        private val SALAT_REGEX = Regex("""\b(?:shalat|sholat|salat|solat)(nya|ku|mu)?\b""", RegexOption.IGNORE_CASE)
        private val ALLAH_REGEX = Regex("""\bAllah\b""")
        private val SYMBOL_ONLY_REGEX = Regex("""^[\s♪♫•・〜~\-]+$""")
        private val MARKER_GLOBAL_REGEX = Regex("""[\[\［]\s*(\d+)\s*[\]\］]\s*[:.-]?\s*""")
        private val MARKER_PREFIX_ONLY = Regex("""^[\[\［]\s*\d+\s*[\]\］]\s*[:.-]?\s*""")
        private val COLLAPSE_WS_REGEX = Regex("""\s+""")
        private val PUNCT_OR_SPACE = Regex("""[\s,.!?'"`’“”\-–—]""")
    }
}

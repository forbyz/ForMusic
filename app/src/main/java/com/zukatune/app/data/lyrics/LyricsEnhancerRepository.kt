package com.zukatune.app.data.lyrics

import android.content.Context
import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.model.EnrichedLyricLine
import com.zukatune.app.model.KanjiOverride
import com.zukatune.app.model.LyricsDisplayPrefs
import com.zukatune.app.model.LyricsEnhancement
import com.zukatune.app.model.LyricsLine
import com.zukatune.app.model.LyricsResult
import com.zukatune.app.model.RomajiLongVowelMode
import com.zukatune.app.model.Song
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import com.zukatune.app.data.db.LyricsExtraDao
import com.zukatune.app.data.db.LyricsExtraEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/**
 * Coordinates Japanese Romaji, Ateji/Furigana (inline + 106 poetic overrides + NetEase romalrc
 * + Google dt=rm + user overrides), and batch Indonesian translations per song.
 */
class LyricsEnhancerRepository(
    context: Context,
    private val translator: LyricsTranslator = LyricsTranslator(NetworkClient.okHttpClient),
    private val netEaseProvider: NetEaseRomajiProvider = NetEaseRomajiProvider(NetworkClient.okHttpClient),
    private val extraDao: LyricsExtraDao? = null
) {
    private val prefsStore = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val overridesStore = context.applicationContext.getSharedPreferences(OVERRIDES_PREFS_NAME, Context.MODE_PRIVATE)

    private val _prefs = MutableStateFlow(readPrefs())
    val prefs: StateFlow<LyricsDisplayPrefs> = _prefs.asStateFlow()

    @Serializable
    private data class CachedExternalData(
        val translationsId: Map<Int, String> = emptyMap(),
        val googleRomaji: Map<Int, String> = emptyMap(),
        val netEaseRomaji: Map<Int, String> = emptyMap(),
        val fetchedTranslation: Boolean = false,
        val fetchedNetEase: Boolean = false,
        val cacheVersion: Int = 1
    )

    private val cacheLock = Any()
    private val externalCache = object : LinkedHashMap<String, CachedExternalData>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedExternalData>?): Boolean =
            size > 32
    }

    fun clearMemoryCache() {
        synchronized(cacheLock) { externalCache.clear() }
    }

    suspend fun invalidate(videoId: String) {
        synchronized(cacheLock) { externalCache.remove(videoId) }
        runCatching { extraDao?.delete(videoId) }
    }

    private suspend fun loadPersisted(videoId: String): CachedExternalData? {
        val dao = extraDao ?: return null
        return runCatching {
            dao.get(videoId)?.let { NetworkClient.json.decodeFromString<CachedExternalData>(it.json) }
        }.getOrNull()
    }

    private suspend fun persist(videoId: String, data: CachedExternalData) {
        val dao = extraDao ?: return
        // Jangan simpan hasil kosong (mis. gagal karena offline) agar tidak menimpa cache bagus.
        if (data.translationsId.isEmpty() && data.googleRomaji.isEmpty() && data.netEaseRomaji.isEmpty()) {
            runCatching { dao.delete(videoId) }
            return
        }
        runCatching {
            dao.upsert(
                LyricsExtraEntity(
                    videoId = videoId,
                    json = NetworkClient.json.encodeToString(data),
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    fun updatePrefs(transform: (LyricsDisplayPrefs) -> LyricsDisplayPrefs): LyricsDisplayPrefs {
        val next = transform(_prefs.value)
        _prefs.value = next
        prefsStore.edit()
            .putBoolean(KEY_SHOW_FURIGANA, next.showFurigana)
            .putBoolean(KEY_SHOW_ROMAJI, next.showRomaji)
            .putBoolean(KEY_SHOW_TRANSLATION, next.showTranslationId)
            .putString(KEY_ROMAJI_MODE, next.romajiMode.name)
            .apply()
        return next
    }

    fun getEffectiveUserOverrides(videoId: String): Map<String, KanjiOverride> {
        val global = readOverrideMap(KEY_GLOBAL_OVERRIDES)
        val perSong = if (videoId.isNotBlank()) readOverrideMap("$KEY_SONG_OVERRIDE_PREFIX$videoId") else emptyMap()
        return if (perSong.isEmpty()) global else global + perSong
    }

    fun saveKanjiOverride(
        videoId: String,
        surface: String,
        readingHiragana: String,
        romaji: String?,
        isGlobal: Boolean
    ) {
        val cleanSurface = surface.trim()
        val cleanHira = JapaneseRomajiEngine.katakanaToHiragana(readingHiragana.trim())
        if (cleanSurface.isEmpty() || cleanHira.isEmpty()) return

        val key = if (isGlobal || videoId.isBlank()) KEY_GLOBAL_OVERRIDES else "$KEY_SONG_OVERRIDE_PREFIX$videoId"
        val current = readOverrideMap(key).toMutableMap()
        current[cleanSurface] = KanjiOverride(
            readingHiragana = cleanHira,
            romaji = romaji?.trim()?.takeIf { it.isNotEmpty() }
        )
        writeOverrideMap(key, current)
    }

    fun removeKanjiOverride(videoId: String, surface: String, isGlobal: Boolean) {
        val key = if (isGlobal || videoId.isBlank()) KEY_GLOBAL_OVERRIDES else "$KEY_SONG_OVERRIDE_PREFIX$videoId"
        val current = readOverrideMap(key).toMutableMap()
        if (current.remove(surface.trim()) != null) {
            writeOverrideMap(key, current)
        }
    }

    fun buildInitialEnhancement(
        lyrics: LyricsResult,
        displayPrefs: LyricsDisplayPrefs = _prefs.value
    ): LyricsEnhancement {
        val rawLines = extractRawLines(lyrics)
        val hasJapanese = rawLines.any { JapaneseRomajiEngine.containsJapanese(it.text) }
        val cached = synchronized(cacheLock) { externalCache[lyrics.videoId] }
        val needsNetwork = shouldFetchExternal(rawLines, hasJapanese, displayPrefs, cached)
        return buildEnhancement(
            videoId = lyrics.videoId,
            rawLines = rawLines,
            hasJapanese = hasJapanese,
            cached = cached ?: CachedExternalData(),
            displayPrefs = displayPrefs,
            isLoading = needsNetwork
        )
    }

    fun reprocessLocally(
        lyrics: LyricsResult,
        displayPrefs: LyricsDisplayPrefs = _prefs.value
    ): LyricsEnhancement {
        val rawLines = extractRawLines(lyrics)
        val hasJapanese = rawLines.any { JapaneseRomajiEngine.containsJapanese(it.text) }
        val cached = synchronized(cacheLock) { externalCache[lyrics.videoId] } ?: CachedExternalData()
        return buildEnhancement(
            videoId = lyrics.videoId,
            rawLines = rawLines,
            hasJapanese = hasJapanese,
            cached = cached,
            displayPrefs = displayPrefs,
            isLoading = false
        )
    }

    suspend fun enhanceLyrics(
        song: Song,
        lyrics: LyricsResult,
        displayPrefs: LyricsDisplayPrefs = _prefs.value
    ): LyricsEnhancement = withContext(Dispatchers.IO) {
        val rawLines = extractRawLines(lyrics)
        val hasJapanese = rawLines.any { JapaneseRomajiEngine.containsJapanese(it.text) }
        val inMemory = synchronized(cacheLock) { externalCache[lyrics.videoId] }
        val existing: CachedExternalData = inMemory
            ?: loadPersisted(lyrics.videoId)?.also { restored ->
                synchronized(cacheLock) { externalCache[lyrics.videoId] = restored }
            }
            ?: CachedExternalData()

        val isStaleCache = existing.cacheVersion < CURRENT_CACHE_VERSION
        val needTranslationFetch = displayPrefs.showTranslationId && !existing.fetchedTranslation
        val needGoogleRomajiFetch = hasJapanese && (displayPrefs.showRomaji || displayPrefs.showFurigana) &&
            !hasCompleteGoogleRomaji(rawLines, existing.googleRomaji)
        val needNetEaseFetch = hasJapanese && (displayPrefs.showRomaji || displayPrefs.showFurigana) &&
            (!existing.fetchedNetEase || isStaleCache)

        var updated = existing
        if (needTranslationFetch || needGoogleRomajiFetch || needNetEaseFetch) {
            coroutineScope {
                val transDeferred: Deferred<BatchTranslationResult?>? =
                    if (needTranslationFetch || needGoogleRomajiFetch) {
                        async {
                            runCatching {
                                translator.translateAndRomaji(
                                    lines = rawLines.map { it.text },
                                    hasJapanese = hasJapanese,
                                    needTranslation = displayPrefs.showTranslationId,
                                    needRomaji = hasJapanese
                                )
                            }.getOrNull()
                        }
                    } else null

                val netEaseDeferred: Deferred<Map<Int, String>>? =
                    if (needNetEaseFetch) {
                        async {
                            runCatching { netEaseProvider.fetchNativeRomaji(song, lyrics) }.getOrDefault(emptyMap())
                        }
                    } else null

                val transRes = transDeferred?.await()
                val netEaseMap = netEaseDeferred?.await()

                val mergedTranslations = if (transRes != null && transRes.translationsId.isNotEmpty()) {
                    existing.translationsId + transRes.translationsId
                } else {
                    existing.translationsId
                }
                val mergedGoogleRomaji = if (transRes != null && transRes.googleRomaji.isNotEmpty()) {
                    existing.googleRomaji + transRes.googleRomaji
                } else {
                    existing.googleRomaji
                }
                val nextNetEaseRomaji = if (netEaseDeferred != null) {
                    netEaseMap.orEmpty()
                } else {
                    existing.netEaseRomaji
                }

                updated = existing.copy(
                    translationsId = mergedTranslations,
                    googleRomaji = mergedGoogleRomaji,
                    netEaseRomaji = nextNetEaseRomaji,
                    fetchedTranslation = existing.fetchedTranslation || (displayPrefs.showTranslationId && transRes != null),
                    fetchedNetEase = existing.fetchedNetEase || (netEaseDeferred != null),
                    cacheVersion = if (needNetEaseFetch || !hasJapanese) CURRENT_CACHE_VERSION else existing.cacheVersion
                )
            }
            synchronized(cacheLock) {
                externalCache[lyrics.videoId] = updated
            }
            persist(lyrics.videoId, updated)
        }

        buildEnhancement(
            videoId = lyrics.videoId,
            rawLines = rawLines,
            hasJapanese = hasJapanese,
            cached = updated,
            displayPrefs = displayPrefs,
            isLoading = false
        )
    }

    private fun shouldFetchExternal(
        rawLines: List<LyricsLine>,
        hasJapanese: Boolean,
        prefs: LyricsDisplayPrefs,
        cached: CachedExternalData?
    ): Boolean {
        val isStaleCache = (cached?.cacheVersion ?: 0) < CURRENT_CACHE_VERSION
        val needTrans = prefs.showTranslationId && (cached?.fetchedTranslation != true)
        val needGoogleRomaji = hasJapanese && (prefs.showRomaji || prefs.showFurigana) &&
            !hasCompleteGoogleRomaji(rawLines, cached?.googleRomaji.orEmpty())
        val needNetEase = hasJapanese && (prefs.showRomaji || prefs.showFurigana) &&
            (cached?.fetchedNetEase != true || isStaleCache)
        return needTrans || needGoogleRomaji || needNetEase
    }

    private fun hasCompleteGoogleRomaji(
        rawLines: List<LyricsLine>,
        googleRomaji: Map<Int, String>
    ): Boolean {
        if (googleRomaji.isEmpty()) return false
        for (idx in rawLines.indices) {
            val clean = rawLines[idx].text.trim()
            if (clean.isEmpty() || SYMBOL_ONLY_REGEX.matches(clean)) continue
            if (!JapaneseRomajiEngine.containsJapanese(clean)) continue
            if (googleRomaji[idx].isNullOrBlank()) return false
        }
        return true
    }

    private fun buildEnhancement(
        videoId: String,
        rawLines: List<LyricsLine>,
        hasJapanese: Boolean,
        cached: CachedExternalData,
        displayPrefs: LyricsDisplayPrefs,
        isLoading: Boolean
    ): LyricsEnhancement {
        val overrides = if (hasJapanese) getEffectiveUserOverrides(videoId) else emptyMap()
        val hasNativeRomaji = cached.netEaseRomaji.isNotEmpty()

        val enrichedLines = rawLines.mapIndexed { idx, line ->
            val lineHasJp = JapaneseRomajiEngine.containsJapanese(line.text)
            if (lineHasJp) {
                val nativeRom = cached.netEaseRomaji[idx]
                val googleRom = cached.googleRomaji[idx]
                val processed = if (nativeRom != null) {
                    val nativeProcessed = JapaneseRomajiEngine.processLine(
                        text = line.text,
                        phoneticRomaji = nativeRom,
                        userOverrides = overrides,
                        mode = displayPrefs.romajiMode,
                        isNativeSungRomaji = true
                    )
                    if (googleRom != null && !nativeProcessed.isPhoneticAligned) {
                        val googleProcessed = JapaneseRomajiEngine.processLine(
                            text = line.text,
                            phoneticRomaji = googleRom,
                            userOverrides = overrides,
                            mode = displayPrefs.romajiMode,
                            isNativeSungRomaji = false
                        )
                        if (googleProcessed.isBetterAlignmentThan(nativeProcessed)) {
                            googleProcessed
                        } else {
                            nativeProcessed
                        }
                    } else {
                        nativeProcessed
                    }
                } else {
                    JapaneseRomajiEngine.processLine(
                        text = line.text,
                        phoneticRomaji = googleRom,
                        userOverrides = overrides,
                        mode = displayPrefs.romajiMode,
                        isNativeSungRomaji = false
                    )
                }
                EnrichedLyricLine(
                    timestampMs = line.timestampMs,
                    originalText = line.text,
                    rubySegments = processed.rubySegments,
                    romaji = processed.romaji.takeIf { it.isNotBlank() },
                    translationId = cached.translationsId[idx]
                )
            } else {
                EnrichedLyricLine(
                    timestampMs = line.timestampMs,
                    originalText = line.text,
                    rubySegments = emptyList(),
                    romaji = null,
                    translationId = cached.translationsId[idx]
                )
            }
        }

        return LyricsEnhancement(
            videoId = videoId,
            hasJapanese = hasJapanese,
            lines = enrichedLines,
            hasNativeRomaji = hasNativeRomaji,
            isLoading = isLoading
        )
    }

    private fun extractRawLines(lyrics: LyricsResult): List<LyricsLine> {
        if (lyrics.isSynced && lyrics.syncedLines.isNotEmpty()) {
            return lyrics.syncedLines
        }
        return lyrics.plainText
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { LyricsLine(timestampMs = 0L, text = it) }
            .toList()
    }

    private fun readPrefs(): LyricsDisplayPrefs = LyricsDisplayPrefs(
        showFurigana = prefsStore.getBoolean(KEY_SHOW_FURIGANA, true),
        showRomaji = prefsStore.getBoolean(KEY_SHOW_ROMAJI, true),
        showTranslationId = prefsStore.getBoolean(KEY_SHOW_TRANSLATION, true),
        romajiMode = RomajiLongVowelMode.fromName(prefsStore.getString(KEY_ROMAJI_MODE, RomajiLongVowelMode.DIGRAPH.name))
    )

    private fun readOverrideMap(key: String): Map<String, KanjiOverride> {
        val raw = overridesStore.getString(key, null) ?: return emptyMap()
        return runCatching {
            NetworkClient.json.decodeFromString<Map<String, KanjiOverride>>(raw)
        }.getOrDefault(emptyMap())
    }

    private fun writeOverrideMap(key: String, map: Map<String, KanjiOverride>) {
        if (map.isEmpty()) {
            overridesStore.edit().remove(key).apply()
        } else {
            val encoded = NetworkClient.json.encodeToString(map)
            overridesStore.edit().putString(key, encoded).apply()
        }
    }

    companion object {
        private const val PREFS_NAME = "zukatune_prefs"
        private const val OVERRIDES_PREFS_NAME = "zukatune_kanji_overrides"
        private const val KEY_SHOW_FURIGANA = "lyrics_show_furigana"
        private const val KEY_SHOW_ROMAJI = "lyrics_show_romaji"
        private const val KEY_SHOW_TRANSLATION = "lyrics_show_translation_id"
        private const val KEY_ROMAJI_MODE = "lyrics_romaji_mode"
        private const val KEY_GLOBAL_OVERRIDES = "global"
        private const val KEY_SONG_OVERRIDE_PREFIX = "song_"
        private const val CURRENT_CACHE_VERSION = 2
        private val SYMBOL_ONLY_REGEX = Regex("""^[\s♪♫•・〜~\-]+$""")
    }
}

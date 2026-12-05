package com.zukatune.app.model

import kotlinx.serialization.Serializable

@Serializable
data class ArtistRef(
    val name: String,
    val browseId: String? = null
)

@Serializable
data class Song(
    val videoId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationSeconds: Int = 0,
    val thumbnailUrl: String = "",
    val artistBrowseId: String? = null,
    val artists: List<ArtistRef> = emptyList(),
    val isAutoRadio: Boolean = false
) {
    fun thumbnailForSize(px: Int): String {
        val normalized = normalizeThumbnailUrl(thumbnailUrl)
        if (normalized.isEmpty()) {
            if (videoId.isBlank()) return ""
            return if (px <= 240) {
                "https://i.ytimg.com/vi/$videoId/mqdefault.jpg"
            } else {
                "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
            }
        }
        return normalized.replace(THUMB_SIZE_REGEX, "=w$px-h$px-l90-rj")
    }

    fun thumbnailFallbackUrls(px: Int = 512): List<String> {
        val urls = LinkedHashSet<String>()
        val normalized = normalizeThumbnailUrl(thumbnailUrl)
        if (normalized.isNotEmpty()) {
            urls.add(normalized.replace(THUMB_SIZE_REGEX, "=w$px-h$px-l90-rj"))
        }
        if (videoId.isNotBlank()) {
            urls.add("https://i.ytimg.com/vi/$videoId/sddefault.jpg")
            urls.add("https://i.ytimg.com/vi/$videoId/hqdefault.jpg")
        }
        return urls.toList()
    }

    fun resolvedArtists(): List<ArtistRef> {
        if (artists.isNotEmpty()) {
            return artists.filter { it.name.isNotBlank() && !it.name.equals("Unknown Artist", ignoreCase = true) }
        }
        val raw = artist.trim()
        if (raw.isEmpty() || raw.equals("Unknown Artist", ignoreCase = true)) {
            return emptyList()
        }
        val parts = raw.split(ARTIST_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals("Unknown Artist", ignoreCase = true) }
        if (parts.isEmpty()) return emptyList()
        return parts.mapIndexed { idx, name ->
            ArtistRef(
                name = name,
                browseId = if (idx == 0) artistBrowseId else null
            )
        }
    }

    companion object {
        private val THUMB_SIZE_REGEX = Regex("=(?:w\\d+-h\\d+|s\\d+)[^\\s\"']*")
        private val HTTP_PREFIX_REGEX = Regex("^http://", RegexOption.IGNORE_CASE)
        private val ARTIST_SPLIT_REGEX = Regex(
            """\s*(?:,|;|\s+&\s+|\s+feat\.?\s+|\s+ft\.?\s+|\s+featuring\s+|\s+[x×]\s+)\s*""",
            RegexOption.IGNORE_CASE
        )

        fun normalizeThumbnailUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return ""
            return when {
                trimmed.startsWith("//") -> "https:$trimmed"
                HTTP_PREFIX_REGEX.containsMatchIn(trimmed) -> trimmed.replaceFirst(HTTP_PREFIX_REGEX, "https://")
                else -> trimmed
            }
        }
    }
}

enum class QueueMode {
    NON_PLAYLIST_RADIO,
    PLAYLIST,
    ARTIST
}

data class ArtistSummary(
    val name: String,
    val browseId: String? = null,
    val subtitle: String = "",
    val thumbnailUrl: String = ""
)

enum class ReleaseType(val badge: String) {
    ALBUM("Album"),
    EP("EP"),
    SINGLE("Single")
}

data class ArtistAlbum(
    val browseId: String,
    val title: String,
    val yearOrType: String = "",
    val thumbnailUrl: String = "",
    val artistName: String = "",
    val releaseType: ReleaseType = ReleaseType.ALBUM
)

enum class SearchFilter(val label: String) {
    ALL("Semua"),
    SONGS("Lagu"),
    ARTISTS("Artis"),
    ALBUMS("Album"),
    SINGLES("Single & EP")
}

data class UnifiedSearchResult(
    val artists: List<ArtistSummary> = emptyList(),
    val songs: List<Song> = emptyList(),
    val albums: List<ArtistAlbum> = emptyList(),
    val singlesAndEps: List<ArtistAlbum> = emptyList()
) {
    val isEmpty: Boolean
        get() = artists.isEmpty() && songs.isEmpty() && albums.isEmpty() && singlesAndEps.isEmpty()
}

data class ArtistPage(
    val browseId: String?,
    val name: String,
    val description: String = "",
    val subscribers: String = "",
    val monthlyAudience: String = "",
    val views: String = "",
    val thumbnailUrl: String = "",
    val topSongs: List<Song> = emptyList(),
    val albums: List<ArtistAlbum> = emptyList(),
    val singles: List<ArtistAlbum> = emptyList(),
    val relatedArtists: List<ArtistSummary> = emptyList()
)

data class RelatedPlaylistRef(
    val title: String,
    val browseId: String
)

data class RelatedContext(
    val songs: List<Song> = emptyList(),
    val similarArtists: List<ArtistSummary> = emptyList(),
    val playlistTitles: List<String> = emptyList(),
    val playlists: List<RelatedPlaylistRef> = emptyList()
)

enum class AudioQuality(val label: String, val description: String) {
    LOW("Hemat", "~50–70 kbps"),
    MEDIUM("Normal", "~128 kbps"),
    HIGH("Tinggi", "~160 kbps Opus/M4A");

    companion object {
        fun fromName(name: String?): AudioQuality =
            entries.firstOrNull { it.name == name } ?: HIGH
    }
}

data class ResolvedStream(
    val videoId: String,
    val url: String,
    val mimeType: String,
    val bitrate: Int,
    val contentLength: Long,
    val expiresAtEpochSec: Long,
    val userAgent: String,
    val sourceClient: String
) {
    fun isExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        nowEpochSec >= (expiresAtEpochSec - EXPIRY_SAFETY_MARGIN_SEC)

    companion object {
        private const val EXPIRY_SAFETY_MARGIN_SEC = 60L
    }
}

data class NextResult(
    val songs: List<Song>,
    val lyricsBrowseId: String?,
    val continuationToken: String? = null,
    val automixPlaylistId: String? = null,
    val relatedBrowseId: String? = null
)

data class LyricsLine(
    val timestampMs: Long,
    val text: String
)

enum class LyricsConfidence {
    HIGH,
    MEDIUM,
    LOW
}

data class LyricsResult(
    val videoId: String,
    val syncedLines: List<LyricsLine>,
    val plainText: String,
    val source: String,
    val isSynced: Boolean,
    val confidence: LyricsConfidence = LyricsConfidence.HIGH,
    val offsetMs: Long = 0L
)

enum class RomajiLongVowelMode(val label: String) {
    DIGRAPH("Digraph"),
    MACRON("Macron"),
    SIMPLE("Simpel");

    fun next(): RomajiLongVowelMode = when (this) {
        DIGRAPH -> MACRON
        MACRON -> SIMPLE
        SIMPLE -> DIGRAPH
    }

    companion object {
        fun fromName(name: String?): RomajiLongVowelMode =
            entries.firstOrNull { it.name == name } ?: DIGRAPH
    }
}

@Serializable
data class KanjiOverride(
    val readingHiragana: String,
    val romaji: String? = null
)

data class RubySegment(
    val surface: String,
    val readingHiragana: String? = null,
    val romaji: String = "",
    val isKanji: Boolean = false,
    val isLockedAteji: Boolean = false
)

data class EnrichedLyricLine(
    val timestampMs: Long,
    val originalText: String,
    val rubySegments: List<RubySegment> = emptyList(),
    val romaji: String? = null,
    val translationId: String? = null
)

data class LyricsDisplayPrefs(
    val showFurigana: Boolean = true,
    val showRomaji: Boolean = true,
    val showTranslationId: Boolean = true,
    val romajiMode: RomajiLongVowelMode = RomajiLongVowelMode.DIGRAPH
)

data class LyricsEnhancement(
    val videoId: String,
    val hasJapanese: Boolean,
    val lines: List<EnrichedLyricLine> = emptyList(),
    val hasNativeRomaji: Boolean = false,
    val isLoading: Boolean = false
)

data class AccountInfo(
    val name: String,
    val email: String = "",
    val handle: String = "",
    val avatarUrl: String = ""
)

data class RemotePlaylist(
    val browseId: String,
    val title: String,
    val subtitle: String = "",
    val thumbnailUrl: String = ""
)

data class PlaybackTrackingUrls(
    val videostatsPlaybackUrl: String,
    val videostatsWatchtimeUrl: String,
    val lengthSeconds: Int = 0
)

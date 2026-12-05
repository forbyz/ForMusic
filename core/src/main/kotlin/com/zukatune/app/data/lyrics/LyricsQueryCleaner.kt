package com.zukatune.app.data.lyrics

enum class VersionTag {
    SPED_UP,
    SLOWED,
    REMIX,
    LIVE,
    ACOUSTIC,
    COVER,
    EXTENDED_OR_EDIT,
    INSTRUMENTAL
}

/**
 * Cleans YouTube / YouTube Music song titles and artist names before querying
 * external lyrics providers (LrcLib, SimpMusic) while preserving BPM/version tags
 * separately so wrong-BPM LRC files are never falsely synced.
 */
object LyricsQueryCleaner {

    private val VISUAL_NOISE_BRACKETS_REGEX = Regex(
        """\s*[\(\[]([^)\]]*(?:official(?:\s*music)?(?:\s*video|\s*audio|\s*lyric\s*video|\s*mv)?|music\s*video|lyric\s*video|lyrics?|audio\s*only|visualizer|\bmv\b|\bm/v\b|\bhd\b|\b4k\b|\bhq\b|explicit|clean|remaster(?:ed)?(?:\s*\d{4})?|topic|clip|video\s*clip)[^)\]]*)[\)\]]""",
        RegexOption.IGNORE_CASE
    )

    private val VERSION_BRACKETS_REGEX = Regex(
        """\s*[\(\[]([^)\]]*(?:sped\s*up|speed\s*up|nightcore|slowed|reverb|chopped|remix|rmx|club\s*mix|vip\s*mix|bootleg|mashup|koplo|breakbeat|live|konser|concert|tiny\s*desk|acoustic|akustik|unplugged|stripped|cover|extended|radio\s*edit|short\s*edit|single\s*edit|intro\s*edit|\bedit\b|instrumental|karaoke|minus\s*one|version|ver\.?)[^)\]]*)[\)\]]""",
        RegexOption.IGNORE_CASE
    )

    private val FEAT_BRACKETS_REGEX = Regex(
        """\s*[\(\[](?:feat\.?|ft\.?|featuring|with|prod\.?)\s+([^)\]]+)[\)\]]""",
        RegexOption.IGNORE_CASE
    )

    private val FEAT_INLINE_REGEX = Regex(
        """\s+(?:feat\.?|ft\.?|featuring|prod\.?)\s+(.+)$""",
        RegexOption.IGNORE_CASE
    )

    private val TRAILING_VISUAL_NOISE_REGEX = Regex(
        """\s*[-|–—]\s*(?:official\s*(?:music\s*)?(?:video|audio|lyric\s*video|mv)|lyrics?|visualizer|hd|4k).*$""",
        RegexOption.IGNORE_CASE
    )

    private val TRAILING_VERSION_REGEX = Regex(
        """\s*[-|–—]\s*(?:live(?:\s+.*)?|acoustic|akustik|unplugged|sped\s*up(?:\s+.*)?|slowed(?:\s+.*)?|remix(?:\s+.*)?|radio\s*edit|extended(?:\s+.*)?|instrumental|karaoke).*$""",
        RegexOption.IGNORE_CASE
    )

    private val TOPIC_SUFFIX_REGEX = Regex("""\s*[-–—]\s*topic\s*$""", RegexOption.IGNORE_CASE)
    private val VEVO_SUFFIX_REGEX = Regex("""\s*vevo\s*$""", RegexOption.IGNORE_CASE)

    private val ARTIST_SPLIT_REGEX = Regex(
        """(\s+(?:feat\.?|ft\.?|featuring|with)\s+|\s*[,;&]\s*|\s+[x×]\s+|\s+and\s+)""",
        RegexOption.IGNORE_CASE
    )

    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")

    // Version tag detection patterns (careful not to false-trigger on song titles like "Live Forever")
    private val SPED_UP_REGEX = Regex("""\b(?:sped\s*up|speed\s*up|nightcore|1\.25x)\b""", RegexOption.IGNORE_CASE)
    private val SLOWED_REGEX = Regex("""\b(?:slowed(?:\s*[+&/]\s*reverb)?|chopped\s*(?:and|&|n)\s*screwed)\b""", RegexOption.IGNORE_CASE)
    private val REMIX_REGEX = Regex(
        """\b(?:remix|rmx|club\s*mix|vip\s*mix|bootleg|mashup|koplo|jedag\s*jedug|breakbeat|douyin|tiktok|tik\s*tok|funkot|proghouse|hardstyle|phonk\s*remix|dj\s*remix)\b""",
        RegexOption.IGNORE_CASE
    )
    private val UNOFFICIAL_TITLE_REGEX = Regex(
        """\b(?:douyin|tiktok|tik\s*tok|jedag\s*jedug|koplo|breakbeat|funkot|bootleg|mashup|nightcore|daycore|bass\s*boosted|8d\s*audio|3d\s*audio|3d\s*[x×]\s*stereo|proghouse|hardstyle|fan\s*made|fanmade|re-?upload|unofficial|viral\s*(?:tiktok|douyin)|dj\s*remix)\b""",
        RegexOption.IGNORE_CASE
    )
    private val INVALID_ARTIST_REGEX = Regex(
        """^(?:unknown\s*artist|various\s*artists?|\d+(?:[.,]\d+)?[kmb]?\s*views?)$""",
        RegexOption.IGNORE_CASE
    )
    private val UNOFFICIAL_ARTIST_REGEX = Regex(
        """\b(?:remixes|remix|edits|nightcore|daycore|slowed|reverb|lyrics|lyric\s*video|karaoke|instrumental|bootleg|mashup|re-?upload|bass\s*boosted|8d\s*audio|3d\s*audio|douyin|tiktok|jedag\s*jedug|koplo)\b""",
        RegexOption.IGNORE_CASE
    )
    private val DJ_PREFIX_REGEX = Regex("""^\s*dj\b""", RegexOption.IGNORE_CASE)
    private val LIVE_REGEX = Regex(
        """(?:[\(\[]\s*[^)\]]*\blive\b[^)\]]*[\)\]]|\s*[-–—|]\s*live\b|\blive\s+(?:at|in|from|version|ver\.?|performance|session|konser|concert)\b|\btiny\s*desk\b)""",
        RegexOption.IGNORE_CASE
    )
    private val ACOUSTIC_REGEX = Regex("""\b(?:acoustic|akustik|unplugged|stripped)\b""", RegexOption.IGNORE_CASE)
    private val COVER_REGEX = Regex(
        """(?:[\(\[]\s*[^)\]]*\bcover\b[^)\]]*[\)\]]|\s*[-–—|]\s*[^-–—|]*\bcover\b|\bcover\s+by\b)""",
        RegexOption.IGNORE_CASE
    )
    private val EXTENDED_EDIT_REGEX = Regex(
        """\b(?:extended\s*(?:mix|version|ver\.?)?|radio\s*edit|short\s*edit|single\s*edit|intro\s*edit|club\s*edit|12"\s*mix)\b|(?:[\(\[]\s*[^)\]]*\bedit\b[^)\]]*[\)\]])""",
        RegexOption.IGNORE_CASE
    )
    private val INSTRUMENTAL_REGEX = Regex("""\b(?:instrumental|karaoke|minus\s*one|no\s*vocals)\b""", RegexOption.IGNORE_CASE)

    data class CleanedQuery(
        val title: String,
        val artist: String,
        val versionAwareTitle: String = title,
        val versionTags: Set<VersionTag> = emptySet(),
        val allArtists: List<String> = listOfNotNull(artist.takeIf { it.isNotBlank() })
    )

    data class AutoLyricsEligibility(
        val eligible: Boolean,
        val reason: String? = null
    )

    fun checkAutoLyricsEligibility(rawTitle: String, rawArtist: String): AutoLyricsEligibility {
        val normalizedTitle = normalizeQuotes(rawTitle)
        val normalizedArtist = normalizeQuotes(rawArtist)

        if (normalizedTitle.isBlank()) {
            return AutoLyricsEligibility(eligible = false, reason = "judul lagu kosong")
        }
        if (normalizedArtist.isBlank() || INVALID_ARTIST_REGEX.matches(normalizedArtist)) {
            return AutoLyricsEligibility(eligible = false, reason = "artis penerbit asli tidak diketahui")
        }

        val tags = extractVersionTags(normalizedTitle)
        if (VersionTag.INSTRUMENTAL in tags) {
            return AutoLyricsEligibility(eligible = false, reason = "trek instrumental")
        }
        if (UNOFFICIAL_TITLE_REGEX.containsMatchIn(normalizedTitle)) {
            return AutoLyricsEligibility(eligible = false, reason = "versi remix/edit bukan penerbit asli")
        }
        if (UNOFFICIAL_ARTIST_REGEX.containsMatchIn(normalizedArtist)) {
            return AutoLyricsEligibility(eligible = false, reason = "artis/channel bukan penerbit asli")
        }
        if (
            DJ_PREFIX_REGEX.containsMatchIn(normalizedArtist) &&
            tags.any {
                it == VersionTag.REMIX ||
                    it == VersionTag.EXTENDED_OR_EDIT ||
                    it == VersionTag.SLOWED ||
                    it == VersionTag.SPED_UP
            }
        ) {
            return AutoLyricsEligibility(eligible = false, reason = "versi DJ remix bukan penerbit asli")
        }

        return AutoLyricsEligibility(eligible = true)
    }

    fun clean(rawTitle: String, rawArtist: String): CleanedQuery {
        var artist = cleanArtist(rawArtist)
        var title = cleanTitle(rawTitle)
        var versionAware = cleanVersionAwareTitle(rawTitle)
        val versionTags = extractVersionTags(rawTitle)
        val allArtists = extractAllArtists(rawArtist, rawTitle)

        // Handle YouTube uploads where title is "Artist - Song Title"
        if (title.contains(" - ") && artist.isNotBlank()) {
            val parts = title.split(" - ", limit = 2)
            val left = parts[0].trim()
            val right = parts[1].trim()
            if (right.isNotEmpty() && left.equals(artist, ignoreCase = true)) {
                title = cleanTitle(right)
                versionAware = cleanVersionAwareTitle(right)
            }
        }

        if (title.isBlank()) title = rawTitle.trim()
        if (versionAware.isBlank()) versionAware = title
        if (artist.isBlank()) artist = rawArtist.trim()

        return CleanedQuery(
            title = title,
            artist = artist,
            versionAwareTitle = versionAware,
            versionTags = versionTags,
            allArtists = if (allArtists.isNotEmpty()) allArtists else listOfNotNull(artist.takeIf { it.isNotBlank() })
        )
    }

    fun extractVersionTags(rawTitle: String): Set<VersionTag> {
        val normalized = normalizeQuotes(rawTitle)
        if (normalized.isBlank()) return emptySet()
        val tags = linkedSetOf<VersionTag>()
        if (SPED_UP_REGEX.containsMatchIn(normalized)) tags.add(VersionTag.SPED_UP)
        if (SLOWED_REGEX.containsMatchIn(normalized)) tags.add(VersionTag.SLOWED)
        if (REMIX_REGEX.containsMatchIn(normalized)) tags.add(VersionTag.REMIX)
        if (LIVE_REGEX.containsMatchIn(normalized)) tags.add(VersionTag.LIVE)
        if (ACOUSTIC_REGEX.containsMatchIn(normalized)) tags.add(VersionTag.ACOUSTIC)
        if (COVER_REGEX.containsMatchIn(normalized)) tags.add(VersionTag.COVER)
        if (EXTENDED_EDIT_REGEX.containsMatchIn(normalized)) tags.add(VersionTag.EXTENDED_OR_EDIT)
        if (INSTRUMENTAL_REGEX.containsMatchIn(normalized)) tags.add(VersionTag.INSTRUMENTAL)
        return tags
    }

    /**
     * Strips visual noise tags (`Official Video`, `Lyrics`, `HD`, `Remastered`, `feat.`)
     * while preserving BPM/structure version tags (`Sped Up`, `Slowed`, `Live`, `Acoustic`, `Remix`).
     */
    fun cleanVersionAwareTitle(rawTitle: String): String {
        var result = normalizeQuotes(rawTitle)
        var prev: String
        do {
            prev = result
            result = VISUAL_NOISE_BRACKETS_REGEX.replace(result, "")
            result = FEAT_BRACKETS_REGEX.replace(result, "")
        } while (result != prev)

        result = FEAT_INLINE_REGEX.replace(result, "")
        result = TRAILING_VISUAL_NOISE_REGEX.replace(result, "")
        result = MULTI_SPACE_REGEX.replace(result, " ")
        return result.trim(' ', '-', '–', '—', '|', '/')
    }

    /**
     * Base song title with both visual noise AND version/feat tags stripped.
     */
    fun cleanTitle(rawTitle: String): String {
        var result = cleanVersionAwareTitle(rawTitle)
        var prev: String
        do {
            prev = result
            result = VERSION_BRACKETS_REGEX.replace(result, "")
        } while (result != prev)

        result = TRAILING_VERSION_REGEX.replace(result, "")
        result = MULTI_SPACE_REGEX.replace(result, " ")
        return result.trim(' ', '-', '–', '—', '|', '/')
    }

    fun cleanArtist(rawArtist: String): String {
        var result = normalizeQuotes(rawArtist)
        result = TOPIC_SUFFIX_REGEX.replace(result, "")
        result = VEVO_SUFFIX_REGEX.replace(result, "")
        val first = ARTIST_SPLIT_REGEX.split(result).firstOrNull().orEmpty()
        result = MULTI_SPACE_REGEX.replace(first, " ")
        return result.trim(' ', '-', '–', '—', '|')
    }

    fun extractAllArtists(rawArtist: String, rawTitle: String = ""): List<String> {
        val result = linkedSetOf<String>()
        fun addFromRaw(raw: String) {
            var cleaned = normalizeQuotes(raw)
            cleaned = TOPIC_SUFFIX_REGEX.replace(cleaned, "")
            cleaned = VEVO_SUFFIX_REGEX.replace(cleaned, "")
            val parts = ARTIST_SPLIT_REGEX.split(cleaned)
            for (part in parts) {
                val p = MULTI_SPACE_REGEX.replace(part, " ").trim(' ', '-', '–', '—', '|')
                if (p.isNotEmpty() && !p.equals("Unknown Artist", ignoreCase = true)) {
                    result.add(p)
                }
            }
        }

        if (rawArtist.isNotBlank()) {
            addFromRaw(rawArtist)
        }
        val normalizedTitle = normalizeQuotes(rawTitle)
        FEAT_BRACKETS_REGEX.findAll(normalizedTitle).forEach { match ->
            match.groupValues.getOrNull(1)?.let(::addFromRaw)
        }
        FEAT_INLINE_REGEX.find(normalizedTitle)?.groupValues?.getOrNull(1)?.let(::addFromRaw)
        return result.toList()
    }

    private fun normalizeQuotes(input: String): String =
        input
            .replace('\u2018', '\'')
            .replace('\u2019', '\'')
            .replace('\u201C', '"')
            .replace('\u201D', '"')
            .trim()
}

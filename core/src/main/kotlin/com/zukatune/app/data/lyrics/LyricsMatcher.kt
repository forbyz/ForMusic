package com.zukatune.app.data.lyrics

import com.zukatune.app.model.LyricsConfidence
import com.zukatune.app.model.LyricsLine
import com.zukatune.app.model.LyricsResult
import java.text.Normalizer
import kotlin.math.abs

data class LyricsCandidate(
    val trackName: String,
    val artistName: String,
    val albumName: String = "",
    val durationSeconds: Int = 0,
    val syncedLyricsRaw: String? = null,
    val plainLyricsRaw: String? = null,
    val source: String = "",
    val isVideoIdMatch: Boolean = false
)

data class MatchEvaluation(
    val accepted: Boolean,
    val allowSynced: Boolean,
    val confidence: LyricsConfidence,
    val score: Int,
    val syncedLines: List<LyricsLine> = emptyList(),
    val plainText: String = "",
    val rejectionReason: String? = null
)

/**
 * Strict precision gate (`FR-4.2`) for lyrics candidates:
 * 1. Strict Artist Gate (0% wrong-artist lyrics on homonymous song titles)
 * 2. Track Title Sanity Gate
 * 3. Version / BPM Tag Gate (0% studio LRC forced onto Sped-Up/Slowed/Live/Remix)
 * 4. Duration Gate (`|diff| <= 2s` HIGH, `3..5s` MEDIUM, `6s` LOW, `> 6s` forbids Synced)
 * 5. LRC Timestamp Span Sanity (forbids Synced if LRC extends >8s past track or ends <45% for >=10 lines)
 */
object LyricsMatcher {

    private val DIACRITIC_REGEX = Regex("\\p{M}+")
    private val TOPIC_VEVO_REGEX = Regex("""(?i)(?:\s*[-–—]\s*topic\b|\s*vevo\b)""")
    private val NON_ALNUM_REGEX = Regex("""[^\p{L}\p{N}\s]""")
    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")
    private val ARTIST_DELIM_REGEX = Regex(
        """(\s*[,;&/]\s*|\s+(?:and|feat\.?|ft\.?|featuring|with|x|×)\s+)""",
        RegexOption.IGNORE_CASE
    )
    private val CAPTION_NOISE_LINE_REGEX = Regex(
        """^(?:[\(\[]\s*(?:music|upbeat\s*music|soft\s*music|background\s*music|instrumental|applause|laughter|cheering|singing|foreign|audio)\s*[\)\]]|[♪♫•・〜~\-\s]+)$""",
        RegexOption.IGNORE_CASE
    )
    private val UNAVAILABLE_PLACEHOLDER_REGEX = Regex(
        """^(?:lyrics?\s*(?:not\s*available|unavailable)|we\s+do\s+not\s+have\s+the\s+lyrics|instrumental\s*only?)\.?$""",
        RegexOption.IGNORE_CASE
    )
    private val INLINE_WORD_TS_REGEX = Regex("""<\d{1,3}:\d{2}(?:[.:]\d{1,3})?>""")

    private val GENERIC_ARTIST_TOKENS = setOf(
        "dj",
        "music",
        "official",
        "remix",
        "remixes",
        "unknown",
        "unknown artist",
        "various artists"
    )

    private val TEMPO_SENSITIVE_TAGS = setOf(
        VersionTag.SPED_UP,
        VersionTag.SLOWED,
        VersionTag.REMIX,
        VersionTag.LIVE,
        VersionTag.ACOUSTIC,
        VersionTag.COVER,
        VersionTag.EXTENDED_OR_EDIT,
        VersionTag.INSTRUMENTAL
    )

    fun isMeaningfulLyricsContent(text: String): Boolean {
        val lines = text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (lines.isEmpty()) return false

        val joined = lines.joinToString(" ")
        if (UNAVAILABLE_PLACEHOLDER_REGEX.matches(joined)) return false
        if (lines.size == 1 && UNAVAILABLE_PLACEHOLDER_REGEX.matches(lines[0])) return false

        val captionNoiseCount = lines.count { CAPTION_NOISE_LINE_REGEX.matches(it) }
        val meaningfulCount = lines.size - captionNoiseCount
        if (meaningfulCount == 0) return false
        if (captionNoiseCount > 0 && captionNoiseCount.toDouble() / lines.size.toDouble() >= 0.4) {
            return false
        }
        return true
    }

    fun evaluate(query: LyricsQuery, candidate: LyricsCandidate): MatchEvaluation {
        val syncedLines = candidate.syncedLyricsRaw
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let(LrcParser::parse)
            .orEmpty()

        val rawPlainDecoded = candidate.plainLyricsRaw
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let(LrcParser::decodeHtmlEntities)

        val plainText = when {
            rawPlainDecoded == null -> {
                if (syncedLines.isNotEmpty()) LrcParser.toPlainText(syncedLines) else ""
            }
            INLINE_WORD_TS_REGEX.containsMatchIn(rawPlainDecoded) && syncedLines.isNotEmpty() -> {
                LrcParser.toPlainText(syncedLines)
            }
            else -> {
                INLINE_WORD_TS_REGEX.replace(rawPlainDecoded, "").trim()
            }
        }

        if (syncedLines.isEmpty() && plainText.isBlank()) {
            return rejected("Empty lyrics")
        }

        // Gate 0: Non-lyric / YouTube auto-caption noise check
        if (!isMeaningfulLyricsContent(plainText)) {
            return rejected("Non-lyric or auto-caption content")
        }
        if (syncedLines.isNotEmpty() && !isMeaningfulLyricsContent(LrcParser.toPlainText(syncedLines))) {
            return rejected("Non-lyric or auto-caption synced content")
        }

        val queryArtists = query.allArtists
            .ifEmpty { listOfNotNull(query.cleanArtist.takeIf { it.isNotBlank() }) }

        // Gate 1: Strict Artist Gate (always required, even on videoId match)
        if (queryArtists.isEmpty()) {
            return rejected("Missing query artist")
        }
        if (candidate.artistName.isBlank()) {
            return rejected("Missing candidate artist name")
        }
        if (!artistsMatch(queryArtists, candidate.artistName)) {
            return rejected("Artist mismatch: query=$queryArtists vs candidate=${candidate.artistName}")
        }

        // Gate 2: Strict Track Title Sanity Gate (always required, even on videoId match)
        if (candidate.trackName.isBlank()) {
            return rejected("Missing candidate track name")
        }
        if (query.cleanTitle.isBlank()) {
            return rejected("Missing query title")
        }
        if (!titlesMatch(query.cleanTitle, candidate.trackName)) {
            return rejected("Title mismatch: query=${query.cleanTitle} vs candidate=${candidate.trackName}")
        }

        // Gate 3 & 4: Version/BPM + Duration + LRC Self-Consistency Gate
        val queryTags = query.versionTags
        val candTags = LyricsQueryCleaner.extractVersionTags(candidate.trackName)
        if (VersionTag.INSTRUMENTAL in queryTags || VersionTag.INSTRUMENTAL in candTags) {
            return rejected("Instrumental track")
        }

        if (syncedLines.isNotEmpty()) {
            val lastTs = syncedLines.last().timestampMs
            if (candidate.durationSeconds > 0) {
                val candDurMs = candidate.durationSeconds * 1000L
                if (lastTs > candDurMs + 15_000L) {
                    return rejected("Candidate LRC span (${lastTs}ms) exceeds candidate duration (${candDurMs}ms)")
                }
                if (syncedLines.size >= 10 && lastTs < (candDurMs * 0.40).toLong()) {
                    return rejected("Candidate LRC span too short for candidate duration")
                }
            }
            if (candidate.isVideoIdMatch && query.durationSeconds > 0) {
                val queryDurMs = query.durationSeconds * 1000L
                if (lastTs > queryDurMs + 15_000L) {
                    return rejected("VideoId LRC span (${lastTs}ms) exceeds query duration (${queryDurMs}ms)")
                }
                if (syncedLines.size >= 10 && lastTs < (queryDurMs * 0.45).toLong()) {
                    return rejected("VideoId LRC span too short for query duration")
                }
            }
        }

        val hasQueryTempoTag = queryTags.any { it in TEMPO_SENSITIVE_TAGS }
        val hasCandTempoTag = candTags.any { it in TEMPO_SENSITIVE_TAGS }

        val durationKnown = query.durationSeconds > 0 && candidate.durationSeconds > 0
        val diff = if (durationKnown) abs(candidate.durationSeconds - query.durationSeconds) else -1

        if (!hasQueryTempoTag && durationKnown && diff > 25) {
            return rejected("Studio duration mismatch too large: diff=${diff}s")
        }
        if (!candidate.isVideoIdMatch && !hasQueryTempoTag && syncedLines.isNotEmpty() && query.durationSeconds > 0) {
            val queryDurMs = query.durationSeconds * 1000L
            if (syncedLines.last().timestampMs > queryDurMs + 25_000L) {
                return rejected("Studio LRC span far exceeds query duration")
            }
        }

        var allowSynced = syncedLines.isNotEmpty()
        var confidence: LyricsConfidence

        if (!allowSynced) {
            confidence = LyricsConfidence.LOW
        } else if (hasQueryTempoTag) {
            val tagsMatch = candTags.isNotEmpty() && queryTags.all { it in candTags }
            val durationValid = durationKnown && diff <= 3
            val videoIdDurationMatch = candidate.isVideoIdMatch && durationValid
            if (!durationValid || (!tagsMatch && !videoIdDurationMatch)) {
                allowSynced = false
                confidence = LyricsConfidence.LOW
            } else {
                confidence = if (tagsMatch && diff <= 2) LyricsConfidence.HIGH else LyricsConfidence.MEDIUM
            }
        } else {
            // Studio query
            if (hasCandTempoTag) {
                allowSynced = false
                confidence = LyricsConfidence.LOW
            } else if (!durationKnown) {
                confidence = LyricsConfidence.MEDIUM
            } else {
                when {
                    diff <= 2 -> confidence = LyricsConfidence.HIGH
                    diff <= 5 -> confidence = LyricsConfidence.MEDIUM
                    diff == 6 -> confidence = LyricsConfidence.LOW
                    else -> {
                        allowSynced = false
                        confidence = LyricsConfidence.LOW
                    }
                }
            }
        }

        // Gate 5: LRC Timestamp Span Sanity (soft downgrade for borderline mismatches)
        if (allowSynced && query.durationSeconds > 0 && syncedLines.isNotEmpty()) {
            val durationMs = query.durationSeconds * 1000L
            val lastTs = syncedLines.last().timestampMs
            if (lastTs > durationMs + 8_000L) {
                allowSynced = false
                confidence = LyricsConfidence.LOW
            } else if (syncedLines.size >= 10 && lastTs < (durationMs * 0.45).toLong()) {
                allowSynced = false
                confidence = LyricsConfidence.LOW
            }
        }

        if (candidate.isVideoIdMatch &&
            (VersionTag.REMIX in queryTags || VersionTag.COVER in queryTags) &&
            !allowSynced
        ) {
            return rejected("Unverified plain lyrics on remix/cover videoId match")
        }

        if (!allowSynced && plainText.isBlank()) {
            return rejected("Synced rejected and no plain fallback")
        }

        // Compute deterministic ranking score
        var score = 100
        if (allowSynced) {
            score += when (confidence) {
                LyricsConfidence.HIGH -> 100
                LyricsConfidence.MEDIUM -> 65
                LyricsConfidence.LOW -> 35
            }
        }
        if (durationKnown) {
            score -= (diff * 6).coerceAtMost(40)
        }
        if (query.album.isNotBlank() && candidate.albumName.isNotBlank() &&
            normalizeText(query.album) == normalizeText(candidate.albumName)
        ) {
            score += 15
        }
        if (queryTags == candTags) {
            score += 15
        }

        return MatchEvaluation(
            accepted = true,
            allowSynced = allowSynced,
            confidence = confidence,
            score = score,
            syncedLines = if (allowSynced) syncedLines else emptyList(),
            plainText = plainText
        )
    }

    fun toLyricsResult(
        videoId: String,
        candidate: LyricsCandidate,
        eval: MatchEvaluation
    ): LyricsResult? {
        if (!eval.accepted) return null
        val isSynced = eval.allowSynced && eval.syncedLines.isNotEmpty()
        if (!isSynced && eval.plainText.isBlank()) return null
        return LyricsResult(
            videoId = videoId,
            syncedLines = if (isSynced) eval.syncedLines else emptyList(),
            plainText = eval.plainText,
            source = candidate.source,
            isSynced = isSynced,
            confidence = eval.confidence
        )
    }

    fun artistsMatch(queryArtists: List<String>, candidateArtistRaw: String): Boolean {
        val candNormFull = normalizeArtist(candidateArtistRaw)
        if (candNormFull.isBlank() || candNormFull in GENERIC_ARTIST_TOKENS) return false

        val candTokens = splitNormalizedArtists(candidateArtistRaw)
        val queryTokens = queryArtists
            .flatMap { splitNormalizedArtists(it) }
            .distinct()
        if (queryTokens.isEmpty() || candTokens.isEmpty()) return false

        for (q in queryTokens) {
            val qCompact = q.replace(" ", "")
            if (q == candNormFull || qCompact == candNormFull.replace(" ", "")) return true
            for (c in candTokens) {
                val cCompact = c.replace(" ", "")
                if (q == c || qCompact == cCompact) return true
                // Allow safe word-level match for longer artist names (e.g., "The Weeknd" vs "Weeknd")
                if (q.length >= 4 && c.length >= 4) {
                    val qWords = q.split(' ').toSet()
                    val cWords = c.split(' ').toSet()
                    val meaningfulQ = qWords - setOf("the", "and")
                    val meaningfulC = cWords - setOf("the", "and")
                    if (meaningfulQ.isNotEmpty() && meaningfulQ == meaningfulC) return true
                }
            }
        }
        return false
    }

    fun titlesMatch(queryCleanTitle: String, candidateTrackName: String): Boolean {
        val qNorm = normalizeTitle(queryCleanTitle)
        val cNorm = normalizeTitle(LyricsQueryCleaner.cleanTitle(candidateTrackName))
        if (qNorm.isBlank() || cNorm.isBlank()) return false
        if (qNorm == cNorm) return true
        if (qNorm.replace(" ", "") == cNorm.replace(" ", "")) return true

        val qWords = qNorm.split(' ').filter { it.isNotEmpty() }.toSet()
        val cWords = cNorm.split(' ').filter { it.isNotEmpty() }.toSet()
        if (qWords.isEmpty() || cWords.isEmpty()) return false

        if (qWords.size == 1 && cWords.size == 1) {
            val minLen = minOf(qNorm.length, cNorm.length)
            val maxLen = maxOf(qNorm.length, cNorm.length)
            return (cNorm.contains(qNorm) || qNorm.contains(cNorm)) &&
                minLen >= 2 &&
                (minLen.toDouble() / maxLen.toDouble()) >= 0.6
        }

        val intersection = qWords.intersect(cWords).size
        val union = qWords.union(cWords).size
        if (union > 0 && (intersection.toDouble() / union.toDouble()) >= 0.6) {
            return true
        }

        val isSubset = qWords.containsAll(cWords) || cWords.containsAll(qWords)
        if (isSubset) {
            val wordRatio = minOf(qWords.size, cWords.size).toDouble() / maxOf(qWords.size, cWords.size).toDouble()
            val lenRatio = minOf(qNorm.length, cNorm.length).toDouble() / maxOf(qNorm.length, cNorm.length).toDouble()
            if (wordRatio >= 0.5 && lenRatio >= 0.55) {
                return true
            }
        }
        return false
    }

    fun normalizeArtist(raw: String): String {
        val noTopic = TOPIC_VEVO_REGEX.replace(raw, "")
        return normalizeText(noTopic)
    }

    fun normalizeTitle(raw: String): String = normalizeText(raw)

    private fun splitNormalizedArtists(raw: String): List<String> {
        val noTopic = TOPIC_VEVO_REGEX.replace(raw, "")
        val split = ARTIST_DELIM_REGEX.split(noTopic)
            .map { normalizeText(it) }
            .filter { it.isNotEmpty() && it !in GENERIC_ARTIST_TOKENS }
        val full = normalizeText(noTopic)
        return (listOf(full).filter { it.isNotEmpty() && it !in GENERIC_ARTIST_TOKENS } + split).distinct()
    }

    private fun normalizeText(raw: String): String {
        val decomposed = Normalizer.normalize(raw, Normalizer.Form.NFD)
        val noDiacritics = DIACRITIC_REGEX.replace(decomposed, "")
        val ampToAnd = noDiacritics.replace("&", " and ")
        val alnum = NON_ALNUM_REGEX.replace(ampToAnd.lowercase(), " ")
        return MULTI_SPACE_REGEX.replace(alnum, " ").trim()
    }

    private fun rejected(reason: String) = MatchEvaluation(
        accepted = false,
        allowSynced = false,
        confidence = LyricsConfidence.LOW,
        score = Int.MIN_VALUE,
        rejectionReason = reason
    )
}

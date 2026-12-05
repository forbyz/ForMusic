package com.zukatune.app.playback

import com.zukatune.app.data.lyrics.JapaneseRomajiEngine
import com.zukatune.app.data.lyrics.LrcParser
import com.zukatune.app.model.LyricsEnhancement
import com.zukatune.app.model.LyricsResult
import com.zukatune.app.model.Song

data class NotificationLyricsFrame(
    val activeIndex: Int,
    val activeLine: String,
    val romajiLine: String?,
    val songHeader: String,
    val isPaused: Boolean,
    val segmentIndex: Int,
    val segmentCount: Int,
    val nextDelayMs: Long?
)

/**
 * Pure-Kotlin formatter & transition scheduler for minimalist 1-line notification lyrics.
 *
 * - Enabled ONLY for time-synced lyrics (`isSynced && syncedLines.isNotEmpty()`); unsynced plain
 *   lyrics return `null` so notification lyrics stay dismissed.
 * - Applies manual per-song `offsetMs` synchronously with `LyricsScreen`.
 * - Outputs strictly 1 active line (with deterministic 2–3 segment scroll for long lines `> 34` chars
 *   when line duration >= `2.6s`).
 * - Shows Romaji ONLY for lines containing Japanese characters; non-Japanese lines always omit Romaji
 *   and never include Indonesian translations.
 * - On pause (`isPaused = true`), preserves the active line/romaji and returns `nextDelayMs = null` (0 CPU wakeups).
 */
object NotificationLyricsFormatter {

    const val LONG_LINE_CHAR_THRESHOLD = 34
    const val MIN_SCROLL_LINE_DURATION_MS = 2_600L
    private const val MIN_SEGMENT_DISPLAY_MS = 1_300L
    private const val MAX_SCROLL_SEGMENTS = 3
    private const val MIN_DELAY_MS = 250L
    private const val MAX_DELAY_MS = 4_000L

    fun supportsNotification(lyrics: LyricsResult): Boolean =
        lyrics.isSynced && lyrics.syncedLines.isNotEmpty()

    fun format(
        song: Song,
        lyrics: LyricsResult,
        positionMs: Long,
        offsetMs: Long = 0L,
        isPaused: Boolean = false,
        enhancement: LyricsEnhancement? = null
    ): NotificationLyricsFrame? {
        if (!supportsNotification(lyrics)) {
            return null
        }

        val baseHeader = if (song.artist.isBlank()) {
            song.title
        } else {
            "${song.title} — ${song.artist}"
        }
        val songHeader = if (isPaused) "$baseHeader · Dijeda" else baseHeader

        val effectivePosMs = (positionMs + offsetMs).coerceAtLeast(0L)
        val lines = lyrics.syncedLines
        val activeIdx = LrcParser.findActiveLineIndex(lines, effectivePosMs)

        if (activeIdx < 0) {
            val firstText = lines.first().text.trim()
            val preview = if (firstText.isNotEmpty()) "♪ $firstText" else "♪ $baseHeader"
            val romaji = resolveJapaneseRomaji(
                rawLine = firstText,
                lineIndex = 0,
                timestampMs = lines.first().timestampMs,
                enhancement = enhancement
            )
            val nextDelay = if (isPaused) {
                null
            } else {
                (lines.first().timestampMs - effectivePosMs).coerceIn(MIN_DELAY_MS, MAX_DELAY_MS)
            }
            return NotificationLyricsFrame(
                activeIndex = activeIdx,
                activeLine = preview,
                romajiLine = romaji,
                songHeader = songHeader,
                isPaused = isPaused,
                segmentIndex = 0,
                segmentCount = 1,
                nextDelayMs = nextDelay
            )
        }

        val rawLine = lines[activeIdx].text.trim().ifEmpty { "♪" }
        val lineStartMs = lines[activeIdx].timestampMs
        val nextTimestampMs = lines.getOrNull(activeIdx + 1)?.timestampMs
        val lineDurationMs = when {
            nextTimestampMs != null -> (nextTimestampMs - lineStartMs).coerceAtLeast(0L)
            song.durationSeconds > 0 -> (song.durationSeconds * 1000L - lineStartMs).coerceAtLeast(0L)
            else -> 0L
        }

        val fullRomaji = resolveJapaneseRomaji(
            rawLine = rawLine,
            lineIndex = activeIdx,
            timestampMs = lineStartMs,
            enhancement = enhancement
        )

        val canScrollSegments = rawLine.length > LONG_LINE_CHAR_THRESHOLD &&
            lineDurationMs >= MIN_SCROLL_LINE_DURATION_MS

        val segments: List<String> = if (canScrollSegments) {
            val needed = ((rawLine.length + LONG_LINE_CHAR_THRESHOLD - 1) / LONG_LINE_CHAR_THRESHOLD)
                .coerceIn(2, MAX_SCROLL_SEGMENTS)
            val maxByDuration = (lineDurationMs / MIN_SEGMENT_DISPLAY_MS).toInt()
                .coerceIn(1, MAX_SCROLL_SEGMENTS)
            val targetCount = minOf(needed, maxByDuration).coerceAtLeast(1)
            splitIntoScrollSegments(rawLine, targetCount)
        } else {
            listOf(rawLine)
        }

        val segmentCount = segments.size.coerceAtLeast(1)
        val segmentDurationMs = if (segmentCount > 1) (lineDurationMs / segmentCount).coerceAtLeast(1L) else lineDurationMs
        val elapsedInLineMs = (effectivePosMs - lineStartMs).coerceAtLeast(0L)
        val segmentIndex = if (segmentCount > 1) {
            (elapsedInLineMs / segmentDurationMs).toInt().coerceIn(0, segmentCount - 1)
        } else {
            0
        }

        val displayedLine = segments[segmentIndex]
        val displayedRomaji = when {
            fullRomaji == null -> null
            segmentCount > 1 && fullRomaji.length > LONG_LINE_CHAR_THRESHOLD -> {
                val romajiSegments = splitIntoScrollSegments(fullRomaji, segmentCount)
                romajiSegments.getOrElse(segmentIndex) { fullRomaji }
            }
            else -> fullRomaji
        }

        val nextDelay = when {
            isPaused -> null
            segmentIndex < segmentCount - 1 -> {
                val nextSegmentAtMs = lineStartMs + (segmentIndex + 1L) * segmentDurationMs
                (nextSegmentAtMs - effectivePosMs).coerceIn(MIN_DELAY_MS, MAX_DELAY_MS)
            }
            nextTimestampMs != null -> {
                (nextTimestampMs - effectivePosMs).coerceIn(MIN_DELAY_MS, MAX_DELAY_MS)
            }
            else -> MAX_DELAY_MS
        }

        return NotificationLyricsFrame(
            activeIndex = activeIdx,
            activeLine = displayedLine,
            romajiLine = displayedRomaji,
            songHeader = songHeader,
            isPaused = isPaused,
            segmentIndex = segmentIndex,
            segmentCount = segmentCount,
            nextDelayMs = nextDelay
        )
    }

    private fun resolveJapaneseRomaji(
        rawLine: String,
        lineIndex: Int,
        timestampMs: Long,
        enhancement: LyricsEnhancement?
    ): String? {
        if (rawLine.isBlank() || !JapaneseRomajiEngine.containsJapanese(rawLine)) {
            return null
        }

        val enhancedCandidate = enhancement?.lines?.let { enriched ->
            val byIndex = enriched.getOrNull(lineIndex)
                ?.takeIf { it.originalText.trim() == rawLine.trim() }
            val byTimeAndText = if (byIndex != null) null else enriched.firstOrNull {
                it.timestampMs == timestampMs && it.originalText.trim() == rawLine.trim()
            }
            val byText = if (byIndex != null || byTimeAndText != null) null else enriched.firstOrNull {
                it.originalText.trim() == rawLine.trim()
            }
            (byIndex ?: byTimeAndText ?: byText)?.romaji?.trim()
        }

        if (!enhancedCandidate.isNullOrBlank() && !JapaneseRomajiEngine.containsJapanese(enhancedCandidate)) {
            return enhancedCandidate
        }

        val localFallback = JapaneseRomajiEngine.processLine(rawLine).romaji.trim()
        return localFallback.takeIf { it.isNotEmpty() && !JapaneseRomajiEngine.containsJapanese(it) }
    }

    internal fun splitIntoScrollSegments(text: String, targetSegments: Int): List<String> {
        val clean = text.trim()
        if (targetSegments <= 1 || clean.isEmpty()) return listOf(clean)

        val words = clean.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        if (words.size >= targetSegments) {
            val segments = ArrayList<String>(targetSegments)
            var wordCursor = 0
            for (segIdx in 0 until targetSegments) {
                val remainingSegments = targetSegments - segIdx
                if (remainingSegments == 1) {
                    segments.add(words.subList(wordCursor, words.size).joinToString(" "))
                    break
                }

                val remainingChars = words.subList(wordCursor, words.size).sumOf { it.length + 1 }
                val targetChars = (remainingChars / remainingSegments).coerceAtLeast(1)
                val maxEnd = words.size - (remainingSegments - 1)
                val builder = StringBuilder()
                while (wordCursor < maxEnd) {
                    val word = words[wordCursor]
                    val projectedLen = if (builder.isEmpty()) word.length else builder.length + 1 + word.length
                    if (builder.isNotEmpty() && projectedLen > targetChars) {
                        val diffWithout = kotlin.math.abs(targetChars - builder.length)
                        val diffWith = kotlin.math.abs(projectedLen - targetChars)
                        if (diffWithout <= diffWith) break
                    }
                    if (builder.isNotEmpty()) builder.append(' ')
                    builder.append(word)
                    wordCursor++
                    if (builder.length >= targetChars) break
                }
                if (builder.isEmpty() && wordCursor < maxEnd) {
                    builder.append(words[wordCursor++])
                }
                segments.add(builder.toString())
            }
            val nonEmpty = segments.filter { it.isNotEmpty() }
            if (nonEmpty.size >= 2) return nonEmpty
        }

        // Spaceless CJK or single long token fallback: balanced character split
        val len = clean.length
        val result = ArrayList<String>(targetSegments)
        for (i in 0 until targetSegments) {
            val start = (i * len) / targetSegments
            val end = ((i + 1) * len) / targetSegments
            val part = clean.substring(start, end).trim()
            if (part.isNotEmpty()) result.add(part)
        }
        return if (result.isNotEmpty()) result else listOf(clean)
    }

    private val WHITESPACE_REGEX = Regex("\\s+")
}

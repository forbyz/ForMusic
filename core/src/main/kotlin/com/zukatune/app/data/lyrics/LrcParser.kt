package com.zukatune.app.data.lyrics

import com.zukatune.app.model.LyricsLine

/**
 * Lightweight LRC timestamp parser and O(log N) active-line finder.
 * Supports [mm:ss.xx], [mm:ss.xxx], [mm:ss], multi-tag lines, and [offset:ms].
 */
object LrcParser {

    private val TIMESTAMP_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val OFFSET_REGEX = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val META_TAG_REGEX = Regex("""^\[[a-zA-Z]+:.*]$""")

    fun parse(lrcContent: String): List<LyricsLine> {
        if (lrcContent.isBlank()) return emptyList()

        var offsetMs = 0L
        OFFSET_REGEX.find(lrcContent)?.let { match ->
            offsetMs = match.groupValues[1].toLongOrNull() ?: 0L
        }

        val lines = mutableListOf<LyricsLine>()
        for (rawLine in lrcContent.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            val matches = TIMESTAMP_REGEX.findAll(trimmed).toList()
            if (matches.isEmpty()) {
                if (META_TAG_REGEX.matches(trimmed)) continue
                continue
            }

            val text = decodeHtmlEntities(TIMESTAMP_REGEX.replace(trimmed, "").trim())
            // Keep instrumental / blank separator lines only if there's text or as subtle gap
            val displayText = if (text.isEmpty()) "♪" else text

            for (m in matches) {
                val min = m.groupValues[1].toLongOrNull() ?: continue
                val sec = m.groupValues[2].toLongOrNull() ?: continue
                val fracRaw = m.groupValues[3]
                val millis = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                val ts = (min * 60_000L + sec * 1_000L + millis + offsetMs).coerceAtLeast(0L)
                lines.add(LyricsLine(timestampMs = ts, text = displayText))
            }
        }

        return lines.sortedBy { it.timestampMs }
    }

    fun toPlainText(lines: List<LyricsLine>): String =
        lines.joinToString("\n") { it.text }

    fun toLrcString(lines: List<LyricsLine>): String =
        lines.joinToString("\n") { line ->
            val totalSec = line.timestampMs / 1000L
            val min = totalSec / 60L
            val sec = totalSec % 60L
            val centis = (line.timestampMs % 1000L) / 10L
            "[%02d:%02d.%02d] %s".format(min, sec, centis, line.text)
        }

    /**
     * Binary search for the active lyric line index at [positionMs].
     * Returns -1 if playback is before the first timestamp or list is empty.
     */
    fun findActiveLineIndex(lines: List<LyricsLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        if (positionMs < lines[0].timestampMs) return -1

        var low = 0
        var high = lines.lastIndex
        var ans = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timestampMs <= positionMs) {
                ans = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return ans
    }

    fun decodeHtmlEntities(input: String): String {
        if ('&' !in input) return input
        return input
            .replace("&amp;", "&")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&quot;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
    }
}

package com.zukatune.app.data.lyrics

import com.zukatune.app.model.LyricsLine
import com.zukatune.app.model.LyricsResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetEaseRomajiProviderTest {

    private val provider = NetEaseRomajiProvider()

    @Test
    fun `maps Odd Dice NetEase romalrc only when text matches and merges split phrases`() {
        val lrclibLyrics = LyricsResult(
            videoId = "odd_dice_vid",
            syncedLines = listOf(
                LyricsLine(20_470L, "あ 比べる 瞬きもせず"),
                LyricsLine(24_460L, "見比べる 似た雨が降る"),
                LyricsLine(50_970L, "ひたむきに積み上げる指先"),
                LyricsLine(63_950L, "（まだここにある 衝迫）"),
                LyricsLine(65_510L, "そこで泣いていて そこで笑っていて"),
                LyricsLine(71_740L, "そこで始まって そこで終わっている"),
                LyricsLine(78_010L, "僕は振り返る 僕は手を伸ばす"),
                LyricsLine(91_290L, "それでいいと言う"),
                LyricsLine(98_390L, "壊し 崩すことに躊躇いのない"),
                LyricsLine(135_100L, "滲む血も涙も")
            ),
            plainText = "Odd Dice",
            source = "LrcLib",
            isSynced = true
        )

        val netEaseLrc = """
            [00:20.363]あ、比べる
            [00:22.754]瞬きもせず見比べる
            [00:26.767]似た雨が降る
            [00:50.902]ひたむきに積み上げる指先
            [01:03.820]まだここにある
            [01:04.710]衝迫
            [01:05.415]そこで泣いていて
            [01:08.559]そこで笑っていて
            [01:11.664]そこで始まって
            [01:14.797]そこで終わっている
            [01:17.941]僕は振り返る
            [01:21.077]僕は手を伸ばす
            [01:31.240]それでいいと言う
            [01:38.301]壊し、崩すことに躊躇いのない悍ましい何かが来る
            [02:15.126]滲む血も涙も記されない気付かれない
        """.trimIndent()

        val netEaseRoma = """
            [00:20.363]a、ku ra be ru
            [00:22.754]ma ba ta ki mo se zu mi ku ra be ru
            [00:26.767]ni ta a me ga fu ru
            [00:50.902]hi ta mu ki ni tsu mi a ge ru yu bi sa ki
            [01:03.820]ma da ko ko ni a ru
            [01:04.710]sho u ha ku
            [01:05.415]so ko de na i te i te
            [01:08.559]so ko de wa ra tte i te
            [01:11.664]so ko de ha ji ma tte
            [01:14.797]so ko de o wa tte i ru
            [01:17.941]bo ku wa fu ri ka e ru
            [01:21.077]bo ku wa te wo no ba su
            [01:31.240]so re de i i to yu u
            [01:38.301]ko wa shi、ku zu su ko to ni ta me ra i no na i o zo ma shi i na ni ka ga ku ru
            [02:15.126]ni ji mu chi mo na mi da mo shi ru sa re na i ki zu ka re na i
        """.trimIndent()

        val mapped = provider.mapRomaToLyrics(netEaseRoma, lrclibLyrics, rawLrc = netEaseLrc)

        // Mismatched split/merged lines must NOT pollute the map (fall back to Google dt=rm)
        assertNull(mapped[0]) // あ 比べる 瞬きもせず != あ、比べる
        assertNull(mapped[1]) // 見比べる 似た雨が降る != 似た雨が降る
        assertNull(mapped[8]) // 壊し 崩すことに躊躇いのない != merged NetEase line
        assertNull(mapped[9]) // 滲む血も涙も != merged NetEase line

        // Exact 1-line matches must preserve NetEase romaji
        assertEquals("hi ta mu ki ni tsu mi a ge ru yu bi sa ki", mapped[2])
        assertEquals("so re de i i to yu u", mapped[7])

        // Clean 2-line concatenated splits must merge seamlessly
        assertEquals("ma da ko ko ni a ru sho u ha ku", mapped[3])
        assertEquals("so ko de na i te i te so ko de wa ra tte i te", mapped[4])
        assertEquals("so ko de ha ji ma tte so ko de o wa tte i ru", mapped[5])
        assertEquals("bo ku wa fu ri ka e ru bo ku wa te wo no ba su", mapped[6])
    }

    @Test
    fun `legacy fallback without rawLrc rejects unaligned NetEase lines`() {
        val lyrics = LyricsResult(
            videoId = "legacy_vid",
            syncedLines = listOf(
                LyricsLine(20_470L, "あ 比べる 瞬きもせず"),
                LyricsLine(91_290L, "それでいいと言う")
            ),
            plainText = "あ 比べる 瞬きもせず\nそれでいいと言う",
            source = "LrcLib",
            isSynced = true
        )
        val rawRoma = """
            [00:20.363]a、ku ra be ru
            [01:31.240]so re de i i to yu u
        """.trimIndent()

        val mapped = provider.mapRomaToLyrics(rawRoma, lyrics, rawLrc = null)

        assertNull("Truncated NetEase line without rawLrc must be rejected", mapped[0])
        assertEquals("so re de i i to yu u", mapped[1])
    }
}

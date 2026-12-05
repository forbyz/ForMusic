package com.zukatune.app.data.lyrics

import com.zukatune.app.model.KanjiOverride
import com.zukatune.app.model.RomajiLongVowelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JapaneseRomajiEngineTest {

    @Test
    fun `converts kana using Modified Hepburn Digraph, Macron, and Simple rules`() {
        assertEquals("arigatou", JapaneseRomajiEngine.kanaToRomaji("ありがとう", mode = RomajiLongVowelMode.DIGRAPH))
        assertEquals("arigatō", JapaneseRomajiEngine.kanaToRomaji("ありがとう", mode = RomajiLongVowelMode.MACRON))
        assertEquals("arigato", JapaneseRomajiEngine.kanaToRomaji("ありがとう", mode = RomajiLongVowelMode.SIMPLE))

        assertEquals("koohii", JapaneseRomajiEngine.kanaToRomaji("コーヒー", mode = RomajiLongVowelMode.DIGRAPH))
        assertEquals("kōhī", JapaneseRomajiEngine.kanaToRomaji("コーヒー", mode = RomajiLongVowelMode.MACRON))
        assertEquals("kotchi", JapaneseRomajiEngine.kanaToRomaji("こっち", mode = RomajiLongVowelMode.DIGRAPH))
        assertEquals("shin'ai", JapaneseRomajiEngine.kanaToRomaji("しんあい", mode = RomajiLongVowelMode.DIGRAPH))
        assertEquals("kon'ya", JapaneseRomajiEngine.kanaToRomaji("こんや", mode = RomajiLongVowelMode.DIGRAPH))
        assertEquals("wa", JapaneseRomajiEngine.kanaToRomaji("は", isParticle = true, surface = "は"))
        assertEquals("e", JapaneseRomajiEngine.kanaToRomaji("へ", isParticle = true, surface = "へ"))
        assertEquals("o", JapaneseRomajiEngine.kanaToRomaji("を", isParticle = true, surface = "を"))
    }

    @Test
    fun `extracts inline ateji brackets and preserves poetic compound boundaries`() {
        val inline = JapaneseRomajiEngine.processLine("本気(マジ)の宇宙《そら》と時代(とき)")
        val kanjiSegs = inline.rubySegments.filter { it.isKanji }
        assertEquals(3, kanjiSegs.size)
        assertEquals("まじ", kanjiSegs[0].readingHiragana)
        assertEquals("そら", kanjiSegs[1].readingHiragana)
        assertEquals("とき", kanjiSegs[2].readingHiragana)
        assertTrue(kanjiSegs.all { it.isLockedAteji })

        val poetic = JapaneseRomajiEngine.processLine("一人と二人と僕等")
        assertEquals("hitori to futari to bokura", poetic.romaji)

        // Guard 一人 inside 一人称 and 空 inside 空港
        val guard1 = JapaneseRomajiEngine.preParseInlineAteji("一人称")
        assertTrue(guard1.none { it is JapaneseRomajiEngine.PreParsedChunk.Ateji && it.surface == "一人" })

        val guard2 = JapaneseRomajiEngine.preParseInlineAteji("空港へ")
        assertTrue(guard2.none { it is JapaneseRomajiEngine.PreParsedChunk.Ateji && it.surface == "空" })
    }

    @Test
    fun `aligns sung NetEase ateji and Google dt=rm Kanji readings using kana anchors`() {
        // 1. NetEase romalrc sung ateji: 明日 sung as `asu` (instead of dictionary `ashita`) + 嫌 -> `きら`
        val netEaseAligned = JapaneseRomajiEngine.processLine(
            text = "明日を嫌って",
            phoneticRomaji = "a su wo ki ra tte",
            mode = RomajiLongVowelMode.DIGRAPH,
            isNativeSungRomaji = true
        )
        val asuSeg = netEaseAligned.rubySegments.first { it.surface == "明日" }
        val kiraSeg = netEaseAligned.rubySegments.first { it.surface == "嫌" }
        assertEquals("あす", asuSeg.readingHiragana)
        assertEquals("きら", kiraSeg.readingHiragana)
        assertEquals("asu o kiratte", netEaseAligned.romaji)

        // 2. Google dt=rm alignment for unknown stem Kanji (荒らす) alongside poetic overrides (無敵, 笑顔)
        val googleAligned = JapaneseRomajiEngine.processLine(
            text = "無敵の笑顔で荒らすメディア",
            phoneticRomaji = "muteki no egao de arasu media",
            mode = RomajiLongVowelMode.DIGRAPH,
            isNativeSungRomaji = false
        )
        val mutekiSeg = googleAligned.rubySegments.first { it.surface == "無敵" }
        val egaoSeg = googleAligned.rubySegments.first { it.surface == "笑顔" }
        val araSeg = googleAligned.rubySegments.first { it.surface == "荒" }
        assertEquals("むてき", mutekiSeg.readingHiragana)
        assertEquals("えがお", egaoSeg.readingHiragana)
        assertEquals("あ", araSeg.readingHiragana)
        assertEquals("muteki no egao de arasu media", googleAligned.romaji)
    }

    @Test
    fun `user Kanji override takes highest priority over built-in overrides and phonetic aligner`() {
        val overrides = mapOf("世界" to KanjiOverride(readingHiragana = "まち", romaji = "machi"))
        val processed = JapaneseRomajiEngine.processLine(
            text = "世界を照らす",
            phoneticRomaji = "sekai wo terasu",
            userOverrides = overrides,
            mode = RomajiLongVowelMode.DIGRAPH,
            isNativeSungRomaji = true
        )
        val seg = processed.rubySegments.first { it.surface == "世界" }
        assertEquals("まち", seg.readingHiragana)
        assertEquals("machi", seg.romaji)
        assertTrue(seg.isLockedAteji)
        assertTrue(processed.romaji.startsWith("machi"))

        // Okurigana stem splitting check
        val okuri = JapaneseRomajiEngine.splitOkuriganaSegments("愛おしい", "いとおしい")
        assertEquals(2, okuri.size)
        assertEquals("愛", okuri[0].surface)
        assertEquals("いと", okuri[0].readingHiragana)
        assertEquals("おしい", okuri[1].surface)
        assertNull(okuri[1].readingHiragana)
        assertFalse(okuri[1].isKanji)
    }

    @Test
    fun `detects truncated or overflowed phonetic alignment and prefers complete Google dt=rm`() {
        // Odd Dice line 0: NetEase only has first half ("a、ku ra be ru") whereas Google dt=rm is complete
        val line0 = "あ 比べる 瞬きもせず"
        val netEaseTruncated = JapaneseRomajiEngine.processLine(
            text = line0,
            phoneticRomaji = "a、ku ra be ru",
            isNativeSungRomaji = true
        )
        val googleComplete = JapaneseRomajiEngine.processLine(
            text = line0,
            phoneticRomaji = "A kuraberu mabatakimosezu",
            isNativeSungRomaji = false
        )
        assertFalse("Truncated NetEase must not be marked aligned", netEaseTruncated.isPhoneticAligned)
        assertTrue("Unmatched trailing kana must be counted", netEaseTruncated.unmatchedKanaCount > 0)
        assertTrue("Complete Google dt=rm must be aligned", googleComplete.isPhoneticAligned)
        assertTrue(googleComplete.isBetterAlignmentThan(netEaseTruncated))
        assertEquals("a kuraberu mabatakimosezu", googleComplete.romaji)

        // Odd Dice line 18: NetEase merges two lines causing leftover phonetic overflow
        val line18 = "壊し 崩すことに躊躇いのない"
        val netEaseOverflow = JapaneseRomajiEngine.processLine(
            text = line18,
            phoneticRomaji = "ko wa shi、ku zu su ko to ni ta me ra i no na i o zo ma shi i na ni ka ga ku ru",
            isNativeSungRomaji = true
        )
        val googleLine18 = JapaneseRomajiEngine.processLine(
            text = line18,
            phoneticRomaji = "kowashi kuzusu koto ni tamerai no nai",
            isNativeSungRomaji = false
        )
        assertFalse("Overflowed NetEase must not be marked aligned", netEaseOverflow.isPhoneticAligned)
        assertTrue("Overflow leftover chars should exceed threshold", netEaseOverflow.leftoverPhoneticChars > 2)
        assertTrue(googleLine18.isPhoneticAligned)
        assertTrue(googleLine18.isBetterAlignmentThan(netEaseOverflow))
        assertFalse(googleLine18.romaji.contains("ozomashii"))

        // Full-width Japanese parentheses map cleanly to ASCII parentheses
        val parensLine = JapaneseRomajiEngine.processLine(
            text = "（まだここにある 衝迫）",
            phoneticRomaji = "(mada koko ni aru shōhaku)"
        )
        assertTrue(parensLine.isPhoneticAligned)
        assertEquals("(madakokoniaru shouhaku)", parensLine.romaji)
    }
}

package com.zukatune.app.data.lyrics

import com.zukatune.app.model.KanjiOverride
import com.zukatune.app.model.RomajiLongVowelMode
import com.zukatune.app.model.RubySegment

/**
 * Pure-Kotlin 5-layer Japanese Lyric Processor (Opsi A — ported from ytm-better-lyrics):
 * 1. Inline Ateji Pre-Parser (`本気(マジ)`, `宇宙《そら》`, `時代(とき)`)
 * 2. User Kanji Overrides + 106 Poetic Lyric Overrides (longest-first + compound boundary guards)
 * 3. Okurigana Stem Splitting (`愛おしい` -> `愛[いと]` + `おしい`)
 * 4. Kana-Anchored Phonetic Aligner against NetEase `romalrc` / Google `dt=rm`
 * 5. Modified Hepburn Digraph / Macron / Simple Romaji (`ou`, `oo`, `uu`, `n'`, `kotchi`, `wa`/`e`/`o`)
 */
object JapaneseRomajiEngine {

    private val JAPANESE_REGEX = Regex("""[\u3040-\u309F\u30A0-\u30FF\u4E00-\u9FAF\u3400-\u4DBF]""")
    private val KANJI_REGEX = Regex("""[\u4E00-\u9FAF\u3400-\u4DBF々]""")
    private val HIRAGANA_ONLY_REGEX = Regex("""^[\u3040-\u309F]+$""")
    private val PURE_KATAKANA_REGEX = Regex("""^[\u30A0-\u30FFー]+$""")
    private val LATIN_WORD_REGEX = Regex("""[A-Za-z0-9]+(?:['’\-][A-Za-z0-9]+)*""")
    private val KANA_RUN_REGEX = Regex("""[\u3040-\u309F\u30A0-\u30FFー]+""")
    private val KANJI_RUN_REGEX = Regex("""[\u4E00-\u9FAF\u3400-\u4DBF々]+""")
    private val WHITESPACE_ONLY_REGEX = Regex("""^\s+$""")
    private val NON_ALNUM_OR_SPACE_PUNCT = Regex("""^[,!?.:;)\]"”」』、。！？]+$""")
    private val SINGLE_PARTICLES = setOf('を', 'は', 'へ', 'が', 'に', 'と', 'で', 'の', 'も', 'や')

    private fun isHiraganaChar(ch: Char): Boolean = ch in '\u3040'..'\u309F'

    private fun isKatakanaLetter(ch: Char): Boolean =
        ch in '\u30A1'..'\u30FA' || ch in '\u30FD'..'\u30FF'

    // Inline ateji: 漢字(かな), 漢字（かな）, 漢字[かな], 漢字《かな》, 漢字【かな】
    private val ATEJI_INLINE_REGEX = Regex(
        """([\u4E00-\u9FAF\u3400-\u4DBF々]{1,6})(?:\(([\u3040-\u309F\u30A0-\u30FFー]+)\)|（([\u3040-\u309F\u30A0-\u30FFー]+)）|\[([\u3040-\u309F\u30A0-\u30FFー]+)\]|《([\u3040-\u309F\u30A0-\u30FFー]+)》|【([\u3040-\u309F\u30A0-\u30FFー]+)】)"""
    )

    private data class OverrideEntry(
        val surface: String,
        val readingHiragana: String,
        val romaji: String?,
        val isUserOverride: Boolean
    )

    // 106 poetic lyric readings ported from ytm-better-lyrics overrides.json
    val POETIC_OVERRIDES: Map<String, KanjiOverride> = linkedMapOf(
        "時代よ" to KanjiOverride("ときよ", "toki yo"),
        "何時までも" to KanjiOverride("いつまでも", "itsumademo"),
        "何時だって" to KanjiOverride("いつだって", "itsu datte"),
        "如何しようも" to KanjiOverride("どうしようも", "doushiyou mo"),
        "愛おしい" to KanjiOverride("いとおしい", "itooshii"),
        "二人きり" to KanjiOverride("ふたりきり", "futarikiri"),
        "何時か" to KanjiOverride("いつか", "itsuka"),
        "道標" to KanjiOverride("みちしるべ", "michishirube"),
        "言の葉" to KanjiOverride("ことのは", "kotonoha"),
        "陽炎" to KanjiOverride("かげろう", "kagerou"),
        "泡沫" to KanjiOverride("うたかた", "utakata"),
        "蒼穹" to KanjiOverride("そら", "sora"),
        "蒼空" to KanjiOverride("あおぞら", "aozora"),
        "碧空" to KanjiOverride("あおぞら", "aozora"),
        "青空" to KanjiOverride("あおぞら", "aozora"),
        "夜空" to KanjiOverride("よぞら", "yozora"),
        "星空" to KanjiOverride("ほしぞら", "hoshizora"),
        "大空" to KanjiOverride("おおぞら", "oozora"),
        "夕空" to KanjiOverride("ゆうぞら", "yuuzora"),
        "茜空" to KanjiOverride("あかねぞら", "akanezora"),
        "夏空" to KanjiOverride("なつぞら", "natsuzora"),
        "冬空" to KanjiOverride("ふゆぞら", "fuyuzora"),
        "秋空" to KanjiOverride("あきぞら", "akizora"),
        "春空" to KanjiOverride("はるぞら", "haruzora"),
        "晴空" to KanjiOverride("はれぞら", "harezora"),
        "晴れ空" to KanjiOverride("はれぞら", "harezora"),
        "雨音" to KanjiOverride("あまおと", "amaoto"),
        "風音" to KanjiOverride("かざおと", "kazaoto"),
        "足音" to KanjiOverride("あしおと", "ashioto"),
        "音色" to KanjiOverride("ねいろ", "neiro"),
        "面影" to KanjiOverride("おもかげ", "omokage"),
        "行方" to KanjiOverride("ゆくえ", "yukue"),
        "行く先" to KanjiOverride("ゆくさき", "yukusaki"),
        "一人" to KanjiOverride("ひとり", "hitori"),
        "独り" to KanjiOverride("ひとり", "hitori"),
        "二人" to KanjiOverride("ふたり", "futari"),
        "僕等" to KanjiOverride("ぼくら", "bokura"),
        "君等" to KanjiOverride("きみら", "kimira"),
        "我等" to KanjiOverride("われら", "warera"),
        "彼等" to KanjiOverride("かれら", "karera"),
        "私達" to KanjiOverride("わたしたち", "watashitachi"),
        "僕達" to KanjiOverride("ぼくたち", "bokutachi"),
        "君達" to KanjiOverride("きみたち", "kimitachi"),
        "其処" to KanjiOverride("そこ", "soko"),
        "此処" to KanjiOverride("ここ", "koko"),
        "何処" to KanjiOverride("どこ", "doko"),
        "彼処" to KanjiOverride("あそこ", "asoko"),
        "何時" to KanjiOverride("いつ", "itsu"),
        "生命" to KanjiOverride("いのち", "inochi"),
        "身体" to KanjiOverride("からだ", "karada"),
        "永久" to KanjiOverride("とわ", "towa"),
        "永遠" to KanjiOverride("えいえん", "eien"),
        "刹那" to KanjiOverride("せつな", "setsuna"),
        "瞬間" to KanjiOverride("しゅんかん", "shunkan"),
        "明日" to KanjiOverride("あした", "ashita"),
        "今日" to KanjiOverride("きょう", "kyou"),
        "昨日" to KanjiOverride("きのう", "kinou"),
        "大人" to KanjiOverride("おとな", "otona"),
        "運命" to KanjiOverride("うんめい", "unmei"),
        "宿命" to KanjiOverride("しゅくめい", "shukumei"),
        "未来" to KanjiOverride("みらい", "mirai"),
        "世界" to KanjiOverride("せかい", "sekai"),
        "奇跡" to KanjiOverride("きせき", "kiseki"),
        "軌跡" to KanjiOverride("きせき", "kiseki"),
        "鼓動" to KanjiOverride("こどう", "kodou"),
        "勇気" to KanjiOverride("ゆうき", "yuuki"),
        "笑顔" to KanjiOverride("えがお", "egao"),
        "涙" to KanjiOverride("なみだ", "namida"),
        "嘘" to KanjiOverride("うそ", "uso"),
        "秘密" to KanjiOverride("ひみつ", "himitsu"),
        "無敵" to KanjiOverride("むてき", "muteki"),
        "完璧" to KanjiOverride("かんぺき", "kanpeki"),
        "天才" to KanjiOverride("てんさい", "tensai"),
        "彼女" to KanjiOverride("かのじょ", "kanojo"),
        "内緒" to KanjiOverride("ないしょ", "naisho"),
        "一番" to KanjiOverride("いちばん", "ichiban"),
        "言葉" to KanjiOverride("ことば", "kotoba"),
        "居場所" to KanjiOverride("いばしょ", "ibasho"),
        "黄昏" to KanjiOverride("たそがれ", "tasogare"),
        "彼方" to KanjiOverride("かなた", "kanata"),
        "如何" to KanjiOverride("どう", "dou"),
        "魁星" to KanjiOverride("かいせい", "kaisei"),
        "宙" to KanjiOverride("そら", "sora"),
        "空" to KanjiOverride("そら", "sora"),
        "刻" to KanjiOverride("とき", "toki"),
        "時" to KanjiOverride("とき", "toki"),
        "私" to KanjiOverride("わたし", "watashi"),
        "僕" to KanjiOverride("ぼく", "boku"),
        "君" to KanjiOverride("きみ", "kimi"),
        "貴方" to KanjiOverride("あなた", "anata"),
        "光" to KanjiOverride("ひかり", "hikari"),
        "影" to KanjiOverride("かげ", "kage"),
        "風" to KanjiOverride("かぜ", "kaze"),
        "夢" to KanjiOverride("ゆめ", "yume"),
        "心" to KanjiOverride("こころ", "kokoro"),
        "声" to KanjiOverride("こえ", "koe"),
        "翼" to KanjiOverride("つばさ", "tsubasa"),
        "瞳" to KanjiOverride("ひとみ", "hitomi"),
        "絆" to KanjiOverride("きずな", "kizuna"),
        "炎" to KanjiOverride("ほのお", "honoo"),
        "焔" to KanjiOverride("ほむら", "homura"),
        "唄" to KanjiOverride("うた", "uta"),
        "詩" to KanjiOverride("うた", "uta"),
        "碧" to KanjiOverride("あお", "ao"),
        "蒼" to KanjiOverride("あお", "ao")
    )

    private val SORTED_BUILTIN_OVERRIDES: List<OverrideEntry> = POETIC_OVERRIDES.entries
        .sortedByDescending { it.key.length }
        .map { (k, v) -> OverrideEntry(k, v.readingHiragana, v.romaji, isUserOverride = false) }

    private val DIGRAPH_MAP = mapOf(
        "きゃ" to "kya", "きゅ" to "kyu", "きょ" to "kyo",
        "しゃ" to "sha", "しゅ" to "shu", "しょ" to "sho",
        "ちゃ" to "cha", "ちゅ" to "chu", "ちょ" to "cho",
        "にゃ" to "nya", "にゅ" to "nyu", "にょ" to "nyo",
        "ひゃ" to "hya", "ひゅ" to "hyu", "ひょ" to "hyo",
        "みゃ" to "mya", "みゅ" to "myu", "みょ" to "myo",
        "りゃ" to "rya", "りゅ" to "ryu", "りょ" to "ryo",
        "ぎゃ" to "gya", "ぎゅ" to "gyu", "ぎょ" to "gyo",
        "じゃ" to "ja", "じゅ" to "ju", "じょ" to "jo",
        "びゃ" to "bya", "びゅ" to "byu", "びょ" to "byo",
        "ぴゃ" to "pya", "ぴゅ" to "pyu", "ぴょ" to "pyo",
        // Loanword digraphs (post katakana -> hiragana)
        "てぃ" to "ti", "でぃ" to "di",
        "とぅ" to "tu", "どぅ" to "du",
        "てゅ" to "tyu", "でゅ" to "dyu",
        "ふぁ" to "fa", "ふぃ" to "fi", "ふぇ" to "fe", "ふぉ" to "fo", "ふゅ" to "fyu",
        "ゔぁ" to "va", "ゔぃ" to "vi", "ゔぇ" to "ve", "ゔぉ" to "vo", "ゔゅ" to "vyu",
        "うぃ" to "wi", "うぇ" to "we", "うぉ" to "wo",
        "しぇ" to "she", "じぇ" to "je", "ちぇ" to "che",
        "つぁ" to "tsa", "つぃ" to "tsi", "つぇ" to "tse", "つぉ" to "tso",
        "くぁ" to "kwa", "くぃ" to "kwi", "くぇ" to "kwe", "くぉ" to "kwo",
        "ぐぁ" to "gwa"
    )

    private val MONOGRAPH_MAP = mapOf(
        'あ' to "a", 'い' to "i", 'う' to "u", 'え' to "e", 'お' to "o",
        'か' to "ka", 'き' to "ki", 'く' to "ku", 'け' to "ke", 'こ' to "ko",
        'さ' to "sa", 'し' to "shi", 'す' to "su", 'せ' to "se", 'そ' to "so",
        'た' to "ta", 'ち' to "chi", 'つ' to "tsu", 'て' to "te", 'と' to "to",
        'な' to "na", 'に' to "ni", 'ぬ' to "nu", 'ね' to "ne", 'の' to "no",
        'は' to "ha", 'ひ' to "hi", 'ふ' to "fu", 'へ' to "he", 'ほ' to "ho",
        'ま' to "ma", 'み' to "mi", 'む' to "mu", 'め' to "me", 'も' to "mo",
        'や' to "ya", 'ゆ' to "yu", 'よ' to "yo",
        'ら' to "ra", 'り' to "ri", 'る' to "ru", 'れ' to "re", 'ろ' to "ro",
        'わ' to "wa", 'ゐ' to "i", 'ゑ' to "e", 'を' to "o",
        'ん' to "n",
        'が' to "ga", 'ぎ' to "gi", 'ぐ' to "gu", 'げ' to "ge", 'ご' to "go",
        'ざ' to "za", 'じ' to "ji", 'ず' to "zu", 'ぜ' to "ze", 'ぞ' to "zo",
        'だ' to "da", 'ぢ' to "ji", 'づ' to "zu", 'で' to "de", 'ど' to "do",
        'ば' to "ba", 'び' to "bi", 'ぶ' to "bu", 'べ' to "be", 'ぼ' to "bo",
        'ぱ' to "pa", 'ぴ' to "pi", 'ぷ' to "pu", 'ぺ' to "pe", 'ぽ' to "po",
        'ゔ' to "vu",
        'ぁ' to "a", 'ぃ' to "i", 'ぅ' to "u", 'ぇ' to "e", 'ぉ' to "o",
        'ゃ' to "ya", 'ゅ' to "yu", 'ょ' to "yo", 'ゎ' to "wa"
    )

    private val MACRON_VOWELS = mapOf(
        'a' to "ā", 'i' to "ī", 'u' to "ū", 'e' to "ē", 'o' to "ō"
    )

    private val ROMAJI_TO_HIRA_TABLE: List<Pair<String, String>> = listOf(
        "kya" to "きゃ", "kyu" to "きゅ", "kyo" to "きょ",
        "sha" to "しゃ", "shu" to "しゅ", "sho" to "しょ", "shi" to "し",
        "cha" to "ちゃ", "chu" to "ちゅ", "cho" to "ちょ", "chi" to "ち",
        "nya" to "にゃ", "nyu" to "にゅ", "nyo" to "にょ",
        "hya" to "ひゃ", "hyu" to "ひゅ", "hyo" to "ひょ",
        "mya" to "みゃ", "myu" to "みゅ", "myo" to "みょ",
        "rya" to "りゃ", "ryu" to "りゅ", "ryo" to "りょ",
        "gya" to "ぎゃ", "gyu" to "ぎゅ", "gyo" to "ぎょ",
        "bya" to "びゃ", "byu" to "びゅ", "byo" to "びょ",
        "pya" to "ぴゃ", "pyu" to "ぴゅ", "pyo" to "ぴょ",
        "she" to "しぇ", "che" to "ちぇ", "tsa" to "つぁ", "tsi" to "つぃ",
        "tsu" to "つ", "dzu" to "づ", "dji" to "ぢ",
        "ja" to "じゃ", "ju" to "じゅ", "jo" to "じょ", "je" to "じぇ", "ji" to "じ",
        "fa" to "ふぁ", "fi" to "ふぃ", "fe" to "ふぇ", "fo" to "ふぉ", "fu" to "ふ",
        "ti" to "てぃ", "di" to "でぃ", "wi" to "うぃ", "we" to "うぇ",
        "va" to "ゔぁ", "vi" to "ゔぃ", "ve" to "ゔぇ", "vo" to "ゔぉ", "vu" to "ゔ",
        "ka" to "か", "ki" to "き", "ku" to "く", "ke" to "け", "ko" to "こ",
        "sa" to "さ", "si" to "し", "su" to "す", "se" to "せ", "so" to "そ",
        "ta" to "た", "tu" to "つ", "te" to "て", "to" to "と",
        "na" to "な", "ni" to "に", "nu" to "ぬ", "ne" to "ね", "no" to "の",
        "ha" to "は", "hi" to "ひ", "hu" to "ふ", "he" to "へ", "ho" to "ほ",
        "ma" to "ま", "mi" to "み", "mu" to "む", "me" to "め", "mo" to "も",
        "ya" to "や", "yu" to "ゆ", "yo" to "よ",
        "ra" to "ら", "ri" to "り", "ru" to "る", "re" to "れ", "ro" to "ろ",
        "wa" to "わ", "wo" to "を", "nn" to "ん", "n'" to "ん",
        "ga" to "が", "gi" to "ぎ", "gu" to "ぐ", "ge" to "げ", "go" to "ご",
        "za" to "ざ", "zi" to "じ", "zu" to "ず", "ze" to "ぜ", "zo" to "ぞ",
        "da" to "だ", "du" to "づ", "de" to "で", "do" to "ど",
        "ba" to "ば", "bi" to "び", "bu" to "ぶ", "be" to "べ", "bo" to "ぼ",
        "pa" to "ぱ", "pi" to "ぴ", "pu" to "ぷ", "pe" to "ぺ", "po" to "ぽ",
        "a" to "あ", "i" to "い", "u" to "う", "e" to "え", "o" to "お"
    )

    private val PUNCT_ROMAJI_MAP = mapOf(
        '。' to "", '、' to ", ", '！' to "!", '？' to "?",
        '「' to "\"", '」' to "\"", '『' to "\"", '』' to "\"", '・' to " ",
        '（' to "(", '）' to ")"
    )

    fun containsJapanese(text: String): Boolean = JAPANESE_REGEX.containsMatchIn(text)
    fun containsKanji(text: String): Boolean = KANJI_REGEX.containsMatchIn(text)
    fun isPureKatakana(text: String): Boolean = PURE_KATAKANA_REGEX.matches(text)
    private fun isKanjiChar(ch: Char?): Boolean = ch != null && KANJI_REGEX.containsMatchIn(ch.toString())

    fun katakanaToHiragana(input: String): String {
        if (input.isEmpty()) return ""
        val sb = StringBuilder(input.length)
        for (ch in input) {
            val code = ch.code
            if (code in 0x30A1..0x30F6) {
                sb.append((code - 0x60).toChar())
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun kanaToRomaji(
        rawKana: String,
        isParticle: Boolean = false,
        surface: String = "",
        mode: RomajiLongVowelMode = RomajiLongVowelMode.DIGRAPH
    ): String {
        if (rawKana.isEmpty()) return ""
        val hira = katakanaToHiragana(rawKana)

        if (isParticle) {
            if (surface == "は" || hira == "は") return "wa"
            if (surface == "へ" || hira == "へ") return "e"
            if (surface == "を" || hira == "を") return "o"
        }

        val sb = StringBuilder()
        var i = 0
        var pendingSokuon = false

        fun peekNextRomaji(fromIndex: Int): String {
            if (fromIndex >= hira.length) return ""
            if (fromIndex + 2 <= hira.length) {
                DIGRAPH_MAP[hira.substring(fromIndex, fromIndex + 2)]?.let { return it }
            }
            return MONOGRAPH_MAP[hira[fromIndex]] ?: ""
        }

        while (i < hira.length) {
            val ch = hira[i]
            if (ch == 'っ') {
                pendingSokuon = true
                i++
                continue
            }

            if (ch == 'ー') {
                if (sb.isNotEmpty()) {
                    val lastChar = sb[sb.length - 1].lowercaseChar()
                    if (lastChar in "aiueo") {
                        when (mode) {
                            RomajiLongVowelMode.DIGRAPH -> sb.append(lastChar)
                            RomajiLongVowelMode.MACRON -> {
                                sb.setLength(sb.length - 1)
                                sb.append(MACRON_VOWELS[lastChar] ?: lastChar.toString())
                            }
                            RomajiLongVowelMode.SIMPLE -> Unit
                        }
                    }
                }
                i++
                continue
            }

            if (ch == 'ん') {
                val nextFirst = peekNextRomaji(i + 1).firstOrNull()
                if (nextFirst != null && nextFirst in "aiueoy") {
                    sb.append("n'")
                } else {
                    sb.append('n')
                }
                pendingSokuon = false
                i++
                continue
            }

            var syllable = ""
            var step = 1
            if (i + 2 <= hira.length) {
                val pair = hira.substring(i, i + 2)
                val mapped = DIGRAPH_MAP[pair]
                if (mapped != null) {
                    syllable = mapped
                    step = 2
                }
            }
            if (syllable.isEmpty()) {
                val mapped = MONOGRAPH_MAP[ch]
                if (mapped != null) {
                    syllable = mapped
                    step = 1
                } else {
                    sb.append(PUNCT_ROMAJI_MAP[ch] ?: ch.toString())
                    pendingSokuon = false
                    i++
                    continue
                }
            }

            if (pendingSokuon && syllable.isNotEmpty()) {
                syllable = if (syllable.startsWith("ch")) {
                    "t$syllable"
                } else {
                    val c = syllable[0]
                    if (c !in "aiueo") "$c$syllable" else syllable
                }
                pendingSokuon = false
            }

            sb.append(syllable)
            i += step
        }

        if (pendingSokuon) {
            sb.append('\'')
        }

        var result = sb.toString()
        when (mode) {
            RomajiLongVowelMode.DIGRAPH -> Unit
            RomajiLongVowelMode.MACRON -> {
                result = result
                    .replace("aa", "ā")
                    .replace("ii", "ī")
                    .replace("uu", "ū")
                    .replace("ee", "ē")
                    .replace("oo", "ō")
                    .replace("ou", "ō")
            }
            RomajiLongVowelMode.SIMPLE -> {
                result = result
                    .replace("aa", "a")
                    .replace("ii", "i")
                    .replace("uu", "u")
                    .replace("ee", "e")
                    .replace("oo", "o")
                    .replace("ou", "o")
            }
        }
        return result
    }

    fun romajiToHiragana(romajiInput: String): String {
        if (romajiInput.isBlank()) return ""
        val cleaned = romajiInput
            .lowercase()
            .replace("ā", "aa")
            .replace("ī", "ii")
            .replace("ū", "uu")
            .replace("ē", "ee")
            .replace("ō", "ou")

        val words = cleaned.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val out = StringBuilder()

        for (word in words) {
            var i = 0
            while (i < word.length) {
                val ch = word[i]
                if (ch !in 'a'..'z' && ch != '\'') {
                    i++
                    continue
                }
                val next = word.getOrNull(i + 1)
                if (next != null &&
                    ch in "bcdfghjklmpqrstvwxyz" &&
                    ch != 'n' &&
                    (ch == next || (ch == 't' && i + 2 < word.length && word[i + 1] == 'c' && word[i + 2] == 'h'))
                ) {
                    out.append('っ')
                    i++
                    continue
                }

                var matched = false
                for ((rom, hira) in ROMAJI_TO_HIRA_TABLE) {
                    if (word.startsWith(rom, i)) {
                        out.append(hira)
                        i += rom.length
                        matched = true
                        break
                    }
                }
                if (matched) continue

                if (ch == 'n') {
                    out.append('ん')
                    i++
                    continue
                }
                i++
            }
        }
        return out.toString()
    }

    sealed interface PreParsedChunk {
        data class Plain(val surface: String) : PreParsedChunk
        data class Ateji(
            val surface: String,
            val readingHiragana: String,
            val romajiOverride: String?,
            val isUserOrInlineLocked: Boolean
        ) : PreParsedChunk
    }

    fun preParseInlineAteji(
        text: String,
        userOverrides: Map<String, KanjiOverride> = emptyMap()
    ): List<PreParsedChunk> {
        if (text.isEmpty()) return emptyList()

        val step1 = mutableListOf<PreParsedChunk>()
        var lastIndex = 0
        for (match in ATEJI_INLINE_REGEX.findAll(text)) {
            if (match.range.first > lastIndex) {
                step1.add(PreParsedChunk.Plain(text.substring(lastIndex, match.range.first)))
            }
            val surface = match.groupValues[1]
            val rawKana = (2..6).firstNotNullOfOrNull { idx -> match.groupValues[idx].takeIf { it.isNotEmpty() } }.orEmpty()
            step1.add(
                PreParsedChunk.Ateji(
                    surface = surface,
                    readingHiragana = katakanaToHiragana(rawKana),
                    romajiOverride = null,
                    isUserOrInlineLocked = true
                )
            )
            lastIndex = match.range.last + 1
        }
        if (lastIndex < text.length) {
            step1.add(PreParsedChunk.Plain(text.substring(lastIndex)))
        }

        val sortedUser = userOverrides.entries
            .sortedByDescending { it.key.length }
            .map { (k, v) -> OverrideEntry(k, katakanaToHiragana(v.readingHiragana), v.romaji, isUserOverride = true) }
        val dictionary = sortedUser + SORTED_BUILTIN_OVERRIDES

        val finalChunks = mutableListOf<PreParsedChunk>()
        for (chunk in step1) {
            when (chunk) {
                is PreParsedChunk.Ateji -> finalChunks.add(chunk)
                is PreParsedChunk.Plain -> {
                    finalChunks.addAll(splitByDictionary(chunk.surface, dictionary))
                }
            }
        }
        return finalChunks
    }

    private fun splitByDictionary(
        plainText: String,
        dictionary: List<OverrideEntry>
    ): List<PreParsedChunk> {
        if (plainText.isEmpty() || dictionary.isEmpty()) return listOf(PreParsedChunk.Plain(plainText))

        val out = mutableListOf<PreParsedChunk>()
        var i = 0
        var plainStart = 0

        while (i < plainText.length) {
            var matched: OverrideEntry? = null
            for (entry in dictionary) {
                if (plainText.startsWith(entry.surface, i)) {
                    // Guard 一人 / 二人 inside 一人称
                    if ((entry.surface == "一人" || entry.surface == "二人") &&
                        plainText.getOrNull(i + entry.surface.length) == '称'
                    ) {
                        continue
                    }
                    // Guard single-Kanji built-in overrides from splitting unknown multi-Kanji compounds (e.g. 空 inside 空港)
                    if (!entry.isUserOverride && entry.surface.length == 1) {
                        val prevCh = plainText.getOrNull(i - 1)
                        val nextCh = plainText.getOrNull(i + 1)
                        if (isKanjiChar(prevCh) || isKanjiChar(nextCh)) {
                            continue
                        }
                    }
                    matched = entry
                    break
                }
            }

            if (matched != null) {
                if (i > plainStart) {
                    out.add(PreParsedChunk.Plain(plainText.substring(plainStart, i)))
                }
                out.add(
                    PreParsedChunk.Ateji(
                        surface = matched.surface,
                        readingHiragana = matched.readingHiragana,
                        romajiOverride = matched.romaji,
                        isUserOrInlineLocked = matched.isUserOverride
                    )
                )
                i += matched.surface.length
                plainStart = i
            } else {
                i++
            }
        }

        if (plainStart < plainText.length) {
            out.add(PreParsedChunk.Plain(plainText.substring(plainStart)))
        }
        return out
    }

    fun splitOkuriganaSegments(
        surface: String,
        readingHiragana: String,
        mode: RomajiLongVowelMode = RomajiLongVowelMode.DIGRAPH,
        isLockedAteji: Boolean = false
    ): List<RubySegment> {
        if (!containsKanji(surface)) {
            return listOf(
                RubySegment(
                    surface = surface,
                    romaji = kanaToRomaji(readingHiragana.ifEmpty { surface }, surface = surface, mode = mode),
                    isKanji = false,
                    isLockedAteji = isLockedAteji
                )
            )
        }

        var leadLen = 0
        while (leadLen < surface.length &&
            leadLen < readingHiragana.length &&
            surface[leadLen] == readingHiragana[leadLen] &&
            HIRAGANA_ONLY_REGEX.matches(surface[leadLen].toString())
        ) {
            leadLen++
        }

        var trailLen = 0
        while (trailLen < surface.length - leadLen &&
            trailLen < readingHiragana.length - leadLen &&
            surface[surface.length - 1 - trailLen] == readingHiragana[readingHiragana.length - 1 - trailLen] &&
            HIRAGANA_ONLY_REGEX.matches(surface[surface.length - 1 - trailLen].toString())
        ) {
            trailLen++
        }

        val segments = mutableListOf<RubySegment>()
        if (leadLen > 0) {
            val leadSurf = surface.substring(0, leadLen)
            segments.add(
                RubySegment(
                    surface = leadSurf,
                    romaji = kanaToRomaji(leadSurf, surface = leadSurf, mode = mode),
                    isKanji = false,
                    isLockedAteji = isLockedAteji
                )
            )
        }

        val stemSurf = surface.substring(leadLen, surface.length - trailLen)
        val stemRead = readingHiragana.substring(leadLen, readingHiragana.length - trailLen)
        if (stemSurf.isNotEmpty()) {
            val stemHasKanji = containsKanji(stemSurf)
            segments.add(
                RubySegment(
                    surface = stemSurf,
                    readingHiragana = if (stemHasKanji && stemRead.isNotEmpty()) stemRead else null,
                    romaji = kanaToRomaji(stemRead.ifEmpty { stemSurf }, surface = stemSurf, mode = mode),
                    isKanji = stemHasKanji,
                    isLockedAteji = isLockedAteji
                )
            )
        }

        if (trailLen > 0) {
            val trailSurf = surface.substring(surface.length - trailLen)
            segments.add(
                RubySegment(
                    surface = trailSurf,
                    romaji = kanaToRomaji(trailSurf, surface = trailSurf, mode = mode),
                    isKanji = false,
                    isLockedAteji = isLockedAteji
                )
            )
        }

        return segments
    }

    private data class DraftToken(
        var segment: RubySegment,
        val startsNewWord: Boolean,
        val isWhitespace: Boolean = false,
        val isLatinOrPunct: Boolean = false,
        val isBuiltInOverridable: Boolean = false,
        val isParticleGuess: Boolean = false
    )

    private data class AlignmentMetrics(
        val unmatchedKanaCount: Int = 0,
        val leftoverPhoneticChars: Int = 0
    )

    data class ProcessedJapaneseLine(
        val rubySegments: List<RubySegment>,
        val romaji: String,
        val unresolvedKanjiCount: Int = 0,
        val unmatchedKanaCount: Int = 0,
        val leftoverPhoneticChars: Int = 0
    ) {
        val isPhoneticAligned: Boolean
            get() = unresolvedKanjiCount == 0 && unmatchedKanaCount == 0 && leftoverPhoneticChars <= 2

        fun isBetterAlignmentThan(other: ProcessedJapaneseLine): Boolean {
            val thisOverflow = leftoverPhoneticChars > 2
            val otherOverflow = other.leftoverPhoneticChars > 2
            if (thisOverflow != otherOverflow) return !thisOverflow
            if (unmatchedKanaCount != other.unmatchedKanaCount) return unmatchedKanaCount < other.unmatchedKanaCount
            if (unresolvedKanjiCount != other.unresolvedKanjiCount) return unresolvedKanjiCount < other.unresolvedKanjiCount
            return leftoverPhoneticChars < other.leftoverPhoneticChars
        }
    }

    fun processLine(
        text: String,
        phoneticRomaji: String? = null,
        userOverrides: Map<String, KanjiOverride> = emptyMap(),
        mode: RomajiLongVowelMode = RomajiLongVowelMode.DIGRAPH,
        isNativeSungRomaji: Boolean = false
    ): ProcessedJapaneseLine {
        if (text.isBlank()) return ProcessedJapaneseLine(emptyList(), "")

        val preChunks = preParseInlineAteji(text, userOverrides)
        val drafts = mutableListOf<DraftToken>()

        for (chunk in preChunks) {
            when (chunk) {
                is PreParsedChunk.Ateji -> {
                    val splitSegs = splitOkuriganaSegments(
                        surface = chunk.surface,
                        readingHiragana = chunk.readingHiragana,
                        mode = mode,
                        isLockedAteji = chunk.isUserOrInlineLocked
                    )
                    splitSegs.forEachIndexed { idx, seg ->
                        val finalSeg = if (idx == 0 && splitSegs.size == 1 && mode == RomajiLongVowelMode.DIGRAPH && !chunk.romajiOverride.isNullOrBlank()) {
                            seg.copy(romaji = chunk.romajiOverride)
                        } else {
                            seg
                        }
                        drafts.add(
                            DraftToken(
                                segment = finalSeg,
                                startsNewWord = idx == 0,
                                isBuiltInOverridable = !chunk.isUserOrInlineLocked
                            )
                        )
                    }
                }
                is PreParsedChunk.Plain -> {
                    tokenizePlainChunk(chunk.surface, drafts, mode)
                }
            }
        }

        // Phonetic alignment against NetEase romalrc or Google dt=rm
        val cleanPhonetic = phoneticRomaji?.trim().orEmpty()
        val metrics = if (cleanPhonetic.isNotEmpty()) {
            alignDraftsWithPhoneticRomaji(
                drafts = drafts,
                phoneticRomaji = cleanPhonetic,
                mode = mode,
                allowOverrideBuiltIn = isNativeSungRomaji
            )
        } else {
            AlignmentMetrics()
        }

        val finalSegments = drafts.map { it.segment }
        val builtRomaji = buildRomajiFromDrafts(drafts)
        val unresolvedKanjiCount = finalSegments.count { it.isKanji && it.readingHiragana.isNullOrBlank() }
        val hasUnresolvedKanji = unresolvedKanjiCount > 0

        val finalRomaji = when {
            !hasUnresolvedKanji && builtRomaji.isNotBlank() -> builtRomaji
            cleanPhonetic.isNotEmpty() -> formatPhoneticFallback(cleanPhonetic, mode)
            else -> builtRomaji
        }

        return ProcessedJapaneseLine(
            rubySegments = finalSegments,
            romaji = finalRomaji,
            unresolvedKanjiCount = unresolvedKanjiCount,
            unmatchedKanaCount = metrics.unmatchedKanaCount,
            leftoverPhoneticChars = metrics.leftoverPhoneticChars
        )
    }

    private fun tokenizePlainChunk(
        surface: String,
        out: MutableList<DraftToken>,
        mode: RomajiLongVowelMode
    ) {
        if (surface.isEmpty()) return
        var i = 0
        while (i < surface.length) {
            val ch = surface[i]
            when {
                ch.isWhitespace() -> {
                    val start = i
                    while (i < surface.length && surface[i].isWhitespace()) i++
                    val ws = surface.substring(start, i)
                    out.add(
                        DraftToken(
                            segment = RubySegment(surface = ws, romaji = " ", isKanji = false),
                            startsNewWord = false,
                            isWhitespace = true
                        )
                    )
                }
                isKanjiChar(ch) -> {
                    val m = KANJI_RUN_REGEX.matchAt(surface, i)
                    val word = m?.value ?: ch.toString()
                    out.add(
                        DraftToken(
                            segment = RubySegment(surface = word, readingHiragana = null, romaji = "", isKanji = true),
                            startsNewWord = true
                        )
                    )
                    i += word.length
                }
                KANA_RUN_REGEX.containsMatchIn(ch.toString()) -> {
                    val m = KANA_RUN_REGEX.matchAt(surface, i)
                    val kanaRun = m?.value ?: ch.toString()
                    val lastDraft = out.lastOrNull()
                    splitKanaParticlesAndPush(
                        kanaRun = kanaRun,
                        out = out,
                        mode = mode,
                        prevWasKanjiOrAteji = lastDraft?.segment?.isKanji == true,
                        prevWasNounOverride = lastDraft != null && (lastDraft.isBuiltInOverridable || lastDraft.segment.isLockedAteji)
                    )
                    i += kanaRun.length
                }
                else -> {
                    val latinMatch = LATIN_WORD_REGEX.matchAt(surface, i)
                    if (latinMatch != null) {
                        val word = latinMatch.value
                        out.add(
                            DraftToken(
                                segment = RubySegment(surface = word, romaji = word, isKanji = false),
                                startsNewWord = true,
                                isLatinOrPunct = true
                            )
                        )
                        i += word.length
                    } else {
                        val punct = ch.toString()
                        val rom = PUNCT_ROMAJI_MAP[ch] ?: punct
                        out.add(
                            DraftToken(
                                segment = RubySegment(surface = punct, romaji = rom, isKanji = false),
                                startsNewWord = false,
                                isLatinOrPunct = true
                            )
                        )
                        i++
                    }
                }
            }
        }
    }

    private fun splitKanaParticlesAndPush(
        kanaRun: String,
        out: MutableList<DraftToken>,
        mode: RomajiLongVowelMode,
        prevWasKanjiOrAteji: Boolean,
        prevWasNounOverride: Boolean = false
    ) {
        // Split cleanly at unambiguous `を` particle, hiragana <-> katakana transitions,
        // and post-Kanji/post-Katakana particles (は, へ, が, に, と, で, の, も, や)
        var cursor = 0
        var prevSliceWasKatakana = false
        while (cursor < kanaRun.length) {
            val woIdx = kanaRun.indexOf('を', cursor)
            var sliceEnd = if (woIdx == cursor) cursor + 1 else if (woIdx > cursor) woIdx else kanaRun.length

            val startChar = kanaRun[cursor]
            val cursorIsHira = isHiraganaChar(startChar)
            val cursorIsKata = isKatakanaLetter(startChar)

            if (sliceEnd > cursor + 1 && (cursorIsHira || cursorIsKata)) {
                for (scanIdx in (cursor + 1) until sliceEnd) {
                    val scanChar = kanaRun[scanIdx]
                    if ((cursorIsHira && isKatakanaLetter(scanChar)) ||
                        (cursorIsKata && isHiraganaChar(scanChar))
                    ) {
                        sliceEnd = scanIdx
                        break
                    }
                }
            }

            val piece = kanaRun.substring(cursor, sliceEnd)
            val canCheckLeadingParticle = (cursor == 0 && prevWasKanjiOrAteji) || prevSliceWasKatakana
            val startsKataBoundary = cursorIsKata && (
                (cursor > 0 && !prevSliceWasKatakana) ||
                    (cursor == 0 && prevWasKanjiOrAteji)
                )

            val isLeadingParticle = canCheckLeadingParticle && !cursorIsKata && piece.isNotEmpty() && (
                (piece.length == 1 && piece[0] in SINGLE_PARTICLES) ||
                    piece[0] == 'は' ||
                    piece[0] == 'へ' ||
                    piece[0] == 'の' ||
                    (prevWasNounOverride && piece[0] in SINGLE_PARTICLES)
                )

            if (piece == "を") {
                out.add(
                    DraftToken(
                        segment = RubySegment(surface = "を", romaji = "o", isKanji = false),
                        startsNewWord = true,
                        isParticleGuess = true
                    )
                )
            } else if (isLeadingParticle) {
                val pChar = piece[0].toString()
                out.add(
                    DraftToken(
                        segment = RubySegment(
                            surface = pChar,
                            romaji = kanaToRomaji(pChar, isParticle = true, surface = pChar, mode = mode),
                            isKanji = false
                        ),
                        startsNewWord = true,
                        isParticleGuess = true
                    )
                )
                val rest = piece.substring(1)
                if (rest.isNotEmpty()) {
                    out.add(
                        DraftToken(
                            segment = RubySegment(
                                surface = rest,
                                romaji = kanaToRomaji(rest, surface = rest, mode = mode),
                                isKanji = false
                            ),
                            startsNewWord = true
                        )
                    )
                }
            } else {
                out.add(
                    DraftToken(
                        segment = RubySegment(
                            surface = piece,
                            romaji = kanaToRomaji(piece, surface = piece, mode = mode),
                            isKanji = false
                        ),
                        startsNewWord = startsKataBoundary
                    )
                )
            }
            prevSliceWasKatakana = cursorIsKata
            cursor = sliceEnd
        }
    }

    private fun alignDraftsWithPhoneticRomaji(
        drafts: MutableList<DraftToken>,
        phoneticRomaji: String,
        mode: RomajiLongVowelMode,
        allowOverrideBuiltIn: Boolean
    ): AlignmentMetrics {
        val targetHira = normalizeForMatching(romajiToHiragana(phoneticRomaji))
        if (targetHira.isEmpty() || drafts.isEmpty()) return AlignmentMetrics()

        var tCursor = 0
        var unmatchedKanaCount = 0

        for (i in drafts.indices) {
            val token = drafts[i]
            val seg = token.segment
            if (token.isWhitespace) continue

            if (token.isLatinOrPunct) {
                if (LATIN_WORD_REGEX.matches(seg.surface)) {
                    val latinHira = normalizeForMatching(romajiToHiragana(seg.surface))
                    if (latinHira.isNotEmpty()) {
                        val found = findMatchAhead(targetHira, tCursor, latinHira, maxOffset = 4)
                        if (found >= 0) {
                            tCursor = found + latinHira.length
                        }
                    }
                }
                continue
            }

            if (!seg.isKanji) {
                val kanaHira = normalizeForMatching(seg.readingHiragana ?: seg.surface)
                if (kanaHira.isEmpty()) continue
                val found = findMatchAhead(targetHira, tCursor, kanaHira, maxOffset = 5)
                if (found >= 0) {
                    // Check exact particle sound in targetHira (`は` <-> `わ`, `へ` <-> `え`, `を` <-> `お`)
                    if (seg.surface == "は" || seg.surface == "へ") {
                        val matchedChar = targetHira.getOrNull(found)
                        if (seg.surface == "は" && matchedChar == 'わ') {
                            token.segment = seg.copy(romaji = "wa")
                        } else if (seg.surface == "は" && matchedChar == 'は') {
                            token.segment = seg.copy(romaji = "ha")
                        } else if (seg.surface == "へ" && matchedChar == 'え') {
                            token.segment = seg.copy(romaji = "e")
                        } else if (seg.surface == "へ" && matchedChar == 'へ') {
                            token.segment = seg.copy(romaji = "he")
                        }
                    }
                    tCursor = found + kanaHira.length
                } else {
                    unmatchedKanaCount++
                }
                continue
            }

            // Kanji segment (either unknown `readingHiragana == null`, built-in overridable, or locked)
            val currentReading = normalizeForMatching(seg.readingHiragana.orEmpty())
            if (seg.isLockedAteji && currentReading.isNotEmpty()) {
                val found = findMatchAhead(targetHira, tCursor, currentReading, maxOffset = 3)
                if (found >= 0) {
                    tCursor = found + currentReading.length
                } else {
                    tCursor = (tCursor + currentReading.length).coerceAtMost(targetHira.length)
                }
                continue
            }

            // Find next non-Kanji anchor (either pure Kana or Latin word converted to hira)
            var nextAnchorIdx = -1
            var nextAnchorHira = ""
            for (j in (i + 1) until drafts.size) {
                val cand = drafts[j]
                if (cand.isWhitespace) continue
                if (!cand.segment.isKanji) {
                    val h = if (cand.isLatinOrPunct) {
                        if (LATIN_WORD_REGEX.matches(cand.segment.surface)) {
                            normalizeForMatching(romajiToHiragana(cand.segment.surface))
                        } else ""
                    } else {
                        normalizeForMatching(cand.segment.readingHiragana ?: cand.segment.surface)
                    }
                    if (h.isNotEmpty()) {
                        nextAnchorIdx = j
                        nextAnchorHira = h
                        break
                    }
                } else if (cand.segment.isLockedAteji && !cand.segment.readingHiragana.isNullOrBlank()) {
                    nextAnchorIdx = j
                    nextAnchorHira = normalizeForMatching(cand.segment.readingHiragana!!)
                    break
                } else {
                    // Two consecutive unresolved Kanji tokens without a non-Kanji anchor between them
                    break
                }
            }

            // Check if existing built-in reading already matches targetHira + nextAnchor
            if (currentReading.isNotEmpty()) {
                val defaultEnd = tCursor + currentReading.length
                val defaultMatches = defaultEnd <= targetHira.length &&
                    hiraAnchorMatches(currentReading, targetHira.substring(tCursor, defaultEnd))
                if (defaultMatches && nextAnchorHira.isNotEmpty()) {
                    val anchorEnd = defaultEnd + nextAnchorHira.length
                    if (anchorEnd <= targetHira.length &&
                        hiraAnchorMatches(nextAnchorHira, targetHira.substring(defaultEnd, anchorEnd))
                    ) {
                        tCursor = defaultEnd
                        continue
                    }
                } else if (defaultMatches && nextAnchorIdx == -1 && i == drafts.lastIndex) {
                    tCursor = defaultEnd
                    continue
                }
                if (!allowOverrideBuiltIn && !seg.readingHiragana.isNullOrBlank()) {
                    // Built-in poetic override kept when phonetic source is Google dt=rm (unless unmatched)
                    tCursor = (tCursor + currentReading.length).coerceAtMost(targetHira.length)
                    continue
                }
            }

            if (nextAnchorIdx > i && nextAnchorHira.isNotEmpty()) {
                val maxSpan = (seg.surface.length * 4).coerceIn(4, 9)
                var foundAnchorPos = -1
                for (spanLen in 1..maxSpan) {
                    val candidateStart = tCursor + spanLen
                    if (candidateStart + nextAnchorHira.length > targetHira.length) break
                    val probe = targetHira.substring(candidateStart, candidateStart + nextAnchorHira.length)
                    if (hiraAnchorMatches(nextAnchorHira, probe)) {
                        // Lookahead check for 1-char anchor ONLY if the immediate next non-whitespace token is pure Kana
                        if (nextAnchorHira.length == 1) {
                            val nextNonWs = drafts.drop(nextAnchorIdx + 1).firstOrNull { !it.isWhitespace }
                            val followDraft = nextNonWs?.takeIf { !it.isLatinOrPunct && !it.segment.isKanji }
                            val followHira = followDraft?.let {
                                normalizeForMatching(it.segment.readingHiragana ?: it.segment.surface)
                            }.orEmpty()
                            if (followHira.isNotEmpty()) {
                                val probeFollowStart = candidateStart + 1
                                val probeFollowLen = minOf(2, followHira.length)
                                if (probeFollowStart + probeFollowLen <= targetHira.length) {
                                    val probeFollow = targetHira.substring(probeFollowStart, probeFollowStart + probeFollowLen)
                                    if (!hiraAnchorMatches(followHira.substring(0, probeFollowLen), probeFollow)) {
                                        continue
                                    }
                                }
                            }
                        }
                        foundAnchorPos = candidateStart
                        break
                    }
                }

                if (foundAnchorPos > tCursor) {
                    val slicedHira = targetHira.substring(tCursor, foundAnchorPos)
                    token.segment = seg.copy(
                        readingHiragana = slicedHira,
                        romaji = kanaToRomaji(slicedHira, surface = seg.surface, mode = mode)
                    )
                    tCursor = foundAnchorPos
                }
            } else {
                // Check if this is the trailing Japanese Kanji token (only whitespace/punct follows)
                val hasMoreJapanese = drafts.drop(i + 1).any { !it.isWhitespace && !it.isLatinOrPunct }
                if (!hasMoreJapanese && tCursor < targetHira.length) {
                    val remainingHira = targetHira.substring(tCursor)
                    val maxTrailing = (seg.surface.length * 4).coerceIn(3, 10)
                    if (remainingHira.length in 1..maxTrailing) {
                        token.segment = seg.copy(
                            readingHiragana = remainingHira,
                            romaji = kanaToRomaji(remainingHira, surface = seg.surface, mode = mode)
                        )
                        tCursor = targetHira.length
                    }
                }
            }
        }

        return AlignmentMetrics(
            unmatchedKanaCount = unmatchedKanaCount,
            leftoverPhoneticChars = (targetHira.length - tCursor).coerceAtLeast(0)
        )
    }

    private fun findMatchAhead(
        targetHira: String,
        tCursor: Int,
        needleHira: String,
        maxOffset: Int
    ): Int {
        if (needleHira.isEmpty()) return -1
        for (offset in 0..maxOffset) {
            val start = tCursor + offset
            if (start + needleHira.length > targetHira.length) break
            val slice = targetHira.substring(start, start + needleHira.length)
            if (hiraAnchorMatches(needleHira, slice)) {
                return start
            }
        }
        return -1
    }

    private fun normalizeForMatching(rawHira: String): String {
        val hira = katakanaToHiragana(rawHira)
        val sb = StringBuilder(hira.length)
        for (ch in hira) {
            when (ch) {
                'ゐ' -> sb.append('い')
                'ゑ' -> sb.append('え')
                in '\u3041'..'\u3096' -> sb.append(ch)
                'ー' -> {
                    val prev = sb.lastOrNull()
                    if (prev != null) {
                        val rom = MONOGRAPH_MAP[prev]?.lastOrNull()
                        when (rom) {
                            'a' -> sb.append('あ')
                            'i' -> sb.append('い')
                            'u' -> sb.append('う')
                            'e' -> sb.append('え')
                            'o' -> sb.append('う')
                        }
                    }
                }
            }
        }
        return sb.toString()
    }

    fun hiraAnchorMatches(surfaceHira: String, targetSlice: String): Boolean {
        if (surfaceHira == targetSlice) return true
        if (surfaceHira.length != targetSlice.length) return false
        for (idx in surfaceHira.indices) {
            val a = surfaceHira[idx]
            val b = targetSlice[idx]
            if (a == b) continue
            if ((a == 'は' && b == 'わ') || (a == 'わ' && b == 'は')) continue
            if ((a == 'へ' && b == 'え') || (a == 'え' && b == 'へ')) continue
            if ((a == 'を' && b == 'お') || (a == 'お' && b == 'を')) continue
            if ((a == 'づ' && b == 'ず') || (a == 'ず' && b == 'づ')) continue
            if ((a == 'ぢ' && b == 'じ') || (a == 'じ' && b == 'ぢ')) continue
            if ((a == 'ぁ' && b == 'あ') || (a == 'あ' && b == 'ぁ')) continue
            if ((a == 'ぃ' && b == 'い') || (a == 'い' && b == 'ぃ')) continue
            if ((a == 'ぅ' && b == 'う') || (a == 'う' && b == 'ぅ')) continue
            if ((a == 'ぇ' && b == 'え') || (a == 'え' && b == 'ぇ')) continue
            if ((a == 'ぉ' && b == 'お') || (a == 'お' && b == 'ぉ')) continue
            if ((a == 'う' && b == 'お') || (a == 'お' && b == 'う')) continue
            return false
        }
        return true
    }

    private fun buildRomajiFromDrafts(drafts: List<DraftToken>): String {
        val sb = StringBuilder()
        for (i in drafts.indices) {
            val d = drafts[i]
            val seg = d.segment
            if (d.isWhitespace) {
                if (sb.isNotEmpty() && sb[sb.length - 1] != ' ') sb.append(' ')
                continue
            }
            val r = seg.romaji.trim()
            if (r.isEmpty()) continue

            val needsSpaceBefore = sb.isNotEmpty() &&
                sb[sb.length - 1] != ' ' &&
                (d.startsNewWord || d.isParticleGuess) &&
                !NON_ALNUM_OR_SPACE_PUNCT.matches(seg.surface)
            if (needsSpaceBefore) {
                sb.append(' ')
            }
            sb.append(r)
            if (d.isParticleGuess && i + 1 < drafts.size && !drafts[i + 1].isWhitespace) {
                sb.append(' ')
            }
        }
        return sb.toString()
            .replace(Regex("""\s+"""), " ")
            .replace(Regex("""\s+([,!?.])"""), "$1")
            .trim()
    }

    private fun formatPhoneticFallback(phoneticRomaji: String, mode: RomajiLongVowelMode): String {
        return when (mode) {
            RomajiLongVowelMode.DIGRAPH -> phoneticRomaji
                .replace("ā", "aa")
                .replace("ī", "ii")
                .replace("ū", "uu")
                .replace("ē", "ei")
                .replace("ō", "ou")
            RomajiLongVowelMode.MACRON -> phoneticRomaji
                .replace("aa", "ā")
                .replace("ii", "ī")
                .replace("uu", "ū")
                .replace("ee", "ē")
                .replace("oo", "ō")
                .replace("ou", "ō")
            RomajiLongVowelMode.SIMPLE -> phoneticRomaji
                .replace("ā", "a").replace("aa", "a")
                .replace("ī", "i").replace("ii", "i")
                .replace("ū", "u").replace("uu", "u")
                .replace("ē", "e").replace("ee", "e")
                .replace("ō", "o").replace("oo", "o").replace("ou", "o")
        }.trim()
    }
}

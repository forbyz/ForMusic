package com.zukatune.app.playback

import com.zukatune.app.model.RelatedContext
import com.zukatune.app.model.Song

enum class GenreBucket {
    INDONESIAN_POP_INDIE,
    KOPLO_DANGDUT_REMIX,
    JROCK_ANIME_ROCK,
    JPOP_ANIME,
    KPOP,
    LOFI_INSTRUMENTAL,
    WESTERN_POP_RNB,
    HIPHOP_RAP,
    EMO_RAP,
    ROCK_ALT,
    METAL_HARD_ROCK,
    FUNK_BRAZILIAN_PHONK,
    EDM_ELECTRONIC
}

enum class ScriptScene {
    JAPANESE,
    KOREAN,
    INDONESIAN,
    LATIN_GLOBAL
}

enum class ArrangementVariant {
    STUDIO,
    LIVE,
    ACOUSTIC,
    REMIX,
    SPED_UP_SLOWED,
    KARAOKE_COVER,
    INSTRUMENTAL
}

enum class CandidateSource {
    SEED_RADIO_INITIAL,
    RELATED_TAB_SONG,
    SIMILAR_ARTIST_TOP,
    RELATED_PLAYLIST,
    REANCHORED_RADIO,
    RADIO_CONTINUATION
}

data class RadioCandidate(
    val song: Song,
    val source: CandidateSource = CandidateSource.SEED_RADIO_INITIAL,
    val sourceRank: Int = 0
)

data class GenreProfile(
    val buckets: Set<GenreBucket>,
    val scene: ScriptScene,
    val variant: ArrangementVariant,
    val similarArtistIds: Set<String> = emptySet(),
    val similarArtistNames: Set<String> = emptySet()
)

/**
 * Pure-Kotlin YT Music-First + Far-Genre Guardrail Auto-Radio Queue Engine (v2.1).
 *
 * Implements:
 * - GenreProfile + RelatedContext (MPTRt_ + similarArtists + playlistTitles) enrichment
 * - Explicit unclassified handling (no fake WESTERN_POP_RNB fallback for Latin scripts)
 * - Seed-Anchor (80%) + Continuity (20%) scoring with drift-lock when lastTrack diverges
 * - Far-genre hard-contrast rejection (EDM, Brazilian Funk/Phonk, Hip-Hop/Emo-Rap, Koplo on Rock/J-Rock)
 * - YT Music source/rank trust preservation & zero hard-contrast leakage
 * - Off-variant filtering, semantic deduplication, artist spacing & recency cooldown
 */
object RadioQueueEngine {

    private const val MIN_DURATION_SEC = 45
    private const val MAX_DURATION_SEC = 600
    private const val WINDOW_SIZE = 10
    private const val MAX_ARTIST_PER_WINDOW = 2
    private const val STRICT_SCORE_THRESHOLD = 8.0

    private val JAPANESE_SCRIPT_REGEX = Regex("""[\u3040-\u309F\u30A0-\u30FF]""")
    private val CJK_IDEOGRAPH_REGEX = Regex("""[\u4E00-\u9FFF]""")
    private val KOREAN_SCRIPT_REGEX = Regex("""[\uAC00-\uD7AF\u1100-\u11FF\u3130-\u318F]""")
    private val BRACKET_TAG_REGEX = Regex("""[\(\[][^)\]]*[\)\]]""")
    private val TRAILING_FEAT_REGEX = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s+.*$""", RegexOption.IGNORE_CASE)
    private val TRAILING_NOISE_REGEX = Regex(
        """\s*[-–—|]\s*(?:official\s*(?:music\s*)?(?:video|audio|lyric\s*video|mv)|lyrics?|audio|visualizer|live|hd|4k|sped\s*up|slowed).*$""",
        RegexOption.IGNORE_CASE
    )
    private val NON_ALNUM_REGEX = Regex("""[^\p{L}\p{N}\s]""")
    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")

    private val KARAOKE_REGEX = Regex("""\b(karaoke|minus\s*one|no\s*vocals|instrumental\s*cover|tribute\s*to)\b""", RegexOption.IGNORE_CASE)
    private val SPED_SLOWED_REGEX = Regex("""\b(sped\s*up|speed\s*up|slowed|reverb|nightcore|8d\s*audio|\b8d\b)\b""", RegexOption.IGNORE_CASE)
    private val REMIX_REGEX = Regex("""\b(remix|jedag|jedug|koplo|breakbeat|funkot|mashup|bootleg|club\s*mix|bass\s*boosted)\b""", RegexOption.IGNORE_CASE)
    private val LIVE_REGEX = Regex("""\b(live\s*(?:at|in|from|version|performance|session)?|konser|concert|tiny\s*desk)\b""", RegexOption.IGNORE_CASE)
    private val ACOUSTIC_REGEX = Regex("""\b(acoustic|akustik|unplugged|piano\s*version)\b""", RegexOption.IGNORE_CASE)
    private val INSTRUMENTAL_REGEX = Regex("""\b(lo-?fi|chillhop|study\s*beats|hip\s*hop\s*beats|instrumental|bgm)\b""", RegexOption.IGNORE_CASE)
    private val GENERIC_NON_ROCK_PLAYLIST_REGEX = Regex(
        """\b(party|workout|gym|dance|tiktok|viral|trending|top\s*hits|top\s*50|sleep|study|lofi|chill\s*beats|dj\s*mix|breakbeat)\b""",
        RegexOption.IGNORE_CASE
    )
    private val POP_WORD_REGEX = Regex(
        """(?<!j-)(?<!k-)(?<!indo\s)(?:^|[^\p{L}\p{N}])pop(?!(?:-|\s)?(?:punk|rock))(?:$|[^\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )

    private val KOPLO_KEYWORDS = compileWordRegexes(
        "koplo", "dangdut", "jedag", "jedug", "breakbeat", "funkot", "campursari", "pantura",
        "new pallapa", "adella", "om", "denny caknan", "happy asmara", "ndarboy", "guyon waton",
        "aftershine", "gilga", "dj remix", "dj", "plat kt", "full bass"
    )
    private val FUNK_BRAZILIAN_PHONK_KEYWORDS = compileWordRegexes(
        "funk", "brazilian funk", "baile funk", "funk carioca", "mega funk", "montagem",
        "automotivo", "mandelao", "phonk", "drift phonk", "brazilian phonk", "nu-disco",
        "disco funk", "boogie", "slap bass", "kordhell", "dvrst", "playaphonk", "interworld",
        "sxmpra", "ghostface playa", "pharmacist", "mc gw", "mc kevin", "mc ryan",
        "dj arana", "djonga", "mc hariel", "mc ig", "bibi babydoll", "hensonn"
    )
    private val METAL_HARD_ROCK_KEYWORDS = compileWordRegexes(
        "heavy metal", "metalcore", "deathcore", "thrash", "black metal", "death metal",
        "nu metal", "slipknot", "metallica", "megadeth", "slayer", "pantera", "sepultura",
        "iron maiden", "black sabbath", "judas priest", "rammstein", "korn", "disturbed",
        "lamb of god", "trivium", "bullet for my valentine", "killswitch engage", "gojira",
        "meshuggah", "opeth", "mastodon"
    )
    private val JROCK_GENERAL_KEYWORDS = compileWordRegexes(
        "j-rock", "jrock", "japanese rock", "visual kei", "anime rock",
        "one ok rock", "my first story", "asian kung-fu generation", "kana-boon", "spyair",
        "ellegarden", "man with a mission", "uverworld", "the oral cigarettes", "bump of chicken",
        "l'arc-en-ciel", "band-maid", "super beaver", "blue encount", "04 limited sazabys",
        "silence iz mine", "sim band", "crossfaith", "coldrain", "ling tosite sigure", "tk from",
        "9mm parabellum", "polkadot stingray", "number girl", "frederic", "maximum the hormone",
        "survive said the prophet", "novelbright", "radwimps", "king gnu", "mrs. green apple",
        "back number", "porno graffitti", "sakanaction", "amazarashi", "wanima", "chatmonchy",
        "tricot", "alexandros", "glay", "x japan", "luna sea", "dir en grey", "babymetal",
        "burnout syndromes", "unison square garden", "kessoku band", "togenashi togeari",
        "fear and loathing in las vegas", "hump back", "macaroni empitsu", "saucy dog",
        "yorushika", "zutomayo", "vaundy", "kenshi yonezu", "yui", "do as infinity",
        "the peggies", "sambomaster", "aqua timez", "nano.ripe", "granrodeo", "oldcodex",
        "the gazette", "my hair is bad", "regal lily", "hitsujibungaku", "harukamirai",
        "10-feet", "brahman", "mongol800", "orange range", "keytalk", "shishamo",
        "kaneyori masaru", "creephyp", "gesu no kiwami otome", "indigo la end", "necry talkie",
        "base ball bear", "the pillows", "cö shu nie", "co shu nie", "queen bee", "ziyoou-vachi",
        "bradio", "the back horn", "straightener", "acidman"
    )
    private val JROCK_ARTIST_ONLY_KEYWORDS = compileWordRegexes(
        "flow", "scandal", "the gazette", "ali", "sid", "chai"
    )
    private val JPOP_KEYWORDS = compileWordRegexes(
        "j-pop", "jpop", "anime", "yoasobi", "ado", "kenshi yonezu", "vaundy", "official hige",
        "king gnu", "aimer", "fujii kaze", "yorushika", "zutomayo", "mrs. green apple",
        "creepy nuts", "radwimps", "imase", "back number", "eve", "lisa", "suzume", "idol"
    )
    private val KPOP_KEYWORDS = compileWordRegexes(
        "k-pop", "kpop", "bts", "blackpink", "newjeans", "aespa", "ive", "twice", "stray kids",
        "seventeen", "le sserafim", "jungkook", "taeyeon", "iu", "exo", "nct", "enhypen", "babymonster"
    )
    private val LOFI_KEYWORDS = compileWordRegexes(
        "lofi", "lo-fi", "chillhop", "lofi hip hop", "study beats", "chill beats", "nujabes",
        "jinsang", "lofi girl", "chilledcow", "kupla", "sleepy fish", "instrumental beats"
    )
    private val INDONESIAN_MARKERS = compileWordRegexes(
        "tulus", "hindia", "nadin amizah", "pamungkas", "fourtwnty", "payung teduh", "reality club",
        "barasuara", "efek rumah kaca", ".feast", "feast", "sheila on 7", "dewa 19", "dewa", "noah",
        "peterpan", "padi", "chrisye", "glenn fredly", "raisa", "afgan", "mahalini", "bernadya",
        "juicy luicy", "sal priadi", "yura yunita", "rizky febian", "tiara andini", "lyodra",
        "virgoun", "fiersa besari", "indonesian", "indo indie", "indo pop", "musik indonesia",
        "hati", "jalan", "cinta", "rindu", "senja", "kisah", "untukmu", "bersamamu", "selalu",
        "kamu", "aku", "kita", "yang", "dan", "tak", "bukan", "malam", "lagu", "sepatu", "monokrom"
    )
    private val ROCK_GENERAL_KEYWORDS = compileWordRegexes(
        "rock", "indie rock", "alt rock", "alternative rock", "alternative", "punk", "pop punk",
        "pop-punk", "post-punk", "post-rock", "hard rock", "classic rock", "garage rock",
        "shoegaze", "math rock", "grunge", "britpop", "emo rock", "midwest emo", "post-hardcore",
        "coldplay", "radiohead", "arctic monkeys", "nirvana", "linkin park", "green day",
        "the 1975", "tame impala", "foo fighters", "red hot chili", "paramore", "fall out boy",
        "my chemical romance", "blink-182", "sum 41", "bring me the horizon", "the strokes",
        "ac/dc", "guns n' roses", "bon jovi", "pearl jam", "soundgarden", "smashing pumpkins",
        "weezer", "the killers", "imagine dragons", "twenty one pilots", "three days grace",
        "breaking benjamin", "skillet", "starset", "bad omens", "pierce the veil",
        "sleeping with sirens", "avenged sevenfold", "system of a down", "deftones",
        "evanescence", "neck deep", "all time low", "simple plan", "good charlotte",
        "yellowcard", "panic! at the disco", "the offspring", "rise against", "papa roach",
        "cage the elephant", "the neighbourhood", "interpol", "franz ferdinand", "kaleo",
        "royal blood", "nothing but thieves", "måneskin", "maneskin", "led zeppelin",
        "pink floyd", "the rolling stones", "the beatles", "u2", "incubus", "audioslave",
        "stone temple pilots", "alice in chains", "silverchair", "thrice", "taking back sunday",
        "jimmy eat world", "a day to remember", "architects", "spiritbox", "polyphia", "covet"
    )
    private val ROCK_ARTIST_ONLY_KEYWORDS = compileWordRegexes(
        "oasis", "muse", "queen", "blur", "pulp", "suede", "kiss", "rush", "boston", "journey",
        "chicago", "cream", "tool", "ghost", "sleep token", "the animals", "the doors",
        "the who", "the kinks", "the smiths", "the cure", "depeche mode", "gorillaz", "pixies",
        "garbage", "hole", "cake", "bush", "live", "creed", "nickelback", "staind", "seether",
        "shinedown", "chevelle", "halestorm"
    )
    private val EMO_RAP_GENERAL_KEYWORDS = compileWordRegexes(
        "emo rap", "emo trap", "emo type beat", "sad trap", "sad rap", "cloud rap",
        "juice wrld", "lil peep", "xxxtentacion", "trippie redd", "the kid laroi", "iann dior",
        "lil uzi vert", "suicideboys", "\$uicideboy\$", "ghostemane", "lil skies", "polo g",
        "nothing,nowhere", "24kgoldn", "poorstacy", "glaive"
    )
    private val EMO_RAP_ARTIST_ONLY_KEYWORDS = compileWordRegexes(
        "bones", "brennan savage", "guccihighwaters", "convolk"
    )
    private val HIPHOP_GENERAL_KEYWORDS = compileWordRegexes(
        "hip hop", "hip-hop", "rap", "trap", "uk drill", "ny drill", "boom bap",
        "kendrick lamar", "kendrick", "drake", "kanye west", "kanye", "travis scott", "j. cole",
        "eminem", "metro boomin", "21 savage", "playboi carti", "snoop dogg", "snoop",
        "lil baby", "lil wayne", "lil durk", "gunna", "young thug", "ken carson",
        "destroy lonely", "central cee", "ice spice", "nicki minaj", "cardi b",
        "megan thee stallion", "doja cat", "tyler, the creator", "a\$ap rocky", "asap rocky",
        "don toliver", "lil nas x", "pop smoke", "roddy ricch", "dababy", "da baby",
        "jack harlow", "j.i.d", "denzel curry"
    )
    private val HIPHOP_ARTIST_ONLY_KEYWORDS = compileWordRegexes(
        "future", "yeat", "nas", "jay-z", "50 cent", "migos", "offset", "quavo", "takeoff",
        "tyga", "wiz khalifa", "logic", "nf", "joyner lucas"
    )
    private val EDM_GENERAL_KEYWORDS = compileWordRegexes(
        "edm", "electronic", "electro", "house music", "deep house", "tech house", "slap house",
        "tropical house", "progressive house", "future house", "bass house", "electro house",
        "acid house", "melodic house", "house mix", "big room", "techno", "trance", "psytrance",
        "dubstep", "melodic dubstep", "riddim", "future bass", "drum and bass", "dnb", "d&b",
        "hardstyle", "synthwave", "retrowave", "hyperpop", "club mix", "club remix", "rave",
        "festival mix", "calvin harris", "martin garrix", "alan walker", "marshmello", "avicii",
        "daft punk", "illenium", "porter robinson", "madeon", "zedd", "kygo", "skrillex",
        "the chainsmokers", "chainsmokers", "tiesto", "tiësto", "david guetta", "fred again",
        "diplo", "hardwell", "armin van buuren", "subtronics", "gryffin", "excision", "kshmr",
        "alok", "meduza", "r3hab", "jonas blue", "lost frequencies", "galantis", "deadmau5",
        "steve aoki", "afrojack", "dimitri vegas", "like mike", "ncs", "nocopyrightsounds",
        "monstercat", "tobu", "thefatrat", "elektronomia", "jim yosef", "k-391", "ahrix",
        "vicetone", "tristam", "pegboard nerds", "san holo", "odesza", "peggy gou",
        "yellow claw", "dvbbs", "deorro", "don diablo", "oliver heldens", "tchami", "kayzo",
        "seven lions", "dabin", "said the sky", "nurko", "svdden death", "wooli"
    )
    private val EDM_ARTIST_ONLY_KEYWORDS = compileWordRegexes(
        "fisher", "disclosure", "flume", "slander", "zeds dead", "nghtmre", "gorgon city",
        "camelphat", "dom dolla", "john summit", "anyma", "charlotte de witte", "amelie lens",
        "carl cox", "solomun"
    )
    private val WESTERN_POP_EXPLICIT_KEYWORDS = compileWordRegexes(
        "synth-pop", "synthpop", "r&b", "soul", "the weeknd", "taylor swift", "dua lipa",
        "bruno mars", "ariana grande", "billie eilish", "olivia rodrigo", "charlie puth",
        "ed sheeran", "post malone", "sza", "frank ocean", "daniel caesar", "lana del rey",
        "sabrina carpenter", "justin bieber", "shawn mendes", "lady gaga", "katy perry"
    )

    private val ROCK_FAMILY_BUCKETS = setOf(
        GenreBucket.ROCK_ALT,
        GenreBucket.JROCK_ANIME_ROCK,
        GenreBucket.METAL_HARD_ROCK
    )

    private val FAR_FROM_ROCK_BUCKETS = setOf(
        GenreBucket.EDM_ELECTRONIC,
        GenreBucket.FUNK_BRAZILIAN_PHONK,
        GenreBucket.HIPHOP_RAP,
        GenreBucket.EMO_RAP,
        GenreBucket.KOPLO_DANGDUT_REMIX
    )

    private fun compileWordRegexes(vararg phrases: String): List<Regex> =
        phrases.map { p ->
            Regex("""(?:^|[^\p{L}\p{N}])${Regex.escape(p.trim())}(?:$|[^\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
        }

    private fun detectBucketsForText(
        generalLower: String,
        artistLower: String,
        artistExact: String,
        hasJapaneseSignal: Boolean,
        hasKoreanSignal: Boolean,
        hasIndoSignal: Boolean,
        variant: ArrangementVariant
    ): LinkedHashSet<GenreBucket> {
        val buckets = linkedSetOf<GenreBucket>()
        if (KOPLO_KEYWORDS.any { hasMatch(generalLower, it) }) {
            buckets.add(GenreBucket.KOPLO_DANGDUT_REMIX)
        }
        if (FUNK_BRAZILIAN_PHONK_KEYWORDS.any { hasMatch(generalLower, it) }) {
            buckets.add(GenreBucket.FUNK_BRAZILIAN_PHONK)
        }
        if (METAL_HARD_ROCK_KEYWORDS.any { hasMatch(generalLower, it) }) {
            buckets.add(GenreBucket.METAL_HARD_ROCK)
        }
        if (JROCK_GENERAL_KEYWORDS.any { hasMatch(generalLower, it) } ||
            JROCK_ARTIST_ONLY_KEYWORDS.any { hasMatch(artistLower, it) } ||
            isExactJapaneseRockArtist(artistExact)
        ) {
            buckets.add(GenreBucket.JROCK_ANIME_ROCK)
        }
        if (hasJapaneseSignal || JPOP_KEYWORDS.any { hasMatch(generalLower, it) }) {
            // Do not dilute pure J-Rock tags into J-Pop unless J-Pop keywords also matched
            if (GenreBucket.JROCK_ANIME_ROCK !in buckets || JPOP_KEYWORDS.any { hasMatch(generalLower, it) }) {
                buckets.add(GenreBucket.JPOP_ANIME)
            }
        }
        if (hasKoreanSignal || KPOP_KEYWORDS.any { hasMatch(generalLower, it) }) {
            buckets.add(GenreBucket.KPOP)
        }
        if (LOFI_KEYWORDS.any { hasMatch(generalLower, it) } || variant == ArrangementVariant.INSTRUMENTAL) {
            buckets.add(GenreBucket.LOFI_INSTRUMENTAL)
        }
        if (hasIndoSignal && GenreBucket.KOPLO_DANGDUT_REMIX !in buckets) {
            buckets.add(GenreBucket.INDONESIAN_POP_INDIE)
        }
        if (ROCK_GENERAL_KEYWORDS.any { hasMatch(generalLower, it) } ||
            ROCK_ARTIST_ONLY_KEYWORDS.any { hasMatch(artistLower, it) }
        ) {
            buckets.add(GenreBucket.ROCK_ALT)
        }
        if (EMO_RAP_GENERAL_KEYWORDS.any { hasMatch(generalLower, it) } ||
            EMO_RAP_ARTIST_ONLY_KEYWORDS.any { hasMatch(artistLower, it) }
        ) {
            buckets.add(GenreBucket.EMO_RAP)
        }
        if (HIPHOP_GENERAL_KEYWORDS.any { hasMatch(generalLower, it) } ||
            HIPHOP_ARTIST_ONLY_KEYWORDS.any { hasMatch(artistLower, it) }
        ) {
            buckets.add(GenreBucket.HIPHOP_RAP)
        }
        if (EDM_GENERAL_KEYWORDS.any { hasMatch(generalLower, it) } ||
            EDM_ARTIST_ONLY_KEYWORDS.any { hasMatch(artistLower, it) }
        ) {
            buckets.add(GenreBucket.EDM_ELECTRONIC)
        }
        if (WESTERN_POP_EXPLICIT_KEYWORDS.any { hasMatch(generalLower, it) } ||
            POP_WORD_REGEX.containsMatchIn(generalLower)
        ) {
            buckets.add(GenreBucket.WESTERN_POP_RNB)
        }
        return buckets
    }

    private fun isExactJapaneseRockArtist(artistRaw: String): Boolean {
        if (artistRaw.isBlank()) return false
        return Regex("""(?:^|[^\p{L}\p{N}])(?:SiM|LiSA)(?:$|[^\p{L}\p{N}])""").containsMatchIn(artistRaw)
    }

    fun extractProfile(song: Song, relatedContext: RelatedContext? = null): GenreProfile {
        val contextPlaylists = relatedContext?.playlistTitles?.joinToString(" ").orEmpty()
        val artistRaw = buildString {
            append(song.artist)
            song.resolvedArtists().forEach { append(' ').append(it.name) }
        }.trim()
        val artistLower = artistRaw.lowercase()
        val combined = buildString {
            append(song.title).append(' ')
            append(artistRaw).append(' ')
            append(song.album).append(' ')
            if (contextPlaylists.isNotEmpty()) append(contextPlaylists)
        }
        val lower = combined.lowercase()
        val titleLower = song.title.lowercase()

        val variant = when {
            KARAOKE_REGEX.containsMatchIn(titleLower) -> ArrangementVariant.KARAOKE_COVER
            SPED_SLOWED_REGEX.containsMatchIn(titleLower) -> ArrangementVariant.SPED_UP_SLOWED
            REMIX_REGEX.containsMatchIn(lower) -> ArrangementVariant.REMIX
            LIVE_REGEX.containsMatchIn(titleLower) -> ArrangementVariant.LIVE
            ACOUSTIC_REGEX.containsMatchIn(titleLower) -> ArrangementVariant.ACOUSTIC
            INSTRUMENTAL_REGEX.containsMatchIn(lower) -> ArrangementVariant.INSTRUMENTAL
            else -> ArrangementVariant.STUDIO
        }

        val hasJapaneseKana = JAPANESE_SCRIPT_REGEX.containsMatchIn(combined)
        val hasCjkKanji = CJK_IDEOGRAPH_REGEX.containsMatchIn(combined)
        val similarJapaneseArtistCount = relatedContext?.similarArtists?.count { sim ->
            val simLower = sim.name.lowercase()
            JAPANESE_SCRIPT_REGEX.containsMatchIn(sim.name) ||
                JROCK_GENERAL_KEYWORDS.any { hasMatch(simLower, it) } ||
                JROCK_ARTIST_ONLY_KEYWORDS.any { hasMatch(simLower, it) } ||
                JPOP_KEYWORDS.any { hasMatch(simLower, it) }
        } ?: 0
        val hasJapaneseSignal = hasJapaneseKana ||
            (hasCjkKanji && (
                similarJapaneseArtistCount >= 1 ||
                    JROCK_GENERAL_KEYWORDS.any { hasMatch(lower, it) } ||
                    JPOP_KEYWORDS.any { hasMatch(lower, it) }
                )) ||
            similarJapaneseArtistCount >= 2

        val hasKoreanSignal = KOREAN_SCRIPT_REGEX.containsMatchIn(combined)
        val hasIndoMarker = INDONESIAN_MARKERS.any { hasMatch(lower, it) }

        val buckets = detectBucketsForText(
            generalLower = lower,
            artistLower = artistLower,
            artistExact = artistRaw,
            hasJapaneseSignal = hasJapaneseSignal,
            hasKoreanSignal = hasKoreanSignal,
            hasIndoSignal = hasIndoMarker,
            variant = variant
        )

        // Enrich seed profile using RelatedContext similarArtists (e.g. obscure J-Rock/Alt-Rock bands)
        if (relatedContext != null && relatedContext.similarArtists.isNotEmpty()) {
            val simBucketCounts = HashMap<GenreBucket, Int>()
            for (sim in relatedContext.similarArtists) {
                val simLower = sim.name.lowercase()
                val simBuckets = detectBucketsForText(
                    generalLower = simLower,
                    artistLower = simLower,
                    artistExact = sim.name,
                    hasJapaneseSignal = JAPANESE_SCRIPT_REGEX.containsMatchIn(sim.name),
                    hasKoreanSignal = KOREAN_SCRIPT_REGEX.containsMatchIn(sim.name),
                    hasIndoSignal = INDONESIAN_MARKERS.any { hasMatch(simLower, it) },
                    variant = ArrangementVariant.STUDIO
                )
                for (b in simBuckets) {
                    simBucketCounts[b] = (simBucketCounts[b] ?: 0) + 1
                }
            }
            val minMatch = if (relatedContext.similarArtists.size <= 2) 1 else 2
            for ((bucket, count) in simBucketCounts) {
                if (count >= minMatch) {
                    buckets.add(bucket)
                }
            }
        }

        // If still empty on a seed with RelatedContext, check distinct artists in relatedContext.songs
        if (buckets.isEmpty() && relatedContext != null && relatedContext.songs.isNotEmpty()) {
            val relBucketCounts = HashMap<GenreBucket, Int>()
            val seenArtists = HashSet<String>()
            for (relSong in relatedContext.songs) {
                val aKey = normalizeArtistKey(relSong.resolvedArtists().firstOrNull()?.name ?: relSong.artist)
                if (aKey.isBlank() || !seenArtists.add(aKey)) continue
                val relArtistLower = relSong.artist.lowercase()
                val relLower = "${relSong.title} ${relSong.artist} ${relSong.album}".lowercase()
                val relBuckets = detectBucketsForText(
                    generalLower = relLower,
                    artistLower = relArtistLower,
                    artistExact = relSong.artist,
                    hasJapaneseSignal = JAPANESE_SCRIPT_REGEX.containsMatchIn(relSong.title + relSong.artist),
                    hasKoreanSignal = KOREAN_SCRIPT_REGEX.containsMatchIn(relSong.title + relSong.artist),
                    hasIndoSignal = INDONESIAN_MARKERS.any { hasMatch(relLower, it) },
                    variant = ArrangementVariant.STUDIO
                )
                for (b in relBuckets) {
                    relBucketCounts[b] = (relBucketCounts[b] ?: 0) + 1
                }
            }
            for ((bucket, count) in relBucketCounts) {
                if (count >= 3) {
                    buckets.add(bucket)
                }
            }
        }

        val scene = when {
            hasJapaneseSignal ||
                GenreBucket.JROCK_ANIME_ROCK in buckets ||
                GenreBucket.JPOP_ANIME in buckets ||
                JROCK_GENERAL_KEYWORDS.any { hasMatch(lower, it) } ||
                JROCK_ARTIST_ONLY_KEYWORDS.any { hasMatch(artistLower, it) } ||
                JPOP_KEYWORDS.any { hasMatch(lower, it) } -> ScriptScene.JAPANESE
            hasKoreanSignal || KPOP_KEYWORDS.any { hasMatch(lower, it) } -> ScriptScene.KOREAN
            hasIndoMarker || KOPLO_KEYWORDS.any { hasMatch(lower, it) } -> ScriptScene.INDONESIAN
            else -> ScriptScene.LATIN_GLOBAL
        }

        if (buckets.isEmpty()) {
            when (scene) {
                ScriptScene.JAPANESE -> buckets.add(GenreBucket.JPOP_ANIME)
                ScriptScene.KOREAN -> buckets.add(GenreBucket.KPOP)
                ScriptScene.INDONESIAN -> buckets.add(GenreBucket.INDONESIAN_POP_INDIE)
                ScriptScene.LATIN_GLOBAL -> Unit // Leave empty so unclassified tracks do not fake-match WESTERN_POP_RNB
            }
        }

        val simIds = relatedContext?.similarArtists?.mapNotNull { it.browseId?.takeIf(String::isNotBlank) }?.toSet().orEmpty()
        val simNames = relatedContext?.similarArtists?.map { normalizeArtistKey(it.name) }?.filter { it.isNotBlank() }?.toSet().orEmpty()

        return GenreProfile(
            buckets = buckets,
            scene = scene,
            variant = variant,
            similarArtistIds = simIds,
            similarArtistNames = simNames
        )
    }

    fun isSeedPlaylistCompatible(
        seedProfile: GenreProfile,
        playlistTitle: String,
        seedArtist: String = ""
    ): Boolean {
        val trimmed = playlistTitle.trim()
        if (trimmed.isEmpty()) return false

        val plSong = Song(videoId = "__playlist__", title = trimmed, artist = "")
        val plProfile = extractProfile(plSong, null)
        if (isHardContrast(seedProfile, plProfile)) return false

        val seedIsRock = seedProfile.buckets.any { it in ROCK_FAMILY_BUCKETS }
        val plHasRock = plProfile.buckets.any { it in ROCK_FAMILY_BUCKETS }
        if (seedIsRock && !plHasRock && GENERIC_NON_ROCK_PLAYLIST_REGEX.containsMatchIn(trimmed)) {
            return false
        }

        val lowerTitle = trimmed.lowercase()
        val matchesArtistName = (seedArtist.isNotBlank() && lowerTitle.contains(seedArtist.lowercase())) ||
            seedProfile.similarArtistNames.any { it.length >= 3 && lowerTitle.contains(it) }
        if (matchesArtistName) return true

        if (seedProfile.buckets.isNotEmpty() && plProfile.buckets.isNotEmpty()) {
            return computeBucketAffinity(seedProfile.buckets, plProfile.buckets) > 0.0
        }

        return plHasRock || (plProfile.scene == seedProfile.scene && seedProfile.scene != ScriptScene.LATIN_GLOBAL)
    }

    fun semanticKey(song: Song): Pair<String, String> {
        var title = song.title.trim()
        title = BRACKET_TAG_REGEX.replace(title, " ")
        title = TRAILING_FEAT_REGEX.replace(title, "")
        title = TRAILING_NOISE_REGEX.replace(title, "")
        title = NON_ALNUM_REGEX.replace(title.lowercase(), " ")
        title = MULTI_SPACE_REGEX.replace(title, " ").trim()

        val primaryArtist = normalizeArtistKey(
            song.resolvedArtists().firstOrNull()?.name ?: song.artist
        )
        return title to primaryArtist
    }

    fun selectNextBatch(
        seedSong: Song,
        lastTrack: Song,
        candidates: List<Song>,
        relatedContext: RelatedContext? = null,
        existingQueue: List<Song> = emptyList(),
        recentHistoryIds: Set<String> = emptySet(),
        maxCount: Int = 12
    ): List<Song> {
        if (candidates.isEmpty() || maxCount <= 0) return emptyList()

        val relatedSongs = relatedContext?.songs.orEmpty()
        val hasTrailingRelated = relatedSongs.isNotEmpty() &&
            candidates.size >= relatedSongs.size &&
            candidates.takeLast(relatedSongs.size).map { it.videoId } == relatedSongs.map { it.videoId }
        val tailStart = if (hasTrailingRelated) candidates.size - relatedSongs.size else candidates.size

        val wrapped = candidates.mapIndexed { idx, song ->
            if (idx >= tailStart) {
                RadioCandidate(
                    song = song,
                    source = CandidateSource.RELATED_TAB_SONG,
                    sourceRank = idx - tailStart
                )
            } else {
                RadioCandidate(
                    song = song,
                    source = CandidateSource.SEED_RADIO_INITIAL,
                    sourceRank = idx
                )
            }
        }
        return selectNextBatchFromCandidates(
            seedSong = seedSong,
            lastTrack = lastTrack,
            candidates = wrapped,
            relatedContext = relatedContext,
            existingQueue = existingQueue,
            recentHistoryIds = recentHistoryIds,
            maxCount = maxCount
        )
    }

    fun selectNextBatchFromCandidates(
        seedSong: Song,
        lastTrack: Song,
        candidates: List<RadioCandidate>,
        relatedContext: RelatedContext? = null,
        existingQueue: List<Song> = emptyList(),
        recentHistoryIds: Set<String> = emptySet(),
        maxCount: Int = 12
    ): List<Song> {
        if (candidates.isEmpty() || maxCount <= 0) return emptyList()

        val seedProfile = extractProfile(seedSong, relatedContext)
        val lastProfile = extractProfile(lastTrack, null)
        val lastDrifted = isHardContrast(seedProfile, lastProfile)
        val relatedSongIds = relatedContext?.songs?.mapTo(HashSet()) { it.videoId }.orEmpty()

        val existingVideoIds = HashSet<String>(existingQueue.size + 4)
        val existingSemanticKeys = HashSet<Pair<String, String>>(existingQueue.size + 4)
        for (q in existingQueue) {
            if (q.videoId.isNotBlank()) existingVideoIds.add(q.videoId)
            existingSemanticKeys.add(semanticKey(q))
        }
        existingVideoIds.add(seedSong.videoId)
        existingSemanticKeys.add(semanticKey(seedSong))

        val allowLongTracks = seedSong.durationSeconds > MAX_DURATION_SEC
        val seedIsStudio = seedProfile.variant == ArrangementVariant.STUDIO ||
            seedProfile.variant == ArrangementVariant.ACOUSTIC
        val seedAllowsRemix = GenreBucket.KOPLO_DANGDUT_REMIX in seedProfile.buckets ||
            GenreBucket.EDM_ELECTRONIC in seedProfile.buckets

        // Keep the highest-trust RadioCandidate if the same videoId arrived from multiple sources
        val bestByVideoId = LinkedHashMap<String, RadioCandidate>(candidates.size)
        for (cand in candidates) {
            val vid = cand.song.videoId
            if (vid.isBlank() || vid in existingVideoIds) continue
            val existing = bestByVideoId[vid]
            if (existing == null || computeSourceTrust(cand.source, cand.sourceRank) > computeSourceTrust(existing.source, existing.sourceRank)) {
                bestByVideoId[vid] = cand
            }
        }

        // Stage 1: Hard cleanliness filter, off-variant filter & scoring
        data class ScoredCandidate(
            val song: Song,
            val semanticKey: Pair<String, String>,
            val primaryArtistKey: String,
            val score: Double,
            val hasHardContrast: Boolean
        )

        val bestBySemanticKey = LinkedHashMap<Pair<String, String>, ScoredCandidate>()
        for (candItem in bestByVideoId.values) {
            val cand = candItem.song
            val semKey = semanticKey(cand)
            if (semKey in existingSemanticKeys) continue

            if (cand.durationSeconds in 1 until MIN_DURATION_SEC) continue
            if (!allowLongTracks && cand.durationSeconds > MAX_DURATION_SEC) continue

            val candProfile = extractProfile(cand, null)
            if (seedIsStudio) {
                if (candProfile.variant == ArrangementVariant.KARAOKE_COVER ||
                    candProfile.variant == ArrangementVariant.SPED_UP_SLOWED ||
                    (!seedAllowsRemix && candProfile.variant == ArrangementVariant.REMIX)
                ) {
                    continue
                }
            }

            val hardContrast = isHardContrast(seedProfile, candProfile)
            val seedCompat = computeCompatibility(seedProfile, cand, candProfile, relatedSongIds, checkSimilarArtists = true)
            val sourceTrust = computeSourceTrust(candItem.source, candItem.sourceRank)
            val recencyPenalty = if (cand.videoId in recentHistoryIds) 20.0 else 0.0

            val score = if (lastDrifted) {
                seedCompat + sourceTrust - recencyPenalty
            } else {
                val lastCompat = computeCompatibility(lastProfile, cand, candProfile, relatedSongIds, checkSimilarArtists = false)
                (0.80 * seedCompat) + (0.20 * lastCompat) + sourceTrust - recencyPenalty
            }

            val scored = ScoredCandidate(
                song = cand,
                semanticKey = semKey,
                primaryArtistKey = semKey.second,
                score = score,
                hasHardContrast = hardContrast
            )
            val prev = bestBySemanticKey[semKey]
            if (prev == null || (!scored.hasHardContrast && prev.hasHardContrast) ||
                (scored.hasHardContrast == prev.hasHardContrast && scored.score > prev.score)
            ) {
                bestBySemanticKey[semKey] = scored
            }
        }

        val cleaned = bestBySemanticKey.values.toList()
        if (cleaned.isEmpty()) return emptyList()

        // Stage 2: Strict non-contrast + coherence pool; never leak hard-contrast or strongly negative tracks
        val strictPool = cleaned
            .filter { !it.hasHardContrast && it.score >= STRICT_SCORE_THRESHOLD }
            .sortedByDescending { it.score }

        val finalPool = if (strictPool.isNotEmpty()) {
            strictPool
        } else {
            cleaned
                .filter { !it.hasHardContrast && it.score >= 0.0 }
                .sortedByDescending { it.score }
        }

        if (finalPool.isEmpty()) return emptyList()

        // Stage 3: Artist spacing enforcement (0 consecutive, max 2 per 10 slots)
        val recentArtistWindow = ArrayDeque<String>()
        existingQueue.takeLast(WINDOW_SIZE).forEach { q ->
            val key = normalizeArtistKey(q.resolvedArtists().firstOrNull()?.name ?: q.artist)
            if (key.isNotBlank()) recentArtistWindow.addLast(key)
        }
        var prevArtistKey = recentArtistWindow.lastOrNull().orEmpty()

        val selected = mutableListOf<Song>()
        val remaining = finalPool.toMutableList()
        val distinctArtistsInPool = remaining.map { it.primaryArtistKey }.filter { it.isNotBlank() }.toSet().size

        while (selected.size < maxCount && remaining.isNotEmpty()) {
            val pickIdx = remaining.indexOfFirst { cand ->
                val aKey = cand.primaryArtistKey
                if (aKey.isBlank()) return@indexOfFirst true
                val sameAsPrev = (aKey == prevArtistKey) && distinctArtistsInPool >= 2
                val windowCount = recentArtistWindow.count { it == aKey }
                !sameAsPrev && (windowCount < MAX_ARTIST_PER_WINDOW || distinctArtistsInPool < 2)
            }
            if (pickIdx < 0) {
                if (selected.isEmpty()) {
                    val nonConsecutiveIdx = remaining.indexOfFirst { it.primaryArtistKey != prevArtistKey }
                    val fallbackIdx = if (nonConsecutiveIdx >= 0) nonConsecutiveIdx else 0
                    val chosen = remaining.removeAt(fallbackIdx)
                    selected.add(chosen.song.copy(isAutoRadio = true))
                    if (chosen.primaryArtistKey.isNotBlank()) {
                        prevArtistKey = chosen.primaryArtistKey
                        recentArtistWindow.addLast(chosen.primaryArtistKey)
                        while (recentArtistWindow.size > WINDOW_SIZE) {
                            recentArtistWindow.removeFirst()
                        }
                    }
                    continue
                }
                break
            }

            val chosen = remaining.removeAt(pickIdx)
            selected.add(chosen.song.copy(isAutoRadio = true))
            if (chosen.primaryArtistKey.isNotBlank()) {
                prevArtistKey = chosen.primaryArtistKey
                recentArtistWindow.addLast(chosen.primaryArtistKey)
                while (recentArtistWindow.size > WINDOW_SIZE) {
                    recentArtistWindow.removeFirst()
                }
            }
        }

        return selected
    }

    /**
     * Manual "Tambah ke Antrean" inserts after all manual items and BEFORE the first `isAutoRadio = true` item.
     */
    fun findManualInsertIndex(queue: List<Song>, currentIndex: Int): Int {
        if (queue.isEmpty()) return 0
        val searchFrom = (currentIndex + 1).coerceIn(0, queue.size)
        for (i in searchFrom until queue.size) {
            if (queue[i].isAutoRadio) {
                return i
            }
        }
        return queue.size
    }

    fun isHardContrast(seed: GenreProfile, cand: GenreProfile): Boolean {
        if (GenreBucket.KOPLO_DANGDUT_REMIX in cand.buckets && GenreBucket.KOPLO_DANGDUT_REMIX !in seed.buckets) {
            return true
        }
        if (GenreBucket.FUNK_BRAZILIAN_PHONK in cand.buckets && GenreBucket.FUNK_BRAZILIAN_PHONK !in seed.buckets) {
            return true
        }
        if (GenreBucket.METAL_HARD_ROCK in cand.buckets && seed.buckets.none { it in ROCK_FAMILY_BUCKETS }) {
            return true
        }

        val seedIsRock = seed.buckets.any { it in ROCK_FAMILY_BUCKETS } &&
            seed.buckets.none { it in FAR_FROM_ROCK_BUCKETS }
        if (seedIsRock) {
            if (cand.buckets.any { it in FAR_FROM_ROCK_BUCKETS } &&
                cand.buckets.none { it in ROCK_FAMILY_BUCKETS }
            ) {
                return true
            }
            if (GenreBucket.LOFI_INSTRUMENTAL in cand.buckets &&
                GenreBucket.LOFI_INSTRUMENTAL !in seed.buckets &&
                seed.variant != ArrangementVariant.INSTRUMENTAL
            ) {
                return true
            }
        }

        val seedIsJapanese = GenreBucket.JROCK_ANIME_ROCK in seed.buckets || GenreBucket.JPOP_ANIME in seed.buckets
        if (seedIsJapanese) {
            if (GenreBucket.INDONESIAN_POP_INDIE in cand.buckets &&
                GenreBucket.JROCK_ANIME_ROCK !in cand.buckets &&
                GenreBucket.JPOP_ANIME !in cand.buckets
            ) {
                return true
            }
            if (GenreBucket.KPOP in cand.buckets &&
                GenreBucket.KPOP !in seed.buckets &&
                GenreBucket.JROCK_ANIME_ROCK !in cand.buckets &&
                GenreBucket.JPOP_ANIME !in cand.buckets
            ) {
                return true
            }
            if (cand.buckets.any { it in FAR_FROM_ROCK_BUCKETS } &&
                seed.buckets.none { it in FAR_FROM_ROCK_BUCKETS }
            ) {
                return true
            }
        }

        if (GenreBucket.LOFI_INSTRUMENTAL in seed.buckets &&
            seed.variant == ArrangementVariant.INSTRUMENTAL &&
            GenreBucket.LOFI_INSTRUMENTAL !in cand.buckets &&
            cand.variant != ArrangementVariant.INSTRUMENTAL
        ) {
            return true
        }
        return false
    }

    private fun computeSourceTrust(source: CandidateSource, sourceRank: Int): Double {
        val rank = sourceRank.coerceAtLeast(0)
        return when (source) {
            CandidateSource.SEED_RADIO_INITIAL -> maxOf(0.0, 14.0 - rank * 0.7)
            CandidateSource.SIMILAR_ARTIST_TOP -> maxOf(6.0, 16.0 - rank * 0.8)
            CandidateSource.RELATED_PLAYLIST -> maxOf(4.0, 12.0 - rank * 0.5)
            CandidateSource.RELATED_TAB_SONG -> maxOf(2.0, 10.0 - rank * 0.5)
            CandidateSource.REANCHORED_RADIO -> maxOf(0.0, 10.0 - rank * 0.6)
            CandidateSource.RADIO_CONTINUATION -> maxOf(-8.0, 4.0 - rank * 0.6)
        }
    }

    private fun computeBucketAffinity(
        anchorBuckets: Set<GenreBucket>,
        candBuckets: Set<GenreBucket>
    ): Double {
        if (anchorBuckets.isEmpty() || candBuckets.isEmpty()) return 0.0
        val overlap = anchorBuckets.intersect(candBuckets).size
        if (overlap > 0) {
            return 45.0 + ((overlap - 1) * 10.0)
        }

        var best = -55.0
        for (a in anchorBuckets) {
            for (c in candBuckets) {
                val pairScore = when {
                    (a == GenreBucket.JROCK_ANIME_ROCK && c == GenreBucket.ROCK_ALT) ||
                        (a == GenreBucket.ROCK_ALT && c == GenreBucket.JROCK_ANIME_ROCK) -> 30.0
                    (a == GenreBucket.JROCK_ANIME_ROCK && c == GenreBucket.JPOP_ANIME) ||
                        (a == GenreBucket.JPOP_ANIME && c == GenreBucket.JROCK_ANIME_ROCK) -> 24.0
                    (a == GenreBucket.METAL_HARD_ROCK && (c == GenreBucket.ROCK_ALT || c == GenreBucket.JROCK_ANIME_ROCK)) ||
                        ((a == GenreBucket.ROCK_ALT || a == GenreBucket.JROCK_ANIME_ROCK) && c == GenreBucket.METAL_HARD_ROCK) -> 18.0
                    (a == GenreBucket.INDONESIAN_POP_INDIE && c == GenreBucket.WESTERN_POP_RNB) ||
                        (a == GenreBucket.WESTERN_POP_RNB && c == GenreBucket.INDONESIAN_POP_INDIE) -> 12.0
                    (a == GenreBucket.WESTERN_POP_RNB && c == GenreBucket.ROCK_ALT) ||
                        (a == GenreBucket.ROCK_ALT && c == GenreBucket.WESTERN_POP_RNB) -> 4.0
                    else -> -55.0
                }
                if (pairScore > best) best = pairScore
            }
        }
        return best
    }

    private fun computeCompatibility(
        anchor: GenreProfile,
        candSong: Song,
        cand: GenreProfile,
        relatedSongIds: Set<String>,
        checkSimilarArtists: Boolean
    ): Double {
        var score = computeBucketAffinity(anchor.buckets, cand.buckets)

        score += when {
            anchor.scene == cand.scene -> {
                if (anchor.scene == ScriptScene.LATIN_GLOBAL) 5.0 else 15.0
            }
            anchor.scene == ScriptScene.JAPANESE && cand.scene == ScriptScene.INDONESIAN -> -45.0
            anchor.scene == ScriptScene.KOREAN && cand.scene == ScriptScene.INDONESIAN -> -30.0
            anchor.scene == ScriptScene.JAPANESE && cand.scene == ScriptScene.LATIN_GLOBAL -> {
                if (GenreBucket.ROCK_ALT in cand.buckets || cand.buckets.isEmpty()) 0.0 else -15.0
            }
            else -> 0.0
        }

        score += when {
            anchor.variant == cand.variant -> 10.0
            anchor.variant == ArrangementVariant.STUDIO && cand.variant == ArrangementVariant.REMIX -> -45.0
            anchor.variant == ArrangementVariant.STUDIO && cand.variant == ArrangementVariant.LIVE -> -15.0
            else -> 0.0
        }

        if (checkSimilarArtists) {
            val candArtistIds = candSong.resolvedArtists().mapNotNull { it.browseId }.toSet()
            val candArtistNames = candSong.resolvedArtists().map { normalizeArtistKey(it.name) }.toSet()
            if (candArtistIds.any { it in anchor.similarArtistIds } ||
                candArtistNames.any { it in anchor.similarArtistNames }
            ) {
                score += 25.0
            }
        }

        if (candSong.videoId in relatedSongIds) {
            score += 12.0
        }

        return score
    }

    private fun hasMatch(haystackLower: String, pattern: Regex): Boolean {
        return pattern.containsMatchIn(haystackLower)
    }

    fun normalizeArtistKey(raw: String): String {
        val cleaned = raw.lowercase()
            .replace(Regex("""\s*[-–—]\s*topic\s*$"""), "")
            .replace(NON_ALNUM_REGEX, " ")
        return MULTI_SPACE_REGEX.replace(cleaned, " ").trim()
    }
}

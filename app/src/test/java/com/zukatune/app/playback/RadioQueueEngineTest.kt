package com.zukatune.app.playback

import com.zukatune.app.model.ArtistRef
import com.zukatune.app.model.ArtistSummary
import com.zukatune.app.model.RelatedContext
import com.zukatune.app.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioQueueEngineTest {

    private fun song(
        id: String,
        title: String,
        artist: String,
        duration: Int = 210,
        browseId: String? = null,
        isAutoRadio: Boolean = false
    ) = Song(
        videoId = id,
        title = title,
        artist = artist,
        durationSeconds = duration,
        artistBrowseId = browseId,
        artists = listOf(ArtistRef(artist, browseId)),
        isAutoRadio = isAutoRadio
    )

    @Test
    fun `indo indie seed prioritizes coherent indie pop and penalizes koplo, phonk, and metal`() {
        val seed = song("seed1", "Hati-Hati di Jalan", "Tulus", 242, "UC_TULUS")
        val related = RelatedContext(
            similarArtists = listOf(
                ArtistSummary("Hindia", "UC_HINDIA"),
                ArtistSummary("Nadin Amizah", "UC_NADIN"),
                ArtistSummary("Pamungkas", "UC_PAM")
            ),
            playlistTitles = listOf("Indonesian Indie Chill", "Pop Balada Indonesia")
        )

        val candidates = listOf(
            song("koplo1", "Rungkad (DJ Koplo Remix Full Bass)", "Happy Asmara", 250),
            song("phonk1", "Murder In My Mind (Drift Phonk)", "Kordhell", 145),
            song("metal1", "Master of Puppets", "Metallica", 515),
            song("indie1", "Evaluasi", "Hindia", 191, "UC_HINDIA"),
            song("indie2", "Bertaut", "Nadin Amizah", 316, "UC_NADIN"),
            song("indie3", "To the Bone", "Pamungkas", 344, "UC_PAM"),
            song("indie4", "Monokrom", "Tulus", 215, "UC_TULUS"),
            song("indie5", "Tak Segampang Itu", "Anggi Marito", 230),
            song("indie6", "Sial", "Mahalini", 243),
            song("indie7", "Komang", "Raim Laode", 222)
        )

        val picked = RadioQueueEngine.selectNextBatch(
            seedSong = seed,
            lastTrack = seed,
            candidates = candidates,
            relatedContext = related,
            existingQueue = listOf(seed),
            maxCount = 10
        )

        assertEquals(7, picked.size)
        val pickedIds = picked.map { it.videoId }.toSet()
        assertFalse("Koplo remix must be filtered out", "koplo1" in pickedIds)
        assertFalse("Phonk must be filtered out", "phonk1" in pickedIds)
        assertFalse("Metal must be filtered out", "metal1" in pickedIds)
        assertTrue(picked.all { it.isAutoRadio })
    }

    @Test
    fun `jpop anime seed rejects trending koplo and indo pop drift`() {
        val seed = song("jp0", "アイドル (Idol)", "YOASOBI", 213, "UC_YOASOBI")
        val related = RelatedContext(
            similarArtists = listOf(ArtistSummary("Ado", "UC_ADO"), ArtistSummary("Kenshi Yonezu", "UC_KENSHI")),
            playlistTitles = listOf("J-Pop Anime Hits")
        )
        val candidates = listOf(
            song("koplo", "Cikini Gondangdia DJ Koplo", "DJ Desa", 230),
            song("jp1", "うっせぇわ (Usseewa)", "Ado", 206, "UC_ADO"),
            song("jp2", "KICK BACK", "Kenshi Yonezu", 193, "UC_KENSHI"),
            song("jp3", "怪物 (Monster)", "YOASOBI", 205, "UC_YOASOBI"),
            song("jp4", "NIGHT DANCER", "imase", 210),
            song("jp5", "Bling-Bang-Bang-Born", "Creepy Nuts", 168),
            song("jp6", "Subtitle", "Official HIGE DANdism", 308)
        )

        val picked = RadioQueueEngine.selectNextBatch(
            seedSong = seed,
            lastTrack = seed,
            candidates = candidates,
            relatedContext = related,
            existingQueue = listOf(seed),
            maxCount = 10
        )

        assertTrue(picked.size >= 5)
        assertFalse(picked.any { it.videoId == "koplo" })
    }

    @Test
    fun `filters off-variants, deduplicates videoId and semantic title-artist, and enforces artist spacing`() {
        val seed = song("s0", "Monokrom", "Tulus", 215)
        val candidates = listOf(
            song("short1", "Interlude", "Hindia", 30), // <45s
            song("long1", "1 Hour Mix", "Various", 3600), // >600s
            song("karaoke1", "Evaluasi (Karaoke Version)", "Hindia", 190),
            song("sped1", "Evaluasi (Sped Up)", "Hindia", 160),
            song("dup_mv", "Hati-Hati di Jalan (Official Video)", "Tulus", 242),
            song("dup_aud", "Hati-Hati di Jalan (Official Audio)", "Tulus - Topic", 242),
            song("a1", "Lagu A1", "Artis A", 200),
            song("a2", "Lagu A2", "Artis A", 205),
            song("a3", "Lagu A3", "Artis A", 210),
            song("b1", "Lagu B1", "Artis B", 215),
            song("c1", "Lagu C1", "Artis C", 220),
            song("d1", "Lagu D1", "Artis D", 225)
        )

        val picked = RadioQueueEngine.selectNextBatch(
            seedSong = seed,
            lastTrack = seed,
            candidates = candidates,
            existingQueue = listOf(seed),
            maxCount = 10
        )

        val ids = picked.map { it.videoId }
        assertFalse("short1" in ids)
        assertFalse("long1" in ids)
        assertFalse("karaoke1" in ids)
        assertFalse("sped1" in ids)

        // Semantic dedup: at most one of dup_mv / dup_aud
        val hatiCount = ids.count { it == "dup_mv" || it == "dup_aud" }
        assertEquals(1, hatiCount)

        // Zero consecutive same-artist violations & max 2 per 10 slots
        for (i in 1 until picked.size) {
            assertFalse(
                "Consecutive same artist at index $i: ${picked[i].artist}",
                picked[i].artist.equals(picked[i - 1].artist, ignoreCase = true)
            )
        }
        assertTrue(picked.count { it.artist == "Artis A" } <= 2)
    }

    @Test
    fun `recent history cooldown demotes recently played tracks`() {
        val seed = song("s0", "Hati-Hati di Jalan", "Tulus", 242)
        val recentTrack = song("rec1", "Monokrom", "Tulus", 215)
        val freshTrack = song("fresh1", "Sepatu", "Tulus", 220)

        val picked = RadioQueueEngine.selectNextBatch(
            seedSong = seed,
            lastTrack = seed,
            candidates = listOf(recentTrack, freshTrack),
            existingQueue = listOf(seed),
            recentHistoryIds = setOf("rec1"),
            maxCount = 2
        )

        assertEquals(2, picked.size)
        assertEquals("fresh1", picked.first().videoId)
    }

    @Test
    fun `manual addToQueue inserts before first auto-radio item`() {
        val queue = listOf(
            song("s0", "Seed", "Artis 0", isAutoRadio = false),
            song("m1", "Manual 1", "Artis 1", isAutoRadio = false),
            song("r1", "Radio 1", "Artis 2", isAutoRadio = true),
            song("r2", "Radio 2", "Artis 3", isAutoRadio = true)
        )

        val insertIdx = RadioQueueEngine.findManualInsertIndex(queue, currentIndex = 0)
        assertEquals(2, insertIdx)

        // When no auto-radio items exist yet, appends to end
        val manualOnly = queue.take(2)
        assertEquals(2, RadioQueueEngine.findManualInsertIndex(manualOnly, currentIndex = 0))
    }

    @Test
    fun `jrock seed with Latin titles blocks EDM, Brazilian funk, phonk, and emo rap across slots 7+`() {
        val seed = song("jr0", "Silhouette", "KANA-BOON", 240, "UC_KANABOON")
        val related = RelatedContext(
            similarArtists = listOf(
                ArtistSummary("ASIAN KUNG-FU GENERATION", "UC_AKFG"),
                ArtistSummary("SPYAIR", "UC_SPYAIR"),
                ArtistSummary("ONE OK ROCK", "UC_OOR")
            ),
            playlistTitles = listOf("J-Rock Anime Anthems", "Japanese Rock Essentials")
        )

        val candidates = listOf(
            song("jr1", "Haruka Kanata", "ASIAN KUNG-FU GENERATION", 242, "UC_AKFG"),
            song("jr2", "Imagination", "SPYAIR", 178, "UC_SPYAIR"),
            song("jr3", "The Beginning", "ONE OK ROCK", 295, "UC_OOR"),
            song("jr4", "GO!!!", "FLOW", 239),
            song("jr5", "Sign", "FLOW", 236),
            song("jr6", "Inferno", "Mrs. GREEN APPLE", 213),
            song("jr7", "Aoi Shiori", "Galileo Galilei", 290), // Unknown Latin-titled J-Rock from YT initial mix
            song("jr8", "Diver", "NICO Touches the Walls", 245), // Unknown Latin-titled J-Rock from YT initial mix
            song("edm1", "Faded", "Alan Walker", 212),
            song("edm2", "Bangarang", "Skrillex", 215),
            song("edm3", "Alone", "Marshmello", 273),
            song("edm4", "Scary Monsters and Nice Sprites", "Skrillex", 243),
            song("funk1", "MONTAGEM CORAL", "DJ Holanda", 160),
            song("funk2", "Automotivo Bibi Fogosa", "Bibi Babydoll", 150),
            song("funk3", "Phonk Brasileiro Funk", "MC GW", 155),
            song("phonk1", "Sahara (Drift Phonk)", "Hensonn", 170),
            song("emorap1", "Lucid Dreams", "Juice WRLD", 239),
            song("emorap2", "Star Shopping", "Lil Peep", 142),
            song("emorap3", "SAD!", "XXXTENTACION", 166),
            song("koplo1", "Rungkad Koplo", "Happy Asmara", 240)
        )

        val picked = RadioQueueEngine.selectNextBatch(
            seedSong = seed,
            lastTrack = seed,
            candidates = candidates,
            relatedContext = related,
            existingQueue = listOf(seed),
            maxCount = 12
        )

        val pickedIds = picked.map { it.videoId }.toSet()
        assertTrue("Expected clean J-Rock tracks in queue, got ${picked.size}", picked.size >= 7)
        val forbidden = setOf("edm1", "edm2", "edm3", "edm4", "funk1", "funk2", "funk3", "phonk1", "emorap1", "emorap2", "emorap3", "koplo1")
        assertTrue("Far genres leaked into J-Rock queue: ${pickedIds intersect forbidden}", (pickedIds intersect forbidden).isEmpty())
    }

    @Test
    fun `western rock seed blocks far-off EDM, funk, and emo rap while allowing rock-adjacent tracks`() {
        val seed = song("rk0", "Numb", "Linkin Park", 187, "UC_LP")
        val related = RelatedContext(
            similarArtists = listOf(
                ArtistSummary("My Chemical Romance", "UC_MCR"),
                ArtistSummary("Paramore", "UC_PARAMORE"),
                ArtistSummary("Foo Fighters", "UC_FOO")
            ),
            playlistTitles = listOf("2000s Alternative Rock", "Modern Rock Hits")
        )

        val candidates = listOf(
            song("rk1", "Welcome to the Black Parade", "My Chemical Romance", 311, "UC_MCR"),
            song("rk2", "Misery Business", "Paramore", 211, "UC_PARAMORE"),
            song("rk3", "Everlong", "Foo Fighters", 250, "UC_FOO"),
            song("rk4", "Supermassive Black Hole", "Muse", 209),
            song("rk5", "The Beginning", "ONE OK ROCK", 295), // J-Rock is rock-adjacent
            song("rk6", "Master of Puppets", "Metallica", 515), // Metal/Hard Rock allowed on Rock seed
            song("edm1", "Animals", "Martin Garrix", 304),
            song("edm2", "Closer (Club Mix)", "The Chainsmokers", 245),
            song("funk1", "Montagem Mysterious Game", "LXNGVX", 140),
            song("funk2", "Baile Funk Mandelao", "MC Kevin", 160),
            song("emorap1", "All Girls Are The Same", "Juice WRLD", 165),
            song("emorap2", "Awful Things", "Lil Peep", 214),
            song("hiphop1", "SICKO MODE", "Travis Scott", 312),
            song("koplo1", "Ojo Dibandingke (DJ Koplo)", "Denny Caknan", 240)
        )

        val picked = RadioQueueEngine.selectNextBatch(
            seedSong = seed,
            lastTrack = seed,
            candidates = candidates,
            relatedContext = related,
            existingQueue = listOf(seed),
            maxCount = 12
        )

        val pickedIds = picked.map { it.videoId }.toSet()
        assertEquals(6, picked.size)
        assertTrue("rk1" in pickedIds)
        assertTrue("rk2" in pickedIds)
        assertTrue("rk3" in pickedIds)
        assertTrue("rk4" in pickedIds)
        assertTrue("rk5" in pickedIds)
        assertTrue("rk6" in pickedIds)
        assertFalse("edm1" in pickedIds)
        assertFalse("edm2" in pickedIds)
        assertFalse("funk1" in pickedIds)
        assertFalse("funk2" in pickedIds)
        assertFalse("emorap1" in pickedIds)
        assertFalse("emorap2" in pickedIds)
        assertFalse("hiphop1" in pickedIds)
        assertFalse("koplo1" in pickedIds)
    }

    @Test
    fun `multi-batch simulation preserves rock coherence past queue index 7 when continuation drifts`() {
        val seed = song("s0", "R U Mine?", "Arctic Monkeys", 201, "UC_AM")
        val related = RelatedContext(
            similarArtists = listOf(
                ArtistSummary("The Strokes", "UC_STROKES"),
                ArtistSummary("Muse", "UC_MUSE"),
                ArtistSummary("Franz Ferdinand", "UC_FF")
            ),
            playlistTitles = listOf("Indie Rock Anthems")
        )

        val batch1Candidates = listOf(
            RadioCandidate(song("r1", "Reptilia", "The Strokes", 219, "UC_STROKES"), CandidateSource.SEED_RADIO_INITIAL, 0),
            RadioCandidate(song("r2", "Hysteria", "Muse", 227, "UC_MUSE"), CandidateSource.SEED_RADIO_INITIAL, 1),
            RadioCandidate(song("r3", "Take Me Out", "Franz Ferdinand", 237, "UC_FF"), CandidateSource.SEED_RADIO_INITIAL, 2),
            RadioCandidate(song("r4", "Mr. Brightside", "The Killers", 222), CandidateSource.SEED_RADIO_INITIAL, 3),
            RadioCandidate(song("r5", "Last Nite", "The Strokes", 193, "UC_STROKES"), CandidateSource.SEED_RADIO_INITIAL, 4),
            RadioCandidate(song("r6", "Starlight", "Muse", 240, "UC_MUSE"), CandidateSource.SEED_RADIO_INITIAL, 5),
            RadioCandidate(song("r7", "Come a Little Closer", "Cage the Elephant", 229), CandidateSource.SEED_RADIO_INITIAL, 6),
            RadioCandidate(song("r8", "Lonely Boy", "The Black Keys", 193), CandidateSource.SEED_RADIO_INITIAL, 7)
        )

        val batch1 = RadioQueueEngine.selectNextBatchFromCandidates(
            seedSong = seed,
            lastTrack = seed,
            candidates = batch1Candidates,
            relatedContext = related,
            existingQueue = listOf(seed),
            maxCount = 8
        )
        assertEquals(8, batch1.size)

        val queueAfterBatch1 = listOf(seed) + batch1

        // Batch 2 continuation is 80% EDM/Funk/Emo-Rap drift, supplemented by SIMILAR_ARTIST_TOP
        val batch2Candidates = listOf(
            RadioCandidate(song("drift_edm1", "Titanium", "David Guetta", 245), CandidateSource.RADIO_CONTINUATION, 0),
            RadioCandidate(song("drift_edm2", "Wake Me Up", "Avicii", 249), CandidateSource.RADIO_CONTINUATION, 1),
            RadioCandidate(song("drift_funk1", "Montagem Phonk", "Kordhell", 150), CandidateSource.RADIO_CONTINUATION, 2),
            RadioCandidate(song("drift_funk2", "Funk Carioca Mix", "DJ Arana", 165), CandidateSource.RADIO_CONTINUATION, 3),
            RadioCandidate(song("drift_emo1", "Robbery", "Juice WRLD", 240), CandidateSource.RADIO_CONTINUATION, 4),
            RadioCandidate(song("drift_emo2", "Save That Shit", "Lil Peep", 231), CandidateSource.RADIO_CONTINUATION, 5),
            RadioCandidate(song("drift_emo3", "Moonlight", "XXXTENTACION", 135), CandidateSource.RADIO_CONTINUATION, 6),
            RadioCandidate(song("drift_edm3", "Levels", "Avicii", 200), CandidateSource.RADIO_CONTINUATION, 7),
            RadioCandidate(song("sim1", "The Adults Are Talking", "The Strokes", 309, "UC_STROKES"), CandidateSource.SIMILAR_ARTIST_TOP, 0),
            RadioCandidate(song("sim2", "Time Is Running Out", "Muse", 236, "UC_MUSE"), CandidateSource.SIMILAR_ARTIST_TOP, 1),
            RadioCandidate(song("sim3", "Do I Wanna Know?", "Arctic Monkeys", 272, "UC_AM"), CandidateSource.SIMILAR_ARTIST_TOP, 2),
            RadioCandidate(song("sim4", "No One Knows", "Queens of the Stone Age", 278), CandidateSource.SIMILAR_ARTIST_TOP, 3),
            RadioCandidate(song("sim5", "Uprising", "Muse", 304, "UC_MUSE"), CandidateSource.SIMILAR_ARTIST_TOP, 4),
            RadioCandidate(song("sim6", "Fluorescent Adolescent", "Arctic Monkeys", 177, "UC_AM"), CandidateSource.SIMILAR_ARTIST_TOP, 5)
        )

        val batch2 = RadioQueueEngine.selectNextBatchFromCandidates(
            seedSong = seed,
            lastTrack = queueAfterBatch1.last(),
            candidates = batch2Candidates,
            relatedContext = related,
            existingQueue = queueAfterBatch1,
            maxCount = 8
        )

        val batch2Ids = batch2.map { it.videoId }.toSet()
        assertTrue("Expected clean rock tracks in batch 2, got $batch2Ids", batch2.size >= 4)
        assertTrue("No drifted continuation songs allowed in batch 2", batch2Ids.none { it.startsWith("drift_") })
    }

    @Test
    fun `drifted or manual off-genre lastTrack does not hijack auto-radio anchor`() {
        val seed = song("jr0", "Gurenge", "LiSA", 237, "UC_LISA")
        val offGenreLastTrack = song("manual_edm", "Faded", "Alan Walker", 212)

        val candidates = listOf(
            song("jr1", "The Beginning", "ONE OK ROCK", 295),
            song("jr2", "Silhouette", "KANA-BOON", 240),
            song("edm1", "Alone", "Marshmello", 273),
            song("edm2", "Spectre", "Alan Walker", 230),
            song("funk1", "Automotivo Funk", "MC Kevin", 150)
        )

        val picked = RadioQueueEngine.selectNextBatch(
            seedSong = seed,
            lastTrack = offGenreLastTrack,
            candidates = candidates,
            existingQueue = listOf(seed, offGenreLastTrack),
            maxCount = 5
        )

        val pickedIds = picked.map { it.videoId }
        assertEquals(listOf("jr1", "jr2"), pickedIds)
    }

    @Test
    fun `100 percent hard-contrast pool returns emptyList instead of leaking off-genre tracks`() {
        val seed = song("rk0", "Everlong", "Foo Fighters", 250)
        val allDrifted = listOf(
            song("edm1", "Animals", "Martin Garrix", 304),
            song("funk1", "Montagem Funk", "DJ Holanda", 160),
            song("phonk1", "Murder In My Mind (Drift Phonk)", "Kordhell", 145),
            song("emo1", "Lucid Dreams", "Juice WRLD", 239),
            song("koplo1", "Rungkad Koplo Remix", "Happy Asmara", 250)
        )

        val picked = RadioQueueEngine.selectNextBatch(
            seedSong = seed,
            lastTrack = seed,
            candidates = allDrifted,
            existingQueue = listOf(seed),
            maxCount = 10
        )

        assertTrue("Expected emptyList rather than leaking hard-contrast tracks", picked.isEmpty())
    }

    @Test
    fun `YT Music initial rank order is preserved among unclassified candidates`() {
        val seed = song("rk0", "Smells Like Teen Spirit", "Nirvana", 301)
        val unclassifiedInitial = listOf(
            RadioCandidate(song("u0", "Crimson Echo", "Paper Lanterns", 205), CandidateSource.SEED_RADIO_INITIAL, 0),
            RadioCandidate(song("u1", "Static Harbour", "Glass Tide", 215), CandidateSource.SEED_RADIO_INITIAL, 1),
            RadioCandidate(song("u2", "Velvet Asphalt", "Northbound Signals", 220), CandidateSource.SEED_RADIO_INITIAL, 2),
            RadioCandidate(song("u3", "Broken Horizon", "Silver Coast", 198), CandidateSource.SEED_RADIO_INITIAL, 3)
        )

        val picked = RadioQueueEngine.selectNextBatchFromCandidates(
            seedSong = seed,
            lastTrack = seed,
            candidates = unclassifiedInitial,
            existingQueue = listOf(seed),
            maxCount = 4
        )

        assertEquals(listOf("u0", "u1", "u2", "u3"), picked.map { it.videoId })
    }

    @Test
    fun `isSeedPlaylistCompatible accepts rock and jrock playlists and rejects generic or far-off playlists`() {
        val jrockSeed = RadioQueueEngine.extractProfile(
            song("jr0", "Silhouette", "KANA-BOON", 240)
        )
        assertTrue(RadioQueueEngine.isSeedPlaylistCompatible(jrockSeed, "J-Rock Anime Anthems", "KANA-BOON"))
        assertTrue(RadioQueueEngine.isSeedPlaylistCompatible(jrockSeed, "2000s Alternative Rock", "KANA-BOON"))
        assertFalse(RadioQueueEngine.isSeedPlaylistCompatible(jrockSeed, "Brazilian Phonk & Funk 2026", "KANA-BOON"))
        assertFalse(RadioQueueEngine.isSeedPlaylistCompatible(jrockSeed, "EDM Festival Workout", "KANA-BOON"))
        assertFalse(RadioQueueEngine.isSeedPlaylistCompatible(jrockSeed, "Viral TikTok Mix", "KANA-BOON"))
    }
}

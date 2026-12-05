package com.zukatune.desktop

import com.zukatune.app.data.lyrics.LyricsCacheRecord
import com.zukatune.app.model.ArtistRef
import com.zukatune.app.model.Song
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopDatabaseTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `records play history, toggles likes, manages playlists, and stores lyrics offsets`() = runBlocking {
        val paths = PortablePaths.forDataDir(tempFolder.newFolder("db-data"))
        DesktopDatabase(paths.dbFile).use { db ->
            val song = Song(
                videoId = "vid_abc",
                title = "Pretender",
                artist = "Official HIGE DANdism",
                album = "Traveler",
                durationSeconds = 326,
                artistBrowseId = "UC123",
                artists = listOf(ArtistRef("Official HIGE DANdism", "UC123"))
            )

            db.recordPlay(song, timestampMs = 1_000L)
            db.recordPlay(song, timestampMs = 2_000L)
            val history = db.getHistory(10)
            assertEquals(1, history.size)
            assertEquals("vid_abc", history.first().videoId)

            val frequent = db.getFrequentArtists(10)
            assertEquals(1, frequent.size)
            assertEquals(2, frequent.first().totalPlays)
            assertEquals("UC123", frequent.first().artistBrowseId)

            assertTrue(db.toggleLike(song))
            assertEquals(1, db.getLikedSongs().size)
            assertFalse(db.toggleLike(song))
            assertEquals(0, db.getLikedSongs().size)

            val plId = db.createPlaylist("J-Rock Mix")
            db.addSongToPlaylist(plId, song)
            val pls = db.getPlaylistsWithSongs()
            assertEquals(1, pls.size)
            assertEquals("J-Rock Mix", pls.first().name)
            assertEquals(1, pls.first().songs.size)

            db.removeSongFromPlaylist(plId, "vid_abc")
            assertEquals(0, db.getPlaylistsWithSongs().first().songs.size)
            db.deletePlaylist(plId)
            assertTrue(db.getPlaylistsWithSongs().isEmpty())

            db.upsert(
                LyricsCacheRecord(
                    videoId = "vid_abc",
                    syncedLrc = "[00:01.00]Kimi no unmei no hito wa boku janai",
                    plainText = "Kimi no unmei no hito wa boku janai",
                    source = "LrcLib",
                    updatedAt = 5_000L,
                    offsetMs = 500L
                )
            )
            assertEquals(500L, db.getOffset("vid_abc"))
            db.updateOffset("vid_abc", -1500L)
            assertEquals(-1500L, db.getOffset("vid_abc"))
            assertNotNull(db.get("vid_abc"))

            db.setSetting("audio_quality", "MEDIUM")
            assertEquals("MEDIUM", db.getSetting("audio_quality"))
            db.deleteSetting("audio_quality")
            assertNull(db.getSetting("audio_quality"))
        }
    }
}

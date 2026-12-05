package com.zukatune.app.data.db

import androidx.sqlite.db.SupportSQLiteDatabase
import com.zukatune.app.model.ArtistRef
import com.zukatune.app.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class AppDatabaseMigrationTest {

    @Test
    fun `MIGRATION_1_2 alters schemas non-destructively and clears only stale lyrics_cache`() {
        val executedSql = mutableListOf<String>()
        val fakeDb = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql.add(args[0].toString().trim())
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        assertEquals(1, AppDatabase.MIGRATION_1_2.startVersion)
        assertEquals(2, AppDatabase.MIGRATION_1_2.endVersion)

        AppDatabase.MIGRATION_1_2.migrate(fakeDb)

        assertTrue(executedSql.any { it.equals("ALTER TABLE songs ADD COLUMN artistBrowseId TEXT", ignoreCase = true) })
        assertTrue(executedSql.any { it.equals("ALTER TABLE lyrics_cache ADD COLUMN offsetMs INTEGER NOT NULL DEFAULT 0", ignoreCase = true) })
        assertTrue(executedSql.any { it.equals("DELETE FROM lyrics_cache", ignoreCase = true) })

        val joined = executedSql.joinToString("\n").lowercase()
        assertFalse("Must never drop tables", joined.contains("drop table"))
        assertFalse("Must never delete user songs", joined.contains("delete from songs"))
        assertFalse("Must never delete user playlists", joined.contains("delete from playlists"))
        assertFalse("Must never delete playlist_songs", joined.contains("delete from playlist_songs"))
    }

    @Test
    fun `SongEntity preserves artistBrowseId across round-trip conversion`() {
        val song = Song(
            videoId = "E7kHvjvU6JY",
            title = "Hati-Hati di Jalan",
            artist = "Tulus",
            album = "Manusia",
            durationSeconds = 242,
            artistBrowseId = "UC_TULUS_123",
            artists = listOf(ArtistRef("Tulus", "UC_TULUS_123"))
        )
        val entity = SongEntity.fromSong(song, isLiked = true, lastPlayedAt = 1000L, playCount = 3)
        assertEquals("UC_TULUS_123", entity.artistBrowseId)

        val roundTrip = entity.toSong()
        assertEquals("UC_TULUS_123", roundTrip.artistBrowseId)
        assertEquals("Tulus", roundTrip.artist)
        assertEquals("UC_TULUS_123", roundTrip.artists.firstOrNull()?.browseId)
    }

    @Test
    fun `MIGRATION_3_4 clears only stale non-manual lyrics and extra cache without touching library`() {
        val executedSql = mutableListOf<String>()
        val fakeDb = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql.add(args[0].toString().trim())
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        assertEquals(3, AppDatabase.MIGRATION_3_4.startVersion)
        assertEquals(4, AppDatabase.MIGRATION_3_4.endVersion)

        AppDatabase.MIGRATION_3_4.migrate(fakeDb)

        assertTrue(executedSql.any { it.equals("DELETE FROM lyrics_cache WHERE source NOT LIKE 'Manual%'", ignoreCase = true) })
        assertTrue(executedSql.any { it.equals("DELETE FROM lyrics_extra_cache", ignoreCase = true) })

        val joined = executedSql.joinToString("\n").lowercase()
        assertFalse("Must never drop tables", joined.contains("drop table"))
        assertFalse("Must never delete user songs", joined.contains("delete from songs"))
        assertFalse("Must never delete user playlists", joined.contains("delete from playlists"))
        assertFalse("Must never delete playlist_songs", joined.contains("delete from playlist_songs"))
    }
}

package com.zukatune.desktop

import com.zukatune.app.data.lyrics.LyricsCacheRecord
import com.zukatune.app.data.lyrics.LyricsCacheStore
import com.zukatune.app.model.ArtistRef
import com.zukatune.app.model.Song
import java.io.Closeable
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.Statement

/**
 * Portable SQLite persistence layer backed by `sqlite-jdbc`.
 * Schema mirrors Android's Room v3 database (`songs`, `lyrics_cache`,
 * `lyrics_extra_cache`, `playlists`, `playlist_songs`) plus a `settings` table.
 */
class DesktopDatabase(dbFile: File) : LyricsCacheStore, Closeable {

    private val dbLock = Any()
    private val connection: Connection

    init {
        dbFile.parentFile?.mkdirs()
        Class.forName("org.sqlite.JDBC")
        connection = DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}")
        synchronized(dbLock) {
            connection.createStatement().use { st ->
                st.execute("PRAGMA journal_mode=WAL")
                st.execute("PRAGMA foreign_keys=ON")
                st.execute("PRAGMA busy_timeout=5000")
                st.execute(
                    """
                    CREATE TABLE IF NOT EXISTS songs (
                        videoId TEXT PRIMARY KEY NOT NULL,
                        title TEXT NOT NULL,
                        artist TEXT NOT NULL,
                        album TEXT NOT NULL DEFAULT '',
                        durationSeconds INTEGER NOT NULL DEFAULT 0,
                        thumbnailUrl TEXT NOT NULL DEFAULT '',
                        isLiked INTEGER NOT NULL DEFAULT 0,
                        lastPlayedAt INTEGER NOT NULL DEFAULT 0,
                        playCount INTEGER NOT NULL DEFAULT 0,
                        artistBrowseId TEXT
                    )
                    """.trimIndent()
                )
                st.execute(
                    """
                    CREATE TABLE IF NOT EXISTS lyrics_cache (
                        videoId TEXT PRIMARY KEY NOT NULL,
                        syncedLrc TEXT,
                        plainText TEXT NOT NULL,
                        source TEXT NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        offsetMs INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent()
                )
                st.execute(
                    """
                    CREATE TABLE IF NOT EXISTS lyrics_extra_cache (
                        videoId TEXT PRIMARY KEY NOT NULL,
                        json TEXT NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                st.execute(
                    """
                    CREATE TABLE IF NOT EXISTS playlists (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        name TEXT NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                st.execute(
                    """
                    CREATE TABLE IF NOT EXISTS playlist_songs (
                        playlistId INTEGER NOT NULL,
                        videoId TEXT NOT NULL,
                        addedAt INTEGER NOT NULL,
                        PRIMARY KEY (playlistId, videoId),
                        FOREIGN KEY (playlistId) REFERENCES playlists(id) ON DELETE CASCADE,
                        FOREIGN KEY (videoId) REFERENCES songs(videoId) ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                st.execute("CREATE INDEX IF NOT EXISTS index_playlist_songs_videoId ON playlist_songs(videoId)")
                st.execute(
                    """
                    CREATE TABLE IF NOT EXISTS settings (
                        key TEXT PRIMARY KEY NOT NULL,
                        value TEXT NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }
    }

    // ---- Songs ----

    fun getAllSongs(): List<SongRecord> = synchronized(dbLock) {
        val out = mutableListOf<SongRecord>()
        connection.createStatement().use { st ->
            st.executeQuery("SELECT * FROM songs").use { rs ->
                while (rs.next()) out.add(rs.toSongRecord())
            }
        }
        out
    }

    fun getById(videoId: String): SongRecord? = synchronized(dbLock) {
        connection.prepareStatement("SELECT * FROM songs WHERE videoId = ? LIMIT 1").use { ps ->
            ps.setString(1, videoId)
            ps.executeQuery().use { rs ->
                if (rs.next()) rs.toSongRecord() else null
            }
        }
    }

    fun getHistory(limit: Int = 40): List<Song> = synchronized(dbLock) {
        val out = mutableListOf<Song>()
        connection.prepareStatement(
            "SELECT * FROM songs WHERE lastPlayedAt > 0 ORDER BY lastPlayedAt DESC LIMIT ?"
        ).use { ps ->
            ps.setInt(1, limit)
            ps.executeQuery().use { rs ->
                while (rs.next()) out.add(rs.toSongRecord().toSong())
            }
        }
        out
    }

    fun getRecentHistoryIds(limit: Int = 30): Set<String> = synchronized(dbLock) {
        val out = HashSet<String>()
        connection.prepareStatement(
            "SELECT videoId FROM songs WHERE lastPlayedAt > 0 ORDER BY lastPlayedAt DESC LIMIT ?"
        ).use { ps ->
            ps.setInt(1, limit)
            ps.executeQuery().use { rs ->
                while (rs.next()) out.add(rs.getString(1))
            }
        }
        out
    }

    fun getLikedSongs(): List<Song> = synchronized(dbLock) {
        val out = mutableListOf<Song>()
        connection.createStatement().use { st ->
            st.executeQuery("SELECT * FROM songs WHERE isLiked = 1 ORDER BY lastPlayedAt DESC, title ASC").use { rs ->
                while (rs.next()) out.add(rs.toSongRecord().toSong())
            }
        }
        out
    }

    fun getFrequentArtists(limit: Int = 30): List<LocalArtistDto> = synchronized(dbLock) {
        val out = mutableListOf<LocalArtistDto>()
        connection.prepareStatement(
            """
            SELECT artist,
                   MAX(artistBrowseId) AS artistBrowseId,
                   MAX(thumbnailUrl) AS thumbnailUrl,
                   SUM(playCount) AS totalPlays,
                   COUNT(*) AS songCount,
                   SUM(CASE WHEN isLiked = 1 THEN 1 ELSE 0 END) AS likedCount,
                   MAX(lastPlayedAt) AS lastPlayedAt
            FROM songs
            WHERE lastPlayedAt > 0 AND artist != '' AND artist != 'Unknown Artist'
            GROUP BY artist
            ORDER BY totalPlays DESC, lastPlayedAt DESC
            LIMIT ?
            """.trimIndent()
        ).use { ps ->
            ps.setInt(1, limit)
            ps.executeQuery().use { rs ->
                while (rs.next()) out.add(rs.toLocalArtistDto())
            }
        }
        out
    }

    fun getLikedArtists(limit: Int = 30): List<LocalArtistDto> = synchronized(dbLock) {
        val out = mutableListOf<LocalArtistDto>()
        connection.prepareStatement(
            """
            SELECT artist,
                   MAX(artistBrowseId) AS artistBrowseId,
                   MAX(thumbnailUrl) AS thumbnailUrl,
                   SUM(playCount) AS totalPlays,
                   COUNT(*) AS songCount,
                   SUM(CASE WHEN isLiked = 1 THEN 1 ELSE 0 END) AS likedCount,
                   MAX(lastPlayedAt) AS lastPlayedAt
            FROM songs
            WHERE isLiked = 1 AND artist != '' AND artist != 'Unknown Artist'
            GROUP BY artist
            ORDER BY likedCount DESC, totalPlays DESC, artist ASC
            LIMIT ?
            """.trimIndent()
        ).use { ps ->
            ps.setInt(1, limit)
            ps.executeQuery().use { rs ->
                while (rs.next()) out.add(rs.toLocalArtistDto())
            }
        }
        out
    }

    fun upsertSongIfMissing(song: Song) = synchronized(dbLock) {
        if (song.videoId.isBlank()) return@synchronized
        val existing = getById(song.videoId)
        if (existing == null) {
            upsertSongInternal(
                SongRecord.fromSong(song)
            )
        }
    }

    fun recordPlay(song: Song, timestampMs: Long = System.currentTimeMillis()) = synchronized(dbLock) {
        if (song.videoId.isBlank()) return@synchronized
        val existing = getById(song.videoId)
        val resolvedBrowseId = song.artistBrowseId
            ?: song.artists.firstNotNullOfOrNull { it.browseId }
            ?: existing?.artistBrowseId
        val merged = if (existing != null) {
            existing.copy(
                title = song.title.ifBlank { existing.title },
                artist = song.artist.ifBlank { existing.artist },
                album = song.album.ifBlank { existing.album },
                durationSeconds = if (song.durationSeconds > 0) song.durationSeconds else existing.durationSeconds,
                thumbnailUrl = song.thumbnailUrl.ifBlank { existing.thumbnailUrl },
                lastPlayedAt = timestampMs,
                playCount = existing.playCount + 1,
                artistBrowseId = resolvedBrowseId
            )
        } else {
            SongRecord.fromSong(song, isLiked = false, lastPlayedAt = timestampMs, playCount = 1)
        }
        upsertSongInternal(merged)
    }

    fun toggleLike(song: Song): Boolean = synchronized(dbLock) {
        if (song.videoId.isBlank()) return@synchronized false
        val existing = getById(song.videoId)
        val newLiked = !(existing?.isLiked ?: false)
        if (existing != null) {
            val resolvedBrowseId = existing.artistBrowseId
                ?: song.artistBrowseId
                ?: song.artists.firstNotNullOfOrNull { it.browseId }
            upsertSongInternal(existing.copy(isLiked = newLiked, artistBrowseId = resolvedBrowseId))
        } else {
            upsertSongInternal(SongRecord.fromSong(song, isLiked = newLiked))
        }
        newLiked
    }

    private fun upsertSongInternal(rec: SongRecord) {
        connection.prepareStatement(
            """
            INSERT INTO songs (videoId, title, artist, album, durationSeconds, thumbnailUrl, isLiked, lastPlayedAt, playCount, artistBrowseId)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(videoId) DO UPDATE SET
                title = excluded.title,
                artist = excluded.artist,
                album = excluded.album,
                durationSeconds = excluded.durationSeconds,
                thumbnailUrl = excluded.thumbnailUrl,
                isLiked = excluded.isLiked,
                lastPlayedAt = excluded.lastPlayedAt,
                playCount = excluded.playCount,
                artistBrowseId = excluded.artistBrowseId
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, rec.videoId)
            ps.setString(2, rec.title)
            ps.setString(3, rec.artist)
            ps.setString(4, rec.album)
            ps.setInt(5, rec.durationSeconds)
            ps.setString(6, rec.thumbnailUrl)
            ps.setInt(7, if (rec.isLiked) 1 else 0)
            ps.setLong(8, rec.lastPlayedAt)
            ps.setInt(9, rec.playCount)
            if (rec.artistBrowseId != null) ps.setString(10, rec.artistBrowseId) else ps.setNull(10, java.sql.Types.VARCHAR)
            ps.executeUpdate()
        }
    }

    // ---- Playlists ----

    fun getPlaylistsWithSongs(): List<PlaylistDto> = synchronized(dbLock) {
        val playlists = mutableListOf<Triple<Long, String, Long>>()
        connection.createStatement().use { st ->
            st.executeQuery("SELECT id, name, createdAt FROM playlists ORDER BY createdAt DESC").use { rs ->
                while (rs.next()) {
                    playlists.add(Triple(rs.getLong("id"), rs.getString("name"), rs.getLong("createdAt")))
                }
            }
        }
        playlists.map { (id, name, createdAt) ->
            val songs = mutableListOf<Song>()
            connection.prepareStatement(
                """
                SELECT s.* FROM songs s
                INNER JOIN playlist_songs ps ON ps.videoId = s.videoId
                WHERE ps.playlistId = ?
                ORDER BY ps.addedAt ASC
                """.trimIndent()
            ).use { ps ->
                ps.setLong(1, id)
                ps.executeQuery().use { rs ->
                    while (rs.next()) songs.add(rs.toSongRecord().toSong())
                }
            }
            PlaylistDto(id = id, name = name, createdAt = createdAt, songs = songs)
        }
    }

    fun createPlaylist(name: String, createdAt: Long = System.currentTimeMillis()): Long = synchronized(dbLock) {
        connection.prepareStatement(
            "INSERT INTO playlists (name, createdAt) VALUES (?, ?)",
            Statement.RETURN_GENERATED_KEYS
        ).use { ps ->
            ps.setString(1, name.trim())
            ps.setLong(2, createdAt)
            ps.executeUpdate()
            ps.generatedKeys.use { keys ->
                if (keys.next()) keys.getLong(1) else 0L
            }
        }
    }

    fun deletePlaylist(playlistId: Long) = synchronized(dbLock) {
        connection.prepareStatement("DELETE FROM playlists WHERE id = ?").use { ps ->
            ps.setLong(1, playlistId)
            ps.executeUpdate()
        }
    }

    fun addSongToPlaylist(playlistId: Long, song: Song) = synchronized(dbLock) {
        if (song.videoId.isBlank()) return@synchronized
        upsertSongIfMissing(song)
        connection.prepareStatement(
            "INSERT OR IGNORE INTO playlist_songs (playlistId, videoId, addedAt) VALUES (?, ?, ?)"
        ).use { ps ->
            ps.setLong(1, playlistId)
            ps.setString(2, song.videoId)
            ps.setLong(3, System.currentTimeMillis())
            ps.executeUpdate()
        }
    }

    fun removeSongFromPlaylist(playlistId: Long, videoId: String) = synchronized(dbLock) {
        connection.prepareStatement(
            "DELETE FROM playlist_songs WHERE playlistId = ? AND videoId = ?"
        ).use { ps ->
            ps.setLong(1, playlistId)
            ps.setString(2, videoId)
            ps.executeUpdate()
        }
    }

    // ---- LyricsCacheStore implementation ----

    override suspend fun get(videoId: String): LyricsCacheRecord? = synchronized(dbLock) {
        connection.prepareStatement("SELECT * FROM lyrics_cache WHERE videoId = ? LIMIT 1").use { ps ->
            ps.setString(1, videoId)
            ps.executeQuery().use { rs ->
                if (rs.next()) {
                    LyricsCacheRecord(
                        videoId = rs.getString("videoId"),
                        syncedLrc = rs.getString("syncedLrc"),
                        plainText = rs.getString("plainText"),
                        source = rs.getString("source"),
                        updatedAt = rs.getLong("updatedAt"),
                        offsetMs = rs.getLong("offsetMs")
                    )
                } else null
            }
        }
    }

    override suspend fun upsert(record: LyricsCacheRecord) {
        synchronized(dbLock) {
            connection.prepareStatement(
                """
                INSERT INTO lyrics_cache (videoId, syncedLrc, plainText, source, updatedAt, offsetMs)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT(videoId) DO UPDATE SET
                    syncedLrc = excluded.syncedLrc,
                    plainText = excluded.plainText,
                    source = excluded.source,
                    updatedAt = excluded.updatedAt,
                    offsetMs = excluded.offsetMs
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, record.videoId)
                if (record.syncedLrc != null) ps.setString(2, record.syncedLrc) else ps.setNull(2, java.sql.Types.VARCHAR)
                ps.setString(3, record.plainText)
                ps.setString(4, record.source)
                ps.setLong(5, record.updatedAt)
                ps.setLong(6, record.offsetMs)
                ps.executeUpdate()
            }
        }
    }

    override suspend fun getOffset(videoId: String): Long? = synchronized(dbLock) {
        connection.prepareStatement("SELECT offsetMs FROM lyrics_cache WHERE videoId = ? LIMIT 1").use { ps ->
            ps.setString(1, videoId)
            ps.executeQuery().use { rs ->
                if (rs.next()) rs.getLong(1) else null
            }
        }
    }

    override suspend fun updateOffset(videoId: String, offsetMs: Long) {
        synchronized(dbLock) {
            connection.prepareStatement("UPDATE lyrics_cache SET offsetMs = ? WHERE videoId = ?").use { ps ->
                ps.setLong(1, offsetMs)
                ps.setString(2, videoId)
                ps.executeUpdate()
            }
        }
    }

    override suspend fun delete(videoId: String) {
        synchronized(dbLock) {
            connection.prepareStatement("DELETE FROM lyrics_cache WHERE videoId = ?").use { ps ->
                ps.setString(1, videoId)
                ps.executeUpdate()
            }
        }
    }

    override suspend fun clearAll() {
        synchronized(dbLock) {
            connection.createStatement().use { st ->
                st.execute("DELETE FROM lyrics_cache")
            }
        }
    }

    // ---- Lyrics Extra Cache ----

    fun getLyricsExtra(videoId: String): String? = synchronized(dbLock) {
        connection.prepareStatement("SELECT json FROM lyrics_extra_cache WHERE videoId = ? LIMIT 1").use { ps ->
            ps.setString(1, videoId)
            ps.executeQuery().use { rs ->
                if (rs.next()) rs.getString(1) else null
            }
        }
    }

    fun upsertLyricsExtra(videoId: String, json: String) = synchronized(dbLock) {
        connection.prepareStatement(
            """
            INSERT INTO lyrics_extra_cache (videoId, json, updatedAt)
            VALUES (?, ?, ?)
            ON CONFLICT(videoId) DO UPDATE SET json = excluded.json, updatedAt = excluded.updatedAt
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, videoId)
            ps.setString(2, json)
            ps.setLong(3, System.currentTimeMillis())
            ps.executeUpdate()
        }
    }

    fun clearLyricsExtra() = synchronized(dbLock) {
        connection.createStatement().use { st ->
            st.execute("DELETE FROM lyrics_extra_cache")
        }
    }

    // ---- Key-Value Settings ----

    fun getSetting(key: String): String? = synchronized(dbLock) {
        connection.prepareStatement("SELECT value FROM settings WHERE key = ? LIMIT 1").use { ps ->
            ps.setString(1, key)
            ps.executeQuery().use { rs ->
                if (rs.next()) rs.getString(1) else null
            }
        }
    }

    fun setSetting(key: String, value: String) = synchronized(dbLock) {
        connection.prepareStatement(
            """
            INSERT INTO settings (key, value) VALUES (?, ?)
            ON CONFLICT(key) DO UPDATE SET value = excluded.value
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, key)
            ps.setString(2, value)
            ps.executeUpdate()
        }
    }

    fun deleteSetting(key: String) = synchronized(dbLock) {
        connection.prepareStatement("DELETE FROM settings WHERE key = ?").use { ps ->
            ps.setString(1, key)
            ps.executeUpdate()
        }
    }

    override fun close() {
        synchronized(dbLock) {
            runCatching { connection.close() }
        }
    }

    data class SongRecord(
        val videoId: String,
        val title: String,
        val artist: String,
        val album: String = "",
        val durationSeconds: Int = 0,
        val thumbnailUrl: String = "",
        val isLiked: Boolean = false,
        val lastPlayedAt: Long = 0L,
        val playCount: Int = 0,
        val artistBrowseId: String? = null
    ) {
        fun toSong(): Song = Song(
            videoId = videoId,
            title = title,
            artist = artist,
            album = album,
            durationSeconds = durationSeconds,
            thumbnailUrl = thumbnailUrl,
            artistBrowseId = artistBrowseId,
            artists = if (!artistBrowseId.isNullOrBlank() && artist.isNotBlank() && !artist.equals("Unknown Artist", ignoreCase = true)) {
                listOf(ArtistRef(name = artist.substringBefore(",").substringBefore("&").trim().ifBlank { artist }, browseId = artistBrowseId))
            } else {
                emptyList()
            }
        )

        companion object {
            fun fromSong(
                song: Song,
                isLiked: Boolean = false,
                lastPlayedAt: Long = 0L,
                playCount: Int = 0
            ): SongRecord = SongRecord(
                videoId = song.videoId,
                title = song.title,
                artist = song.artist,
                album = song.album,
                durationSeconds = song.durationSeconds,
                thumbnailUrl = song.thumbnailUrl,
                isLiked = isLiked,
                lastPlayedAt = lastPlayedAt,
                playCount = playCount,
                artistBrowseId = song.artistBrowseId ?: song.artists.firstNotNullOfOrNull { it.browseId }
            )
        }
    }

    private fun ResultSet.toSongRecord(): SongRecord = SongRecord(
        videoId = getString("videoId"),
        title = getString("title"),
        artist = getString("artist"),
        album = getString("album"),
        durationSeconds = getInt("durationSeconds"),
        thumbnailUrl = getString("thumbnailUrl"),
        isLiked = getInt("isLiked") == 1,
        lastPlayedAt = getLong("lastPlayedAt"),
        playCount = getInt("playCount"),
        artistBrowseId = getString("artistBrowseId")
    )

    private fun ResultSet.toLocalArtistDto(): LocalArtistDto = LocalArtistDto(
        artist = getString("artist"),
        artistBrowseId = getString("artistBrowseId"),
        thumbnailUrl = getString("thumbnailUrl").orEmpty(),
        totalPlays = getInt("totalPlays"),
        songCount = getInt("songCount"),
        likedCount = getInt("likedCount"),
        lastPlayedAt = getLong("lastPlayedAt")
    )
}

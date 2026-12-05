package com.zukatune.app.data.db

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.Junction
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.zukatune.app.model.ArtistRef
import com.zukatune.app.model.Song
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "songs")
data class SongEntity(
    @PrimaryKey val videoId: String,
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
        ): SongEntity = SongEntity(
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

data class LocalArtistRow(
    val artist: String,
    val artistBrowseId: String?,
    val thumbnailUrl: String,
    val totalPlays: Int,
    val songCount: Int,
    val likedCount: Int,
    val lastPlayedAt: Long
)

@Entity(tableName = "lyrics_cache")
data class LyricsCacheEntity(
    @PrimaryKey val videoId: String,
    val syncedLrc: String?,
    val plainText: String,
    val source: String,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "0")
    val offsetMs: Long = 0L
)

/** Terjemahan & romaji hasil fetch (JSON) agar tersedia offline. */
@Entity(tableName = "lyrics_extra_cache")
data class LyricsExtraEntity(
    @PrimaryKey val videoId: String,
    val json: String,
    val updatedAt: Long
)

@Dao
interface LyricsExtraDao {
    @Query("SELECT * FROM lyrics_extra_cache WHERE videoId = :videoId LIMIT 1")
    suspend fun get(videoId: String): LyricsExtraEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: LyricsExtraEntity)

    @Query("DELETE FROM lyrics_extra_cache WHERE videoId = :videoId")
    suspend fun delete(videoId: String)

    @Query("DELETE FROM lyrics_extra_cache")
    suspend fun clearAll()
}

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "playlist_songs",
    primaryKeys = ["playlistId", "videoId"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = SongEntity::class,
            parentColumns = ["videoId"],
            childColumns = ["videoId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("videoId")]
)
data class PlaylistSongCrossRef(
    val playlistId: Long,
    val videoId: String,
    val addedAt: Long = System.currentTimeMillis()
)

data class PlaylistWithSongs(
    @Embedded val playlist: PlaylistEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "videoId",
        associateBy = Junction(
            value = PlaylistSongCrossRef::class,
            parentColumn = "playlistId",
            entityColumn = "videoId"
        )
    )
    val songs: List<SongEntity>
)

@Dao
interface SongDao {
    @Query("SELECT * FROM songs")
    suspend fun getAllSongs(): List<SongEntity>

    @Query("SELECT * FROM songs WHERE lastPlayedAt > 0 ORDER BY lastPlayedAt DESC LIMIT :limit")
    fun observeHistory(limit: Int = 40): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs WHERE lastPlayedAt > 0 ORDER BY lastPlayedAt DESC LIMIT :limit")
    suspend fun getRecentHistory(limit: Int = 30): List<SongEntity>

    @Query(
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
        LIMIT :limit
        """
    )
    fun observeFrequentArtists(limit: Int = 30): Flow<List<LocalArtistRow>>

    @Query(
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
        LIMIT :limit
        """
    )
    fun observeLikedArtists(limit: Int = 30): Flow<List<LocalArtistRow>>

    @Query("SELECT * FROM songs WHERE isLiked = 1 ORDER BY lastPlayedAt DESC, title ASC")
    fun observeLikedSongs(): Flow<List<SongEntity>>

    @Query("SELECT isLiked FROM songs WHERE videoId = :videoId")
    fun observeIsLiked(videoId: String): Flow<Boolean?>

    @Query("SELECT * FROM songs WHERE videoId = :videoId LIMIT 1")
    suspend fun getById(videoId: String): SongEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(song: SongEntity)

    @Query("UPDATE songs SET isLiked = :liked WHERE videoId = :videoId")
    suspend fun setLiked(videoId: String, liked: Boolean)

    @Transaction
    suspend fun recordPlay(song: Song, timestampMs: Long = System.currentTimeMillis()) {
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
            SongEntity.fromSong(song, isLiked = false, lastPlayedAt = timestampMs, playCount = 1)
        }
        upsert(merged)
    }

    @Transaction
    suspend fun toggleLike(song: Song): Boolean {
        val existing = getById(song.videoId)
        val newLiked = !(existing?.isLiked ?: false)
        if (existing != null) {
            val resolvedBrowseId = existing.artistBrowseId
                ?: song.artistBrowseId
                ?: song.artists.firstNotNullOfOrNull { it.browseId }
            if (resolvedBrowseId != existing.artistBrowseId) {
                upsert(existing.copy(isLiked = newLiked, artistBrowseId = resolvedBrowseId))
            } else {
                setLiked(song.videoId, newLiked)
            }
        } else {
            upsert(SongEntity.fromSong(song, isLiked = newLiked))
        }
        return newLiked
    }
}

@Dao
interface LyricsDao {
    @Query("DELETE FROM lyrics_cache")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM lyrics_cache")
    suspend fun count(): Int

    @Query("SELECT * FROM lyrics_cache WHERE videoId = :videoId LIMIT 1")
    suspend fun get(videoId: String): LyricsCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: LyricsCacheEntity)

    @Query("DELETE FROM lyrics_cache WHERE videoId = :videoId")
    suspend fun delete(videoId: String)

    @Query("UPDATE lyrics_cache SET offsetMs = :offsetMs WHERE videoId = :videoId")
    suspend fun updateOffset(videoId: String, offsetMs: Long)

    @Query("SELECT offsetMs FROM lyrics_cache WHERE videoId = :videoId LIMIT 1")
    suspend fun getOffset(videoId: String): Long?
}

@Dao
interface PlaylistDao {
    @Transaction
    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    fun observePlaylistsWithSongs(): Flow<List<PlaylistWithSongs>>

    @Insert
    suspend fun createPlaylist(playlist: PlaylistEntity): Long

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addSongToPlaylist(ref: PlaylistSongCrossRef)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId AND videoId = :videoId")
    suspend fun removeSongFromPlaylist(playlistId: Long, videoId: String)
}

@Database(
    entities = [
        SongEntity::class,
        LyricsCacheEntity::class,
        LyricsExtraEntity::class,
        PlaylistEntity::class,
        PlaylistSongCrossRef::class
    ],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun songDao(): SongDao
    abstract fun lyricsDao(): LyricsDao
    abstract fun lyricsExtraDao(): LyricsExtraDao
    abstract fun playlistDao(): PlaylistDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE songs ADD COLUMN artistBrowseId TEXT")
                db.execSQL("ALTER TABLE lyrics_cache ADD COLUMN offsetMs INTEGER NOT NULL DEFAULT 0")
                // Clear old cached lyrics once so v2.0 accuracy & BPM gates apply cleanly without losing user songs/playlists
                db.execSQL("DELETE FROM lyrics_cache")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS lyrics_extra_cache (" +
                        "videoId TEXT NOT NULL, json TEXT NOT NULL, updatedAt INTEGER NOT NULL, " +
                        "PRIMARY KEY(videoId))"
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Evict stale auto-fetched lyrics & translations while keeping user's manual searches and library data
                db.execSQL("DELETE FROM lyrics_cache WHERE source NOT LIKE 'Manual%'")
                db.execSQL("DELETE FROM lyrics_extra_cache")
            }
        }

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "zukatune.db"
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
    }
}

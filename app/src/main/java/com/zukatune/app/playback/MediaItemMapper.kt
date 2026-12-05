package com.zukatune.app.playback

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.model.ArtistRef
import com.zukatune.app.model.Song
import kotlinx.serialization.encodeToString

object MediaItemMapper {
    const val STREAM_SCHEME = "zukatune"
    const val STREAM_HOST = "stream"
    private const val EXTRA_DURATION_SEC = "duration_sec"
    private const val EXTRA_THUMBNAIL_URL = "thumbnail_url"
    private const val EXTRA_ARTIST_BROWSE_ID = "artist_browse_id"
    private const val EXTRA_ARTISTS_JSON = "artists_json"
    private const val EXTRA_IS_AUTO_RADIO = "is_auto_radio"

    fun resolveArtworkUrl(song: Song): String = song.thumbnailForSize(512)

    fun toMediaItem(song: Song): MediaItem {
        val extras = Bundle().apply {
            putInt(EXTRA_DURATION_SEC, song.durationSeconds)
            putString(EXTRA_THUMBNAIL_URL, song.thumbnailUrl)
            song.artistBrowseId?.let { putString(EXTRA_ARTIST_BROWSE_ID, it) }
            if (song.artists.isNotEmpty()) {
                putString(EXTRA_ARTISTS_JSON, NetworkClient.json.encodeToString(song.artists))
            }
            putBoolean(EXTRA_IS_AUTO_RADIO, song.isAutoRadio)
        }
        val artworkUri = resolveArtworkUrl(song).takeIf { it.isNotBlank() }?.let(Uri::parse)
        val metadata = MediaMetadata.Builder()
            .setTitle(song.title)
            .setDisplayTitle(song.title)
            .setArtist(song.artist)
            .setSubtitle(song.artist)
            .setAlbumTitle(song.album.ifBlank { null })
            .setArtworkUri(artworkUri)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setIsPlayable(true)
            .setExtras(extras)
            .build()

        return MediaItem.Builder()
            .setMediaId(song.videoId)
            .setUri("$STREAM_SCHEME://$STREAM_HOST/${song.videoId}")
            .setMediaMetadata(metadata)
            .build()
    }

    fun toSong(item: MediaItem): Song {
        val meta = item.mediaMetadata
        val extras = meta.extras
        val videoId = item.mediaId.ifBlank {
            item.localConfiguration?.uri?.lastPathSegment.orEmpty()
        }
        val thumb = extras?.getString(EXTRA_THUMBNAIL_URL)
            ?: meta.artworkUri?.toString().orEmpty()
        val artistsJson = extras?.getString(EXTRA_ARTISTS_JSON)
        val parsedArtists = if (!artistsJson.isNullOrBlank()) {
            runCatching { NetworkClient.json.decodeFromString<List<ArtistRef>>(artistsJson) }
                .getOrDefault(emptyList())
        } else {
            emptyList()
        }
        return Song(
            videoId = videoId,
            title = meta.title?.toString().orEmpty().ifBlank { "Untitled" },
            artist = meta.artist?.toString().orEmpty().ifBlank { "Unknown Artist" },
            album = meta.albumTitle?.toString().orEmpty(),
            durationSeconds = extras?.getInt(EXTRA_DURATION_SEC, 0) ?: 0,
            thumbnailUrl = thumb,
            artistBrowseId = extras?.getString(EXTRA_ARTIST_BROWSE_ID),
            artists = parsedArtists,
            isAutoRadio = extras?.getBoolean(EXTRA_IS_AUTO_RADIO, false) ?: false
        )
    }
}

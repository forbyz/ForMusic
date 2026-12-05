package com.zukatune.app.playback

import androidx.media3.common.MediaMetadata
import com.zukatune.app.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbnailAndMediaMapperTest {

    @Test
    fun `normalizes protocol-relative and http thumbnail URLs and resizes s_N and w_N-h_N patterns`() {
        assertEquals(
            "https://lh3.googleusercontent.com/sample-img=w512-h512-l90-rj",
            Song.normalizeThumbnailUrl("  //lh3.googleusercontent.com/sample-img=w512-h512-l90-rj  ")
        )
        assertEquals(
            "https://yt3.googleusercontent.com/sample-img",
            Song.normalizeThumbnailUrl("http://yt3.googleusercontent.com/sample-img")
        )

        val s120Song = Song(
            videoId = "vid1",
            title = "Song 1",
            artist = "Artist 1",
            thumbnailUrl = "//lh3.googleusercontent.com/abc=s120-c"
        )
        assertEquals(
            "https://lh3.googleusercontent.com/abc=w512-h512-l90-rj",
            s120Song.thumbnailForSize(512)
        )

        val w120Song = Song(
            videoId = "vid2",
            title = "Song 2",
            artist = "Artist 2",
            thumbnailUrl = "http://lh3.googleusercontent.com/def=w120-h120-l90-rj"
        )
        assertEquals(
            "https://lh3.googleusercontent.com/def=w512-h512-l90-rj",
            w120Song.thumbnailForSize(512)
        )

        val blankThumb = Song(videoId = "E7kHvjvU6JY", title = "Tulus", artist = "Tulus", thumbnailUrl = "")
        assertEquals("https://i.ytimg.com/vi/E7kHvjvU6JY/mqdefault.jpg", blankThumb.thumbnailForSize(200))
        assertEquals("https://i.ytimg.com/vi/E7kHvjvU6JY/hqdefault.jpg", blankThumb.thumbnailForSize(512))
    }

    @Test
    fun `builds tiered fallback URLs in primary to sddefault to hqdefault order`() {
        val song = Song(
            videoId = "E7kHvjvU6JY",
            title = "Hati-Hati di Jalan",
            artist = "Tulus",
            thumbnailUrl = "//lh3.googleusercontent.com/tulus=s120-c"
        )

        assertEquals(
            listOf(
                "https://lh3.googleusercontent.com/tulus=w512-h512-l90-rj",
                "https://i.ytimg.com/vi/E7kHvjvU6JY/sddefault.jpg",
                "https://i.ytimg.com/vi/E7kHvjvU6JY/hqdefault.jpg"
            ),
            song.thumbnailFallbackUrls(512)
        )

        // Deduplicates when primary already points to hqdefault
        val hqPrimary = Song(
            videoId = "E7kHvjvU6JY",
            title = "Hati-Hati di Jalan",
            artist = "Tulus",
            thumbnailUrl = "https://i.ytimg.com/vi/E7kHvjvU6JY/hqdefault.jpg"
        )
        assertEquals(
            listOf(
                "https://i.ytimg.com/vi/E7kHvjvU6JY/hqdefault.jpg",
                "https://i.ytimg.com/vi/E7kHvjvU6JY/sddefault.jpg"
            ),
            hqPrimary.thumbnailFallbackUrls(512)
        )

        // CoilBitmapLoader extracts videoId from i.ytimg URL or uses passed videoId
        assertEquals(
            listOf(
                "https://lh3.googleusercontent.com/tulus=w512-h512-l90-rj",
                "https://i.ytimg.com/vi/E7kHvjvU6JY/sddefault.jpg",
                "https://i.ytimg.com/vi/E7kHvjvU6JY/hqdefault.jpg"
            ),
            CoilBitmapLoader.buildCandidateUrls("//lh3.googleusercontent.com/tulus=w512-h512-l90-rj", "E7kHvjvU6JY")
        )
        assertEquals(
            "ZRtdQ81jPUQ",
            CoilBitmapLoader.extractYouTubeVideoId("https://i.ytimg.com/vi/ZRtdQ81jPUQ/mqdefault.jpg")
        )
    }

    @Test
    fun `MediaItemMapper populates complete MediaMetadata for notification and lockscreen`() {
        val song = Song(
            videoId = "fHI8X4OXluQ",
            title = "Blinding Lights",
            artist = "The Weeknd",
            album = "After Hours",
            durationSeconds = 200,
            thumbnailUrl = "//lh3.googleusercontent.com/weeknd=w120-h120-l90-rj"
        )

        assertEquals(
            "https://lh3.googleusercontent.com/weeknd=w512-h512-l90-rj",
            MediaItemMapper.resolveArtworkUrl(song)
        )

        val item = MediaItemMapper.toMediaItem(song)
        val meta = item.mediaMetadata
        assertEquals("fHI8X4OXluQ", item.mediaId)
        assertEquals("Blinding Lights", meta.title?.toString())
        assertEquals("Blinding Lights", meta.displayTitle?.toString())
        assertEquals("The Weeknd", meta.artist?.toString())
        assertEquals("The Weeknd", meta.subtitle?.toString())
        assertEquals("After Hours", meta.albumTitle?.toString())
        assertEquals(MediaMetadata.MEDIA_TYPE_MUSIC, meta.mediaType)
        assertEquals(true, meta.isPlayable)
        assertTrue(MediaItemMapper.resolveArtworkUrl(song).startsWith("https://"))
    }
}

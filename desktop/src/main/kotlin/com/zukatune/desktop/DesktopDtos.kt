package com.zukatune.desktop

import com.zukatune.app.data.auth.AuthSession
import com.zukatune.app.model.AccountInfo
import com.zukatune.app.model.ArtistAlbum
import com.zukatune.app.model.ArtistPage
import com.zukatune.app.model.ArtistSummary
import com.zukatune.app.model.AudioQuality
import com.zukatune.app.model.EnrichedLyricLine
import com.zukatune.app.model.LyricsDisplayPrefs
import com.zukatune.app.model.LyricsEnhancement
import com.zukatune.app.model.LyricsLine
import com.zukatune.app.model.LyricsResult
import com.zukatune.app.model.RemotePlaylist
import com.zukatune.app.model.RubySegment
import com.zukatune.app.model.Song
import kotlinx.serialization.Serializable

@Serializable
data class HealthDto(
    val ok: Boolean = true,
    val version: String = DesktopContainer.APP_VERSION,
    val port: Int,
    val dataDir: String
)

@Serializable
data class LocalArtistDto(
    val artist: String,
    val artistBrowseId: String? = null,
    val thumbnailUrl: String = "",
    val totalPlays: Int = 0,
    val songCount: Int = 0,
    val likedCount: Int = 0,
    val lastPlayedAt: Long = 0L
)

@Serializable
data class LocalArtistsResponseDto(
    val frequent: List<LocalArtistDto>,
    val liked: List<LocalArtistDto>
)

@Serializable
data class PlaylistDto(
    val id: Long,
    val name: String,
    val createdAt: Long,
    val songs: List<Song>
)

@Serializable
data class ArtistSummaryDto(
    val name: String,
    val browseId: String? = null,
    val subtitle: String = "",
    val thumbnailUrl: String = ""
) {
    companion object {
        fun from(s: ArtistSummary) = ArtistSummaryDto(s.name, s.browseId, s.subtitle, s.thumbnailUrl)
    }
}

@Serializable
data class ArtistAlbumDto(
    val browseId: String,
    val title: String,
    val yearOrType: String = "",
    val thumbnailUrl: String = ""
) {
    companion object {
        fun from(a: ArtistAlbum) = ArtistAlbumDto(a.browseId, a.title, a.yearOrType, a.thumbnailUrl)
    }
}

@Serializable
data class ArtistPageDto(
    val browseId: String? = null,
    val name: String,
    val description: String = "",
    val subscribers: String = "",
    val thumbnailUrl: String = "",
    val topSongs: List<Song> = emptyList(),
    val albums: List<ArtistAlbumDto> = emptyList(),
    val singles: List<ArtistAlbumDto> = emptyList(),
    val relatedArtists: List<ArtistSummaryDto> = emptyList()
) {
    companion object {
        fun from(p: ArtistPage) = ArtistPageDto(
            browseId = p.browseId,
            name = p.name,
            description = p.description,
            subscribers = p.subscribers,
            thumbnailUrl = p.thumbnailUrl,
            topSongs = p.topSongs,
            albums = p.albums.map(ArtistAlbumDto::from),
            singles = p.singles.map(ArtistAlbumDto::from),
            relatedArtists = p.relatedArtists.map(ArtistSummaryDto::from)
        )
    }
}

@Serializable
data class RemotePlaylistDto(
    val browseId: String,
    val title: String,
    val subtitle: String = "",
    val thumbnailUrl: String = ""
) {
    companion object {
        fun from(r: RemotePlaylist) = RemotePlaylistDto(r.browseId, r.title, r.subtitle, r.thumbnailUrl)
    }
}

@Serializable
data class AccountInfoDto(
    val name: String,
    val email: String = "",
    val handle: String = "",
    val avatarUrl: String = ""
) {
    fun toModel() = AccountInfo(name = name, email = email, handle = handle, avatarUrl = avatarUrl)

    companion object {
        fun from(a: AccountInfo) = AccountInfoDto(a.name, a.email, a.handle, a.avatarUrl)
    }
}

@Serializable
data class AccountStatusDto(
    val isLoggedIn: Boolean,
    val account: AccountInfoDto? = null,
    val ytLikedSongs: List<Song> = emptyList(),
    val ytPlaylists: List<RemotePlaylistDto> = emptyList(),
    val statusMessage: String? = null
) {
    companion object {
        fun fromSession(
            session: AuthSession?,
            ytLikedSongs: List<Song> = emptyList(),
            ytPlaylists: List<RemotePlaylistDto> = emptyList(),
            statusMessage: String? = null
        ) = AccountStatusDto(
            isLoggedIn = session?.isLoggedIn == true,
            account = session?.account?.let(AccountInfoDto::from),
            ytLikedSongs = ytLikedSongs,
            ytPlaylists = ytPlaylists,
            statusMessage = statusMessage
        )
    }
}

@Serializable
data class SettingsDto(
    val audioQuality: String = AudioQuality.HIGH.name,
    val cacheLimitMb: Int = DesktopAudioCache.DEFAULT_CACHE_LIMIT_MB,
    val cacheUsageBytes: Long = 0L,
    val cacheLimitOptionsMb: List<Int> = DesktopAudioCache.CACHE_LIMIT_OPTIONS_MB,
    val minimizeToTray: Boolean = false,
    val appVersion: String = DesktopContainer.APP_VERSION,
    val dataDir: String = ""
)

@Serializable
data class LyricsLineDto(
    val timestampMs: Long,
    val text: String
)

@Serializable
data class LyricsResultDto(
    val videoId: String,
    val syncedLines: List<LyricsLineDto>,
    val plainText: String,
    val source: String,
    val isSynced: Boolean,
    val confidence: String,
    val offsetMs: Long = 0L
) {
    fun toModel(): LyricsResult = LyricsResult(
        videoId = videoId,
        syncedLines = syncedLines.map { LyricsLine(it.timestampMs, it.text) },
        plainText = plainText,
        source = source,
        isSynced = isSynced,
        offsetMs = offsetMs
    )

    companion object {
        fun from(r: LyricsResult) = LyricsResultDto(
            videoId = r.videoId,
            syncedLines = r.syncedLines.map { LyricsLineDto(it.timestampMs, it.text) },
            plainText = r.plainText,
            source = r.source,
            isSynced = r.isSynced,
            confidence = r.confidence.name,
            offsetMs = r.offsetMs
        )
    }
}

@Serializable
data class RubySegmentDto(
    val surface: String,
    val readingHiragana: String? = null,
    val romaji: String = "",
    val isKanji: Boolean = false,
    val isLockedAteji: Boolean = false
) {
    companion object {
        fun from(r: RubySegment) = RubySegmentDto(
            surface = r.surface,
            readingHiragana = r.readingHiragana,
            romaji = r.romaji,
            isKanji = r.isKanji,
            isLockedAteji = r.isLockedAteji
        )
    }
}

@Serializable
data class EnrichedLyricLineDto(
    val timestampMs: Long,
    val originalText: String,
    val rubySegments: List<RubySegmentDto> = emptyList(),
    val romaji: String? = null,
    val translationId: String? = null
) {
    companion object {
        fun from(e: EnrichedLyricLine) = EnrichedLyricLineDto(
            timestampMs = e.timestampMs,
            originalText = e.originalText,
            rubySegments = e.rubySegments.map(RubySegmentDto::from),
            romaji = e.romaji,
            translationId = e.translationId
        )
    }
}

@Serializable
data class LyricsEnhancementDto(
    val videoId: String,
    val hasJapanese: Boolean,
    val lines: List<EnrichedLyricLineDto> = emptyList(),
    val hasNativeRomaji: Boolean = false,
    val isLoading: Boolean = false
) {
    companion object {
        fun from(e: LyricsEnhancement) = LyricsEnhancementDto(
            videoId = e.videoId,
            hasJapanese = e.hasJapanese,
            lines = e.lines.map(EnrichedLyricLineDto::from),
            hasNativeRomaji = e.hasNativeRomaji,
            isLoading = e.isLoading
        )
    }
}

@Serializable
data class LyricsDisplayPrefsDto(
    val showFurigana: Boolean = true,
    val showRomaji: Boolean = true,
    val showTranslationId: Boolean = true,
    val romajiMode: String = "DIGRAPH"
) {
    companion object {
        fun from(p: LyricsDisplayPrefs) = LyricsDisplayPrefsDto(
            showFurigana = p.showFurigana,
            showRomaji = p.showRomaji,
            showTranslationId = p.showTranslationId,
            romajiMode = p.romajiMode.name
        )
    }
}

@Serializable
data class DownloadStatusDto(
    val total: Int = 0,
    val done: Int = 0,
    val failed: Int = 0,
    val currentTitle: String = "",
    val activeVideoIds: List<String> = emptyList(),
    val finished: Boolean = true
)

@Serializable
data class RadioSessionResponseDto(
    val sessionId: Long,
    val songs: List<Song>
)

@Serializable
data class ToggleLikeRequestDto(val song: Song)

@Serializable
data class ToggleLikeResponseDto(val isLiked: Boolean)

@Serializable
data class CreatePlaylistRequestDto(val name: String)

@Serializable
data class AddSongToPlaylistRequestDto(val song: Song)

@Serializable
data class RadioStartRequestDto(
    val mode: String = "NON_PLAYLIST_RADIO",
    val seedSong: Song,
    val existingQueue: List<Song> = emptyList()
)

@Serializable
data class RadioMoreRequestDto(
    val sessionId: Long,
    val existingQueue: List<Song> = emptyList()
)

@Serializable
data class ManualLyricsSearchRequestDto(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationSeconds: Int = 0
)

@Serializable
data class LyricsOffsetRequestDto(
    val videoId: String,
    val offsetMs: Long
)

@Serializable
data class LyricsEnhanceRequestDto(
    val song: Song,
    val lyrics: LyricsResultDto
)

@Serializable
data class KanjiOverrideRequestDto(
    val videoId: String,
    val surface: String,
    val readingHiragana: String,
    val romaji: String? = null,
    val isGlobal: Boolean = false
)

@Serializable
data class KanjiOverrideDeleteDto(
    val videoId: String,
    val surface: String,
    val isGlobal: Boolean = false
)

@Serializable
data class LoginCookieRequestDto(val cookie: String)

@Serializable
data class GoogleLoginStartRequestDto(val clearCookies: Boolean = true)

@Serializable
data class GoogleLoginStatusDto(
    val state: String = "IDLE",
    val message: String = "",
    val isLoggedIn: Boolean = false,
    val account: AccountInfoDto? = null
)

@Serializable
data class UpdateSettingsRequestDto(
    val audioQuality: String? = null,
    val cacheLimitMb: Int? = null,
    val minimizeToTray: Boolean? = null
)

@Serializable
data class DownloadEnqueueRequestDto(val songs: List<Song>)

@Serializable
data class SimpleOkDto(val ok: Boolean = true, val message: String? = null)

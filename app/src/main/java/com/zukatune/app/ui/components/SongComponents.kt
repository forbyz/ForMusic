package com.zukatune.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.zukatune.app.R
import com.zukatune.app.data.db.PlaylistWithSongs
import com.zukatune.app.model.ArtistAlbum
import com.zukatune.app.model.ArtistRef
import com.zukatune.app.model.Song
import com.zukatune.app.playback.PlaybackUiState
import com.zukatune.app.ui.theme.AccentCoral
import com.zukatune.app.ui.theme.SurfaceDark
import com.zukatune.app.ui.theme.SurfaceElevated
import com.zukatune.app.ui.theme.TextSecondary

fun formatDurationSec(seconds: Int): String {
    if (seconds <= 0) return ""
    val m = seconds / 60
    val s = seconds % 60
    return "%d:%02d".format(m, s)
}

fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val m = totalSec / 60L
    val s = totalSec % 60L
    return "%d:%02d".format(m, s)
}

fun dispatchArtistNavigation(
    song: Song,
    onNavigate: (name: String, browseId: String?) -> Unit,
    onPickMultiple: (List<ArtistRef>) -> Unit
) {
    val refs = song.resolvedArtists()
    when {
        refs.size > 1 -> onPickMultiple(refs)
        refs.size == 1 -> onNavigate(refs[0].name, refs[0].browseId ?: song.artistBrowseId)
        song.artist.isNotBlank() && !song.artist.equals("Unknown Artist", ignoreCase = true) ->
            onNavigate(song.artist, song.artistBrowseId)
    }
}

@Composable
fun CoverArt(
    song: Song,
    decodeSizePx: Int,
    displaySize: Dp? = null,
    cornerRadius: Dp = 8.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val url = remember(song.videoId, song.thumbnailUrl, decodeSizePx) {
        song.thumbnailForSize(decodeSizePx)
    }
    val request = remember(url, decodeSizePx) {
        ImageRequest.Builder(context)
            .data(url)
            .size(Size(decodeSizePx, decodeSizePx))
            .build()
    }

    val sizedModifier = if (displaySize != null) modifier.size(displaySize) else modifier
    Box(
        modifier = sizedModifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(SurfaceElevated),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_music_note),
            contentDescription = null,
            tint = TextSecondary.copy(alpha = 0.4f),
            modifier = Modifier.size((displaySize ?: 120.dp) * 0.42f)
        )
        AsyncImage(
            model = request,
            contentDescription = song.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize()
        )
    }
}

@Composable
fun ArtistAvatar(
    name: String,
    thumbnailUrl: String,
    sizeDp: Dp = 50.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Box(
        modifier = modifier
            .size(sizeDp)
            .clip(CircleShape)
            .background(SurfaceElevated),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Person,
            contentDescription = name,
            tint = AccentCoral.copy(alpha = 0.8f),
            modifier = Modifier.size(sizeDp * 0.52f)
        )
        if (thumbnailUrl.isNotBlank()) {
            val req = remember(thumbnailUrl) {
                ImageRequest.Builder(context)
                    .data(thumbnailUrl)
                    .size(Size(240, 240))
                    .build()
            }
            AsyncImage(
                model = req,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtistPickerSheet(
    artists: List<ArtistRef>,
    onDismiss: () -> Unit,
    onSelectArtist: (ArtistRef) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = SurfaceDark
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            Text(
                text = "Pilih Artis",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Spacer(Modifier.height(10.dp))
            artists.forEach { ref ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            onDismiss()
                            onSelectArtist(ref)
                        }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ArtistAvatar(name = ref.name, thumbnailUrl = "", sizeDp = 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = ref.name,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!ref.browseId.isNullOrBlank()) {
                            Text(
                                text = "Profil artis YouTube Music",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SongDownloadAction(
    isDownloaded: Boolean,
    isDownloading: Boolean,
    onDownload: (() -> Unit)?,
    onDownloadedClick: (() -> Unit)? = null
) {
    when {
        isDownloading -> {
            Box(
                modifier = Modifier.size(40.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = AccentCoral
                )
            }
        }
        isDownloaded -> {
            if (onDownloadedClick != null) {
                IconButton(onClick = onDownloadedClick, modifier = Modifier.size(40.dp)) {
                    Icon(
                        painter = painterResource(R.drawable.ic_download_done),
                        contentDescription = "Hapus unduhan",
                        tint = AccentCoral,
                        modifier = Modifier.size(18.dp)
                    )
                }
            } else {
                Box(
                    modifier = Modifier.size(36.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_download_done),
                        contentDescription = "Tersimpan offline",
                        tint = AccentCoral,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        onDownload != null -> {
            IconButton(onClick = onDownload, modifier = Modifier.size(40.dp)) {
                Icon(
                    painter = painterResource(R.drawable.ic_download),
                    contentDescription = "Unduh lagu",
                    tint = TextSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
fun SongRow(
    song: Song,
    isPlaying: Boolean,
    isLiked: Boolean,
    onClick: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onToggleLike: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenArtist: (() -> Unit)? = null,
    isDownloaded: Boolean = false,
    isDownloading: Boolean = false,
    onDownload: (() -> Unit)? = null,
    onRemoveDownload: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CoverArt(song = song, decodeSizePx = 200, displaySize = 50.dp, cornerRadius = 8.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (isPlaying) FontWeight.Bold else FontWeight.Medium,
                color = if (isPlaying) AccentCoral else MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val dur = formatDurationSec(song.durationSeconds)
                val artistModifier = if (onOpenArtist != null && !song.artist.equals("Unknown Artist", ignoreCase = true)) {
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { onOpenArtist() }
                } else {
                    Modifier
                }
                Text(
                    text = song.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = artistModifier.weight(1f, fill = false)
                )
                if (dur.isNotEmpty()) {
                    Text(
                        text = " • $dur",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        maxLines = 1
                    )
                }
            }
        }

        SongDownloadAction(
            isDownloaded = isDownloaded,
            isDownloading = isDownloading,
            onDownload = onDownload
        )

        Box {
            IconButton(onClick = { menuExpanded = true }) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = "Opsi lagu",
                    tint = TextSecondary
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false }
            ) {
                DropdownMenuItem(
                    text = { Text("Putar Berikutnya") },
                    onClick = {
                        menuExpanded = false
                        onPlayNext()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Tambah ke Antrean") },
                    onClick = {
                        menuExpanded = false
                        onAddToQueue()
                    }
                )
                if (onOpenArtist != null && !song.artist.equals("Unknown Artist", ignoreCase = true)) {
                    DropdownMenuItem(
                        text = { Text("Buka Artis") },
                        leadingIcon = {
                            Icon(imageVector = Icons.Default.Person, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onOpenArtist()
                        }
                    )
                }
                DropdownMenuItem(
                    text = { Text(if (isLiked) "Hapus dari Favorit" else "Tambah ke Favorit") },
                    leadingIcon = {
                        Icon(
                            imageVector = if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = null,
                            tint = if (isLiked) AccentCoral else MaterialTheme.colorScheme.onSurface
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onToggleLike()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Tambah ke Playlist") },
                    leadingIcon = {
                        Icon(imageVector = Icons.Default.Add, contentDescription = null)
                    },
                    onClick = {
                        menuExpanded = false
                        onAddToPlaylist()
                    }
                )
                if (isDownloaded && onRemoveDownload != null) {
                    DropdownMenuItem(
                        text = { Text("Hapus Unduhan") },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_download_done),
                                contentDescription = null,
                                tint = AccentCoral
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRemoveDownload()
                        }
                    )
                } else if (!isDownloading && onDownload != null) {
                    DropdownMenuItem(
                        text = { Text("Unduh Lagu") },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_download),
                                contentDescription = null
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onDownload()
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun MiniPlayerBar(
    playbackState: PlaybackUiState,
    onOpenPlayer: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    modifier: Modifier = Modifier
) {
    val song = playbackState.currentSong ?: return
    val progress = if (playbackState.durationMs > 0L) {
        (playbackState.positionMs.toFloat() / playbackState.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onOpenPlayer),
        color = SurfaceElevated,
        tonalElevation = 2.dp
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CoverArt(song = song, decodeSizePx = 200, displaySize = 44.dp, cornerRadius = 6.dp)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (playbackState.isBuffering) "Memuat audio..." else song.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (playbackState.isBuffering) AccentCoral else TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onTogglePlayPause) {
                    if (playbackState.isBuffering && !playbackState.isPlaying) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp,
                            color = AccentCoral
                        )
                    } else if (playbackState.isPlaying) {
                        Icon(
                            painter = painterResource(R.drawable.ic_pause),
                            contentDescription = "Jeda",
                            tint = Color.White
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Putar",
                            tint = Color.White
                        )
                    }
                }
                IconButton(onClick = onSkipNext) {
                    Icon(
                        painter = painterResource(R.drawable.ic_skip_next),
                        contentDescription = "Berikutnya",
                        tint = Color.White
                    )
                }
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp),
                color = AccentCoral,
                trackColor = Color.White.copy(alpha = 0.12f)
            )
        }
    }
}

@Composable
fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Playlist Baru") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Nama playlist") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (name.isNotBlank()) {
                        onCreate(name.trim())
                        onDismiss()
                    }
                }
            ) {
                Text("Buat")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )
}

@Composable
fun AddToPlaylistDialog(
    song: Song,
    playlists: List<PlaylistWithSongs>,
    onDismiss: () -> Unit,
    onSelectPlaylist: (Long) -> Unit,
    onCreateNewPlaylist: (String) -> Unit
) {
    var showCreate by remember { mutableStateOf(false) }

    if (showCreate) {
        CreatePlaylistDialog(
            onDismiss = { showCreate = false },
            onCreate = { newName ->
                onCreateNewPlaylist(newName)
                onDismiss()
            }
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tambah ke Playlist") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                if (playlists.isEmpty()) {
                    Text(
                        text = "Belum ada playlist lokal.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                } else {
                    playlists.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    onSelectPlaylist(item.playlist.id)
                                    onDismiss()
                                }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_library_music),
                                contentDescription = null,
                                tint = AccentCoral,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "${item.playlist.name} (${item.songs.size})",
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { showCreate = true }) {
                Text("+ Buat Baru")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Tutup") }
        }
    )
}

private val ALBUM_SUBTITLE_TYPE_TOKENS = setOf("album", "albums", "ep", "single", "singel", "singles")

private fun formatAlbumCardSubtitle(album: ArtistAlbum, showArtistName: Boolean): String {
    val cleanedParts = album.yearOrType.split("•", "·")
        .map { it.trim() }
        .filter { part ->
            part.isNotEmpty() &&
                part.lowercase() !in ALBUM_SUBTITLE_TYPE_TOKENS &&
                !(album.artistName.isNotBlank() && part.equals(album.artistName, ignoreCase = true))
        }
    return buildList {
        if (showArtistName && album.artistName.isNotBlank()) {
            add(album.artistName)
        }
        addAll(cleanedParts)
    }.joinToString(" • ")
}

@Composable
fun AlbumCard(
    album: ArtistAlbum,
    onClick: () -> Unit,
    showArtistName: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val subtitle = remember(album.artistName, album.yearOrType, showArtistName) {
        formatAlbumCardSubtitle(album, showArtistName)
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(SurfaceElevated),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_library_music),
                contentDescription = null,
                tint = AccentCoral,
                modifier = Modifier.size(36.dp)
            )
            if (album.thumbnailUrl.isNotBlank()) {
                val req = remember(album.thumbnailUrl) {
                    ImageRequest.Builder(context)
                        .data(album.thumbnailUrl)
                        .size(Size(300, 300))
                        .build()
                }
                AsyncImage(
                    model = req,
                    contentDescription = album.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
            }
            Surface(
                color = Color.Black.copy(alpha = 0.74f),
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
            ) {
                Text(
                    text = album.releaseType.badge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = AccentCoral,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = album.title,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumTracksBottomSheet(
    album: ArtistAlbum,
    songs: List<Song>,
    isLoading: Boolean,
    activeVideoId: String?,
    likedIds: Set<String>,
    cachedIds: Set<String>,
    downloadingIds: Set<String>,
    onDismiss: () -> Unit,
    onPlayAll: (List<Song>) -> Unit,
    onShuffleAll: (List<Song>) -> Unit,
    onPlaySong: (List<Song>, Int) -> Unit,
    onPlayNext: (Song) -> Unit,
    onAddToQueue: (Song) -> Unit,
    onToggleLike: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onDownloadAll: (List<Song>) -> Unit,
    onDownloadSong: (Song) -> Unit,
    onRemoveDownload: (Song) -> Unit,
    onOpenArtist: ((Song) -> Unit)? = null
) {
    val context = LocalContext.current
    val headerMeta = remember(album.artistName, album.yearOrType) {
        formatAlbumCardSubtitle(album, showArtistName = true)
    }
    val trackCountLabel = if (!isLoading && songs.isNotEmpty()) "${songs.size} lagu" else ""
    val headerSubtitle = remember(album.releaseType, headerMeta, trackCountLabel) {
        listOf(album.releaseType.badge, headerMeta, trackCountLabel)
            .filter { it.isNotBlank() }
            .joinToString(" • ")
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = SurfaceDark
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(SurfaceElevated),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_library_music),
                        contentDescription = null,
                        tint = AccentCoral,
                        modifier = Modifier.size(28.dp)
                    )
                    if (album.thumbnailUrl.isNotBlank()) {
                        val req = remember(album.thumbnailUrl) {
                            ImageRequest.Builder(context)
                                .data(album.thumbnailUrl)
                                .size(Size(240, 240))
                                .build()
                        }
                        AsyncImage(
                            model = req,
                            contentDescription = album.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize()
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = album.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (headerSubtitle.isNotBlank()) {
                        Text(
                            text = headerSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (songs.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            onPlayAll(songs)
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCoral),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Putar")
                    }
                    OutlinedButton(
                        onClick = {
                            onShuffleAll(songs)
                            onDismiss()
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_shuffle),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Acak", color = Color.White)
                    }
                    OutlinedButton(
                        onClick = { onDownloadAll(songs) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_download),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Unduh", color = Color.White)
                    }
                }
            }

            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = AccentCoral)
                    }
                }
                songs.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Daftar lagu tidak tersedia.", color = TextSecondary)
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 400.dp)
                    ) {
                        itemsIndexed(songs, key = { idx, s -> "alb_${idx}_${s.videoId}" }) { idx, song ->
                            SongRow(
                                song = song,
                                isPlaying = song.videoId == activeVideoId,
                                isLiked = song.videoId in likedIds,
                                onClick = {
                                    onPlaySong(songs, idx)
                                    onDismiss()
                                },
                                onPlayNext = { onPlayNext(song) },
                                onAddToQueue = { onAddToQueue(song) },
                                onToggleLike = { onToggleLike(song) },
                                onAddToPlaylist = { onAddToPlaylist(song) },
                                onOpenArtist = onOpenArtist?.let { cb -> { cb(song) } },
                                isDownloaded = song.videoId in cachedIds,
                                isDownloading = song.videoId in downloadingIds,
                                onDownload = { onDownloadSong(song) },
                                onRemoveDownload = { onRemoveDownload(song) }
                            )
                        }
                    }
                }
            }
        }
    }
}

package com.zukatune.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.zukatune.app.R
import com.zukatune.app.model.ArtistRef
import com.zukatune.app.model.AudioQuality
import com.zukatune.app.model.Song
import com.zukatune.app.ui.MainViewModel
import com.zukatune.app.ui.components.AddToPlaylistDialog
import com.zukatune.app.ui.components.ArtistPickerSheet
import com.zukatune.app.ui.components.CoverArt
import com.zukatune.app.ui.components.SongDownloadAction
import com.zukatune.app.ui.components.dispatchArtistNavigation
import com.zukatune.app.ui.components.formatDurationMs
import com.zukatune.app.ui.theme.AccentCoral
import com.zukatune.app.ui.theme.AmoledBlack
import com.zukatune.app.ui.theme.SurfaceDark
import com.zukatune.app.ui.theme.SurfaceElevated
import com.zukatune.app.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenArtist: (name: String, browseId: String?) -> Unit
) {
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val likedIds by viewModel.likedVideoIds.collectAsStateWithLifecycle()
    val audioQuality by viewModel.audioQuality.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val cachedIds by viewModel.cachedVideoIds.collectAsStateWithLifecycle()
    val downloadingIds by viewModel.downloadingVideoIds.collectAsStateWithLifecycle()

    var showQualityDialog by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showPlaylistDialog by remember { mutableStateOf(false) }
    var showRemoveDownloadDialog by remember { mutableStateOf(false) }
    var artistPickerCandidates by remember { mutableStateOf<List<ArtistRef>?>(null) }

    var isSeeking by remember { mutableStateOf(false) }
    var seekFraction by remember { mutableFloatStateOf(0f) }

    val song = playbackState.currentSong

    val openArtistForSong: (Song) -> Unit = { targetSong ->
        dispatchArtistNavigation(
            song = targetSong,
            onNavigate = onOpenArtist,
            onPickMultiple = { artistPickerCandidates = it }
        )
    }

    if (showQualityDialog) {
        AudioQualityDialog(
            current = audioQuality,
            onDismiss = { showQualityDialog = false },
            onSelect = {
                viewModel.setAudioQuality(it)
                showQualityDialog = false
            }
        )
    }

    if (showPlaylistDialog && song != null) {
        AddToPlaylistDialog(
            song = song,
            playlists = playlists,
            onDismiss = { showPlaylistDialog = false },
            onSelectPlaylist = { viewModel.addSongToPlaylist(it, song) },
            onCreateNewPlaylist = { name -> viewModel.createPlaylist(name, initialSong = song) }
        )
    }

    if (showRemoveDownloadDialog && song != null) {
        AlertDialog(
            onDismissRequest = { showRemoveDownloadDialog = false },
            title = { Text("Hapus Unduhan") },
            text = { Text("Hapus \"${song.title}\" dari cache offline?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.removeDownloadedSong(song.videoId)
                        showRemoveDownloadDialog = false
                    }
                ) {
                    Text("Hapus")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveDownloadDialog = false }) {
                    Text("Batal")
                }
            }
        )
    }

    artistPickerCandidates?.let { refs ->
        ArtistPickerSheet(
            artists = refs,
            onDismiss = { artistPickerCandidates = null },
            onSelectArtist = { ref -> onOpenArtist(ref.name, ref.browseId) }
        )
    }

    if (showQueueSheet) {
        ModalBottomSheet(
            onDismissRequest = { showQueueSheet = false },
            containerColor = SurfaceDark
        ) {
            val indexedQueue = remember(playbackState.queue) {
                playbackState.queue.mapIndexed { idx, s -> idx to s }
            }
            val currentIdx = playbackState.currentIndex
            val currentEntry = indexedQueue.getOrNull(currentIdx)
            val previousEntries = remember(indexedQueue, currentIdx) {
                if (currentIdx > 0) indexedQueue.subList(0, currentIdx) else emptyList()
            }
            val upcomingManual = remember(indexedQueue, currentIdx) {
                indexedQueue.drop((currentIdx + 1).coerceAtLeast(0)).filter { !it.second.isAutoRadio }
            }
            val upcomingRadio = remember(indexedQueue, currentIdx) {
                indexedQueue.drop((currentIdx + 1).coerceAtLeast(0)).filter { it.second.isAutoRadio }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(bottom = 16.dp)
            ) {
                Text(
                    text = "Antrean Putar (${playbackState.queue.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp)
                ) {
                    if (currentEntry != null) {
                        item(key = "q_hdr_current") {
                            QueueSectionLabel("Sedang Diputar")
                        }
                        item(key = "q_cur_${currentEntry.first}_${currentEntry.second.videoId}") {
                            QueueItemRow(
                                index = currentEntry.first,
                                item = currentEntry.second,
                                isCurrent = true,
                                isDownloaded = currentEntry.second.videoId in cachedIds,
                                isDownloading = currentEntry.second.videoId in downloadingIds,
                                onDownload = { viewModel.downloadSong(currentEntry.second) },
                                onJump = {
                                    viewModel.jumpToQueueIndex(currentEntry.first)
                                    showQueueSheet = false
                                },
                                onRemove = {},
                                onOpenArtist = {
                                    showQueueSheet = false
                                    openArtistForSong(currentEntry.second)
                                }
                            )
                        }
                    }

                    if (upcomingManual.isNotEmpty()) {
                        item(key = "q_hdr_manual") {
                            QueueSectionLabel("Berikutnya di Antrean")
                        }
                        items(upcomingManual, key = { "q_man_${it.first}_${it.second.videoId}" }) { (idx, item) ->
                            QueueItemRow(
                                index = idx,
                                item = item,
                                isCurrent = false,
                                isDownloaded = item.videoId in cachedIds,
                                isDownloading = item.videoId in downloadingIds,
                                onDownload = { viewModel.downloadSong(item) },
                                onJump = {
                                    viewModel.jumpToQueueIndex(idx)
                                    showQueueSheet = false
                                },
                                onRemove = { viewModel.removeFromQueue(idx) },
                                onOpenArtist = {
                                    showQueueSheet = false
                                    openArtistForSong(item)
                                }
                            )
                        }
                    }

                    if (upcomingRadio.isNotEmpty()) {
                        item(key = "q_hdr_radio") {
                            QueueSectionLabel("Putar Otomatis (Sejenis)")
                        }
                        items(upcomingRadio, key = { "q_rad_${it.first}_${it.second.videoId}" }) { (idx, item) ->
                            QueueItemRow(
                                index = idx,
                                item = item,
                                isCurrent = false,
                                isDownloaded = item.videoId in cachedIds,
                                isDownloading = item.videoId in downloadingIds,
                                onDownload = { viewModel.downloadSong(item) },
                                onJump = {
                                    viewModel.jumpToQueueIndex(idx)
                                    showQueueSheet = false
                                },
                                onRemove = { viewModel.removeFromQueue(idx) },
                                onOpenArtist = {
                                    showQueueSheet = false
                                    openArtistForSong(item)
                                }
                            )
                        }
                    }

                    if (previousEntries.isNotEmpty()) {
                        item(key = "q_hdr_prev") {
                            QueueSectionLabel("Sebelumnya")
                        }
                        items(previousEntries, key = { "q_prev_${it.first}_${it.second.videoId}" }) { (idx, item) ->
                            QueueItemRow(
                                index = idx,
                                item = item,
                                isCurrent = false,
                                isDownloaded = item.videoId in cachedIds,
                                isDownloading = item.videoId in downloadingIds,
                                onDownload = { viewModel.downloadSong(item) },
                                onJump = {
                                    viewModel.jumpToQueueIndex(idx)
                                    showQueueSheet = false
                                },
                                onRemove = { viewModel.removeFromQueue(idx) },
                                onOpenArtist = {
                                    showQueueSheet = false
                                    openArtistForSong(item)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    Scaffold(
        containerColor = AmoledBlack,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        if (song == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Tidak ada lagu yang diputar", color = TextSecondary)
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = onBack) { Text("Kembali") }
                }
            }
            return@Scaffold
        }

        val isLiked = song.videoId in likedIds
        val isDownloaded = song.videoId in cachedIds
        val isDownloading = song.videoId in downloadingIds
        val durationMs = playbackState.durationMs.coerceAtLeast(1L)
        val liveFraction = (playbackState.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        val displayFraction = if (isSeeking) seekFraction else liveFraction
        val displayPosMs = if (isSeeking) (seekFraction * durationMs).toLong() else playbackState.positionMs

        val onDownloadOrRemove: () -> Unit = {
            if (isDownloaded) {
                showRemoveDownloadDialog = true
            } else {
                viewModel.downloadSong(song)
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val isLandscapeCompact = maxWidth > maxHeight && maxHeight < 560.dp
            val isCompactPortrait = !isLandscapeCompact && maxHeight < 640.dp
            val isNarrowWidth = maxWidth < 360.dp

            when {
                isLandscapeCompact -> {
                    val landscapeArtSize = ((maxHeight - 72.dp).coerceIn(104.dp, 240.dp))
                        .coerceAtMost(maxWidth * 0.36f)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        PlayerTopBar(
                            onBack = onBack,
                            onAddToPlaylist = { showPlaylistDialog = true },
                            compact = true
                        )
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier.fillMaxHeight(),
                                contentAlignment = Alignment.Center
                            ) {
                                CoverArt(
                                    song = song,
                                    decodeSizePx = 512,
                                    displaySize = landscapeArtSize,
                                    cornerRadius = 14.dp
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                PlayerMetadataRow(
                                    song = song,
                                    isLiked = isLiked,
                                    isDownloaded = isDownloaded,
                                    isDownloading = isDownloading,
                                    onOpenArtist = { openArtistForSong(song) },
                                    onDownloadOrRemove = onDownloadOrRemove,
                                    onToggleLike = { viewModel.toggleLike(song) },
                                    compact = true
                                )
                                PlayerErrorBanner(
                                    errorMessage = playbackState.errorMessage,
                                    onRetry = viewModel::retryCurrentTrack
                                )
                                PlayerSeekbar(
                                    displayFraction = displayFraction,
                                    displayPosMs = displayPosMs,
                                    durationMs = playbackState.durationMs,
                                    onSeekPreview = {
                                        isSeeking = true
                                        seekFraction = it
                                    },
                                    onSeekCommit = {
                                        viewModel.seekTo((seekFraction * durationMs).toLong())
                                        isSeeking = false
                                    }
                                )
                                PlayerTransportControls(
                                    isPlaying = playbackState.isPlaying,
                                    isBuffering = playbackState.isBuffering,
                                    shuffleEnabled = playbackState.shuffleEnabled,
                                    repeatMode = playbackState.repeatMode,
                                    onToggleShuffle = viewModel::toggleShuffle,
                                    onSkipPrevious = viewModel::skipPrevious,
                                    onTogglePlayPause = viewModel::togglePlayPause,
                                    onSkipNext = viewModel::skipNext,
                                    onCycleRepeatMode = viewModel::cycleRepeatMode,
                                    compact = true
                                )
                                Spacer(Modifier.height(4.dp))
                                PlayerUtilityBar(
                                    audioQuality = audioQuality,
                                    onOpenQuality = { showQualityDialog = true },
                                    onOpenLyrics = onOpenLyrics,
                                    onOpenQueue = { showQueueSheet = true },
                                    compact = true
                                )
                            }
                        }
                    }
                }

                isCompactPortrait -> {
                    val artSize = (maxHeight * 0.26f)
                        .coerceIn(96.dp, 260.dp)
                        .coerceAtMost((maxWidth - 48.dp).coerceAtLeast(96.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        PlayerTopBar(
                            onBack = onBack,
                            onAddToPlaylist = { showPlaylistDialog = true },
                            compact = true
                        )
                        Spacer(Modifier.height(8.dp))
                        CoverArt(
                            song = song,
                            decodeSizePx = 512,
                            displaySize = artSize,
                            cornerRadius = 14.dp
                        )
                        Spacer(Modifier.height(12.dp))
                        PlayerMetadataRow(
                            song = song,
                            isLiked = isLiked,
                            isDownloaded = isDownloaded,
                            isDownloading = isDownloading,
                            onOpenArtist = { openArtistForSong(song) },
                            onDownloadOrRemove = onDownloadOrRemove,
                            onToggleLike = { viewModel.toggleLike(song) },
                            compact = true
                        )
                        PlayerErrorBanner(
                            errorMessage = playbackState.errorMessage,
                            onRetry = viewModel::retryCurrentTrack
                        )
                        Spacer(Modifier.height(8.dp))
                        PlayerSeekbar(
                            displayFraction = displayFraction,
                            displayPosMs = displayPosMs,
                            durationMs = playbackState.durationMs,
                            onSeekPreview = {
                                isSeeking = true
                                seekFraction = it
                            },
                            onSeekCommit = {
                                viewModel.seekTo((seekFraction * durationMs).toLong())
                                isSeeking = false
                            }
                        )
                        Spacer(Modifier.height(8.dp))
                        PlayerTransportControls(
                            isPlaying = playbackState.isPlaying,
                            isBuffering = playbackState.isBuffering,
                            shuffleEnabled = playbackState.shuffleEnabled,
                            repeatMode = playbackState.repeatMode,
                            onToggleShuffle = viewModel::toggleShuffle,
                            onSkipPrevious = viewModel::skipPrevious,
                            onTogglePlayPause = viewModel::togglePlayPause,
                            onSkipNext = viewModel::skipNext,
                            onCycleRepeatMode = viewModel::cycleRepeatMode,
                            compact = true
                        )
                        Spacer(Modifier.height(12.dp))
                        PlayerUtilityBar(
                            audioQuality = audioQuality,
                            onOpenQuality = { showQualityDialog = true },
                            onOpenLyrics = onOpenLyrics,
                            onOpenQueue = { showQueueSheet = true },
                            compact = isNarrowWidth
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                }

                else -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        PlayerTopBar(
                            onBack = onBack,
                            onAddToPlaylist = { showPlaylistDialog = true },
                            compact = false
                        )

                        Spacer(Modifier.weight(0.4f))

                        CoverArt(
                            song = song,
                            decodeSizePx = 512,
                            displaySize = null,
                            cornerRadius = 18.dp,
                            modifier = Modifier
                                .fillMaxWidth(0.76f)
                                .sizeIn(maxWidth = 288.dp, maxHeight = 288.dp)
                                .aspectRatio(1f)
                        )

                        Spacer(Modifier.height(20.dp))

                        PlayerMetadataRow(
                            song = song,
                            isLiked = isLiked,
                            isDownloaded = isDownloaded,
                            isDownloading = isDownloading,
                            onOpenArtist = { openArtistForSong(song) },
                            onDownloadOrRemove = onDownloadOrRemove,
                            onToggleLike = { viewModel.toggleLike(song) },
                            compact = false
                        )

                        PlayerErrorBanner(
                            errorMessage = playbackState.errorMessage,
                            onRetry = viewModel::retryCurrentTrack
                        )

                        Spacer(Modifier.height(16.dp))

                        PlayerSeekbar(
                            displayFraction = displayFraction,
                            displayPosMs = displayPosMs,
                            durationMs = playbackState.durationMs,
                            onSeekPreview = {
                                isSeeking = true
                                seekFraction = it
                            },
                            onSeekCommit = {
                                viewModel.seekTo((seekFraction * durationMs).toLong())
                                isSeeking = false
                            }
                        )

                        Spacer(Modifier.height(14.dp))

                        PlayerTransportControls(
                            isPlaying = playbackState.isPlaying,
                            isBuffering = playbackState.isBuffering,
                            shuffleEnabled = playbackState.shuffleEnabled,
                            repeatMode = playbackState.repeatMode,
                            onToggleShuffle = viewModel::toggleShuffle,
                            onSkipPrevious = viewModel::skipPrevious,
                            onTogglePlayPause = viewModel::togglePlayPause,
                            onSkipNext = viewModel::skipNext,
                            onCycleRepeatMode = viewModel::cycleRepeatMode,
                            compact = false
                        )

                        Spacer(Modifier.weight(1f))

                        PlayerUtilityBar(
                            audioQuality = audioQuality,
                            onOpenQuality = { showQualityDialog = true },
                            onOpenLyrics = onOpenLyrics,
                            onOpenQueue = { showQueueSheet = true },
                            compact = isNarrowWidth
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerTopBar(
    onBack: () -> Unit,
    onAddToPlaylist: () -> Unit,
    compact: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onBack,
            modifier = if (compact) Modifier.size(40.dp) else Modifier
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali", tint = Color.White)
        }
        Text(
            text = "Sedang Diputar",
            style = MaterialTheme.typography.labelLarge,
            color = TextSecondary
        )
        IconButton(
            onClick = onAddToPlaylist,
            modifier = if (compact) Modifier.size(40.dp) else Modifier
        ) {
            Icon(Icons.Default.Add, contentDescription = "Tambah ke playlist", tint = Color.White)
        }
    }
}

@Composable
private fun PlayerMetadataRow(
    song: Song,
    isLiked: Boolean,
    isDownloaded: Boolean,
    isDownloading: Boolean,
    onOpenArtist: () -> Unit,
    onDownloadOrRemove: () -> Unit,
    onToggleLike: () -> Unit,
    compact: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(if (compact) 2.dp else 4.dp))
            Text(
                text = song.artist,
                style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onOpenArtist)
                    .padding(vertical = 2.dp)
            )
        }
        if (isDownloading) {
            Box(
                modifier = Modifier.size(if (compact) 40.dp else 48.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = AccentCoral
                )
            }
        } else {
            IconButton(
                onClick = onDownloadOrRemove,
                modifier = if (compact) Modifier.size(40.dp) else Modifier
            ) {
                Icon(
                    painter = painterResource(
                        if (isDownloaded) R.drawable.ic_download_done else R.drawable.ic_download
                    ),
                    contentDescription = if (isDownloaded) "Tersimpan offline" else "Unduh lagu",
                    tint = if (isDownloaded) AccentCoral else TextSecondary,
                    modifier = Modifier.size(if (compact) 22.dp else 24.dp)
                )
            }
        }
        IconButton(
            onClick = onToggleLike,
            modifier = if (compact) Modifier.size(40.dp) else Modifier
        ) {
            Icon(
                imageVector = if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = "Favorit",
                tint = if (isLiked) AccentCoral else TextSecondary,
                modifier = Modifier.size(if (compact) 24.dp else 28.dp)
            )
        }
    }
}

@Composable
private fun PlayerErrorBanner(
    errorMessage: String?,
    onRetry: () -> Unit
) {
    if (errorMessage == null) return
    Spacer(Modifier.height(6.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = errorMessage,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onRetry) {
            Text("Coba Lagi")
        }
    }
}

@Composable
private fun PlayerSeekbar(
    displayFraction: Float,
    displayPosMs: Long,
    durationMs: Long,
    onSeekPreview: (Float) -> Unit,
    onSeekCommit: () -> Unit
) {
    Slider(
        value = displayFraction,
        onValueChange = onSeekPreview,
        onValueChangeFinished = onSeekCommit,
        colors = SliderDefaults.colors(
            thumbColor = AccentCoral,
            activeTrackColor = AccentCoral,
            inactiveTrackColor = SurfaceElevated
        ),
        modifier = Modifier.fillMaxWidth()
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(formatDurationMs(displayPosMs), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Text(formatDurationMs(durationMs), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    }
}

@Composable
private fun PlayerTransportControls(
    isPlaying: Boolean,
    isBuffering: Boolean,
    shuffleEnabled: Boolean,
    repeatMode: Int,
    onToggleShuffle: () -> Unit,
    onSkipPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onCycleRepeatMode: () -> Unit,
    compact: Boolean
) {
    val playBtnSize = if (compact) 56.dp else 68.dp
    val skipBtnSize = if (compact) 42.dp else 48.dp
    val skipIconSize = if (compact) 28.dp else 34.dp

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onToggleShuffle) {
            Icon(
                painter = painterResource(R.drawable.ic_shuffle),
                contentDescription = "Acak",
                tint = if (shuffleEnabled) AccentCoral else TextSecondary
            )
        }
        IconButton(onClick = onSkipPrevious, modifier = Modifier.size(skipBtnSize)) {
            Icon(
                painter = painterResource(R.drawable.ic_skip_previous),
                contentDescription = "Sebelumnya",
                tint = Color.White,
                modifier = Modifier.size(skipIconSize)
            )
        }
        Box(
            modifier = Modifier
                .size(playBtnSize)
                .clip(CircleShape)
                .background(AccentCoral)
                .clickable(onClick = onTogglePlayPause),
            contentAlignment = Alignment.Center
        ) {
            if (isBuffering && !isPlaying) {
                CircularProgressIndicator(
                    modifier = Modifier.size(if (compact) 24.dp else 28.dp),
                    strokeWidth = 3.dp,
                    color = Color.White
                )
            } else if (isPlaying) {
                Icon(
                    painter = painterResource(R.drawable.ic_pause),
                    contentDescription = "Jeda",
                    tint = Color.White,
                    modifier = Modifier.size(if (compact) 28.dp else 34.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Putar",
                    tint = Color.White,
                    modifier = Modifier.size(if (compact) 30.dp else 36.dp)
                )
            }
        }
        IconButton(onClick = onSkipNext, modifier = Modifier.size(skipBtnSize)) {
            Icon(
                painter = painterResource(R.drawable.ic_skip_next),
                contentDescription = "Berikutnya",
                tint = Color.White,
                modifier = Modifier.size(skipIconSize)
            )
        }
        IconButton(onClick = onCycleRepeatMode) {
            val iconRes = if (repeatMode == Player.REPEAT_MODE_ONE) {
                R.drawable.ic_repeat_one
            } else {
                R.drawable.ic_repeat
            }
            val active = repeatMode != Player.REPEAT_MODE_OFF
            Icon(
                painter = painterResource(iconRes),
                contentDescription = "Ulangi",
                tint = if (active) AccentCoral else TextSecondary
            )
        }
    }
}

@Composable
private fun PlayerUtilityBar(
    audioQuality: AudioQuality,
    onOpenQuality: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenQueue: () -> Unit,
    compact: Boolean
) {
    val chipPadH = if (compact) 10.dp else 14.dp
    val lyricsPadH = if (compact) 12.dp else 16.dp
    val chipPadV = if (compact) 7.dp else 9.dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (compact) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
            .padding(bottom = if (compact) 4.dp else 12.dp),
        horizontalArrangement = if (compact) Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally) else Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = SurfaceElevated,
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .clickable(onClick = onOpenQuality)
        ) {
            Text(
                text = "Audio: ${audioQuality.label}",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = chipPadH, vertical = chipPadV)
            )
        }

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = SurfaceElevated,
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .clickable(onClick = onOpenLyrics)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = lyricsPadH, vertical = chipPadV),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lyrics),
                    contentDescription = null,
                    tint = AccentCoral,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("Lirik", style = MaterialTheme.typography.labelMedium, color = Color.White, maxLines = 1)
            }
        }

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = SurfaceElevated,
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .clickable(onClick = onOpenQueue)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = chipPadH, vertical = chipPadV),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_queue_music),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("Antrean", style = MaterialTheme.typography.labelMedium, color = Color.White, maxLines = 1)
            }
        }
    }
}

@Composable
private fun QueueSectionLabel(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = AccentCoral,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
    )
}

@Composable
private fun QueueItemRow(
    index: Int,
    item: Song,
    isCurrent: Boolean,
    isDownloaded: Boolean,
    isDownloading: Boolean,
    onDownload: () -> Unit,
    onJump: () -> Unit,
    onRemove: () -> Unit,
    onOpenArtist: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onJump)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CoverArt(song = item, decodeSizePx = 200, displaySize = 44.dp, cornerRadius = 6.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                color = if (isCurrent) AccentCoral else Color.White,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = item.artist,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onOpenArtist)
            )
        }
        SongDownloadAction(
            isDownloaded = isDownloaded,
            isDownloading = isDownloading,
            onDownload = onDownload
        )
        if (!isCurrent && index >= 0) {
            IconButton(onClick = onRemove) {
                Icon(Icons.Default.Close, contentDescription = "Hapus", tint = TextSecondary)
            }
        }
    }
}

@Composable
private fun AudioQualityDialog(
    current: AudioQuality,
    onDismiss: () -> Unit,
    onSelect: (AudioQuality) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Kualitas Audio") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                AudioQuality.entries.forEach { q ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelect(q) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = q == current, onClick = { onSelect(q) })
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(q.label, fontWeight = FontWeight.SemiBold)
                            Text(q.description, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Tutup") }
        }
    )
}

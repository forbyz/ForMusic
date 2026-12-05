package com.zukatune.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.zukatune.app.R
import com.zukatune.app.model.ArtistAlbum
import com.zukatune.app.model.ArtistPage
import com.zukatune.app.model.ArtistRef
import com.zukatune.app.model.ArtistSummary
import com.zukatune.app.model.Song
import com.zukatune.app.playback.PlaybackUiState
import com.zukatune.app.ui.ArtistPageUiState
import com.zukatune.app.ui.MainViewModel
import com.zukatune.app.ui.components.AddToPlaylistDialog
import com.zukatune.app.ui.components.AlbumCard
import com.zukatune.app.ui.components.AlbumTracksBottomSheet
import com.zukatune.app.ui.components.ArtistAvatar
import com.zukatune.app.ui.components.ArtistPickerSheet
import com.zukatune.app.ui.components.MiniPlayerBar
import com.zukatune.app.ui.components.SongRow
import com.zukatune.app.ui.components.dispatchArtistNavigation
import com.zukatune.app.ui.theme.AccentCoral
import com.zukatune.app.ui.theme.AmoledBlack
import com.zukatune.app.ui.theme.DividerSubtle
import com.zukatune.app.ui.theme.SurfaceDark
import com.zukatune.app.ui.theme.TextPrimary
import com.zukatune.app.ui.theme.TextSecondary

@Composable
fun ArtistScreen(
    artistName: String,
    artistBrowseId: String?,
    viewModel: MainViewModel,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenArtist: (name: String, browseId: String?) -> Unit
) {
    val key = remember(artistName, artistBrowseId) { viewModel.artistKey(artistName, artistBrowseId) }
    val artistPages by viewModel.artistPages.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val likedIds by viewModel.likedVideoIds.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val cachedIds by viewModel.cachedVideoIds.collectAsStateWithLifecycle()
    val downloadingIds by viewModel.downloadingVideoIds.collectAsStateWithLifecycle()
    val albumState by viewModel.activeArtistAlbumState.collectAsStateWithLifecycle()

    val pageState = artistPages[key] ?: ArtistPageUiState.Loading
    var selectedTab by rememberSaveable(key) { mutableIntStateOf(0) }
    var songForPlaylistDialog by remember { mutableStateOf<Song?>(null) }
    var artistPickerCandidates by remember { mutableStateOf<List<ArtistRef>?>(null) }

    LaunchedEffect(key) {
        viewModel.loadArtistPage(name = artistName, browseId = artistBrowseId)
    }

    songForPlaylistDialog?.let { song ->
        AddToPlaylistDialog(
            song = song,
            playlists = playlists,
            onDismiss = { songForPlaylistDialog = null },
            onSelectPlaylist = { viewModel.addSongToPlaylist(it, song) },
            onCreateNewPlaylist = { name -> viewModel.createPlaylist(name, initialSong = song) }
        )
    }

    artistPickerCandidates?.let { refs ->
        ArtistPickerSheet(
            artists = refs,
            onDismiss = { artistPickerCandidates = null },
            onSelectArtist = { ref ->
                viewModel.closeArtistAlbum()
                onOpenArtist(ref.name, ref.browseId)
            }
        )
    }

    val activeAlbum = albumState.album
    if (activeAlbum != null) {
        val currentPage = (pageState as? ArtistPageUiState.Loaded)?.page
        AlbumTracksBottomSheet(
            album = activeAlbum,
            songs = albumState.songs,
            isLoading = albumState.isLoading,
            activeVideoId = playbackState.currentSong?.videoId,
            likedIds = likedIds,
            cachedIds = cachedIds,
            downloadingIds = downloadingIds,
            onDismiss = viewModel::closeArtistAlbum,
            onPlayAll = { songs -> viewModel.playAlbumSongs(songs, 0, shuffle = false) },
            onShuffleAll = { songs -> viewModel.playAlbumSongs(songs, 0, shuffle = true) },
            onPlaySong = { songs, idx -> viewModel.playAlbumSongs(songs, idx, shuffle = false) },
            onPlayNext = viewModel::playNext,
            onAddToQueue = viewModel::addToQueue,
            onToggleLike = viewModel::toggleLike,
            onAddToPlaylist = { songForPlaylistDialog = it },
            onDownloadAll = viewModel::downloadSongs,
            onDownloadSong = viewModel::downloadSong,
            onRemoveDownload = { song -> viewModel.removeDownloadedSong(song.videoId) },
            onOpenArtist = { song ->
                dispatchArtistNavigation(
                    song = song,
                    onNavigate = { targetName, targetBrowseId ->
                        val sameArtist = currentPage != null &&
                            targetName.equals(currentPage.name, ignoreCase = true) &&
                            (targetBrowseId == null || targetBrowseId == currentPage.browseId)
                        if (!sameArtist) {
                            viewModel.closeArtistAlbum()
                            onOpenArtist(targetName, targetBrowseId)
                        }
                    },
                    onPickMultiple = { artistPickerCandidates = it }
                )
            }
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isCompactHeight = maxHeight < 520.dp

        Scaffold(
            containerColor = AmoledBlack,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                        )
                        .padding(horizontal = 8.dp, vertical = if (isCompactHeight) 2.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali", tint = Color.White)
                    }
                    Text(
                        text = (pageState as? ArtistPageUiState.Loaded)?.page?.name ?: artistName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { viewModel.loadArtistPage(artistName, artistBrowseId, forceRefresh = true) }
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Muat ulang profil artis", tint = Color.White)
                    }
                }
            },
            bottomBar = {
                if (playbackState.currentSong != null) {
                    Surface(color = SurfaceDark) {
                        MiniPlayerBar(
                            playbackState = playbackState,
                            onOpenPlayer = onOpenPlayer,
                            onTogglePlayPause = viewModel::togglePlayPause,
                            onSkipNext = viewModel::skipNext,
                            modifier = Modifier
                                .navigationBarsPadding()
                                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (pageState) {
                    is ArtistPageUiState.Loading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = AccentCoral)
                                Spacer(Modifier.height(10.dp))
                                Text("Memuat profil $artistName...", color = TextSecondary)
                            }
                        }
                    }

                    is ArtistPageUiState.Error -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Text(pageState.message, color = TextSecondary)
                                Spacer(Modifier.height(12.dp))
                                TextButton(
                                    onClick = { viewModel.loadArtistPage(artistName, artistBrowseId, forceRefresh = true) }
                                ) {
                                    Text("Coba Lagi")
                                }
                            }
                        }
                    }

                    is ArtistPageUiState.Loaded -> {
                        val page = pageState.page
                        val tabs = listOf(
                            "Lagu Populer (${page.topSongs.size})",
                            "Album & Single (${page.albums.size + page.singles.size})",
                            "Artis Serupa (${page.relatedArtists.size})"
                        )
                        val onPlayAll = { viewModel.playArtistSongs(page.topSongs, 0, shuffle = false) }
                        val onShuffleAll = { viewModel.playArtistSongs(page.topSongs, 0, shuffle = true) }

                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                            val useTwoPane = maxWidth >= 540.dp && maxWidth > maxHeight
                            if (useTwoPane) {
                                val leftPaneWidth = (maxWidth * 0.36f).coerceIn(236.dp, 320.dp)
                                val rightPaneWidth = maxWidth - leftPaneWidth
                                val albumColumns = if (rightPaneWidth >= 420.dp) 3 else 2

                                Row(modifier = Modifier.fillMaxSize()) {
                                    Column(
                                        modifier = Modifier
                                            .width(leftPaneWidth)
                                            .fillMaxHeight()
                                            .verticalScroll(rememberScrollState())
                                    ) {
                                        ArtistHeaderSection(
                                            page = page,
                                            onPlayAll = onPlayAll,
                                            onShuffleAll = onShuffleAll,
                                            compact = true,
                                            showDescription = false
                                        )
                                        ArtistGeneralInfoSection(page = page)
                                        Spacer(Modifier.height(12.dp))
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .width(1.dp)
                                            .background(DividerSubtle)
                                    )
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                    ) {
                                        ArtistTabsBar(
                                            tabs = tabs,
                                            selectedTab = selectedTab,
                                            onSelectTab = { selectedTab = it }
                                        )
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxWidth()
                                        ) {
                                            ArtistTabContent(
                                                selectedTab = selectedTab,
                                                page = page,
                                                playbackState = playbackState,
                                                likedIds = likedIds,
                                                cachedIds = cachedIds,
                                                downloadingIds = downloadingIds,
                                                albumColumns = albumColumns,
                                                onPlaySong = { idx -> viewModel.playArtistSongs(page.topSongs, idx) },
                                                onPlayNext = viewModel::playNext,
                                                onAddToQueue = viewModel::addToQueue,
                                                onToggleLike = viewModel::toggleLike,
                                                onAddToPlaylist = { songForPlaylistDialog = it },
                                                onOpenSongArtist = { song ->
                                                    dispatchArtistNavigation(
                                                        song = song,
                                                        onNavigate = { targetName, targetBrowseId ->
                                                            if (!targetName.equals(page.name, ignoreCase = true) ||
                                                                (targetBrowseId != null && targetBrowseId != page.browseId)
                                                            ) {
                                                                onOpenArtist(targetName, targetBrowseId)
                                                            }
                                                        },
                                                        onPickMultiple = { artistPickerCandidates = it }
                                                    )
                                                },
                                                onDownloadSong = viewModel::downloadSong,
                                                onRemoveDownload = { song -> viewModel.removeDownloadedSong(song.videoId) },
                                                onOpenAlbum = viewModel::openArtistAlbum,
                                                onOpenRelatedArtist = onOpenArtist
                                            )
                                        }
                                    }
                                }
                            } else {
                                Column(Modifier.fillMaxSize()) {
                                    ArtistHeaderSection(
                                        page = page,
                                        onPlayAll = onPlayAll,
                                        onShuffleAll = onShuffleAll,
                                        compact = isCompactHeight
                                    )
                                    ArtistTabsBar(
                                        tabs = tabs,
                                        selectedTab = selectedTab,
                                        onSelectTab = { selectedTab = it }
                                    )
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                    ) {
                                        ArtistTabContent(
                                            selectedTab = selectedTab,
                                            page = page,
                                            playbackState = playbackState,
                                            likedIds = likedIds,
                                            cachedIds = cachedIds,
                                            downloadingIds = downloadingIds,
                                            albumColumns = 2,
                                            onPlaySong = { idx -> viewModel.playArtistSongs(page.topSongs, idx) },
                                            onPlayNext = viewModel::playNext,
                                            onAddToQueue = viewModel::addToQueue,
                                            onToggleLike = viewModel::toggleLike,
                                            onAddToPlaylist = { songForPlaylistDialog = it },
                                            onOpenSongArtist = { song ->
                                                dispatchArtistNavigation(
                                                    song = song,
                                                    onNavigate = { targetName, targetBrowseId ->
                                                        if (!targetName.equals(page.name, ignoreCase = true) ||
                                                            (targetBrowseId != null && targetBrowseId != page.browseId)
                                                        ) {
                                                            onOpenArtist(targetName, targetBrowseId)
                                                        }
                                                    },
                                                    onPickMultiple = { artistPickerCandidates = it }
                                                )
                                            },
                                            onDownloadSong = viewModel::downloadSong,
                                            onRemoveDownload = { song -> viewModel.removeDownloadedSong(song.videoId) },
                                            onOpenAlbum = viewModel::openArtistAlbum,
                                            onOpenRelatedArtist = onOpenArtist
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistTabsBar(
    tabs: List<String>,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        ScrollableTabRow(
            selectedTabIndex = selectedTab,
            containerColor = AmoledBlack,
            contentColor = Color.White,
            edgePadding = 12.dp,
            divider = {},
            modifier = Modifier.fillMaxWidth(),
            indicator = { tabPositions ->
                if (selectedTab in tabPositions.indices) {
                    TabRowDefaults.SecondaryIndicator(
                        modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                        color = AccentCoral
                    )
                }
            }
        ) {
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = selectedTab == index,
                    onClick = { onSelectTab(index) },
                    text = {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Normal,
                            color = if (selectedTab == index) Color.White else TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }
        HorizontalDivider(color = DividerSubtle)
    }
}

@Composable
private fun ArtistTabContent(
    selectedTab: Int,
    page: ArtistPage,
    playbackState: PlaybackUiState,
    likedIds: Set<String>,
    cachedIds: Set<String>,
    downloadingIds: Set<String>,
    albumColumns: Int,
    onPlaySong: (Int) -> Unit,
    onPlayNext: (Song) -> Unit,
    onAddToQueue: (Song) -> Unit,
    onToggleLike: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onOpenSongArtist: (Song) -> Unit,
    onDownloadSong: (Song) -> Unit,
    onRemoveDownload: (Song) -> Unit,
    onOpenAlbum: (ArtistAlbum) -> Unit,
    onOpenRelatedArtist: (name: String, browseId: String?) -> Unit
) {
    val columns = albumColumns.coerceAtLeast(1)
    when (selectedTab) {
        0 -> {
            if (page.topSongs.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Belum ada lagu populer ditemukan.", color = TextSecondary)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    itemsIndexed(
                        page.topSongs,
                        key = { idx, s -> "art_song_${idx}_${s.videoId}" }
                    ) { idx, song ->
                        SongRow(
                            song = song,
                            isPlaying = song.videoId == playbackState.currentSong?.videoId,
                            isLiked = song.videoId in likedIds,
                            onClick = { onPlaySong(idx) },
                            onPlayNext = { onPlayNext(song) },
                            onAddToQueue = { onAddToQueue(song) },
                            onToggleLike = { onToggleLike(song) },
                            onAddToPlaylist = { onAddToPlaylist(song) },
                            onOpenArtist = { onOpenSongArtist(song) },
                            isDownloaded = song.videoId in cachedIds,
                            isDownloading = song.videoId in downloadingIds,
                            onDownload = { onDownloadSong(song) },
                            onRemoveDownload = { onRemoveDownload(song) }
                        )
                    }
                }
            }
        }

        1 -> {
            if (page.albums.isEmpty() && page.singles.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Album & single tidak tersedia untuk artis ini.", color = TextSecondary)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (page.albums.isNotEmpty()) {
                        item(key = "header_albums") {
                            Text(
                                text = "Album",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = AccentCoral
                            )
                        }
                        val albumRows = page.albums.chunked(columns)
                        itemsIndexed(
                            albumRows,
                            key = { rowIdx, row -> "alb_row_${rowIdx}_${row.first().browseId}" }
                        ) { _, row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                row.forEach { album ->
                                    AlbumCard(
                                        album = album,
                                        onClick = { onOpenAlbum(album) },
                                        showArtistName = false,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(columns - row.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    if (page.singles.isNotEmpty()) {
                        item(key = "header_singles") {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Single & EP",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = AccentCoral
                            )
                        }
                        val singleRows = page.singles.chunked(columns)
                        itemsIndexed(
                            singleRows,
                            key = { rowIdx, row -> "sgl_row_${rowIdx}_${row.first().browseId}" }
                        ) { _, row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                row.forEach { single ->
                                    AlbumCard(
                                        album = single,
                                        onClick = { onOpenAlbum(single) },
                                        showArtistName = false,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(columns - row.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }

        2 -> {
            if (page.relatedArtists.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Artis serupa tidak tersedia.", color = TextSecondary)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(page.relatedArtists, key = { "rel_${it.browseId ?: it.name}" }) { rel ->
                        RelatedArtistRow(
                            artist = rel,
                            onClick = { onOpenRelatedArtist(rel.name, rel.browseId) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistHeaderSection(
    page: ArtistPage,
    onPlayAll: () -> Unit,
    onShuffleAll: () -> Unit,
    compact: Boolean = false,
    showDescription: Boolean = true
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = if (compact) 14.dp else 16.dp,
                vertical = if (compact) 6.dp else 8.dp
            )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ArtistAvatar(
                name = page.name,
                thumbnailUrl = page.thumbnailUrl,
                sizeDp = if (compact) 56.dp else 72.dp
            )
            Spacer(Modifier.width(if (compact) 12.dp else 14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = page.name,
                    style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (page.subscribers.isNotBlank()) {
                    Text(
                        text = page.subscribers,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        }

        if (showDescription && page.description.isNotBlank()) {
            Spacer(Modifier.height(if (compact) 6.dp else 8.dp))
            Text(
                text = page.description,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = if (compact) 4 else 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (page.topSongs.isNotEmpty()) {
            Spacer(Modifier.height(if (compact) 10.dp else 12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)
            ) {
                Button(
                    onClick = onPlayAll,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCoral),
                    contentPadding = if (compact) PaddingValues(horizontal = 10.dp, vertical = 6.dp) else ButtonDefaults.ContentPadding,
                    modifier = Modifier
                        .weight(1f)
                        .then(if (compact) Modifier.heightIn(min = 38.dp) else Modifier)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(if (compact) 16.dp else 18.dp))
                    Spacer(Modifier.width(if (compact) 4.dp else 6.dp))
                    Text("Putar", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onShuffleAll,
                    contentPadding = if (compact) PaddingValues(horizontal = 10.dp, vertical = 6.dp) else ButtonDefaults.ContentPadding,
                    modifier = Modifier
                        .weight(1f)
                        .then(if (compact) Modifier.heightIn(min = 38.dp) else Modifier)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_shuffle),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(if (compact) 16.dp else 18.dp)
                    )
                    Spacer(Modifier.width(if (compact) 4.dp else 6.dp))
                    Text("Acak", color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private val ARTIST_MONTHLY_SUFFIX_REGEX = Regex("(?i)\\s*(monthly\\s+audience|monthly\\s+listeners|pendengar\\s+bulanan)$")
private val ARTIST_SUBSCRIBER_SUFFIX_REGEX = Regex("(?i)\\s*(subscribers?|pelanggan)$")
private val ARTIST_VIEWS_SUFFIX_REGEX = Regex("(?i)\\s*(views?|tayangan|kali\\s+ditonton)$")
private val ARTIST_RELEASE_YEAR_REGEX = Regex("\\b(19|20)\\d{2}\\b")

@Composable
private fun ArtistGeneralInfoSection(page: ArtistPage) {
    val monthlyAudienceValue = remember(page.monthlyAudience) {
        page.monthlyAudience.replace(ARTIST_MONTHLY_SUFFIX_REGEX, "").trim()
    }
    val subscriberValue = remember(page.subscribers) {
        page.subscribers.replace(ARTIST_SUBSCRIBER_SUFFIX_REGEX, "").trim()
    }
    val viewsValue = remember(page.views) {
        page.views.replace(ARTIST_VIEWS_SUFFIX_REGEX, "").trim()
    }
    val discographySummary = remember(page.albums.size, page.singles.size) {
        buildList {
            if (page.albums.isNotEmpty()) add("${page.albums.size} Album")
            if (page.singles.isNotEmpty()) add("${page.singles.size} Single & EP")
        }.joinToString(" • ")
    }
    val releasePeriod = remember(page.albums, page.singles) {
        val years = (page.albums + page.singles)
            .flatMap { release ->
                ARTIST_RELEASE_YEAR_REGEX.findAll(release.yearOrType).mapNotNull { it.value.toIntOrNull() }
            }
        val minYear = years.minOrNull()
        val maxYear = years.maxOrNull()
        when {
            minYear == null || maxYear == null -> ""
            minYear == maxYear -> maxYear.toString()
            else -> "$minYear – $maxYear"
        }
    }

    val statRows = buildList {
        if (monthlyAudienceValue.isNotBlank()) add("Pendengar bulanan" to monthlyAudienceValue)
        if (subscriberValue.isNotBlank()) add("Subscriber" to subscriberValue)
        if (viewsValue.isNotBlank()) add("Total tayangan" to viewsValue)
        if (discographySummary.isNotBlank()) add("Diskografi" to discographySummary)
        if (releasePeriod.isNotBlank()) add("Periode rilis" to releasePeriod)
    }

    var bioExpanded by rememberSaveable(page.browseId, page.name) { mutableStateOf(false) }
    var hasOverflow by remember(page.description) { mutableStateOf(false) }

    Surface(
        color = SurfaceDark,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, DividerSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Tentang Artis",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = AccentCoral
            )

            statRows.forEach { (label, value) ->
                ArtistInfoStatRow(label = label, value = value)
            }

            if (statRows.isNotEmpty()) {
                HorizontalDivider(color = DividerSubtle)
            }

            when {
                page.description.isNotBlank() -> {
                    Text(
                        text = page.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        maxLines = if (bioExpanded) Int.MAX_VALUE else 4,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { result ->
                            if (!bioExpanded) {
                                hasOverflow = result.hasVisualOverflow
                            }
                        }
                    )
                    if (hasOverflow || bioExpanded) {
                        Text(
                            text = if (bioExpanded) "Ringkas" else "Selengkapnya",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = AccentCoral,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { bioExpanded = !bioExpanded }
                                .padding(vertical = 2.dp)
                        )
                    }
                }

                page.relatedArtists.isNotEmpty() -> {
                    val relatedText = remember(page.relatedArtists) {
                        "Mirip dengan: " + page.relatedArtists.take(3).joinToString(", ") { it.name }
                    }
                    Text(
                        text = relatedText,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }

                else -> {
                    Text(
                        text = "Informasi tambahan belum tersedia.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun ArtistInfoStatRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RelatedArtistRow(
    artist: ArtistSummary,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        color = SurfaceDark
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ArtistAvatar(name = artist.name, thumbnailUrl = artist.thumbnailUrl, sizeDp = 50.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = artist.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (artist.subtitle.isNotBlank()) {
                    Text(
                        text = artist.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

package com.zukatune.app.ui.screens

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.zukatune.app.R
import com.zukatune.app.data.db.LocalArtistRow
import com.zukatune.app.data.db.PlaylistWithSongs
import com.zukatune.app.model.ArtistAlbum
import com.zukatune.app.model.ArtistRef
import com.zukatune.app.model.ArtistSummary
import com.zukatune.app.model.RemotePlaylist
import com.zukatune.app.model.SearchFilter
import com.zukatune.app.model.Song
import com.zukatune.app.model.UnifiedSearchResult
import com.zukatune.app.ui.ArtistSearchUiState
import com.zukatune.app.ui.MainViewModel
import com.zukatune.app.ui.components.AccountAvatar
import androidx.compose.material3.OutlinedButton
import com.zukatune.app.ui.components.AccountSettingsSheet
import com.zukatune.app.ui.components.formatBytes
import com.zukatune.app.ui.components.AddToPlaylistDialog
import com.zukatune.app.ui.components.AlbumCard
import com.zukatune.app.ui.components.AlbumTracksBottomSheet
import com.zukatune.app.ui.components.ArtistAvatar
import com.zukatune.app.ui.components.ArtistPickerSheet
import com.zukatune.app.ui.components.CoverArt
import com.zukatune.app.ui.components.CreatePlaylistDialog
import com.zukatune.app.ui.components.MiniPlayerBar
import com.zukatune.app.ui.components.SongDownloadAction
import com.zukatune.app.ui.components.SongRow
import com.zukatune.app.ui.components.dispatchArtistNavigation
import com.zukatune.app.ui.theme.AccentCoral
import com.zukatune.app.ui.theme.AmoledBlack
import com.zukatune.app.ui.theme.SurfaceDark
import com.zukatune.app.ui.theme.SurfaceElevated
import com.zukatune.app.ui.theme.TextSecondary

@Composable
fun HomeScreen(
    viewModel: MainViewModel,
    onOpenPlayer: () -> Unit,
    onOpenArtist: (name: String, browseId: String?) -> Unit,
    onLaunchYtMusicLogin: (clearCookies: Boolean) -> Unit,
    onRequestNotificationPermission: () -> Unit
) {
    val homeState by viewModel.homeState.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val historySongs by viewModel.historySongs.collectAsStateWithLifecycle()
    val likedSongs by viewModel.likedSongs.collectAsStateWithLifecycle()
    val likedIds by viewModel.likedVideoIds.collectAsStateWithLifecycle()
    val frequentArtists by viewModel.frequentArtists.collectAsStateWithLifecycle()
    val likedArtists by viewModel.likedArtists.collectAsStateWithLifecycle()
    val artistSearchState by viewModel.artistSearchState.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val authSession by viewModel.authSession.collectAsStateWithLifecycle()
    val accountState by viewModel.accountState.collectAsStateWithLifecycle()
    val authSessionExpired by viewModel.authSessionExpired.collectAsStateWithLifecycle()
    val ytHistorySyncEnabled by viewModel.ytHistorySyncEnabled.collectAsStateWithLifecycle()
    val notificationLyricsEnabled by viewModel.notificationLyricsEnabled.collectAsStateWithLifecycle()
    val audioQuality by viewModel.audioQuality.collectAsStateWithLifecycle()
    val cachedSongs by viewModel.cachedSongs.collectAsStateWithLifecycle()
    val cachedIds by viewModel.cachedVideoIds.collectAsStateWithLifecycle()
    val downloadingIds by viewModel.downloadingVideoIds.collectAsStateWithLifecycle()
    val cacheLimitMb by viewModel.audioCacheLimitMb.collectAsStateWithLifecycle()
    val cacheUsageBytes by viewModel.audioCacheUsageBytes.collectAsStateWithLifecycle()
    val cacheMessage by viewModel.cacheMessage.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val activeAlbumState by viewModel.activeArtistAlbumState.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var selectedPlaylistId by rememberSaveable { mutableStateOf<Long?>(null) }
    var songForPlaylistDialog by remember { mutableStateOf<Song?>(null) }
    var artistPickerCandidates by remember { mutableStateOf<List<ArtistRef>?>(null) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var showAccountSheet by remember { mutableStateOf(false) }

    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val activeVideoId = playbackState.currentSong?.videoId
    val isLoggedIn = authSession?.isLoggedIn == true

    fun clearTopSearch() {
        if (homeState.searchQuery.isNotEmpty()) {
            viewModel.onSearchQueryChanged("")
        }
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    val openSongArtist: (Song) -> Unit = { song ->
        dispatchArtistNavigation(
            song = song,
            onNavigate = onOpenArtist,
            onPickMultiple = { artistPickerCandidates = it }
        )
    }

    androidx.compose.runtime.LaunchedEffect(showAccountSheet, selectedTab) {
        if (showAccountSheet || selectedTab == 4) viewModel.refreshCacheInfo()
        if (!showAccountSheet) viewModel.consumeCacheMessage()
    }

    androidx.compose.runtime.LaunchedEffect(downloadProgress?.done, downloadProgress?.finished) {
        if (downloadProgress != null) viewModel.refreshCacheInfo()
    }

    if (showAccountSheet) {
        AccountSettingsSheet(
            session = authSession,
            isSyncing = accountState.isSyncing,
            statusMessage = accountState.statusMessage,
            authSessionExpired = authSessionExpired,
            ytHistorySyncEnabled = ytHistorySyncEnabled,
            notificationLyricsEnabled = notificationLyricsEnabled,
            audioQuality = audioQuality,
            onDismiss = { showAccountSheet = false },
            onLoginWithWebView = onLaunchYtMusicLogin,
            onLoginWithManualCookie = viewModel::loginWithManualCookie,
            onSyncLibrary = { viewModel.syncYouTubeLibrary(silent = false) },
            onLogout = viewModel::logoutAccount,
            onToggleYtHistorySync = viewModel::setYtHistorySyncEnabled,
            onToggleNotificationLyrics = { enabled ->
                if (enabled) onRequestNotificationPermission()
                viewModel.setNotificationLyricsEnabled(enabled)
            },
            onSelectAudioQuality = viewModel::setAudioQuality,
            cacheLimitMb = cacheLimitMb,
            cacheUsageBytes = cacheUsageBytes,
            cacheLimitOptionsMb = viewModel.cacheLimitOptionsMb,
            cacheMessage = cacheMessage,
            onSelectCacheLimit = viewModel::setAudioCacheLimitMb,
            onClearAudioCache = viewModel::clearAudioCache,
            onClearLyricsCache = viewModel::clearLyricsCache
        )
    }

    songForPlaylistDialog?.let { song ->
        AddToPlaylistDialog(
            song = song,
            playlists = playlists,
            onDismiss = { songForPlaylistDialog = null },
            onSelectPlaylist = { playlistId -> viewModel.addSongToPlaylist(playlistId, song) },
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

    val activeAlbum = activeAlbumState.album
    if (activeAlbum != null) {
        AlbumTracksBottomSheet(
            album = activeAlbum,
            songs = activeAlbumState.songs,
            isLoading = activeAlbumState.isLoading,
            activeVideoId = activeVideoId,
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
                        viewModel.closeArtistAlbum()
                        onOpenArtist(targetName, targetBrowseId)
                    },
                    onPickMultiple = { artistPickerCandidates = it }
                )
            }
        )
    }

    if (showCreatePlaylistDialog) {
        CreatePlaylistDialog(
            onDismiss = { showCreatePlaylistDialog = false },
            onCreate = { name -> viewModel.createPlaylist(name) }
        )
    }

    fun selectNavTab(index: Int) {
        val reselected = selectedTab == index
        selectedTab = index
        if (index != 3) {
            selectedPlaylistId = null
            viewModel.closeRemotePlaylist()
        }
        clearTopSearch()
        if (index == 0 && artistSearchState.query.isNotEmpty()) {
            viewModel.onArtistSearchQueryChanged("")
        } else if (index == 1 && reselected && artistSearchState.query.isNotEmpty()) {
            viewModel.onArtistSearchQueryChanged("")
        }
    }

    val navTabTitles = remember { listOf("Beranda", "Artis", "Favorit", "Playlist", "Offline") }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWideWindow = maxWidth >= 600.dp
        val isCompactHeight = maxHeight < 540.dp
        val railCompactLabels = maxHeight < 460.dp

        Scaffold(
            containerColor = AmoledBlack,
            contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
            bottomBar = {
                if (!isWideWindow) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        MiniPlayerBar(
                            playbackState = playbackState,
                            onOpenPlayer = onOpenPlayer,
                            onTogglePlayPause = viewModel::togglePlayPause,
                            onSkipNext = viewModel::skipNext
                        )
                        NavigationBar(
                            containerColor = SurfaceDark,
                            tonalElevation = 0.dp,
                            windowInsets = NavigationBarDefaults.windowInsets
                        ) {
                            navTabTitles.forEachIndexed { idx, title ->
                                NavigationBarItem(
                                    selected = selectedTab == idx,
                                    onClick = { selectNavTab(idx) },
                                    icon = { HomeNavTabIcon(index = idx, contentDescription = title) },
                                    label = { Text(title) }
                                )
                            }
                        }
                    }
                } else if (playbackState.currentSong != null) {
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
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding()
            ) {
                if (isWideWindow) {
                    NavigationRail(
                        containerColor = SurfaceDark,
                        windowInsets = WindowInsets(0, 0, 0, 0)
                    ) {
                        navTabTitles.forEachIndexed { idx, title ->
                            NavigationRailItem(
                                selected = selectedTab == idx,
                                onClick = { selectNavTab(idx) },
                                icon = { HomeNavTabIcon(index = idx, contentDescription = title) },
                                label = { Text(title) },
                                alwaysShowLabel = !railCompactLabels
                            )
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    // Top Brand + Account Avatar / Settings + Search Bar
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = 16.dp,
                                vertical = if (isCompactHeight) 4.dp else 10.dp
                            )
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Image(
                                    painter = painterResource(R.drawable.ic_app_logo),
                                    contentDescription = "Logo ZukaTune",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(if (isCompactHeight) 24.dp else 30.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "ZukaTune",
                                        style = if (isCompactHeight) {
                                            MaterialTheme.typography.titleMedium
                                        } else {
                                            MaterialTheme.typography.titleLarge
                                        },
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                    val accountName = authSession?.account?.name
                                    if (isLoggedIn && !accountName.isNullOrBlank()) {
                                        Text(
                                            text = "YT Music · $accountName",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = AccentCoral,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (selectedTab == 3 && selectedPlaylistId == null && accountState.activeRemotePlaylist == null && homeState.searchQuery.isBlank()) {
                                    TextButton(onClick = { showCreatePlaylistDialog = true }) {
                                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Baru")
                                    }
                                }

                                // Account & Notification Lyrics Settings trigger
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = SurfaceElevated,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(20.dp))
                                        .clickable { showAccountSheet = true }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(
                                            start = 4.dp,
                                            end = if (isLoggedIn) 4.dp else 10.dp,
                                            top = 4.dp,
                                            bottom = 4.dp
                                        ),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        AccountAvatar(
                                            avatarUrl = authSession?.account?.avatarUrl.orEmpty(),
                                            isLoggedIn = isLoggedIn,
                                            sizeDp = 30
                                        )
                                        if (!isLoggedIn) {
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = "Login",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = Color.White
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(if (isCompactHeight) 4.dp else 8.dp))
                        OutlinedTextField(
                            value = homeState.searchQuery,
                            onValueChange = viewModel::onSearchQueryChanged,
                            placeholder = { Text("Cari lagu, artis, album, atau EP...", color = TextSecondary) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = TextSecondary) },
                            trailingIcon = {
                                if (homeState.searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { viewModel.onSearchQueryChanged("") }) {
                                        Icon(Icons.Default.Close, contentDescription = "Hapus pencarian", tint = TextSecondary)
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    keyboardController?.hide()
                                    viewModel.triggerImmediateSearch()
                                }
                            ),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = SurfaceElevated,
                                unfocusedContainerColor = SurfaceDark,
                                focusedBorderColor = AccentCoral,
                                unfocusedBorderColor = Color.Transparent,
                                cursorColor = AccentCoral
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

            // Peringatan ramah sesi akun Google berakhir
            if (isLoggedIn && authSessionExpired) {
                Surface(
                    color = AccentCoral.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Sesi akun Google berakhir. Masuk kembali agar riwayat & favorit tetap tersinkron.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { onLaunchYtMusicLogin(true) },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentCoral),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("Masuk Kembali", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            // Status unduhan
            downloadProgress?.let { dp ->
                Surface(
                    color = SurfaceElevated,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = if (dp.finished) {
                                        "Unduhan selesai: ${dp.done} berhasil" +
                                            if (dp.failed > 0) ", ${dp.failed} gagal" else ""
                                    } else {
                                        "Mengunduh ${dp.done + dp.failed + 1}/${dp.total}"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (!dp.finished && dp.currentTitle != null) {
                                    Text(
                                        text = "${dp.currentTitle} · ${dp.currentPercent}%",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            TextButton(
                                onClick = {
                                    if (dp.finished) viewModel.dismissDownloadStatus() else viewModel.cancelDownloads()
                                }
                            ) {
                                Text(if (dp.finished) "Tutup" else "Batal", color = AccentCoral)
                            }
                        }
                        if (!dp.finished) {
                            Spacer(Modifier.height(6.dp))
                            androidx.compose.material3.LinearProgressIndicator(
                                progress = { if (dp.total == 0) 0f else (dp.done + dp.failed + dp.currentPercent / 100f) / dp.total },
                                color = AccentCoral,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            // Content Area
            if (homeState.searchQuery.isNotBlank()) {
                SearchResultsContent(
                    query = homeState.searchQuery,
                    isSearching = homeState.isSearching,
                    unifiedResult = homeState.unifiedSearch,
                    selectedFilter = homeState.selectedSearchFilter,
                    error = homeState.searchError,
                    activeVideoId = activeVideoId,
                    likedIds = likedIds,
                    cachedIds = cachedIds,
                    downloadingIds = downloadingIds,
                    onSelectFilter = viewModel::onSearchFilterSelected,
                    onOpenArtistSummary = { artist ->
                        keyboardController?.hide()
                        onOpenArtist(artist.name, artist.browseId)
                    },
                    onOpenAlbum = { album ->
                        keyboardController?.hide()
                        viewModel.openArtistAlbum(album)
                    },
                    onPlaySong = { song ->
                        keyboardController?.hide()
                        viewModel.playSongNonPlaylist(song)
                    },
                    onPlayNext = viewModel::playNext,
                    onAddToQueue = viewModel::addToQueue,
                    onToggleLike = viewModel::toggleLike,
                    onAddToPlaylist = { songForPlaylistDialog = it },
                    onDownloadSong = viewModel::downloadSong,
                    onRemoveDownload = { viewModel.removeDownloadedSong(it.videoId) },
                    onOpenArtist = openSongArtist,
                    onRetry = viewModel::triggerImmediateSearch
                )
            } else {
                when (selectedTab) {
                    0 -> HomeFeedContent(
                        historySongs = historySongs,
                        showYtHistoryTag = isLoggedIn && accountState.ytHistorySongs.isNotEmpty(),
                        quickPicks = homeState.quickPicks,
                        isLoadingHome = homeState.isLoadingHome,
                        homeError = homeState.homeError,
                        activeVideoId = activeVideoId,
                        likedIds = likedIds,
                        cachedIds = cachedIds,
                        downloadingIds = downloadingIds,
                        onPlaySong = { song -> viewModel.playSongNonPlaylist(song) },
                        onPlayNext = viewModel::playNext,
                        onAddToQueue = viewModel::addToQueue,
                        onToggleLike = viewModel::toggleLike,
                        onAddToPlaylist = { songForPlaylistDialog = it },
                        onDownloadSong = viewModel::downloadSong,
                        onRemoveDownload = { viewModel.removeDownloadedSong(it.videoId) },
                        onOpenArtist = openSongArtist,
                        onRefreshHome = viewModel::loadHomeQuickPicks
                    )

                    1 -> ArtistsTabContent(
                        frequentArtists = frequentArtists,
                        likedArtists = likedArtists,
                        searchState = artistSearchState,
                        onSearchQueryChanged = viewModel::onArtistSearchQueryChanged,
                        onTriggerSearch = {
                            keyboardController?.hide()
                            viewModel.triggerImmediateArtistSearch()
                        },
                        onOpenArtist = { name, browseId ->
                            keyboardController?.hide()
                            onOpenArtist(name, browseId)
                        }
                    )

                    2 -> LikedSongsContent(
                        localLikedSongs = likedSongs,
                        ytLikedSongs = accountState.ytLikedSongs,
                        isLoggedIn = isLoggedIn,
                        isSyncing = accountState.isSyncing,
                        activeVideoId = activeVideoId,
                        likedIds = likedIds,
                        cachedIds = cachedIds,
                        downloadingIds = downloadingIds,
                        onSyncYtMusic = { viewModel.syncYouTubeLibrary(silent = false) },
                        onPlayAll = { list -> viewModel.playPlaylist(list, 0) },
                        onDownloadAll = viewModel::downloadSongs,
                        onPlaySong = { list, idx -> viewModel.playPlaylist(list, idx) },
                        onPlayNext = viewModel::playNext,
                        onAddToQueue = viewModel::addToQueue,
                        onToggleLike = viewModel::toggleLike,
                        onAddToPlaylist = { songForPlaylistDialog = it },
                        onDownloadSong = viewModel::downloadSong,
                        onRemoveDownload = { viewModel.removeDownloadedSong(it.videoId) },
                        onOpenArtist = openSongArtist
                    )

                    4 -> OfflineSongsContent(
                        songs = cachedSongs,
                        usageBytes = cacheUsageBytes,
                        limitMb = cacheLimitMb,
                        activeVideoId = activeVideoId,
                        likedIds = likedIds,
                        downloadingIds = downloadingIds,
                        onPlayAll = { list -> viewModel.playPlaylist(list, 0) },
                        onPlaySong = { list, idx -> viewModel.playPlaylist(list, idx) },
                        onPlayNext = viewModel::playNext,
                        onAddToQueue = viewModel::addToQueue,
                        onToggleLike = viewModel::toggleLike,
                        onAddToPlaylist = { songForPlaylistDialog = it },
                        onRemoveDownload = { viewModel.removeDownloadedSong(it.videoId) },
                        onOpenArtist = openSongArtist
                    )

                    3 -> {
                        val activeRemote = accountState.activeRemotePlaylist
                        val activeLocal = selectedPlaylistId?.let { id ->
                            playlists.firstOrNull { it.playlist.id == id }
                        }
                        when {
                            activeRemote != null -> {
                                RemotePlaylistDetailContent(
                                    playlist = activeRemote,
                                    songs = accountState.activeRemotePlaylistSongs,
                                    isLoading = accountState.isLoadingRemotePlaylist,
                                    activeVideoId = activeVideoId,
                                    likedIds = likedIds,
                                    cachedIds = cachedIds,
                                    downloadingIds = downloadingIds,
                                    onBack = viewModel::closeRemotePlaylist,
                                    onPlayAll = {
                                        viewModel.playPlaylist(accountState.activeRemotePlaylistSongs, 0)
                                    },
                                    onDownloadAll = {
                                        viewModel.downloadSongs(accountState.activeRemotePlaylistSongs)
                                    },
                                    onPlaySong = { list, idx -> viewModel.playPlaylist(list, idx) },
                                    onPlayNext = viewModel::playNext,
                                    onAddToQueue = viewModel::addToQueue,
                                    onToggleLike = viewModel::toggleLike,
                                    onAddToPlaylist = { songForPlaylistDialog = it },
                                    onDownloadSong = viewModel::downloadSong,
                                    onRemoveDownload = { viewModel.removeDownloadedSong(it.videoId) },
                                    onOpenArtist = openSongArtist
                                )
                            }

                            activeLocal != null -> {
                                PlaylistDetailContent(
                                    playlist = activeLocal,
                                    activeVideoId = activeVideoId,
                                    cachedIds = cachedIds,
                                    downloadingIds = downloadingIds,
                                    onBack = { selectedPlaylistId = null },
                                    onPlayAll = {
                                        val songs = activeLocal.songs.map { it.toSong() }
                                        viewModel.playPlaylist(songs, 0)
                                    },
                                    onDownloadAll = {
                                        viewModel.downloadSongs(activeLocal.songs.map { it.toSong() })
                                    },
                                    onPlaySong = { songs, idx -> viewModel.playPlaylist(songs, idx) },
                                    onDownloadSong = viewModel::downloadSong,
                                    onRemoveDownload = { viewModel.removeDownloadedSong(it.videoId) },
                                    onOpenArtist = openSongArtist,
                                    onRemoveSong = { videoId ->
                                        viewModel.removeSongFromPlaylist(activeLocal.playlist.id, videoId)
                                    }
                                )
                            }

                            else -> {
                                PlaylistsListContent(
                                    localPlaylists = playlists,
                                    ytPlaylists = accountState.ytPlaylists,
                                    isLoggedIn = isLoggedIn,
                                    isSyncing = accountState.isSyncing,
                                    onSelectLocalPlaylist = { selectedPlaylistId = it },
                                    onSelectYtPlaylist = viewModel::openRemotePlaylist,
                                    onSyncYtPlaylists = { viewModel.syncYouTubeLibrary(silent = false) },
                                    onCreateNew = { showCreatePlaylistDialog = true },
                                    onDeletePlaylist = viewModel::deletePlaylist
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
private fun HomeNavTabIcon(
    index: Int,
    contentDescription: String
) {
    when (index) {
        0 -> Icon(Icons.Default.Home, contentDescription = contentDescription)
        1 -> Icon(Icons.Default.Person, contentDescription = contentDescription)
        2 -> Icon(Icons.Default.Favorite, contentDescription = contentDescription)
        3 -> Icon(
            painter = painterResource(R.drawable.ic_library_music),
            contentDescription = contentDescription
        )
        else -> Icon(Icons.Default.Check, contentDescription = contentDescription)
    }
}

@Composable
private fun ArtistsTabContent(
    frequentArtists: List<LocalArtistRow>,
    likedArtists: List<LocalArtistRow>,
    searchState: ArtistSearchUiState,
    onSearchQueryChanged: (String) -> Unit,
    onTriggerSearch: () -> Unit,
    onOpenArtist: (name: String, browseId: String?) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = searchState.query,
            onValueChange = onSearchQueryChanged,
            placeholder = { Text("Cari artis (Tulus, YOASOBI, The Weeknd...)", color = TextSecondary) },
            leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, tint = AccentCoral) },
            trailingIcon = {
                if (searchState.query.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChanged("") }) {
                        Icon(Icons.Default.Close, contentDescription = "Hapus", tint = TextSecondary)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onTriggerSearch() }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = SurfaceElevated,
                unfocusedContainerColor = SurfaceDark,
                focusedBorderColor = AccentCoral,
                unfocusedBorderColor = Color.Transparent,
                cursorColor = AccentCoral
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
        )

        if (searchState.query.isNotBlank()) {
            when {
                searchState.isSearching && searchState.results.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = AccentCoral)
                    }
                }
                searchState.error != null && searchState.results.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(searchState.error, color = TextSecondary)
                            Spacer(Modifier.height(8.dp))
                            TextButton(onClick = onTriggerSearch) { Text("Coba Lagi") }
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(searchState.results, key = { "asr_${it.browseId ?: it.name}" }) { artist ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onOpenArtist(artist.name, artist.browseId) },
                                color = SurfaceDark
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ArtistAvatar(name = artist.name, thumbnailUrl = artist.thumbnailUrl, sizeDp = 48.dp)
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
                    }
                }
            }
            return
        }

        if (frequentArtists.isEmpty() && likedArtists.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Putar lagu atau cari nama artis di atas untuk melihat daftar artis.",
                    color = TextSecondary,
                    modifier = Modifier.padding(horizontal = 32.dp)
                )
            }
            return
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (frequentArtists.isNotEmpty()) {
                item(key = "freq_artists_header") {
                    Text(
                        text = "Artis Sering Diputar",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
                items(frequentArtists, key = { "freq_${it.artist}" }) { row ->
                    LocalArtistItemRow(
                        row = row,
                        subtitle = "${row.totalPlays}x diputar • ${row.songCount} lagu",
                        onClick = { onOpenArtist(row.artist, row.artistBrowseId) }
                    )
                }
            }

            if (likedArtists.isNotEmpty()) {
                item(key = "liked_artists_header") {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Artis Favorit",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = AccentCoral,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
                items(likedArtists, key = { "lka_${it.artist}" }) { row ->
                    LocalArtistItemRow(
                        row = row,
                        subtitle = "${row.likedCount} lagu favorit",
                        onClick = { onOpenArtist(row.artist, row.artistBrowseId) }
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalArtistItemRow(
    row: LocalArtistRow,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        color = SurfaceDark
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ArtistAvatar(name = row.artist, thumbnailUrl = row.thumbnailUrl, sizeDp = 48.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.artist,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SearchResultsContent(
    query: String,
    isSearching: Boolean,
    unifiedResult: UnifiedSearchResult,
    selectedFilter: SearchFilter,
    error: String?,
    activeVideoId: String?,
    likedIds: Set<String>,
    cachedIds: Set<String>,
    downloadingIds: Set<String>,
    onSelectFilter: (SearchFilter) -> Unit,
    onOpenArtistSummary: (ArtistSummary) -> Unit,
    onOpenAlbum: (ArtistAlbum) -> Unit,
    onPlaySong: (Song) -> Unit,
    onPlayNext: (Song) -> Unit,
    onAddToQueue: (Song) -> Unit,
    onToggleLike: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onDownloadSong: (Song) -> Unit,
    onRemoveDownload: (Song) -> Unit,
    onOpenArtist: (Song) -> Unit,
    onRetry: () -> Unit
) {
    val trimmedQuery = query.trim()

    Column(modifier = Modifier.fillMaxSize()) {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(SearchFilter.entries, key = { it.name }) { filter ->
                val count = when (filter) {
                    SearchFilter.ALL -> null
                    SearchFilter.SONGS -> unifiedResult.songs.size
                    SearchFilter.ARTISTS -> unifiedResult.artists.size
                    SearchFilter.ALBUMS -> unifiedResult.albums.size
                    SearchFilter.SINGLES -> unifiedResult.singlesAndEps.size
                }
                val label = if (count != null && count > 0) "${filter.label} ($count)" else filter.label
                FilterChip(
                    selected = selectedFilter == filter,
                    onClick = { onSelectFilter(filter) },
                    label = { Text(label, maxLines = 1) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = AccentCoral,
                        selectedLabelColor = Color.White
                    )
                )
            }
        }

        if (isSearching && !unifiedResult.isEmpty) {
            androidx.compose.material3.LinearProgressIndicator(
                color = AccentCoral,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                isSearching && unifiedResult.isEmpty -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = AccentCoral)
                    }
                }
                error != null && unifiedResult.isEmpty -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Text(error, color = TextSecondary)
                            Spacer(Modifier.height(10.dp))
                            TextButton(onClick = onRetry) { Text("Coba Lagi") }
                        }
                    }
                }
                else -> {
                    when (selectedFilter) {
                        SearchFilter.ALL -> {
                            if (unifiedResult.isEmpty) {
                                SearchFilterEmptyState("Hasil tidak ditemukan untuk \"$trimmedQuery\"")
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(bottom = 16.dp)
                                ) {
                                    if (unifiedResult.artists.isNotEmpty()) {
                                        item(key = "sr_artists_header") {
                                            SearchSectionHeader(
                                                title = "Artis",
                                                showSeeAll = unifiedResult.artists.size > 3,
                                                onSeeAll = { onSelectFilter(SearchFilter.ARTISTS) }
                                            )
                                        }
                                        itemsIndexed(
                                            unifiedResult.artists.take(3),
                                            key = { idx, a -> "sr_art_${idx}_${a.browseId ?: a.name}" }
                                        ) { _, artist ->
                                            SearchArtistCard(
                                                artist = artist,
                                                onClick = { onOpenArtistSummary(artist) },
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                                            )
                                        }
                                    }

                                    if (unifiedResult.albums.isNotEmpty()) {
                                        item(key = "sr_albums_header") {
                                            SearchSectionHeader(
                                                title = "Album",
                                                showSeeAll = unifiedResult.albums.size > 4,
                                                onSeeAll = { onSelectFilter(SearchFilter.ALBUMS) }
                                            )
                                        }
                                        item(key = "sr_albums_row") {
                                            LazyRow(
                                                contentPadding = PaddingValues(horizontal = 16.dp),
                                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                itemsIndexed(
                                                    unifiedResult.albums,
                                                    key = { idx, alb -> "sr_alb_${idx}_${alb.browseId}" }
                                                ) { _, album ->
                                                    AlbumCard(
                                                        album = album,
                                                        onClick = { onOpenAlbum(album) },
                                                        showArtistName = true,
                                                        modifier = Modifier.width(136.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (unifiedResult.singlesAndEps.isNotEmpty()) {
                                        item(key = "sr_singles_header") {
                                            SearchSectionHeader(
                                                title = "Single & EP",
                                                showSeeAll = unifiedResult.singlesAndEps.size > 4,
                                                onSeeAll = { onSelectFilter(SearchFilter.SINGLES) }
                                            )
                                        }
                                        item(key = "sr_singles_row") {
                                            LazyRow(
                                                contentPadding = PaddingValues(horizontal = 16.dp),
                                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                itemsIndexed(
                                                    unifiedResult.singlesAndEps,
                                                    key = { idx, sgl -> "sr_sgl_${idx}_${sgl.browseId}" }
                                                ) { _, single ->
                                                    AlbumCard(
                                                        album = single,
                                                        onClick = { onOpenAlbum(single) },
                                                        showArtistName = true,
                                                        modifier = Modifier.width(136.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (unifiedResult.songs.isNotEmpty()) {
                                        item(key = "sr_songs_header") {
                                            SearchSectionHeader(
                                                title = "Lagu",
                                                showSeeAll = false,
                                                onSeeAll = {}
                                            )
                                        }
                                        itemsIndexed(
                                            unifiedResult.songs,
                                            key = { idx, s -> "sr_song_${idx}_${s.videoId}" }
                                        ) { _, song ->
                                            SongRow(
                                                song = song,
                                                isPlaying = song.videoId == activeVideoId,
                                                isLiked = song.videoId in likedIds,
                                                onClick = { onPlaySong(song) },
                                                onPlayNext = { onPlayNext(song) },
                                                onAddToQueue = { onAddToQueue(song) },
                                                onToggleLike = { onToggleLike(song) },
                                                onAddToPlaylist = { onAddToPlaylist(song) },
                                                onOpenArtist = { onOpenArtist(song) },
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

                        SearchFilter.SONGS -> {
                            if (unifiedResult.songs.isEmpty()) {
                                SearchFilterEmptyState("Tidak ada lagu ditemukan untuk \"$trimmedQuery\"")
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(bottom = 16.dp)
                                ) {
                                    itemsIndexed(
                                        unifiedResult.songs,
                                        key = { idx, s -> "sr_tab_song_${idx}_${s.videoId}" }
                                    ) { _, song ->
                                        SongRow(
                                            song = song,
                                            isPlaying = song.videoId == activeVideoId,
                                            isLiked = song.videoId in likedIds,
                                            onClick = { onPlaySong(song) },
                                            onPlayNext = { onPlayNext(song) },
                                            onAddToQueue = { onAddToQueue(song) },
                                            onToggleLike = { onToggleLike(song) },
                                            onAddToPlaylist = { onAddToPlaylist(song) },
                                            onOpenArtist = { onOpenArtist(song) },
                                            isDownloaded = song.videoId in cachedIds,
                                            isDownloading = song.videoId in downloadingIds,
                                            onDownload = { onDownloadSong(song) },
                                            onRemoveDownload = { onRemoveDownload(song) }
                                        )
                                    }
                                }
                            }
                        }

                        SearchFilter.ARTISTS -> {
                            if (unifiedResult.artists.isEmpty()) {
                                SearchFilterEmptyState("Tidak ada artis ditemukan untuk \"$trimmedQuery\"")
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    itemsIndexed(
                                        unifiedResult.artists,
                                        key = { idx, a -> "sr_tab_art_${idx}_${a.browseId ?: a.name}" }
                                    ) { _, artist ->
                                        SearchArtistCard(
                                            artist = artist,
                                            onClick = { onOpenArtistSummary(artist) }
                                        )
                                    }
                                }
                            }
                        }

                        SearchFilter.ALBUMS -> {
                            if (unifiedResult.albums.isEmpty()) {
                                SearchFilterEmptyState("Tidak ada album ditemukan untuk \"$trimmedQuery\"")
                            } else {
                                SearchReleaseGrid(
                                    releases = unifiedResult.albums,
                                    keyPrefix = "sr_tab_alb",
                                    onOpenAlbum = onOpenAlbum
                                )
                            }
                        }

                        SearchFilter.SINGLES -> {
                            if (unifiedResult.singlesAndEps.isEmpty()) {
                                SearchFilterEmptyState("Tidak ada single atau EP ditemukan untuk \"$trimmedQuery\"")
                            } else {
                                SearchReleaseGrid(
                                    releases = unifiedResult.singlesAndEps,
                                    keyPrefix = "sr_tab_sgl",
                                    onOpenAlbum = onOpenAlbum
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchSectionHeader(
    title: String,
    showSeeAll: Boolean,
    onSeeAll: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        if (showSeeAll) {
            TextButton(onClick = onSeeAll) {
                Text("Lihat semua", color = AccentCoral, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun SearchArtistCard(
    artist: ArtistSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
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
                val subtitle = artist.subtitle.ifBlank { "Artis" }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SearchReleaseGrid(
    releases: List<ArtistAlbum>,
    keyPrefix: String,
    onOpenAlbum: (ArtistAlbum) -> Unit
) {
    val rows = remember(releases) { releases.chunked(2) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        itemsIndexed(
            rows,
            key = { rowIdx, row -> "${keyPrefix}_${rowIdx}_${row.first().browseId}" }
        ) { _, row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                row.forEach { album ->
                    AlbumCard(
                        album = album,
                        onClick = { onOpenAlbum(album) },
                        showArtistName = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (row.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SearchFilterEmptyState(message: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            color = TextSecondary,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
private fun HomeFeedContent(
    historySongs: List<Song>,
    showYtHistoryTag: Boolean,
    quickPicks: List<Song>,
    isLoadingHome: Boolean,
    homeError: String?,
    activeVideoId: String?,
    likedIds: Set<String>,
    cachedIds: Set<String>,
    downloadingIds: Set<String>,
    onPlaySong: (Song) -> Unit,
    onPlayNext: (Song) -> Unit,
    onAddToQueue: (Song) -> Unit,
    onToggleLike: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onDownloadSong: (Song) -> Unit,
    onRemoveDownload: (Song) -> Unit,
    onOpenArtist: (Song) -> Unit,
    onRefreshHome: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        if (historySongs.isNotEmpty()) {
            item(key = "history_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Terakhir Diputar",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (showYtHistoryTag) {
                        Text(
                            text = "YT Music",
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentCoral,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            item(key = "history_carousel") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(historySongs.take(20), key = { _, s -> "hist_${s.videoId}" }) { _, song ->
                        Column(
                            modifier = Modifier
                                .width(116.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onPlaySong(song) }
                        ) {
                            CoverArt(
                                song = song,
                                decodeSizePx = 200,
                                displaySize = 116.dp,
                                cornerRadius = 10.dp
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = song.title,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (song.videoId == activeVideoId) AccentCoral else Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = song.artist,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable { onOpenArtist(song) }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }

        item(key = "quick_picks_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Quick Picks",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onRefreshHome) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Muat ulang",
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        if (isLoadingHome && quickPicks.isEmpty()) {
            item(key = "home_loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = AccentCoral)
                }
            }
        } else if (homeError != null && quickPicks.isEmpty()) {
            item(key = "home_error") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(homeError, color = TextSecondary)
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onRefreshHome) { Text("Coba Lagi") }
                }
            }
        } else {
            itemsIndexed(quickPicks, key = { _, s -> "qp_${s.videoId}" }) { _, song ->
                SongRow(
                    song = song,
                    isPlaying = song.videoId == activeVideoId,
                    isLiked = song.videoId in likedIds,
                    onClick = { onPlaySong(song) },
                    onPlayNext = { onPlayNext(song) },
                    onAddToQueue = { onAddToQueue(song) },
                    onToggleLike = { onToggleLike(song) },
                    onAddToPlaylist = { onAddToPlaylist(song) },
                    onOpenArtist = { onOpenArtist(song) },
                    isDownloaded = song.videoId in cachedIds,
                    isDownloading = song.videoId in downloadingIds,
                    onDownload = { onDownloadSong(song) },
                    onRemoveDownload = { onRemoveDownload(song) }
                )
            }
        }
    }
}

@Composable
private fun LikedSongsContent(
    localLikedSongs: List<Song>,
    ytLikedSongs: List<Song>,
    isLoggedIn: Boolean,
    isSyncing: Boolean,
    activeVideoId: String?,
    likedIds: Set<String>,
    cachedIds: Set<String>,
    downloadingIds: Set<String>,
    onSyncYtMusic: () -> Unit,
    onPlayAll: (List<Song>) -> Unit,
    onDownloadAll: (List<Song>) -> Unit,
    onPlaySong: (List<Song>, Int) -> Unit,
    onPlayNext: (Song) -> Unit,
    onAddToQueue: (Song) -> Unit,
    onToggleLike: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onDownloadSong: (Song) -> Unit,
    onRemoveDownload: (Song) -> Unit,
    onOpenArtist: (Song) -> Unit
) {
    var showYtMusic by rememberSaveable(isLoggedIn) { mutableStateOf(isLoggedIn && ytLikedSongs.isNotEmpty()) }
    val activeList = if (isLoggedIn && showYtMusic) ytLikedSongs else localLikedSongs

    Column(Modifier.fillMaxSize()) {
        if (isLoggedIn) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = !showYtMusic,
                    onClick = { showYtMusic = false },
                    label = { Text("Lokal (${localLikedSongs.size})") },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AccentCoral)
                )
                FilterChip(
                    selected = showYtMusic,
                    onClick = { showYtMusic = true },
                    label = { Text("YT Music (${ytLikedSongs.size})") },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AccentCoral)
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onSyncYtMusic, enabled = !isSyncing) {
                    if (isSyncing) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = AccentCoral)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = "Sinkronkan", tint = TextSecondary)
                    }
                }
            }
        }

        if (activeList.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (isLoggedIn && showYtMusic) "Belum ada lagu disukai di akun YT Music." else "Belum ada lagu favorit.",
                    color = TextSecondary
                )
            }
            return
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            item(key = "liked_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isLoggedIn && showYtMusic) "Disukai di YT Music (${activeList.size})" else "Lagu Favorit (${activeList.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = { onDownloadAll(activeList) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) { Text("Unduh") }
                    Button(
                        onClick = { onPlayAll(activeList) },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCoral),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Putar")
                    }
                    }
                }
            }
            itemsIndexed(activeList, key = { idx, s -> "liked_${showYtMusic}_${idx}_${s.videoId}" }) { idx, song ->
                SongRow(
                    song = song,
                    isPlaying = song.videoId == activeVideoId,
                    isLiked = song.videoId in likedIds || (isLoggedIn && showYtMusic),
                    onClick = { onPlaySong(activeList, idx) },
                    onPlayNext = { onPlayNext(song) },
                    onAddToQueue = { onAddToQueue(song) },
                    onToggleLike = { onToggleLike(song) },
                    onAddToPlaylist = { onAddToPlaylist(song) },
                    onOpenArtist = { onOpenArtist(song) },
                    isDownloaded = song.videoId in cachedIds,
                    isDownloading = song.videoId in downloadingIds,
                    onDownload = { onDownloadSong(song) },
                    onRemoveDownload = { onRemoveDownload(song) }
                )
            }
        }
    }
}

@Composable
private fun OfflineSongsContent(
    songs: List<Song>,
    usageBytes: Long,
    limitMb: Int,
    activeVideoId: String?,
    likedIds: Set<String>,
    downloadingIds: Set<String>,
    onPlayAll: (List<Song>) -> Unit,
    onPlaySong: (List<Song>, Int) -> Unit,
    onPlayNext: (Song) -> Unit,
    onAddToQueue: (Song) -> Unit,
    onToggleLike: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onRemoveDownload: (Song) -> Unit,
    onOpenArtist: (Song) -> Unit
) {
    val limitLabel = if (limitMb >= 1024) "${limitMb / 1024} GB" else "$limitMb MB"
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        item(key = "offline_header") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Lagu Offline (${songs.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (songs.isNotEmpty()) {
                        Button(
                            onClick = { onPlayAll(songs) },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentCoral),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Putar")
                        }
                    }
                }
                Text(
                    text = "Cache terpakai ${formatBytes(usageBytes)} dari $limitLabel. Atur batas & hapus cache di Pengaturan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }
        if (songs.isEmpty()) {
            item(key = "offline_empty") {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Belum ada lagu tersimpan. Tekan ikon unduh pada lagu atau putar lagu sampai selesai agar bisa diputar offline.",
                        color = TextSecondary
                    )
                }
            }
        } else {
            itemsIndexed(songs, key = { _, s -> "offline_${s.videoId}" }) { idx, song ->
                SongRow(
                    song = song,
                    isPlaying = song.videoId == activeVideoId,
                    isLiked = song.videoId in likedIds,
                    onClick = { onPlaySong(songs, idx) },
                    onPlayNext = { onPlayNext(song) },
                    onAddToQueue = { onAddToQueue(song) },
                    onToggleLike = { onToggleLike(song) },
                    onAddToPlaylist = { onAddToPlaylist(song) },
                    onOpenArtist = { onOpenArtist(song) },
                    isDownloaded = true,
                    isDownloading = song.videoId in downloadingIds,
                    onRemoveDownload = { onRemoveDownload(song) }
                )
            }
        }
    }
}

@Composable
private fun PlaylistsListContent(
    localPlaylists: List<PlaylistWithSongs>,
    ytPlaylists: List<RemotePlaylist>,
    isLoggedIn: Boolean,
    isSyncing: Boolean,
    onSelectLocalPlaylist: (Long) -> Unit,
    onSelectYtPlaylist: (RemotePlaylist) -> Unit,
    onSyncYtPlaylists: () -> Unit,
    onCreateNew: () -> Unit,
    onDeletePlaylist: (Long) -> Unit
) {
    if (localPlaylists.isEmpty() && (!isLoggedIn || ytPlaylists.isEmpty())) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Belum ada playlist.", color = TextSecondary)
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onCreateNew,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Buat Playlist Lokal")
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (isLoggedIn) {
            item(key = "yt_pl_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Playlist YouTube Music (${ytPlaylists.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = AccentCoral
                    )
                    IconButton(onClick = onSyncYtPlaylists, enabled = !isSyncing) {
                        if (isSyncing) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = AccentCoral)
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = "Sinkronkan", tint = TextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            items(ytPlaylists, key = { "ytpl_${it.browseId}" }) { rp ->
                RemotePlaylistRow(playlist = rp, onClick = { onSelectYtPlaylist(rp) })
            }
            item(key = "local_pl_header") {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Playlist Lokal (${localPlaylists.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = TextSecondary
                )
            }
        }

        items(localPlaylists, key = { it.playlist.id }) { item ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelectLocalPlaylist(item.playlist.id) },
                color = SurfaceDark
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val coverSong = item.songs.firstOrNull()?.toSong()
                    if (coverSong != null) {
                        CoverArt(song = coverSong, decodeSizePx = 200, displaySize = 52.dp, cornerRadius = 8.dp)
                    } else {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .padding(12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_library_music),
                                contentDescription = null,
                                tint = AccentCoral
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.playlist.name,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${item.songs.size} lagu",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    IconButton(onClick = { onDeletePlaylist(item.playlist.id) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Hapus playlist", tint = TextSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun RemotePlaylistRow(
    playlist: RemotePlaylist,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        color = SurfaceDark
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_library_music),
                    contentDescription = null,
                    tint = AccentCoral
                )
                if (playlist.thumbnailUrl.isNotBlank()) {
                    val req = remember(playlist.thumbnailUrl) {
                        ImageRequest.Builder(context)
                            .data(playlist.thumbnailUrl)
                            .size(Size(200, 200))
                            .build()
                    }
                    AsyncImage(
                        model = req,
                        contentDescription = playlist.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize()
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = playlist.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (playlist.subtitle.isNotBlank()) {
                    Text(
                        text = playlist.subtitle,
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

@Composable
private fun RemotePlaylistDetailContent(
    playlist: RemotePlaylist,
    songs: List<Song>,
    isLoading: Boolean,
    activeVideoId: String?,
    likedIds: Set<String>,
    cachedIds: Set<String>,
    downloadingIds: Set<String>,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onDownloadAll: () -> Unit,
    onPlaySong: (List<Song>, Int) -> Unit,
    onPlayNext: (Song) -> Unit,
    onAddToQueue: (Song) -> Unit,
    onToggleLike: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onDownloadSong: (Song) -> Unit,
    onRemoveDownload: (Song) -> Unit,
    onOpenArtist: (Song) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = playlist.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (isLoading) "Memuat lagu..." else "${songs.size} lagu · YT Music",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
            if (songs.isNotEmpty()) {
                OutlinedButton(
                    onClick = onDownloadAll,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("Unduh")
                }
                Spacer(Modifier.width(6.dp))
                Button(
                    onClick = onPlayAll,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCoral),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Putar")
                }
            }
        }

        when {
            isLoading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = AccentCoral)
                }
            }
            songs.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Playlist YT Music kosong atau tidak dapat dimuat.", color = TextSecondary)
                }
            }
            else -> {
                LazyColumn(Modifier.fillMaxSize()) {
                    itemsIndexed(songs, key = { idx, s -> "rpl_${idx}_${s.videoId}" }) { idx, song ->
                        SongRow(
                            song = song,
                            isPlaying = song.videoId == activeVideoId,
                            isLiked = song.videoId in likedIds,
                            onClick = { onPlaySong(songs, idx) },
                            onPlayNext = { onPlayNext(song) },
                            onAddToQueue = { onAddToQueue(song) },
                            onToggleLike = { onToggleLike(song) },
                            onAddToPlaylist = { onAddToPlaylist(song) },
                            onOpenArtist = { onOpenArtist(song) },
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

@Composable
private fun PlaylistDetailContent(
    playlist: PlaylistWithSongs,
    activeVideoId: String?,
    cachedIds: Set<String>,
    downloadingIds: Set<String>,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onDownloadAll: () -> Unit,
    onPlaySong: (List<Song>, Int) -> Unit,
    onDownloadSong: (Song) -> Unit,
    onRemoveDownload: (Song) -> Unit,
    onOpenArtist: (Song) -> Unit,
    onRemoveSong: (String) -> Unit
) {
    val songs = remember(playlist) { playlist.songs.map { it.toSong() } }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = playlist.playlist.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text("${songs.size} lagu", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            if (songs.isNotEmpty()) {
                OutlinedButton(
                    onClick = onDownloadAll,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("Unduh")
                }
                Spacer(Modifier.width(6.dp))
                Button(
                    onClick = onPlayAll,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCoral),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Putar")
                }
            }
        }

        if (songs.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Playlist kosong. Tambahkan lagu lewat menu titik tiga.", color = TextSecondary)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(songs, key = { _, s -> "pl_${playlist.playlist.id}_${s.videoId}" }) { idx, song ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPlaySong(songs, idx) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CoverArt(song = song, decodeSizePx = 200, displaySize = 48.dp, cornerRadius = 8.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = song.title,
                                color = if (song.videoId == activeVideoId) AccentCoral else Color.White,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = song.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable { onOpenArtist(song) }
                            )
                        }
                        SongDownloadAction(
                            isDownloaded = song.videoId in cachedIds,
                            isDownloading = song.videoId in downloadingIds,
                            onDownload = { onDownloadSong(song) },
                            onDownloadedClick = { onRemoveDownload(song) }
                        )
                        IconButton(onClick = { onRemoveSong(song.videoId) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Hapus dari playlist", tint = TextSecondary)
                        }
                    }
                }
            }
        }
    }
}

package com.zukatune.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.zukatune.app.AppContainer
import com.zukatune.app.data.auth.AuthSession
import com.zukatune.app.data.db.LocalArtistRow
import com.zukatune.app.data.db.PlaylistEntity
import com.zukatune.app.data.db.PlaylistSongCrossRef
import com.zukatune.app.data.db.PlaylistWithSongs
import com.zukatune.app.data.db.SongEntity
import com.zukatune.app.data.lyrics.LyricsQueryCleaner
import com.zukatune.app.model.ArtistAlbum
import com.zukatune.app.model.ArtistPage
import com.zukatune.app.model.ArtistSummary
import com.zukatune.app.model.AudioQuality
import com.zukatune.app.model.LyricsDisplayPrefs
import com.zukatune.app.model.LyricsEnhancement
import com.zukatune.app.model.LyricsResult
import com.zukatune.app.model.QueueMode
import com.zukatune.app.model.RemotePlaylist
import com.zukatune.app.model.SearchFilter
import com.zukatune.app.model.Song
import com.zukatune.app.model.UnifiedSearchResult
import com.zukatune.app.playback.PlaybackUiState
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface LyricsUiState {
    data object Idle : LyricsUiState
    data class Loading(val videoId: String) : LyricsUiState
    data class Loaded(val result: LyricsResult) : LyricsUiState
    data class NotFound(val videoId: String, val message: String) : LyricsUiState
}

data class HomeUiState(
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val searchResults: List<Song> = emptyList(),
    val unifiedSearch: UnifiedSearchResult = UnifiedSearchResult(),
    val selectedSearchFilter: SearchFilter = SearchFilter.ALL,
    val searchError: String? = null,
    val isLoadingHome: Boolean = false,
    val quickPicks: List<Song> = emptyList(),
    val homeError: String? = null
)

data class AccountUiState(
    val isSyncing: Boolean = false,
    val statusMessage: String? = null,
    val ytLikedSongs: List<Song> = emptyList(),
    val ytPlaylists: List<RemotePlaylist> = emptyList(),
    val ytHistorySongs: List<Song> = emptyList(),
    val ytHistorySyncedAtMs: Long = 0L,
    val activeRemotePlaylist: RemotePlaylist? = null,
    val activeRemotePlaylistSongs: List<Song> = emptyList(),
    val isLoadingRemotePlaylist: Boolean = false
)

data class ArtistSearchUiState(
    val query: String = "",
    val isSearching: Boolean = false,
    val results: List<ArtistSummary> = emptyList(),
    val error: String? = null
)

sealed interface ArtistPageUiState {
    data object Loading : ArtistPageUiState
    data class Loaded(val page: ArtistPage) : ArtistPageUiState
    data class Error(val message: String) : ArtistPageUiState
}

data class ArtistAlbumUiState(
    val album: ArtistAlbum? = null,
    val songs: List<Song> = emptyList(),
    val isLoading: Boolean = false
)

@OptIn(FlowPreview::class)
class MainViewModel(
    private val container: AppContainer
) : ViewModel() {

    val playbackState: StateFlow<PlaybackUiState> = container.playerController.state
    val audioQuality: StateFlow<AudioQuality> = container.audioQuality
    val notificationLyricsEnabled: StateFlow<Boolean> = container.notificationLyricsEnabled
    val ytHistorySyncEnabled: StateFlow<Boolean> = container.ytHistorySyncEnabled
    val authSessionExpired: StateFlow<Boolean> = container.authSessionExpired
    val authSession: StateFlow<AuthSession?> = container.accountStore.session
    val lyricsOffsets: StateFlow<Map<String, Long>> = container.lyricsOffsets
    val lyricsDisplayPrefs: StateFlow<LyricsDisplayPrefs> = container.lyricsEnhancer.prefs

    private val _homeState = MutableStateFlow(HomeUiState())
    val homeState: StateFlow<HomeUiState> = _homeState.asStateFlow()

    private val _accountState = MutableStateFlow(AccountUiState())
    val accountState: StateFlow<AccountUiState> = _accountState.asStateFlow()

    private val _lyricsState = MutableStateFlow<LyricsUiState>(LyricsUiState.Idle)
    val lyricsState: StateFlow<LyricsUiState> = _lyricsState.asStateFlow()

    private val _lyricsEnhancement = MutableStateFlow<LyricsEnhancement?>(null)
    val lyricsEnhancement: StateFlow<LyricsEnhancement?> = _lyricsEnhancement.asStateFlow()

    private val _artistSearchState = MutableStateFlow(ArtistSearchUiState())
    val artistSearchState: StateFlow<ArtistSearchUiState> = _artistSearchState.asStateFlow()

    private val _artistPages = MutableStateFlow<Map<String, ArtistPageUiState>>(emptyMap())
    val artistPages: StateFlow<Map<String, ArtistPageUiState>> = _artistPages.asStateFlow()

    private val _activeArtistAlbumState = MutableStateFlow(ArtistAlbumUiState())
    val activeArtistAlbumState: StateFlow<ArtistAlbumUiState> = _activeArtistAlbumState.asStateFlow()

    private val searchQueryFlow = MutableStateFlow("")
    private val artistSearchQueryFlow = MutableStateFlow("")
    private var searchJob: Job? = null
    private var artistSearchJob: Job? = null
    private var albumLoadJob: Job? = null
    private var lyricsJob: Job? = null
    private var lyricsEnhanceJob: Job? = null
    private val artistJobs = HashMap<String, Job>()

    val historySongs: StateFlow<List<Song>> = combine(
        container.database.songDao().observeHistory(30),
        _accountState,
        authSession
    ) { localEntities, accountUi, session ->
        if (session?.isLoggedIn != true || accountUi.ytHistorySongs.isEmpty()) {
            localEntities.map(SongEntity::toSong)
        } else {
            val syncedAt = accountUi.ytHistorySyncedAtMs
            val recentLocalAfterSync = localEntities
                .filter { it.lastPlayedAt > syncedAt }
                .map(SongEntity::toSong)
            val olderLocal = localEntities
                .filter { it.lastPlayedAt <= syncedAt }
                .map(SongEntity::toSong)

            val seen = HashSet<String>()
            buildList {
                for (s in recentLocalAfterSync) if (seen.add(s.videoId)) add(s)
                for (s in accountUi.ytHistorySongs) if (seen.add(s.videoId)) add(s)
                for (s in olderLocal) if (seen.add(s.videoId)) add(s)
            }.take(30)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val likedSongs: StateFlow<List<Song>> = container.database.songDao()
        .observeLikedSongs()
        .map { list -> list.map(SongEntity::toSong) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val likedVideoIds: StateFlow<Set<String>> = likedSongs
        .map { list -> list.mapTo(HashSet()) { it.videoId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val frequentArtists: StateFlow<List<LocalArtistRow>> = container.database.songDao()
        .observeFrequentArtists(30)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val likedArtists: StateFlow<List<LocalArtistRow>> = container.database.songDao()
        .observeLikedArtists(30)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val playlists: StateFlow<List<PlaylistWithSongs>> = container.database.playlistDao()
        .observePlaylistsWithSongs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val audioCacheLimitMb: StateFlow<Int> = container.audioCacheLimitMb
    val audioCacheUsageBytes: StateFlow<Long> = container.audioCacheUsageBytes
    val cacheLimitOptionsMb: List<Int> = AppContainer.CACHE_LIMIT_OPTIONS_MB

    private val _cachedSongs = MutableStateFlow<List<Song>>(emptyList())
    val cachedSongs: StateFlow<List<Song>> = _cachedSongs.asStateFlow()

    private val _cacheMessage = MutableStateFlow<String?>(null)
    val cacheMessage: StateFlow<String?> = _cacheMessage.asStateFlow()

    val downloadProgress: StateFlow<com.zukatune.app.data.stream.DownloadProgress?> =
        container.songDownloader.progress

    val cachedVideoIds: StateFlow<Set<String>> = _cachedSongs
        .map { list -> list.mapTo(HashSet()) { it.videoId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val downloadingVideoIds: StateFlow<Set<String>> = downloadProgress
        .map { it?.activeVideoIds.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    fun downloadSongs(songs: List<Song>) {
        if (songs.isEmpty()) return
        container.songDownloader.enqueue(songs)
    }

    fun downloadSong(song: Song) {
        if (song.videoId.isBlank()) return
        container.songDownloader.enqueue(listOf(song))
    }

    fun removeDownloadedSong(videoId: String) {
        if (videoId.isBlank()) return
        viewModelScope.launch {
            container.removeSongFromCache(videoId)
            _cachedSongs.value = container.loadCachedSongs()
        }
    }

    fun cancelDownloads() {
        container.songDownloader.cancelAll()
        refreshCacheInfo()
    }

    fun dismissDownloadStatus() {
        container.songDownloader.dismissStatus()
        refreshCacheInfo()
    }

    fun refreshCacheInfo() {
        viewModelScope.launch {
            container.refreshAudioCacheUsage()
            _cachedSongs.value = container.loadCachedSongs()
        }
    }

    fun setAudioCacheLimitMb(limitMb: Int) {
        viewModelScope.launch {
            container.setAudioCacheLimitMb(limitMb)
            _cachedSongs.value = container.loadCachedSongs()
        }
    }

    fun clearAudioCache() {
        viewModelScope.launch {
            container.clearAudioCache()
            _cachedSongs.value = emptyList()
            _cacheMessage.value = "Cache lagu dihapus"
        }
    }

    fun clearLyricsCache() {
        viewModelScope.launch {
            container.clearLyricsCache()
            _cacheMessage.value = "Cache lirik & terjemahan dihapus"
        }
    }

    fun consumeCacheMessage() {
        _cacheMessage.value = null
    }

    init {
        loadHomeQuickPicks()
        refreshCacheInfo()
        observeDebouncedSearch()
        observeDebouncedArtistSearch()
        observeDownloadCompletions()
        if (container.accountStore.isLoggedIn) {
            syncYouTubeLibrary(silent = true)
        }
    }

    private fun observeDownloadCompletions() {
        viewModelScope.launch {
            downloadProgress
                .map { dp -> dp?.let { it.done to it.finished } }
                .distinctUntilChanged()
                .collectLatest { state ->
                    if (state != null) {
                        refreshCacheInfo()
                    }
                }
        }
    }

    private fun observeDebouncedSearch() {
        viewModelScope.launch {
            searchQueryFlow
                .debounce(350L)
                .distinctUntilChanged()
                .collectLatest { query ->
                    executeSearch(query)
                }
        }
    }

    private fun observeDebouncedArtistSearch() {
        viewModelScope.launch {
            artistSearchQueryFlow
                .debounce(350L)
                .distinctUntilChanged()
                .collectLatest { query ->
                    executeArtistSearch(query)
                }
        }
    }

    fun onSearchQueryChanged(query: String) {
        _homeState.update {
            it.copy(
                searchQuery = query,
                searchError = null,
                isSearching = query.isNotBlank()
            )
        }
        searchQueryFlow.value = query
        if (query.isBlank()) {
            searchJob?.cancel()
            _homeState.update {
                it.copy(
                    isSearching = false,
                    searchResults = emptyList(),
                    unifiedSearch = UnifiedSearchResult(),
                    selectedSearchFilter = SearchFilter.ALL,
                    searchError = null
                )
            }
        }
    }

    fun onSearchFilterSelected(filter: SearchFilter) {
        _homeState.update { it.copy(selectedSearchFilter = filter) }
    }

    fun triggerImmediateSearch() {
        executeSearch(_homeState.value.searchQuery)
    }

    private fun executeSearch(rawQuery: String) {
        val query = rawQuery.trim()
        searchJob?.cancel()
        if (query.isEmpty()) {
            _homeState.update {
                it.copy(
                    isSearching = false,
                    searchResults = emptyList(),
                    unifiedSearch = UnifiedSearchResult(),
                    searchError = null
                )
            }
            return
        }
        searchJob = viewModelScope.launch {
            _homeState.update { it.copy(isSearching = true, searchError = null) }
            val result = runCatching { container.innerTube.searchUnified(query) }.getOrNull()
            if (result != null) {
                _homeState.update {
                    it.copy(
                        isSearching = false,
                        searchResults = result.songs,
                        unifiedSearch = result,
                        searchError = if (result.isEmpty) "Hasil tidak ditemukan untuk \"$query\"" else null
                    )
                }
            } else {
                _homeState.update {
                    it.copy(
                        isSearching = false,
                        searchError = "Gagal mencari. Periksa koneksi internet."
                    )
                }
            }
        }
    }

    fun onArtistSearchQueryChanged(query: String) {
        _artistSearchState.update {
            it.copy(
                query = query,
                error = null,
                isSearching = query.isNotBlank()
            )
        }
        artistSearchQueryFlow.value = query
        if (query.isBlank()) {
            artistSearchJob?.cancel()
            _artistSearchState.update { it.copy(isSearching = false, results = emptyList(), error = null) }
        }
    }

    fun triggerImmediateArtistSearch() {
        executeArtistSearch(_artistSearchState.value.query)
    }

    private fun executeArtistSearch(rawQuery: String) {
        val query = rawQuery.trim()
        artistSearchJob?.cancel()
        if (query.isEmpty()) {
            _artistSearchState.update { it.copy(isSearching = false, results = emptyList(), error = null) }
            return
        }
        artistSearchJob = viewModelScope.launch {
            _artistSearchState.update { it.copy(isSearching = true, error = null) }
            val results = runCatching { container.innerTube.searchArtists(query) }.getOrNull()
            if (results != null) {
                _artistSearchState.update {
                    it.copy(
                        isSearching = false,
                        results = results,
                        error = if (results.isEmpty()) "Artis tidak ditemukan untuk \"$query\"" else null
                    )
                }
            } else {
                _artistSearchState.update {
                    it.copy(
                        isSearching = false,
                        error = "Gagal mencari artis. Periksa koneksi internet."
                    )
                }
            }
        }
    }

    fun artistKey(name: String, browseId: String?): String =
        "${browseId.orEmpty()}|${name.trim().lowercase()}"

    fun loadArtistPage(name: String, browseId: String?, forceRefresh: Boolean = false) {
        val key = artistKey(name, browseId)
        val existing = _artistPages.value[key]
        if (!forceRefresh && (existing is ArtistPageUiState.Loaded || existing is ArtistPageUiState.Loading)) {
            return
        }

        artistJobs[key]?.cancel()
        artistJobs[key] = viewModelScope.launch {
            _artistPages.update { it + (key to ArtistPageUiState.Loading) }
            val page = runCatching {
                container.innerTube.getArtistPage(browseId = browseId, artistName = name)
            }.getOrNull()

            if (page != null && (page.topSongs.isNotEmpty() || page.albums.isNotEmpty() || page.singles.isNotEmpty() || page.relatedArtists.isNotEmpty())) {
                _artistPages.update { it + (key to ArtistPageUiState.Loaded(page)) }
            } else {
                _artistPages.update {
                    it + (key to ArtistPageUiState.Error("Profil artis \"$name\" tidak dapat dimuat."))
                }
            }
        }
    }

    fun openArtistAlbum(album: ArtistAlbum) {
        albumLoadJob?.cancel()
        _activeArtistAlbumState.value = ArtistAlbumUiState(album = album, songs = emptyList(), isLoading = true)
        albumLoadJob = viewModelScope.launch {
            val rawSongs = runCatching { container.innerTube.getPlaylistSongs(album.browseId) }
                .getOrDefault(emptyList())
            val enrichedSongs = rawSongs.map { song ->
                val resolvedArtist = if (
                    (song.artist.isBlank() || song.artist.equals("Unknown Artist", ignoreCase = true)) &&
                    album.artistName.isNotBlank()
                ) {
                    album.artistName
                } else {
                    song.artist
                }
                song.copy(
                    artist = resolvedArtist,
                    album = song.album.ifBlank { album.title },
                    thumbnailUrl = song.thumbnailUrl.ifBlank { album.thumbnailUrl }
                )
            }
            _activeArtistAlbumState.update { it.copy(songs = enrichedSongs, isLoading = false) }
        }
    }

    fun closeArtistAlbum() {
        albumLoadJob?.cancel()
        _activeArtistAlbumState.value = ArtistAlbumUiState()
    }

    fun loadHomeQuickPicks() {
        viewModelScope.launch {
            _homeState.update { it.copy(isLoadingHome = true, homeError = null) }
            val (picks, ytHistory) = coroutineScope {
                val picksDeferred = async { runCatching { container.innerTube.getHomeQuickPicks() }.getOrNull() }
                val historyDeferred = if (container.accountStore.isLoggedIn) {
                    async { runCatching { container.innerTube.getListeningHistory() }.getOrNull() }
                } else {
                    null
                }
                picksDeferred.await() to historyDeferred?.await()
            }
            if (!ytHistory.isNullOrEmpty()) {
                val syncedAt = System.currentTimeMillis()
                _accountState.update {
                    it.copy(
                        ytHistorySongs = ytHistory,
                        ytHistorySyncedAtMs = syncedAt
                    )
                }
                container.clearAuthSessionExpired()
            }
            if (picks != null && picks.isNotEmpty()) {
                _homeState.update { it.copy(isLoadingHome = false, quickPicks = picks, homeError = null) }
            } else {
                _homeState.update {
                    it.copy(
                        isLoadingHome = false,
                        homeError = if (_homeState.value.quickPicks.isEmpty()) "Tidak dapat memuat Quick Picks" else null
                    )
                }
            }
        }
    }

    // Account & YouTube Music Library Sync
    fun completeAccountLogin(cookie: String, dataSyncId: String?, visitorData: String?) {
        val saved = container.accountStore.saveLogin(
            cookie = cookie,
            dataSyncId = dataSyncId,
            visitorData = visitorData
        )
        if (!saved) {
            _accountState.update {
                it.copy(statusMessage = "Gagal menghubungkan akun Google. Silakan masuk kembali.")
            }
            return
        }
        container.clearAuthSessionExpired()
        _accountState.update { it.copy(statusMessage = "Login berhasil, menyinkronkan akun...") }
        syncYouTubeLibrary(silent = false)
        loadHomeQuickPicks()
    }

    fun loginWithManualCookie(rawCookie: String) {
        completeAccountLogin(rawCookie, dataSyncId = null, visitorData = null)
    }

    fun logoutAccount() {
        container.accountStore.logout()
        container.clearAuthSessionExpired()
        _accountState.value = AccountUiState(statusMessage = "Berhasil logout dari YouTube Music.")
        loadHomeQuickPicks()
    }

    fun syncYouTubeLibrary(silent: Boolean = false) {
        if (!container.accountStore.isLoggedIn) return
        viewModelScope.launch {
            _accountState.update {
                it.copy(
                    isSyncing = true,
                    statusMessage = if (silent) it.statusMessage else "Menyinkronkan akun & library..."
                )
            }
            val accountDeferred = async { runCatching { container.innerTube.getAccountInfo() }.getOrNull() }
            val likedDeferred = async { runCatching { container.innerTube.getLikedSongs() }.getOrDefault(emptyList()) }
            val playlistsDeferred = async { runCatching { container.innerTube.getLibraryPlaylists() }.getOrDefault(emptyList()) }
            val historyDeferred = async { runCatching { container.innerTube.getListeningHistory() }.getOrDefault(emptyList()) }

            val accountInfo = accountDeferred.await()
            val ytLiked = likedDeferred.await()
            val ytPlaylists = playlistsDeferred.await()
            val ytHistory = historyDeferred.await()

            if (accountInfo != null) {
                container.accountStore.updateAccountInfo(accountInfo)
            }
            if (accountInfo != null || ytLiked.isNotEmpty() || ytPlaylists.isNotEmpty() || ytHistory.isNotEmpty()) {
                container.clearAuthSessionExpired()
            }

            val syncedAt = if (ytHistory.isNotEmpty()) System.currentTimeMillis() else _accountState.value.ytHistorySyncedAtMs
            _accountState.update {
                it.copy(
                    isSyncing = false,
                    ytLikedSongs = ytLiked,
                    ytPlaylists = ytPlaylists,
                    ytHistorySongs = if (ytHistory.isNotEmpty()) ytHistory else it.ytHistorySongs,
                    ytHistorySyncedAtMs = syncedAt,
                    statusMessage = when {
                        silent -> null
                        accountInfo != null -> "Terhubung sebagai ${accountInfo.name} (${ytLiked.size} favorit, ${ytPlaylists.size} playlist)"
                        ytLiked.isNotEmpty() || ytPlaylists.isNotEmpty() -> "Sinkronisasi selesai (${ytLiked.size} favorit, ${ytPlaylists.size} playlist)"
                        else -> "Akun Google belum merespons. Coba masuk kembali jika perlu."
                    }
                )
            }
        }
    }

    fun openRemotePlaylist(playlist: RemotePlaylist) {
        _accountState.update {
            it.copy(
                activeRemotePlaylist = playlist,
                activeRemotePlaylistSongs = emptyList(),
                isLoadingRemotePlaylist = true
            )
        }
        viewModelScope.launch {
            val songs = runCatching { container.innerTube.getPlaylistSongs(playlist.browseId) }
                .getOrDefault(emptyList())
            _accountState.update {
                it.copy(
                    activeRemotePlaylistSongs = songs,
                    isLoadingRemotePlaylist = false
                )
            }
        }
    }

    fun closeRemotePlaylist() {
        _accountState.update {
            it.copy(
                activeRemotePlaylist = null,
                activeRemotePlaylistSongs = emptyList(),
                isLoadingRemotePlaylist = false
            )
        }
    }

    // Playback actions (`FR-3.1`)
    fun playSongNonPlaylist(song: Song) {
        container.playerController.playSong(
            song = song,
            queue = listOf(song),
            startIndex = 0,
            mode = QueueMode.NON_PLAYLIST_RADIO
        )
    }

    fun playPlaylist(songs: List<Song>, startIndex: Int = 0) {
        if (songs.isEmpty()) return
        val safeIdx = startIndex.coerceIn(0, songs.lastIndex)
        container.playerController.playSong(
            song = songs[safeIdx],
            queue = songs,
            startIndex = safeIdx,
            mode = QueueMode.PLAYLIST
        )
    }

    fun playArtistSongs(songs: List<Song>, startIndex: Int = 0, shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        val safeIdx = startIndex.coerceIn(0, songs.lastIndex)
        container.playerController.playSong(
            song = songs[safeIdx],
            queue = songs,
            startIndex = safeIdx,
            mode = QueueMode.ARTIST,
            shuffle = shuffle
        )
    }

    fun playAlbumSongs(songs: List<Song>, startIndex: Int = 0, shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        val safeIdx = startIndex.coerceIn(0, songs.lastIndex)
        container.playerController.playSong(
            song = songs[safeIdx],
            queue = songs,
            startIndex = safeIdx,
            mode = QueueMode.PLAYLIST,
            shuffle = shuffle
        )
    }

    fun playSong(
        song: Song,
        queue: List<Song> = listOf(song),
        startIndex: Int = 0,
        mode: QueueMode = QueueMode.NON_PLAYLIST_RADIO
    ) {
        container.playerController.playSong(song, queue, startIndex, mode)
    }

    fun addToQueue(song: Song) = container.playerController.addToQueue(song)
    fun playNext(song: Song) = container.playerController.playNext(song)
    fun jumpToQueueIndex(index: Int) = container.playerController.jumpToQueueIndex(index)
    fun removeFromQueue(index: Int) = container.playerController.removeFromQueue(index)
    fun togglePlayPause() = container.playerController.togglePlayPause()
    fun skipNext() = container.playerController.skipNext()
    fun skipPrevious() = container.playerController.skipPrevious()
    fun seekTo(ms: Long) = container.playerController.seekTo(ms)
    fun toggleShuffle() = container.playerController.toggleShuffle()
    fun cycleRepeatMode() = container.playerController.cycleRepeatMode()
    fun clearPlaybackError() = container.playerController.clearError()

    fun retryCurrentTrack() {
        playbackState.value.currentSong?.videoId?.let { vid ->
            container.streamResolver.invalidate(vid)
        }
        container.playerController.retryCurrent()
    }

    fun setAudioQuality(quality: AudioQuality) {
        container.setAudioQuality(quality)
    }

    fun setNotificationLyricsEnabled(enabled: Boolean) {
        container.setNotificationLyricsEnabled(enabled)
    }

    fun setYtHistorySyncEnabled(enabled: Boolean) {
        container.setYtHistorySyncEnabled(enabled)
    }

    // Favorites & Playlists (syncs Like/Unlike to YT Music when logged in)
    fun toggleLike(song: Song) {
        viewModelScope.launch {
            val nowLiked = container.database.songDao().toggleLike(song)
            if (container.accountStore.isLoggedIn) {
                runCatching { container.innerTube.setLikeStatus(song.videoId, nowLiked) }
            }
        }
    }

    fun createPlaylist(name: String, initialSong: Song? = null) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val playlistId = container.database.playlistDao().createPlaylist(
                PlaylistEntity(name = trimmed)
            )
            if (initialSong != null) {
                addSongToPlaylistInternal(playlistId, initialSong)
            }
        }
    }

    fun deletePlaylist(playlistId: Long) {
        viewModelScope.launch {
            container.database.playlistDao().deletePlaylist(playlistId)
        }
    }

    fun addSongToPlaylist(playlistId: Long, song: Song) {
        viewModelScope.launch {
            addSongToPlaylistInternal(playlistId, song)
        }
    }

    private suspend fun addSongToPlaylistInternal(playlistId: Long, song: Song) {
        val songDao = container.database.songDao()
        if (songDao.getById(song.videoId) == null) {
            songDao.upsert(SongEntity.fromSong(song))
        }
        container.database.playlistDao().addSongToPlaylist(
            PlaylistSongCrossRef(playlistId = playlistId, videoId = song.videoId)
        )
    }

    fun removeSongFromPlaylist(playlistId: Long, videoId: String) {
        viewModelScope.launch {
            container.database.playlistDao().removeSongFromPlaylist(playlistId, videoId)
        }
    }

    // Lyrics & Sync Offset (`FR-4.2`, `FR-4.4`)
    fun loadLyricsForCurrentSong(forceRefresh: Boolean = false) {
        val song = playbackState.value.currentSong ?: return
        val currentState = _lyricsState.value
        if (!forceRefresh && currentState is LyricsUiState.Loaded && currentState.result.videoId == song.videoId) {
            return
        }
        if (!forceRefresh && currentState is LyricsUiState.Loading && currentState.videoId == song.videoId) {
            return
        }

        val actualDurSec = (playbackState.value.durationMs / 1000L).toInt().takeIf { it > 0 } ?: song.durationSeconds
        lyricsJob?.cancel()
        lyricsEnhanceJob?.cancel()
        _lyricsEnhancement.value = null
        lyricsJob = viewModelScope.launch {
            _lyricsState.value = LyricsUiState.Loading(song.videoId)
            val browseId = container.getRememberedLyricsBrowseId(song.videoId)
            val result = runCatching {
                container.lyricsRepository.getLyrics(
                    song = song,
                    knownLyricsBrowseId = browseId,
                    forceRefresh = forceRefresh,
                    actualDurationSeconds = actualDurSec
                )
            }.getOrNull()

            container.loadLyricsOffsetMs(song.videoId)

            if (result != null) {
                if (forceRefresh) {
                    container.lyricsEnhancer.invalidate(song.videoId)
                }
                _lyricsState.value = LyricsUiState.Loaded(result)
                launchLyricsEnhancement(song, result)
            } else {
                if (forceRefresh) {
                    container.lyricsEnhancer.invalidate(song.videoId)
                }
                val eligibility = LyricsQueryCleaner.checkAutoLyricsEligibility(song.title, song.artist)
                val message = if (!eligibility.eligible) {
                    "Lirik otomatis dimatikan (${eligibility.reason ?: "bukan penerbit asli"}). Gunakan Cari Manual jika ingin mencari lirik lagu aslinya."
                } else {
                    "Lirik terverifikasi tidak ditemukan untuk judul & artis ini. Coba muat ulang atau cari manual."
                }
                _lyricsState.value = LyricsUiState.NotFound(
                    videoId = song.videoId,
                    message = message
                )
            }
        }
    }

    fun searchLyricsManual(customTitle: String, customArtist: String) {
        val song = playbackState.value.currentSong ?: return
        val actualDurSec = (playbackState.value.durationMs / 1000L).toInt().takeIf { it > 0 } ?: song.durationSeconds
        lyricsJob?.cancel()
        lyricsEnhanceJob?.cancel()
        _lyricsEnhancement.value = null
        lyricsJob = viewModelScope.launch {
            _lyricsState.value = LyricsUiState.Loading(song.videoId)
            val result = runCatching {
                container.lyricsRepository.searchManual(
                    videoId = song.videoId,
                    customTitle = customTitle,
                    customArtist = customArtist,
                    durationSeconds = actualDurSec
                )
            }.getOrNull()

            container.loadLyricsOffsetMs(song.videoId)

            if (result != null) {
                container.lyricsEnhancer.invalidate(song.videoId)
                _lyricsState.value = LyricsUiState.Loaded(result)
                launchLyricsEnhancement(song, result)
            } else {
                _lyricsState.value = LyricsUiState.NotFound(
                    videoId = song.videoId,
                    message = "Tidak ada hasil untuk \"$customTitle\". Coba judul/artis lain."
                )
            }
        }
    }

    private fun launchLyricsEnhancement(song: Song, result: LyricsResult) {
        lyricsEnhanceJob?.cancel()
        val prefs = container.lyricsEnhancer.prefs.value
        val initial = container.lyricsEnhancer.buildInitialEnhancement(result, prefs)
        _lyricsEnhancement.value = initial
        if (!initial.isLoading) return

        lyricsEnhanceJob = viewModelScope.launch {
            val enhanced = runCatching {
                container.lyricsEnhancer.enhanceLyrics(song, result, container.lyricsEnhancer.prefs.value)
            }.getOrNull()
            if (enhanced != null && (_lyricsState.value as? LyricsUiState.Loaded)?.result?.videoId == result.videoId) {
                _lyricsEnhancement.value = enhanced
            } else {
                _lyricsEnhancement.update { cur -> cur?.copy(isLoading = false) }
            }
        }
    }

    fun toggleFurigana() {
        val next = container.lyricsEnhancer.updatePrefs { it.copy(showFurigana = !it.showFurigana) }
        refreshEnhancementForPrefs(next)
    }

    fun toggleRomaji() {
        val next = container.lyricsEnhancer.updatePrefs { it.copy(showRomaji = !it.showRomaji) }
        refreshEnhancementForPrefs(next)
    }

    fun toggleTranslationId() {
        val next = container.lyricsEnhancer.updatePrefs { it.copy(showTranslationId = !it.showTranslationId) }
        refreshEnhancementForPrefs(next)
    }

    fun cycleRomajiMode() {
        val next = container.lyricsEnhancer.updatePrefs { it.copy(romajiMode = it.romajiMode.next()) }
        refreshEnhancementForPrefs(next)
    }

    fun saveKanjiOverride(
        videoId: String,
        surface: String,
        readingHiragana: String,
        romaji: String?,
        isGlobal: Boolean
    ) {
        container.lyricsEnhancer.saveKanjiOverride(
            videoId = videoId,
            surface = surface,
            readingHiragana = readingHiragana,
            romaji = romaji,
            isGlobal = isGlobal
        )
        val loaded = (_lyricsState.value as? LyricsUiState.Loaded)?.result ?: return
        _lyricsEnhancement.value = container.lyricsEnhancer.reprocessLocally(
            lyrics = loaded,
            displayPrefs = container.lyricsEnhancer.prefs.value
        )
    }

    private fun refreshEnhancementForPrefs(prefs: LyricsDisplayPrefs) {
        val loaded = (_lyricsState.value as? LyricsUiState.Loaded)?.result ?: return
        val song = playbackState.value.currentSong ?: return
        val initial = container.lyricsEnhancer.buildInitialEnhancement(loaded, prefs)
        _lyricsEnhancement.value = initial
        if (initial.isLoading) {
            launchLyricsEnhancement(song, loaded)
        }
    }

    fun adjustLyricsOffset(videoId: String, deltaMs: Long) {
        viewModelScope.launch {
            val current = container.getLyricsOffsetMs(videoId)
            container.setLyricsOffsetMs(videoId, current + deltaMs)
        }
    }

    fun resetLyricsOffset(videoId: String) {
        viewModelScope.launch {
            container.setLyricsOffsetMs(videoId, 0L)
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            MainViewModel(container) as T
    }
}

(() => {
  'use strict';

  const audio = document.getElementById('audioEngine');
  const mainContent = document.getElementById('mainContent');
  const rightPanel = document.getElementById('rightPanel');
  const rightPanelBody = document.getElementById('rightPanelBody');
  const fullscreenOverlay = document.getElementById('fullscreenOverlay');
  const fsLyricsContainer = document.getElementById('fsLyricsContainer');
  const modalBackdrop = document.getElementById('modalBackdrop');
  const modalCard = document.getElementById('modalCard');

  const DEFAULT_LAYOUT_PREFS = {
    sidebarWidth: 244,
    sidebarCollapsed: false,
    rightPanelWidth: 380,
    fsLeftWidth: 360,
    uiScale: 100,
    density: 'normal',
    cardSize: 'medium',
    lyricsFontSize: 16
  };

  function loadLayoutPrefs() {
    try {
      const raw = localStorage.getItem('fm_layout_prefs');
      if (!raw) return { ...DEFAULT_LAYOUT_PREFS };
      const parsed = JSON.parse(raw);
      return { ...DEFAULT_LAYOUT_PREFS, ...parsed };
    } catch {
      return { ...DEFAULT_LAYOUT_PREFS };
    }
  }

  const state = {
    activeTab: 'home', // home | artists | liked | playlists | offline | artistPage | playlistDetail | remotePlaylistDetail
    searchQuery: '',
    searchSongs: [],
    isSearchingSongs: false,
    quickPicks: [],
    isLoadingQuickPicks: false,
    history: [],
    likedSongs: [],
    likedIds: new Set(),
    localArtists: { frequent: [], liked: [] },
    artistQuery: '',
    artistSearchResults: [],
    activeArtistPage: null,
    activeArtistSubTab: 'songs', // songs | albums | similar
    activeAlbumView: null, // { album, songs }
    playlists: [],
    activePlaylistId: null,
    activeRemotePlaylist: null,
    activeRemoteSongs: [],
    offlineSongs: [],
    offlineIds: new Set(),
    account: { isLoggedIn: false, account: null, ytLikedSongs: [], ytPlaylists: [], statusMessage: null },
    googleLogin: { state: 'IDLE', message: '' },
    settings: {
      audioQuality: 'HIGH',
      cacheLimitMb: 500,
      cacheUsageBytes: 0,
      cacheLimitOptionsMb: [100, 250, 500, 1024, 2048, 5120],
      minimizeToTray: false,
      appVersion: '2.1.0',
      dataDir: ''
    },
    downloadStatus: { total: 0, done: 0, failed: 0, currentTitle: '', activeVideoIds: [], finished: true },

    // Player & Queue
    queue: [],
    currentIndex: -1,
    queueMode: 'NON_PLAYLIST_RADIO',
    radioSessionId: 0,
    isFetchingRadio: false,
    isPlaying: false,
    isBuffering: false,
    shuffle: false,
    repeatMode: 'OFF', // OFF | ALL | ONE
    volume: Number(localStorage.getItem('fm_volume') ?? '0.85'),
    muted: false,
    seeking: false,
    streamAttempt: 0,

    // Panels & Lyrics
    rightPanelOpen: false,
    rightPanelTab: 'lyrics', // lyrics | queue
    fullscreenOpen: false,
    lyricsState: { status: 'idle', videoId: '', data: null, error: '' },
    lyricsEnhancement: null,
    lyricsPrefs: { showFurigana: true, showRomaji: true, showTranslationId: true, romajiMode: 'DIGRAPH' },
    activeLyricIdx: -2,
    layoutPrefs: loadLayoutPrefs()
  };

  function clamp(val, min, max) {
    return Math.max(min, Math.min(max, val));
  }

  function saveLayoutPrefs() {
    try {
      localStorage.setItem('fm_layout_prefs', JSON.stringify(state.layoutPrefs));
    } catch { /* ignore */ }
  }

  function applyLayoutPrefs() {
    const lp = state.layoutPrefs;
    const vw = window.innerWidth || 1280;
    const maxSidebar = Math.max(180, Math.min(360, Math.floor(vw * 0.35)));
    const maxRight = Math.max(260, Math.min(640, Math.floor(vw * 0.62)));
    const maxFsLeft = Math.max(240, Math.min(520, Math.floor(vw * 0.5)));

    lp.sidebarWidth = clamp(Number(lp.sidebarWidth) || 244, 180, maxSidebar);
    lp.rightPanelWidth = clamp(Number(lp.rightPanelWidth) || 380, 260, maxRight);
    lp.fsLeftWidth = clamp(Number(lp.fsLeftWidth) || 360, 240, maxFsLeft);
    lp.lyricsFontSize = clamp(Number(lp.lyricsFontSize) || 16, 13, 28);
    lp.uiScale = [90, 100, 110, 120].includes(Number(lp.uiScale)) ? Number(lp.uiScale) : 100;

    const rootStyle = document.documentElement.style;
    rootStyle.setProperty('--sidebar-w', `${lp.sidebarWidth}px`);
    rootStyle.setProperty('--right-panel-w', `${lp.rightPanelWidth}px`);
    rootStyle.setProperty('--fs-left-w', `${lp.fsLeftWidth}px`);
    rootStyle.setProperty('--lyric-font-size', `${lp.lyricsFontSize}px`);
    rootStyle.setProperty('--lyric-active-size', `${lp.lyricsFontSize + 3}px`);
    rootStyle.setProperty('--ui-font-size', `${(14 * lp.uiScale) / 100}px`);

    const cardMinMap = { small: 136, medium: 168, large: 212 };
    rootStyle.setProperty('--card-min', `${cardMinMap[lp.cardSize] || 168}px`);

    const appEl = document.getElementById('app');
    appEl.classList.toggle('sidebar-collapsed', Boolean(lp.sidebarCollapsed));

    document.body.classList.remove('density-compact', 'density-normal', 'density-spacious');
    document.body.classList.add(`density-${lp.density || 'normal'}`);
  }

  let searchTimer = null;
  let artistSearchTimer = null;
  let downloadPollTimer = null;
  let googleLoginPollTimer = null;
  let recordedPlayVideoId = '';

  // ---- Utilities ----
  function esc(str) {
    return String(str ?? '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  function thumbUrl(songOrUrl, size = 240) {
    if (!songOrUrl) return '';
    if (typeof songOrUrl === 'string') {
      return songOrUrl.replace(/=w\d+-h\d+[^\s"']*/g, `=w${size}-h${size}-l90-rj`);
    }
    const raw = (songOrUrl.thumbnailUrl || '').trim();
    if (!raw && songOrUrl.videoId) {
      return size <= 240
        ? `https://i.ytimg.com/vi/${songOrUrl.videoId}/mqdefault.jpg`
        : `https://i.ytimg.com/vi/${songOrUrl.videoId}/hqdefault.jpg`;
    }
    return raw.replace(/=w\d+-h\d+[^\s"']*/g, `=w${size}-h${size}-l90-rj`);
  }

  function formatTime(sec) {
    if (!Number.isFinite(sec) || sec < 0) return '0:00';
    const s = Math.floor(sec);
    const m = Math.floor(s / 60);
    const r = s % 60;
    return `${m}:${r < 10 ? '0' : ''}${r}`;
  }

  function formatBytes(bytes) {
    if (!bytes || bytes <= 0) return '0 MB';
    const mb = bytes / (1024 * 1024);
    return mb >= 1024 ? `${(mb / 1024).toFixed(2)} GB` : `${mb.toFixed(1)} MB`;
  }

  function resolveArtists(song) {
    if (Array.isArray(song?.artists) && song.artists.length > 0) {
      return song.artists.filter(a => a.name && a.name.toLowerCase() !== 'unknown artist');
    }
    const raw = (song?.artist || '').trim();
    if (!raw || raw.toLowerCase() === 'unknown artist') return [];
    const parts = raw.split(/\s*(?:,|;|\s+&\s+|\s+feat\.?\s+|\s+ft\.?\s+|\s+featuring\s+|\s+[x×]\s+)\s*/i)
      .map(s => s.trim())
      .filter(s => s && s.toLowerCase() !== 'unknown artist');
    return parts.map((name, idx) => ({ name, browseId: idx === 0 ? song.artistBrowseId : null }));
  }

  function showToast(msg) {
    const host = document.getElementById('toastHost');
    const el = document.createElement('div');
    el.className = 'toast';
    el.textContent = msg;
    host.appendChild(el);
    setTimeout(() => { el.remove(); }, 3200);
  }

  async function api(path, options = {}) {
    const res = await fetch(path, {
      headers: { 'Content-Type': 'application/json', ...(options.headers || {}) },
      ...options
    });
    const text = await res.text();
    let data = null;
    try { data = text ? JSON.parse(text) : null; } catch { data = text; }
    if (!res.ok) {
      const errMsg = data?.message || `HTTP ${res.status}`;
      const err = new Error(errMsg);
      err.status = res.status;
      throw err;
    }
    return data;
  }

  // ---- SSE Connection (keeps portable lifecycle synced with open window) ----
  function connectSse() {
    try {
      const ev = new EventSource('/api/events');
      ev.onerror = () => {
        // Reconnect automatically while backend stays alive
      };
    } catch { /* ignore */ }
  }

  // ---- Initial Data Load ----
  async function loadInitialData() {
    await Promise.all([
      refreshLibraryState(),
      refreshSettings(),
      refreshAccount(),
      loadLyricsPrefs()
    ]);
    loadQuickPicks();
  }

  async function refreshLibraryState() {
    const [history, liked, playlists, offline, localArtists] = await Promise.all([
      api('/api/history').catch(() => []),
      api('/api/liked').catch(() => []),
      api('/api/playlists').catch(() => []),
      api('/api/offline/songs').catch(() => []),
      api('/api/artists/local').catch(() => ({ frequent: [], liked: [] }))
    ]);
    state.history = history || [];
    state.likedSongs = liked || [];
    state.likedIds = new Set(state.likedSongs.map(s => s.videoId));
    state.playlists = playlists || [];
    state.offlineSongs = offline || [];
    state.offlineIds = new Set(state.offlineSongs.map(s => s.videoId));
    state.localArtists = localArtists || { frequent: [], liked: [] };

    const offlinePill = document.getElementById('offlineCountPill');
    if (state.offlineSongs.length > 0) {
      offlinePill.textContent = String(state.offlineSongs.length);
      offlinePill.classList.remove('hidden');
    } else {
      offlinePill.classList.add('hidden');
    }

    renderSidebarPlaylists();
    updatePlayerBarMeta();
    if (state.activeTab === 'home' || state.activeTab === 'liked' || state.activeTab === 'playlists' || state.activeTab === 'offline' || state.activeTab === 'artists' || state.activeTab === 'playlistDetail') {
      renderMain();
    }
  }

  async function loadQuickPicks() {
    state.isLoadingQuickPicks = true;
    renderMain();
    try {
      state.quickPicks = await api('/api/home/quick-picks');
    } catch {
      state.quickPicks = [];
    } finally {
      state.isLoadingQuickPicks = false;
      if (state.activeTab === 'home') renderMain();
    }
  }

  async function refreshSettings() {
    try {
      state.settings = await api('/api/settings');
    } catch { /* ignore */ }
  }

  async function refreshAccount() {
    try {
      const acc = await api('/api/account');
      state.account = { ...state.account, ...acc };
      updateSidebarAccount();
      if (acc.isLoggedIn) await syncAccount(true);
    } catch { /* ignore */ }
  }

  async function syncAccount(silent = false) {
    try {
      const res = await api('/api/account/sync', { method: 'POST', body: '{}' });
      state.account = res;
      updateSidebarAccount();
      if (!silent && res.statusMessage) showToast(res.statusMessage);
      renderMain();
      if (isSettingsModalVisible()) openSettingsModal();
    } catch (e) {
      if (!silent) showToast(`Gagal sinkronisasi: ${e.message}`);
    }
  }

  async function loadLyricsPrefs() {
    try {
      state.lyricsPrefs = await api('/api/lyrics/prefs');
    } catch { /* ignore */ }
  }

  function updateSidebarAccount() {
    const nameEl = document.getElementById('sidebarAccountName');
    const subEl = document.getElementById('sidebarAccountSub');
    const avEl = document.getElementById('sidebarAvatar');
    if (state.account.isLoggedIn) {
      const acc = state.account.account || {};
      nameEl.textContent = acc.name || 'Akun YouTube Music';
      subEl.textContent = acc.handle || acc.email || 'Tersambung';
      if (acc.avatarUrl) {
        avEl.innerHTML = `<img src="${esc(acc.avatarUrl)}" alt="Avatar" referrerpolicy="no-referrer" />`;
      } else {
        avEl.textContent = (acc.name || 'Y').charAt(0).toUpperCase();
      }
    } else {
      nameEl.textContent = 'Mode Tamu';
      subEl.textContent = 'Akun & Pengaturan';
      avEl.textContent = 'F';
    }
  }

  function renderSidebarPlaylists() {
    const host = document.getElementById('sidebarPlaylistList');
    if (!state.playlists.length) {
      host.innerHTML = '<div class="muted" style="font-size:12px;padding:6px 10px;">Belum ada playlist</div>';
      return;
    }
    host.innerHTML = state.playlists.map(pl => {
      const active = state.activeTab === 'playlistDetail' && state.activePlaylistId === pl.id;
      return `<button class="sidebar-pl-item ${active ? 'active' : ''}" data-open-pl="${pl.id}">${esc(pl.name)} <span class="muted">(${pl.songs.length})</span></button>`;
    }).join('');
    host.querySelectorAll('[data-open-pl]').forEach(btn => {
      btn.addEventListener('click', () => {
        state.activePlaylistId = Number(btn.getAttribute('data-open-pl'));
        setActiveTab('playlistDetail');
      });
    });
  }

  // ---- Navigation ----
  function setActiveTab(tab) {
    state.activeTab = tab;
    state.activeAlbumView = null;
    document.querySelectorAll('.nav-item').forEach(btn => {
      btn.classList.toggle('active', btn.getAttribute('data-tab') === tab);
    });
    renderSidebarPlaylists();
    renderMain();
  }

  document.querySelectorAll('.nav-item').forEach(btn => {
    btn.addEventListener('click', () => {
      setActiveTab(btn.getAttribute('data-tab'));
    });
  });

  document.getElementById('brandHomeBtn').addEventListener('click', () => {
    state.searchQuery = '';
    document.getElementById('globalSearchInput').value = '';
    document.getElementById('clearSearchBtn').classList.add('hidden');
    setActiveTab('home');
  });

  // ---- Search ----
  const searchInput = document.getElementById('globalSearchInput');
  const clearSearchBtn = document.getElementById('clearSearchBtn');
  searchInput.addEventListener('input', () => {
    const q = searchInput.value;
    state.searchQuery = q;
    clearSearchBtn.classList.toggle('hidden', !q.trim());
    if (state.activeTab !== 'home') setActiveTab('home');
    clearTimeout(searchTimer);
    if (!q.trim()) {
      state.searchSongs = [];
      state.isSearchingSongs = false;
      renderMain();
      return;
    }
    state.isSearchingSongs = true;
    renderMain();
    searchTimer = setTimeout(async () => {
      try {
        state.searchSongs = await api(`/api/search/songs?q=${encodeURIComponent(q.trim())}`);
      } catch {
        state.searchSongs = [];
      } finally {
        state.isSearchingSongs = false;
        if (state.activeTab === 'home') renderMain();
      }
    }, 350);
  });

  clearSearchBtn.addEventListener('click', () => {
    searchInput.value = '';
    state.searchQuery = '';
    state.searchSongs = [];
    clearSearchBtn.classList.add('hidden');
    renderMain();
  });

  // ---- Playback & Queue Engine ----
  function currentSong() {
    if (state.currentIndex < 0 || state.currentIndex >= state.queue.length) return null;
    return state.queue[state.currentIndex];
  }

  async function playSong(song, queueList = null, mode = 'NON_PLAYLIST_RADIO') {
    if (!song || !song.videoId) return;
    const baseList = queueList && queueList.length ? queueList : [song];
    const startIdx = baseList.findIndex(s => s.videoId === song.videoId);
    state.queue = baseList.map(s => ({ ...s }));
    state.currentIndex = startIdx >= 0 ? startIdx : 0;
    state.queueMode = mode;
    state.radioSessionId = 0;

    loadAndPlayCurrent();

    if (mode === 'NON_PLAYLIST_RADIO') {
      startRadioSession(song);
    }
  }

  async function startRadioSession(seedSong) {
    state.isFetchingRadio = true;
    try {
      const res = await api('/api/radio/start', {
        method: 'POST',
        body: JSON.stringify({
          mode: 'NON_PLAYLIST_RADIO',
          seedSong,
          existingQueue: state.queue
        })
      });
      if (currentSong()?.videoId !== seedSong.videoId && !state.queue.some(s => s.videoId === seedSong.videoId)) return;
      state.radioSessionId = res.sessionId;
      appendRadioItems(res.songs || []);
    } catch { /* ignore */ } finally {
      state.isFetchingRadio = false;
      renderRightPanel();
    }
  }

  async function maybeFetchMoreRadio() {
    if (state.queueMode !== 'NON_PLAYLIST_RADIO' || !state.radioSessionId || state.isFetchingRadio) return;
    const remaining = state.queue.length - 1 - state.currentIndex;
    if (remaining > 4) return;
    const sid = state.radioSessionId;
    state.isFetchingRadio = true;
    try {
      const res = await api('/api/radio/more', {
        method: 'POST',
        body: JSON.stringify({ sessionId: sid, existingQueue: state.queue })
      });
      if (state.radioSessionId !== sid) return;
      appendRadioItems(res.songs || []);
    } catch { /* ignore */ } finally {
      state.isFetchingRadio = false;
      renderRightPanel();
    }
  }

  function appendRadioItems(items) {
    if (!items.length) return;
    const existingIds = new Set(state.queue.map(s => s.videoId));
    const filtered = items.filter(s => s.videoId && !existingIds.has(s.videoId)).map(s => ({ ...s, isAutoRadio: true }));
    if (!filtered.length) return;
    state.queue.push(...filtered);
    preloadUpcomingTrack();
    renderRightPanel();
  }

  function findManualInsertIndex() {
    for (let i = state.currentIndex + 1; i < state.queue.length; i++) {
      if (state.queue[i].isAutoRadio) return i;
    }
    return state.queue.length;
  }

  function enqueueManual(song) {
    if (!song?.videoId) return;
    if (state.queue.length === 0) {
      playSong(song, [song], 'NON_PLAYLIST_RADIO');
      return;
    }
    const existingIdx = state.queue.findIndex(s => s.videoId === song.videoId);
    if (existingIdx !== -1 && existingIdx > state.currentIndex) {
      showToast(`"${song.title}" sudah ada di antrean`);
      return;
    }
    const insertIdx = findManualInsertIndex();
    state.queue.splice(insertIdx, 0, { ...song, isAutoRadio: false });
    showToast(`Ditambahkan ke antrean: ${song.title}`);
    preloadUpcomingTrack();
    renderRightPanel();
  }

  function loadAndPlayCurrent() {
    const song = currentSong();
    if (!song) return;
    state.streamAttempt = 0;
    state.isBuffering = true;
    recordedPlayVideoId = '';
    updatePlayerBarMeta();
    updateStatusBadge('Memuat...');

    audio.src = `/api/stream/${encodeURIComponent(song.videoId)}`;
    audio.volume = state.muted ? 0 : state.volume;
    audio.play().catch(() => { /* wait for user/retry */ });

    updateMediaSession(song);
    fetchLyricsForSong(song, false);
    preloadUpcomingTrack();
    maybeFetchMoreRadio();
    renderMain();
    renderRightPanel();
    if (state.fullscreenOpen) renderFullscreen();
  }

  function preloadUpcomingTrack() {
    const nextIdx = computeNextIndex(true);
    if (nextIdx >= 0 && nextIdx < state.queue.length) {
      const next = state.queue[nextIdx];
      if (next?.videoId) {
        fetch(`/api/preload/${encodeURIComponent(next.videoId)}`, { method: 'POST' }).catch(() => {});
      }
    }
  }

  function computeNextIndex(peekOnly = false) {
    if (!state.queue.length) return -1;
    if (state.repeatMode === 'ONE' && !peekOnly) return state.currentIndex;
    if (state.shuffle && state.queue.length > 1) {
      let rand = Math.floor(Math.random() * state.queue.length);
      if (rand === state.currentIndex) rand = (rand + 1) % state.queue.length;
      return rand;
    }
    if (state.currentIndex + 1 < state.queue.length) return state.currentIndex + 1;
    if (state.repeatMode === 'ALL') return 0;
    return -1;
  }

  function playNext(fromEnded = false) {
    if (fromEnded && state.repeatMode === 'ONE') {
      audio.currentTime = 0;
      audio.play().catch(() => {});
      return;
    }
    const nextIdx = computeNextIndex(true);
    if (nextIdx >= 0) {
      state.currentIndex = nextIdx;
      loadAndPlayCurrent();
    } else {
      state.isPlaying = false;
      updatePlayPauseUi();
    }
  }

  function playPrev() {
    if (!state.queue.length) return;
    if (audio.currentTime > 3) {
      audio.currentTime = 0;
      return;
    }
    if (state.currentIndex > 0) {
      state.currentIndex--;
    } else if (state.repeatMode === 'ALL') {
      state.currentIndex = state.queue.length - 1;
    } else {
      audio.currentTime = 0;
      return;
    }
    loadAndPlayCurrent();
  }

  // Audio events
  audio.addEventListener('playing', () => {
    state.isPlaying = true;
    state.isBuffering = false;
    updateStatusBadge('');
    updatePlayPauseUi();
    const song = currentSong();
    if (song && recordedPlayVideoId !== song.videoId) {
      recordedPlayVideoId = song.videoId;
      api('/api/songs/record-play', { method: 'POST', body: JSON.stringify(song) })
        .then(() => refreshLibraryState())
        .catch(() => {});
    }
  });

  audio.addEventListener('pause', () => {
    state.isPlaying = false;
    updatePlayPauseUi();
  });

  audio.addEventListener('waiting', () => {
    state.isBuffering = true;
    updateStatusBadge('Buffering...');
  });

  audio.addEventListener('canplay', () => {
    state.isBuffering = false;
    updateStatusBadge('');
  });

  audio.addEventListener('ended', () => {
    playNext(true);
  });

  audio.addEventListener('error', () => {
    const song = currentSong();
    if (!song) return;
    if (state.streamAttempt < 2) {
      state.streamAttempt++;
      updateStatusBadge(`Coba ulang (${state.streamAttempt})...`);
      setTimeout(() => {
        if (currentSong()?.videoId === song.videoId) {
          audio.src = `/api/stream/${encodeURIComponent(song.videoId)}?r=${state.streamAttempt}`;
          audio.play().catch(() => {});
        }
      }, 650);
    } else {
      state.isBuffering = false;
      updateStatusBadge('Gagal memuat');
      showToast(`Gagal memutar "${song.title}"`);
    }
  });

  audio.addEventListener('timeupdate', () => {
    if (state.seeking) return;
    const cur = audio.currentTime || 0;
    const dur = Number.isFinite(audio.duration) && audio.duration > 0 ? audio.duration : (currentSong()?.durationSeconds || 0);
    document.getElementById('currentTimeText').textContent = formatTime(cur);
    document.getElementById('durationTimeText').textContent = formatTime(dur);
    const slider = document.getElementById('seekSlider');
    slider.value = dur > 0 ? String(Math.round((cur / dur) * 1000)) : '0';
  });

  // Periodic lyric sync tick (150ms)
  setInterval(updateActiveLyricLine, 150);

  // Controls binding
  const seekSlider = document.getElementById('seekSlider');
  seekSlider.addEventListener('input', () => { state.seeking = true; });
  seekSlider.addEventListener('change', () => {
    state.seeking = false;
    const dur = Number.isFinite(audio.duration) && audio.duration > 0 ? audio.duration : (currentSong()?.durationSeconds || 0);
    if (dur > 0) {
      audio.currentTime = (Number(seekSlider.value) / 1000) * dur;
    }
  });

  const volumeSlider = document.getElementById('volumeSlider');
  volumeSlider.value = String(Math.round(state.volume * 100));
  audio.volume = state.volume;
  volumeSlider.addEventListener('input', () => {
    state.volume = Number(volumeSlider.value) / 100;
    state.muted = state.volume === 0;
    audio.volume = state.volume;
    localStorage.setItem('fm_volume', String(state.volume));
    updateMuteUi();
  });

  document.getElementById('muteBtn').addEventListener('click', () => {
    state.muted = !state.muted;
    audio.volume = state.muted ? 0 : state.volume;
    updateMuteUi();
  });

  document.getElementById('playPauseBtn').addEventListener('click', togglePlayPause);
  document.getElementById('nextBtn').addEventListener('click', () => playNext(false));
  document.getElementById('prevBtn').addEventListener('click', playPrev);
  document.getElementById('shuffleBtn').addEventListener('click', () => {
    state.shuffle = !state.shuffle;
    document.getElementById('shuffleBtn').classList.toggle('active', state.shuffle);
    preloadUpcomingTrack();
  });
  document.getElementById('repeatBtn').addEventListener('click', () => {
    const order = ['OFF', 'ALL', 'ONE'];
    state.repeatMode = order[(order.indexOf(state.repeatMode) + 1) % order.length];
    const btn = document.getElementById('repeatBtn');
    btn.classList.toggle('active', state.repeatMode !== 'OFF');
    btn.title = state.repeatMode === 'OFF' ? 'Ulangi: Mati' : (state.repeatMode === 'ALL' ? 'Ulangi: Semua' : 'Ulangi: Satu Lagu');
    btn.innerHTML = state.repeatMode === 'ONE'
      ? '<svg viewBox="0 0 24 24" class="icon"><path d="M7 7h10v3l4-4-4-4v3H5v6h2V7zm10 10H7v-3l-4 4 4 4v-3h12v-6h-2v4zm-4-2V9h-1l-2 1v1h1.5v4H13z"/></svg>'
      : '<svg viewBox="0 0 24 24" class="icon"><path d="M7 7h10v3l4-4-4-4v3H5v6h2V7zm10 10H7v-3l-4 4 4 4v-3h12v-6h-2v4z"/></svg>';
  });

  function togglePlayPause() {
    if (!currentSong()) return;
    if (audio.paused) audio.play().catch(() => {});
    else audio.pause();
  }

  function updatePlayPauseUi() {
    document.getElementById('playPauseIcon').innerHTML = state.isPlaying
      ? '<path d="M6 19h4V5H6v14zm8-14v14h4V5h-4z"/>'
      : '<path d="M8 5v14l11-7z"/>';
  }

  function updateMuteUi() {
    document.getElementById('muteBtn').classList.toggle('active', state.muted);
  }

  function updateStatusBadge(text) {
    const pill = document.getElementById('playerStatusPill');
    if (text) {
      pill.textContent = text;
      pill.classList.remove('hidden');
    } else {
      pill.classList.add('hidden');
    }
  }

  function updatePlayerBarMeta() {
    const song = currentSong();
    const art = document.getElementById('playerArt');
    const ph = document.getElementById('playerArtPlaceholder');
    const titleEl = document.getElementById('playerTitle');
    const artistEl = document.getElementById('playerArtist');
    const likeBtn = document.getElementById('playerLikeBtn');
    const dlBtn = document.getElementById('playerDownloadBtn');
    const plBtn = document.getElementById('playerAddPlaylistBtn');

    if (!song) {
      art.classList.add('hidden');
      ph.classList.remove('hidden');
      titleEl.textContent = 'Belum ada lagu diputar';
      artistEl.textContent = 'Pilih lagu untuk mulai mendengarkan';
      likeBtn.disabled = true;
      dlBtn.disabled = true;
      plBtn.disabled = true;
      return;
    }

    const imgUrl = thumbUrl(song, 120);
    if (imgUrl) {
      art.src = imgUrl;
      art.classList.remove('hidden');
      ph.classList.add('hidden');
    } else {
      art.classList.add('hidden');
      ph.classList.remove('hidden');
    }
    titleEl.textContent = song.title;
    artistEl.innerHTML = renderArtistLinksHtml(song);
    bindArtistLinks(artistEl, song);

    likeBtn.disabled = false;
    dlBtn.disabled = false;
    plBtn.disabled = false;
    likeBtn.classList.toggle('active', state.likedIds.has(song.videoId));
    dlBtn.classList.toggle('active', state.offlineIds.has(song.videoId));
    dlBtn.title = state.offlineIds.has(song.videoId) ? 'Tersedia Offline' : 'Unduh untuk Offline';
  }

  function updateMediaSession(song) {
    if (!('mediaSession' in navigator)) return;
    try {
      navigator.mediaSession.metadata = new MediaMetadata({
        title: song.title,
        artist: song.artist,
        album: song.album || 'ZukaTune',
        artwork: [{ src: thumbUrl(song, 512), sizes: '512x512', type: 'image/jpeg' }]
      });
      navigator.mediaSession.setActionHandler('play', () => audio.play().catch(() => {}));
      navigator.mediaSession.setActionHandler('pause', () => audio.pause());
      navigator.mediaSession.setActionHandler('previoustrack', playPrev);
      navigator.mediaSession.setActionHandler('nexttrack', () => playNext(false));
      navigator.mediaSession.setActionHandler('seekto', d => {
        if (d.seekTime != null && Number.isFinite(d.seekTime)) audio.currentTime = d.seekTime;
      });
    } catch { /* ignore */ }
  }

  document.getElementById('playerLikeBtn').addEventListener('click', () => {
    const s = currentSong();
    if (s) toggleLikeSong(s);
  });
  document.getElementById('playerDownloadBtn').addEventListener('click', () => {
    const s = currentSong();
    if (s) enqueueDownloads([s]);
  });
  document.getElementById('playerAddPlaylistBtn').addEventListener('click', () => {
    const s = currentSong();
    if (s) openAddToPlaylistModal(s);
  });
  document.getElementById('playerTitle').addEventListener('click', () => {
    if (currentSong()) toggleFullscreen(true);
  });
  document.getElementById('playerArtWrap').addEventListener('click', () => {
    if (currentSong()) toggleFullscreen(true);
  });
  document.getElementById('fullscreenBtn').addEventListener('click', () => toggleFullscreen());
  document.getElementById('closeFullscreenBtn').addEventListener('click', () => toggleFullscreen(false));

  // ---- Artist Navigation ----
  function renderArtistLinksHtml(song) {
    const list = resolveArtists(song);
    if (!list.length) return esc(song.artist || 'Artis');
    return list.map((a, idx) => {
      const sep = idx > 0 ? ', ' : '';
      return `${sep}<span class="clickable" data-artist-name="${esc(a.name)}" data-artist-browse="${esc(a.browseId || '')}">${esc(a.name)}</span>`;
    }).join('');
  }

  function bindArtistLinks(rootEl, song) {
    rootEl.querySelectorAll('[data-artist-name]').forEach(el => {
      el.addEventListener('click', e => {
        e.stopPropagation();
        const name = el.getAttribute('data-artist-name');
        const browseId = el.getAttribute('data-artist-browse') || null;
        openArtistProfile(browseId, name);
      });
    });
  }

  async function openArtistProfile(browseId, name) {
    state.activeTab = 'artistPage';
    state.activeArtistSubTab = 'songs';
    state.activeAlbumView = null;
    state.activeArtistPage = { loading: true, name: name || 'Memuat Artis...' };
    renderMain();
    try {
      const qs = new URLSearchParams();
      if (browseId) qs.set('browseId', browseId);
      if (name) qs.set('name', name);
      const page = await api(`/api/artist?${qs.toString()}`);
      state.activeArtistPage = { loading: false, page };
    } catch (e) {
      state.activeArtistPage = { loading: false, error: e.message };
    }
    if (state.activeTab === 'artistPage') renderMain();
  }

  // ---- Likes, Playlists, Downloads ----
  async function toggleLikeSong(song) {
    try {
      const res = await api('/api/liked/toggle', { method: 'POST', body: JSON.stringify({ song }) });
      if (res.isLiked) state.likedIds.add(song.videoId);
      else state.likedIds.delete(song.videoId);
      showToast(res.isLiked ? `Disukai: ${song.title}` : `Dihapus dari favorit: ${song.title}`);
      await refreshLibraryState();
      if (state.fullscreenOpen) renderFullscreen();
    } catch (e) {
      showToast(`Gagal: ${e.message}`);
    }
  }

  async function enqueueDownloads(songs) {
    if (!songs || !songs.length) return;
    try {
      const st = await api('/api/downloads/enqueue', { method: 'POST', body: JSON.stringify({ songs }) });
      state.downloadStatus = st;
      renderDownloadBanner();
      startDownloadPolling();
      showToast(`Menambahkan ${songs.length} lagu ke antrean unduhan`);
    } catch (e) {
      showToast(`Gagal mengunduh: ${e.message}`);
    }
  }

  function startDownloadPolling() {
    if (downloadPollTimer) return;
    downloadPollTimer = setInterval(async () => {
      try {
        const st = await api('/api/downloads/status');
        state.downloadStatus = st;
        renderDownloadBanner();
        if (st.finished) {
          clearInterval(downloadPollTimer);
          downloadPollTimer = null;
          refreshLibraryState();
          refreshSettings();
        }
      } catch {
        clearInterval(downloadPollTimer);
        downloadPollTimer = null;
      }
    }, 900);
  }

  function renderDownloadBanner() {
    const banner = document.getElementById('downloadBanner');
    const textEl = document.getElementById('downloadBannerText');
    const fillEl = document.getElementById('downloadProgressFill');
    const btnEl = document.getElementById('downloadActionBtn');
    const st = state.downloadStatus;

    if (!st || st.total <= 0) {
      banner.classList.add('hidden');
      return;
    }
    banner.classList.remove('hidden');
    const pct = Math.min(100, Math.round(((st.done + st.failed) / st.total) * 100));
    fillEl.style.width = `${pct}%`;

    if (st.finished) {
      textEl.textContent = `Unduhan selesai (${st.done}/${st.total}${st.failed ? `, gagal ${st.failed}` : ''})`;
      btnEl.textContent = 'Tutup';
    } else {
      textEl.textContent = `Mengunduh (${st.done + 1}/${st.total}): ${st.currentTitle || '...'}`;
      btnEl.textContent = 'Batal';
    }
  }

  document.getElementById('downloadActionBtn').addEventListener('click', async () => {
    const endpoint = state.downloadStatus.finished ? '/api/downloads/dismiss' : '/api/downloads/cancel';
    state.downloadStatus = await api(endpoint, { method: 'POST', body: '{}' }).catch(() => ({ total: 0, finished: true }));
    renderDownloadBanner();
    refreshLibraryState();
  });

  // ---- Lyrics Engine ----
  async function fetchLyricsForSong(song, forceRefresh = false) {
    if (!song?.videoId) return;
    state.lyricsState = { status: 'loading', videoId: song.videoId, data: null, error: '' };
    state.lyricsEnhancement = null;
    state.activeLyricIdx = -2;
    renderRightPanel();
    if (state.fullscreenOpen) renderFullscreenLyrics();

    try {
      const qs = new URLSearchParams({
        title: song.title || '',
        artist: song.artist || '',
        album: song.album || '',
        duration: String(song.durationSeconds || 0),
        forceRefresh: String(forceRefresh)
      });
      const res = await api(`/api/lyrics/${encodeURIComponent(song.videoId)}?${qs.toString()}`);
      if (currentSong()?.videoId !== song.videoId) return;
      state.lyricsState = { status: 'loaded', videoId: song.videoId, data: res, error: '' };
      renderRightPanel();
      if (state.fullscreenOpen) renderFullscreenLyrics();

      // Enhance asynchronously (Japanese Furigana/Romaji + Indonesian translation)
      const enh = await api('/api/lyrics/enhance', {
        method: 'POST',
        body: JSON.stringify({ song, lyrics: res })
      });
      if (currentSong()?.videoId !== song.videoId) return;
      state.lyricsEnhancement = enh;
      renderRightPanel();
      if (state.fullscreenOpen) renderFullscreenLyrics();
    } catch {
      if (currentSong()?.videoId !== song.videoId) return;
      state.lyricsState = { status: 'not_found', videoId: song.videoId, data: null, error: 'Lirik tidak ditemukan' };
      renderRightPanel();
      if (state.fullscreenOpen) renderFullscreenLyrics();
    }
  }

  async function adjustLyricsOffset(deltaMs, reset = false) {
    const lyr = state.lyricsState.data;
    if (!lyr) return;
    const nextOffset = reset ? 0 : Math.max(-10000, Math.min(10000, (lyr.offsetMs || 0) + deltaMs));
    try {
      const res = await api('/api/lyrics/offset', {
        method: 'POST',
        body: JSON.stringify({ videoId: lyr.videoId, offsetMs: nextOffset })
      });
      state.lyricsState.data.offsetMs = res.offsetMs;
      state.activeLyricIdx = -2;
      renderRightPanel();
      if (state.fullscreenOpen) renderFullscreenLyrics();
    } catch { /* ignore */ }
  }

  async function updateLyricsDisplayPrefs(patch) {
    const next = { ...state.lyricsPrefs, ...patch };
    try {
      state.lyricsPrefs = await api('/api/lyrics/prefs', {
        method: 'POST',
        body: JSON.stringify(next)
      });
      const song = currentSong();
      const lyr = state.lyricsState.data;
      if (song && lyr) {
        state.lyricsEnhancement = await api('/api/lyrics/enhance', {
          method: 'POST',
          body: JSON.stringify({ song, lyrics: lyr })
        });
      }
      renderRightPanel();
      if (state.fullscreenOpen) renderFullscreenLyrics();
    } catch (e) {
      showToast(`Gagal mengubah preferensi lirik: ${e.message}`);
    }
  }

  function findActiveLineIndex(lines, effectiveMs) {
    if (!lines || !lines.length || effectiveMs < lines[0].timestampMs) return -1;
    let lo = 0, hi = lines.length - 1, ans = -1;
    while (lo <= hi) {
      const mid = (lo + hi) >>> 1;
      if (lines[mid].timestampMs <= effectiveMs) {
        ans = mid;
        lo = mid + 1;
      } else {
        hi = mid - 1;
      }
    }
    return ans;
  }

  function updateActiveLyricLine() {
    const lyr = state.lyricsState.data;
    if (!lyr || !lyr.isSynced || !lyr.syncedLines?.length) return;
    const posMs = (audio.currentTime || 0) * 1000 + (lyr.offsetMs || 0);
    const nextIdx = findActiveLineIndex(lyr.syncedLines, Math.max(0, posMs));
    if (nextIdx === state.activeLyricIdx) return;
    state.activeLyricIdx = nextIdx;

    document.querySelectorAll('.lyric-line').forEach(el => {
      const idx = Number(el.getAttribute('data-lyric-idx'));
      const isAct = idx === nextIdx;
      el.classList.toggle('active', isAct);
      if (isAct && (state.rightPanelOpen && state.rightPanelTab === 'lyrics' || state.fullscreenOpen)) {
        el.scrollIntoView({ behavior: 'smooth', block: 'center' });
      }
    });
  }

  // ---- Right Panel (Lyrics & Queue) ----
  function toggleRightPanel(tab = null) {
    if (tab) {
      if (state.rightPanelOpen && state.rightPanelTab === tab) {
        state.rightPanelOpen = false;
      } else {
        state.rightPanelOpen = true;
        state.rightPanelTab = tab;
      }
    } else {
      state.rightPanelOpen = !state.rightPanelOpen;
    }
    rightPanel.classList.toggle('hidden', !state.rightPanelOpen);
    document.getElementById('rightPanelResizer').classList.toggle('hidden', !state.rightPanelOpen);
    document.getElementById('toggleLyricsPanelBtn').classList.toggle('active', state.rightPanelOpen && state.rightPanelTab === 'lyrics');
    document.getElementById('toggleQueuePanelBtn').classList.toggle('active', state.rightPanelOpen && state.rightPanelTab === 'queue');
    document.getElementById('panelTabLyrics').classList.toggle('active', state.rightPanelTab === 'lyrics');
    document.getElementById('panelTabQueue').classList.toggle('active', state.rightPanelTab === 'queue');
    renderRightPanel();
  }

  document.getElementById('toggleLyricsPanelBtn').addEventListener('click', () => toggleRightPanel('lyrics'));
  document.getElementById('toggleQueuePanelBtn').addEventListener('click', () => toggleRightPanel('queue'));
  document.getElementById('panelTabLyrics').addEventListener('click', () => {
    state.rightPanelTab = 'lyrics';
    state.rightPanelOpen = true;
    rightPanel.classList.remove('hidden');
    document.getElementById('rightPanelResizer').classList.remove('hidden');
    document.getElementById('panelTabLyrics').classList.add('active');
    document.getElementById('panelTabQueue').classList.remove('active');
    document.getElementById('toggleLyricsPanelBtn').classList.add('active');
    document.getElementById('toggleQueuePanelBtn').classList.remove('active');
    renderRightPanel();
  });
  document.getElementById('panelTabQueue').addEventListener('click', () => {
    state.rightPanelOpen = true;
    state.rightPanelTab = 'queue';
    rightPanel.classList.remove('hidden');
    document.getElementById('rightPanelResizer').classList.remove('hidden');
    document.getElementById('panelTabQueue').classList.add('active');
    document.getElementById('panelTabLyrics').classList.remove('active');
    document.getElementById('toggleQueuePanelBtn').classList.add('active');
    document.getElementById('toggleLyricsPanelBtn').classList.remove('active');
    renderRightPanel();
  });
  document.getElementById('closeRightPanelBtn').addEventListener('click', () => {
    state.rightPanelOpen = false;
    rightPanel.classList.add('hidden');
    document.getElementById('rightPanelResizer').classList.add('hidden');
    document.getElementById('toggleLyricsPanelBtn').classList.remove('active');
    document.getElementById('toggleQueuePanelBtn').classList.remove('active');
  });

  function renderRightPanel() {
    if (!state.rightPanelOpen) return;
    if (state.rightPanelTab === 'lyrics') {
      renderLyricsHtmlInto(rightPanelBody);
    } else {
      renderQueueInto(rightPanelBody);
    }
  }

  function renderLyricsHtmlInto(container) {
    const song = currentSong();
    if (!song) {
      container.innerHTML = '<div class="empty-state">Putar lagu untuk menampilkan lirik.</div>';
      return;
    }
    const ls = state.lyricsState;
    if (ls.status === 'loading') {
      container.innerHTML = '<div class="empty-state">Mencari lirik sinkron...</div>';
      return;
    }
    if (ls.status === 'not_found' || !ls.data) {
      container.innerHTML = `
        <div class="empty-state">
          <div style="margin-bottom:12px;">Lirik tidak ditemukan untuk <b>${esc(song.title)}</b>.</div>
          <div style="display:flex;gap:8px;justify-content:center;">
            <button class="btn-secondary" data-lyr-manual>Cari Manual</button>
            <button class="btn-ghost" data-lyr-refresh>Coba Lagi</button>
          </div>
        </div>`;
      container.querySelector('[data-lyr-manual]')?.addEventListener('click', () => openManualLyricsModal(song));
      container.querySelector('[data-lyr-refresh]')?.addEventListener('click', () => fetchLyricsForSong(song, true));
      return;
    }

    const lyr = ls.data;
    const enh = state.lyricsEnhancement;
    const hasJp = Boolean(enh?.hasJapanese);
    const p = state.lyricsPrefs;
    const offsetSec = ((lyr.offsetMs || 0) / 1000).toFixed(1);

    const toolbar = `
      <div class="lyrics-toolbar">
        <span class="mini-pill">${esc(lyr.source)}</span>
        ${lyr.isSynced ? `
          <button class="mini-pill" data-off="-500">-0.5s</button>
          <button class="mini-pill" data-off-reset>Sync ${offsetSec}s</button>
          <button class="mini-pill" data-off="500">+0.5s</button>
        ` : ''}
        ${hasJp ? `
          <button class="mini-pill ${p.showFurigana ? 'active' : ''}" data-pref="showFurigana">Furigana</button>
          <button class="mini-pill ${p.showRomaji ? 'active' : ''}" data-pref="showRomaji">Romaji</button>
          <button class="mini-pill" data-cycle-romaji>Mode: ${esc(p.romajiMode)}</button>
        ` : ''}
        <button class="mini-pill ${p.showTranslationId ? 'active' : ''}" data-pref="showTranslationId">Terjemahan</button>
        <button class="mini-pill" data-lyr-font="-1" title="Perkecil Teks Lirik">A-</button>
        <button class="mini-pill" data-lyr-font="1" title="Perbesar Teks Lirik">A+</button>
        <button class="mini-pill" data-lyr-manual>Cari Manual</button>
        <button class="mini-pill" data-lyr-refresh>Muat Ulang</button>
      </div>
    `;

    let bodyHtml = '';
    const lines = enh?.lines?.length ? enh.lines : (
      lyr.isSynced && lyr.syncedLines?.length
        ? lyr.syncedLines.map(l => ({ timestampMs: l.timestampMs, originalText: l.text, rubySegments: [], romaji: null, translationId: null }))
        : lyr.plainText.split(/\r?\n/).filter(t => t.trim()).map(t => ({ timestampMs: 0, originalText: t, rubySegments: [], romaji: null, translationId: null }))
    );

    bodyHtml = lines.map((line, idx) => {
      const activeClass = lyr.isSynced && idx === state.activeLyricIdx ? 'active' : '';
      let mainTextHtml = '';
      if (hasJp && p.showFurigana && line.rubySegments?.length) {
        mainTextHtml = line.rubySegments.map(seg => {
          if (seg.isKanji && seg.readingHiragana) {
            return `<ruby class="kanji-editable" data-kanji="${esc(seg.surface)}" data-hira="${esc(seg.readingHiragana)}" data-rom="${esc(seg.romaji || '')}">${esc(seg.surface)}<rt>${esc(seg.readingHiragana)}</rt></ruby>`;
          }
          return esc(seg.surface);
        }).join('');
      } else {
        mainTextHtml = esc(line.originalText);
      }

      const romHtml = hasJp && p.showRomaji && line.romaji
        ? `<div class="lyric-romaji">${esc(line.romaji)}</div>` : '';
      const transHtml = p.showTranslationId && line.translationId
        ? `<div class="lyric-trans">${esc(line.translationId)}</div>` : '';

      return `<div class="lyric-line ${activeClass}" data-lyric-idx="${idx}" data-ts="${line.timestampMs}">
        <div class="lyric-main">${mainTextHtml}</div>${romHtml}${transHtml}
      </div>`;
    }).join('');

    container.innerHTML = `${toolbar}<div class="lyrics-scroll">${bodyHtml}</div>`;

    container.querySelectorAll('[data-off]').forEach(btn => {
      btn.addEventListener('click', () => adjustLyricsOffset(Number(btn.getAttribute('data-off')), false));
    });
    container.querySelector('[data-off-reset]')?.addEventListener('click', () => adjustLyricsOffset(0, true));
    container.querySelectorAll('[data-pref]').forEach(btn => {
      btn.addEventListener('click', () => {
        const key = btn.getAttribute('data-pref');
        updateLyricsDisplayPrefs({ [key]: !state.lyricsPrefs[key] });
      });
    });
    container.querySelector('[data-cycle-romaji]')?.addEventListener('click', () => {
      const order = ['DIGRAPH', 'MACRON', 'SIMPLE'];
      const next = order[(order.indexOf(state.lyricsPrefs.romajiMode) + 1) % order.length];
      updateLyricsDisplayPrefs({ romajiMode: next });
    });
    container.querySelector('[data-lyr-manual]')?.addEventListener('click', () => openManualLyricsModal(song));
    container.querySelector('[data-lyr-refresh]')?.addEventListener('click', () => fetchLyricsForSong(song, true));
    container.querySelectorAll('[data-lyr-font]').forEach(btn => {
      btn.addEventListener('click', () => {
        const delta = Number(btn.getAttribute('data-lyr-font'));
        state.layoutPrefs.lyricsFontSize = clamp(state.layoutPrefs.lyricsFontSize + delta, 13, 28);
        applyLayoutPrefs();
        saveLayoutPrefs();
      });
    });

    if (lyr.isSynced) {
      container.querySelectorAll('.lyric-line').forEach(el => {
        el.addEventListener('click', () => {
          const ts = Number(el.getAttribute('data-ts')) - (lyr.offsetMs || 0);
          if (ts >= 0) audio.currentTime = ts / 1000;
        });
      });
    }

    container.querySelectorAll('ruby.kanji-editable').forEach(el => {
      el.addEventListener('click', e => {
        e.stopPropagation();
        openKanjiOverrideModal(
          song.videoId,
          el.getAttribute('data-kanji'),
          el.getAttribute('data-hira'),
          el.getAttribute('data-rom')
        );
      });
    });
  }

  function renderQueueInto(container) {
    if (!state.queue.length) {
      container.innerHTML = '<div class="empty-state">Antrean masih kosong.</div>';
      return;
    }

    const manualItems = [];
    const autoItems = [];
    state.queue.forEach((s, idx) => {
      const entry = { song: s, idx };
      if (s.isAutoRadio && idx > state.currentIndex) autoItems.push(entry);
      else manualItems.push(entry);
    });

    const renderGroup = list => list.map(({ song, idx }) => `
      <div class="queue-item ${idx === state.currentIndex ? 'active' : ''}" data-q-jump="${idx}">
        <img src="${esc(thumbUrl(song, 120))}" alt="" referrerpolicy="no-referrer" />
        <div class="queue-item-meta">
          <div class="queue-item-title">${esc(song.title)}</div>
          <div class="queue-item-artist">${esc(song.artist)}</div>
        </div>
        ${idx !== state.currentIndex ? `<button class="icon-btn small" data-q-del="${idx}" title="Hapus">&times;</button>` : ''}
      </div>
    `).join('');

    container.innerHTML = `
      <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:6px;">
        <span class="muted" style="font-size:12px;">${state.queue.length} lagu di antrean</span>
        ${state.queueMode === 'NON_PLAYLIST_RADIO' ? '<button class="mini-pill" id="refreshRadioBtn">+ Muat Radio</button>' : ''}
      </div>
      <div class="queue-group-title">Berikutnya di Antrean</div>
      ${renderGroup(manualItems)}
      ${autoItems.length ? `<div class="queue-group-title">Putar Otomatis (Sejenis)</div>${renderGroup(autoItems)}` : ''}
    `;

    container.querySelectorAll('[data-q-jump]').forEach(el => {
      el.addEventListener('click', () => {
        state.currentIndex = Number(el.getAttribute('data-q-jump'));
        loadAndPlayCurrent();
      });
    });
    container.querySelectorAll('[data-q-del]').forEach(btn => {
      btn.addEventListener('click', e => {
        e.stopPropagation();
        const delIdx = Number(btn.getAttribute('data-q-del'));
        if (delIdx < state.currentIndex) state.currentIndex--;
        state.queue.splice(delIdx, 1);
        renderRightPanel();
      });
    });
    container.querySelector('#refreshRadioBtn')?.addEventListener('click', () => {
      const sid = state.radioSessionId;
      if (sid) {
        api('/api/radio/more', { method: 'POST', body: JSON.stringify({ sessionId: sid, existingQueue: state.queue }) })
          .then(res => { appendRadioItems(res.songs || []); })
          .catch(() => {});
      }
    });
  }

  // ---- Fullscreen Now Playing ----
  function toggleFullscreen(force = null) {
    state.fullscreenOpen = force !== null ? force : !state.fullscreenOpen;
    fullscreenOverlay.classList.toggle('hidden', !state.fullscreenOpen);
    if (state.fullscreenOpen) renderFullscreen();
  }

  function renderFullscreen() {
    const song = currentSong();
    if (!song) return;
    const bigArt = thumbUrl(song, 512);
    document.getElementById('fsArt').src = bigArt;
    document.getElementById('fullscreenBackdrop').style.backgroundImage = bigArt ? `url("${bigArt}")` : 'none';
    document.getElementById('fsTitle').textContent = song.title;
    const fsArtist = document.getElementById('fsArtist');
    fsArtist.innerHTML = renderArtistLinksHtml(song);
    bindArtistLinks(fsArtist, song);
    document.getElementById('fsAlbum').textContent = song.album || '';

    const fsLike = document.getElementById('fsLikeBtn');
    fsLike.textContent = state.likedIds.has(song.videoId) ? 'Disukai ♥' : 'Favorit';
    fsLike.onclick = () => toggleLikeSong(song);

    const fsDl = document.getElementById('fsDownloadBtn');
    fsDl.textContent = state.offlineIds.has(song.videoId) ? 'Tersedia Offline ✓' : 'Unduh';
    fsDl.onclick = () => enqueueDownloads([song]);

    document.getElementById('fsPlaylistBtn').onclick = () => openAddToPlaylistModal(song);
    renderFullscreenLyrics();
  }

  function renderFullscreenLyrics() {
    if (!state.fullscreenOpen) return;
    renderLyricsHtmlInto(fsLyricsContainer);
  }

  // ---- Song List Component ----
  function renderSongListHtml(songs, options = {}) {
    if (!songs || !songs.length) {
      return `<div class="empty-state">${esc(options.emptyText || 'Belum ada lagu.')}</div>`;
    }
    const activeVid = currentSong()?.videoId;
    return `<div class="song-list">${songs.map((s, idx) => {
      const isAct = activeVid === s.videoId;
      const isLiked = state.likedIds.has(s.videoId);
      const isOffline = state.offlineIds.has(s.videoId);
      const isDownloading = (state.downloadStatus.activeVideoIds || []).includes(s.videoId);
      return `
        <div class="song-row ${isAct ? 'active' : ''}" data-song-idx="${idx}">
          <div class="song-idx">${isAct ? '▶' : idx + 1}</div>
          <img class="song-thumb" src="${esc(thumbUrl(s, 120))}" alt="" loading="lazy" referrerpolicy="no-referrer" />
          <div class="song-info">
            <div class="song-title">${esc(s.title)}</div>
            <div class="song-artist">${renderArtistLinksHtml(s)}${s.album ? ` • ${esc(s.album)}` : ''}</div>
          </div>
          <div class="song-duration">${s.durationSeconds > 0 ? formatTime(s.durationSeconds) : ''}</div>
          <div class="song-actions">
            <button class="icon-btn small ${isLiked ? 'active' : ''}" data-act="like" data-idx="${idx}" title="Favorit">♥</button>
            <button class="icon-btn small" data-act="queue" data-idx="${idx}" title="Tambah ke Antrean">+</button>
            <button class="icon-btn small" data-act="playlist" data-idx="${idx}" title="Simpan ke Playlist">☰</button>
            <button class="icon-btn small ${isOffline ? 'active' : ''}" data-act="download" data-idx="${idx}" title="${isOffline ? 'Offline Ready' : (isDownloading ? 'Mengunduh...' : 'Unduh')}">${isOffline ? '✓' : '↓'}</button>
            ${options.removable ? `<button class="icon-btn small" data-act="remove" data-idx="${idx}" title="Hapus">&times;</button>` : ''}
          </div>
        </div>
      `;
    }).join('')}</div>`;
  }

  function bindSongListEvents(root, songs, options = {}) {
    root.querySelectorAll('.song-row').forEach(row => {
      const idx = Number(row.getAttribute('data-song-idx'));
      const song = songs[idx];
      if (!song) return;
      bindArtistLinks(row, song);

      row.addEventListener('click', () => {
        const mode = options.queueMode || 'NON_PLAYLIST_RADIO';
        const queue = mode === 'NON_PLAYLIST_RADIO' ? [song] : songs;
        playSong(song, queue, mode);
      });
    });

    root.querySelectorAll('[data-act]').forEach(btn => {
      btn.addEventListener('click', async e => {
        e.stopPropagation();
        const act = btn.getAttribute('data-act');
        const idx = Number(btn.getAttribute('data-idx'));
        const song = songs[idx];
        if (!song) return;
        if (act === 'like') await toggleLikeSong(song);
        else if (act === 'queue') enqueueManual(song);
        else if (act === 'playlist') openAddToPlaylistModal(song);
        else if (act === 'download') {
          if (state.offlineIds.has(song.videoId)) showToast(`"${song.title}" sudah tersimpan offline`);
          else await enqueueDownloads([song]);
        } else if (act === 'remove' && options.onRemove) {
          options.onRemove(song);
        }
      });
    });
  }

  // ---- Main Screen Rendering ----
  function renderMain() {
    switch (state.activeTab) {
      case 'home': renderHomeView(); break;
      case 'artists': renderArtistsView(); break;
      case 'artistPage': renderArtistPageView(); break;
      case 'liked': renderLikedView(); break;
      case 'playlists': renderPlaylistsView(); break;
      case 'playlistDetail': renderPlaylistDetailView(); break;
      case 'remotePlaylistDetail': renderRemotePlaylistDetailView(); break;
      case 'offline': renderOfflineView(); break;
      default: renderHomeView();
    }
  }

  function renderHomeView() {
    const q = state.searchQuery.trim();
    if (q) {
      mainContent.innerHTML = `
        <div class="section-header">
          <div>
            <div class="section-title">Hasil Pencarian</div>
            <div class="section-subtitle">"${esc(q)}"</div>
          </div>
        </div>
        ${state.isSearchingSongs ? '<div class="empty-state">Mencari di YouTube Music...</div>' : renderSongListHtml(state.searchSongs, { emptyText: 'Tidak ada lagu yang cocok.' })}
      `;
      if (!state.isSearchingSongs) bindSongListEvents(mainContent, state.searchSongs, { queueMode: 'NON_PLAYLIST_RADIO' });
      return;
    }

    const qp = state.quickPicks;
    const hist = state.history;
    mainContent.innerHTML = `
      <div class="section-header">
        <div>
          <div class="section-title">Pilihan Cepat</div>
          <div class="section-subtitle">Rekomendasi musik untukmu</div>
        </div>
        <button id="refreshQpBtn" class="btn-ghost">Muat Ulang</button>
      </div>
      ${state.isLoadingQuickPicks && !qp.length
        ? '<div class="empty-state">Memuat rekomendasi...</div>'
        : `<div class="card-grid">${qp.slice(0, 12).map((s, idx) => `
            <div class="media-card" data-qp-idx="${idx}">
              <div class="media-card-img-wrap">
                <img src="${esc(thumbUrl(s, 280))}" alt="" loading="lazy" referrerpolicy="no-referrer" />
              </div>
              <div class="media-card-title">${esc(s.title)}</div>
              <div class="media-card-sub">${esc(s.artist)}</div>
            </div>
          `).join('')}</div>`
      }

      <div class="section-header">
        <div>
          <div class="section-title">Terakhir Diputar</div>
          <div class="section-subtitle">Riwayat lokal di perangkat ini</div>
        </div>
      </div>
      ${renderSongListHtml(hist, { emptyText: 'Belum ada lagu yang diputar. Cari lagu di atas untuk mulai!' })}
    `;

    mainContent.querySelector('#refreshQpBtn')?.addEventListener('click', loadQuickPicks);
    mainContent.querySelectorAll('[data-qp-idx]').forEach(card => {
      card.addEventListener('click', () => {
        const s = qp[Number(card.getAttribute('data-qp-idx'))];
        if (s) playSong(s, [s], 'NON_PLAYLIST_RADIO');
      });
    });
    bindSongListEvents(mainContent, hist, { queueMode: 'NON_PLAYLIST_RADIO' });
  }

  function renderArtistsView() {
    const frequent = state.localArtists.frequent || [];
    const liked = state.localArtists.liked || [];
    mainContent.innerHTML = `
      <div class="section-header">
        <div>
          <div class="section-title">Artis</div>
          <div class="section-subtitle">Cari profil artis atau buka artis favoritmu</div>
        </div>
      </div>
      <div class="search-box" style="max-width:440px;margin-bottom:20px;">
        <input id="artistSearchInput" type="text" placeholder="Cari nama artis..." value="${esc(state.artistQuery)}" />
      </div>
      ${state.artistQuery.trim() ? `
        <div class="section-header"><div class="section-title" style="font-size:16px;">Hasil Pencarian Artis</div></div>
        <div class="card-grid">
          ${state.artistSearchResults.map((a, i) => `
            <div class="media-card" data-search-art="${i}">
              <div class="media-card-img-wrap round"><img src="${esc(thumbUrl(a.thumbnailUrl, 240))}" alt="" referrerpolicy="no-referrer" /></div>
              <div class="media-card-title">${esc(a.name)}</div>
              <div class="media-card-sub">${esc(a.subtitle || 'Artis')}</div>
            </div>
          `).join('') || '<div class="muted">Tidak ada hasil.</div>'}
        </div>
      ` : ''}

      <div class="section-header"><div class="section-title" style="font-size:16px;">Sering Diputar</div></div>
      <div class="card-grid">
        ${frequent.map((a, i) => `
          <div class="media-card" data-freq-art="${i}">
            <div class="media-card-img-wrap round"><img src="${esc(thumbUrl(a.thumbnailUrl, 240))}" alt="" referrerpolicy="no-referrer" /></div>
            <div class="media-card-title">${esc(a.artist)}</div>
            <div class="media-card-sub">${a.totalPlays}x diputar • ${a.songCount} lagu</div>
          </div>
        `).join('') || '<div class="muted">Belum ada riwayat artis lokal.</div>'}
      </div>

      ${liked.length ? `
        <div class="section-header"><div class="section-title" style="font-size:16px;">Dari Lagu Favorit</div></div>
        <div class="card-grid">
          ${liked.map((a, i) => `
            <div class="media-card" data-liked-art="${i}">
              <div class="media-card-img-wrap round"><img src="${esc(thumbUrl(a.thumbnailUrl, 240))}" alt="" referrerpolicy="no-referrer" /></div>
              <div class="media-card-title">${esc(a.artist)}</div>
              <div class="media-card-sub">${a.likedCount} lagu disukai</div>
            </div>
          `).join('')}
        </div>
      ` : ''}
    `;

    const artInput = mainContent.querySelector('#artistSearchInput');
    artInput?.addEventListener('input', () => {
      state.artistQuery = artInput.value;
      clearTimeout(artistSearchTimer);
      if (!state.artistQuery.trim()) {
        state.artistSearchResults = [];
        renderMain();
        return;
      }
      artistSearchTimer = setTimeout(async () => {
        try {
          state.artistSearchResults = await api(`/api/search/artists?q=${encodeURIComponent(state.artistQuery.trim())}`);
        } catch {
          state.artistSearchResults = [];
        }
        if (state.activeTab === 'artists') renderMain();
      }, 350);
    });

    mainContent.querySelectorAll('[data-search-art]').forEach(el => {
      el.addEventListener('click', () => {
        const a = state.artistSearchResults[Number(el.getAttribute('data-search-art'))];
        if (a) openArtistProfile(a.browseId, a.name);
      });
    });
    mainContent.querySelectorAll('[data-freq-art]').forEach(el => {
      el.addEventListener('click', () => {
        const a = frequent[Number(el.getAttribute('data-freq-art'))];
        if (a) openArtistProfile(a.artistBrowseId, a.artist);
      });
    });
    mainContent.querySelectorAll('[data-liked-art]').forEach(el => {
      el.addEventListener('click', () => {
        const a = liked[Number(el.getAttribute('data-liked-art'))];
        if (a) openArtistProfile(a.artistBrowseId, a.artist);
      });
    });
  }

  function renderArtistPageView() {
    const holder = state.activeArtistPage;
    if (!holder || holder.loading) {
      mainContent.innerHTML = `<div class="empty-state">Memuat profil ${esc(holder?.name || 'artis')}...</div>`;
      return;
    }
    if (holder.error || !holder.page) {
      mainContent.innerHTML = `<div class="empty-state">Gagal memuat profil artis: ${esc(holder.error || 'Error')}</div>`;
      return;
    }
    const page = holder.page;

    if (state.activeAlbumView) {
      const av = state.activeAlbumView;
      mainContent.innerHTML = `
        <button class="btn-ghost" id="backFromAlbumBtn" style="margin-bottom:12px;">&larr; Kembali ke ${esc(page.name)}</button>
        <div class="hero-banner">
          <img class="hero-art" src="${esc(thumbUrl(av.album.thumbnailUrl, 320))}" alt="" referrerpolicy="no-referrer" />
          <div class="hero-meta">
            <div class="hero-kicker">ALBUM / SINGLE</div>
            <div class="hero-title">${esc(av.album.title)}</div>
            <div class="hero-desc">${esc(page.name)} ${av.album.yearOrType ? `• ${esc(av.album.yearOrType)}` : ''}</div>
            <div class="hero-buttons">
              <button class="btn-primary" id="playAlbumBtn">Putar Semua</button>
              <button class="btn-secondary" id="dlAlbumBtn">Unduh Semua</button>
            </div>
          </div>
        </div>
        ${renderSongListHtml(av.songs, { emptyText: 'Memuat daftar lagu...' })}
      `;
      mainContent.querySelector('#backFromAlbumBtn').onclick = () => { state.activeAlbumView = null; renderMain(); };
      mainContent.querySelector('#playAlbumBtn').onclick = () => {
        if (av.songs.length) playSong(av.songs[0], av.songs, 'ARTIST');
      };
      mainContent.querySelector('#dlAlbumBtn').onclick = () => enqueueDownloads(av.songs);
      bindSongListEvents(mainContent, av.songs, { queueMode: 'ARTIST' });
      return;
    }

    const albumsAndSingles = [...(page.albums || []), ...(page.singles || [])];
    mainContent.innerHTML = `
      <div class="hero-banner">
        <img class="hero-art round" src="${esc(thumbUrl(page.thumbnailUrl, 320))}" alt="" referrerpolicy="no-referrer" />
        <div class="hero-meta">
          <div class="hero-kicker">ARTIS ${page.subscribers ? `• ${esc(page.subscribers)}` : ''}</div>
          <div class="hero-title">${esc(page.name)}</div>
          ${page.description ? `<div class="hero-desc">${esc(page.description)}</div>` : ''}
          <div class="hero-buttons">
            <button class="btn-primary" id="artistPlayAllBtn" ${!page.topSongs.length ? 'disabled' : ''}>Putar</button>
            <button class="btn-secondary" id="artistShuffleBtn" ${!page.topSongs.length ? 'disabled' : ''}>Acak</button>
            <button class="btn-secondary" id="artistDownloadBtn" ${!page.topSongs.length ? 'disabled' : ''}>Unduh Lagu Populer</button>
          </div>
        </div>
      </div>

      <div class="subtabs">
        <button class="chip-btn ${state.activeArtistSubTab === 'songs' ? 'active' : ''}" data-art-sub="songs">Lagu Populer (${page.topSongs.length})</button>
        <button class="chip-btn ${state.activeArtistSubTab === 'albums' ? 'active' : ''}" data-art-sub="albums">Album & Single (${albumsAndSingles.length})</button>
        <button class="chip-btn ${state.activeArtistSubTab === 'similar' ? 'active' : ''}" data-art-sub="similar">Artis Serupa (${page.relatedArtists.length})</button>
      </div>

      <div id="artistSubContent"></div>
    `;

    mainContent.querySelector('#artistPlayAllBtn').onclick = () => {
      if (page.topSongs.length) playSong(page.topSongs[0], page.topSongs, 'ARTIST');
    };
    mainContent.querySelector('#artistShuffleBtn').onclick = () => {
      if (!page.topSongs.length) return;
      const shuffled = [...page.topSongs].sort(() => Math.random() - 0.5);
      playSong(shuffled[0], shuffled, 'ARTIST');
    };
    mainContent.querySelector('#artistDownloadBtn').onclick = () => enqueueDownloads(page.topSongs);

    mainContent.querySelectorAll('[data-art-sub]').forEach(btn => {
      btn.addEventListener('click', () => {
        state.activeArtistSubTab = btn.getAttribute('data-art-sub');
        renderMain();
      });
    });

    const subHost = mainContent.querySelector('#artistSubContent');
    if (state.activeArtistSubTab === 'songs') {
      subHost.innerHTML = renderSongListHtml(page.topSongs, { emptyText: 'Belum ada lagu populer.' });
      bindSongListEvents(subHost, page.topSongs, { queueMode: 'ARTIST' });
    } else if (state.activeArtistSubTab === 'albums') {
      subHost.innerHTML = albumsAndSingles.length
        ? `<div class="card-grid">${albumsAndSingles.map((a, i) => `
            <div class="media-card" data-open-album="${i}">
              <div class="media-card-img-wrap"><img src="${esc(thumbUrl(a.thumbnailUrl, 280))}" alt="" referrerpolicy="no-referrer" /></div>
              <div class="media-card-title">${esc(a.title)}</div>
              <div class="media-card-sub">${esc(a.yearOrType || 'Rilisan')}</div>
            </div>
          `).join('')}</div>`
        : '<div class="empty-state">Tidak ada album/single ditemukan.</div>';
      subHost.querySelectorAll('[data-open-album]').forEach(el => {
        el.addEventListener('click', async () => {
          const alb = albumsAndSingles[Number(el.getAttribute('data-open-album'))];
          state.activeAlbumView = { album: alb, songs: [] };
          renderMain();
          try {
            const songs = await api(`/api/playlist/remote?browseId=${encodeURIComponent(alb.browseId)}`);
            if (state.activeAlbumView?.album.browseId === alb.browseId) {
              state.activeAlbumView.songs = songs;
              renderMain();
            }
          } catch { /* ignore */ }
        });
      });
    } else {
      subHost.innerHTML = page.relatedArtists.length
        ? `<div class="card-grid">${page.relatedArtists.map((a, i) => `
            <div class="media-card" data-rel-art="${i}">
              <div class="media-card-img-wrap round"><img src="${esc(thumbUrl(a.thumbnailUrl, 240))}" alt="" referrerpolicy="no-referrer" /></div>
              <div class="media-card-title">${esc(a.name)}</div>
              <div class="media-card-sub">${esc(a.subtitle || 'Artis Serupa')}</div>
            </div>
          `).join('')}</div>`
        : '<div class="empty-state">Tidak ada artis serupa.</div>';
      subHost.querySelectorAll('[data-rel-art]').forEach(el => {
        el.addEventListener('click', () => {
          const a = page.relatedArtists[Number(el.getAttribute('data-rel-art'))];
          if (a) openArtistProfile(a.browseId, a.name);
        });
      });
    }
  }

  function renderLikedView() {
    const localLiked = state.likedSongs;
    const ytLiked = state.account.isLoggedIn ? (state.account.ytLikedSongs || []) : [];
    const allForPlay = localLiked.length ? localLiked : ytLiked;

    mainContent.innerHTML = `
      <div class="section-header">
        <div>
          <div class="section-title">Lagu Favorit</div>
          <div class="section-subtitle">${localLiked.length} tersimpan lokal${ytLiked.length ? ` • ${ytLiked.length} dari YouTube Music` : ''}</div>
        </div>
        <div style="display:flex;gap:8px;">
          <button id="playLikedBtn" class="btn-primary" ${!allForPlay.length ? 'disabled' : ''}>Putar Semua</button>
          <button id="dlLikedBtn" class="btn-secondary" ${!allForPlay.length ? 'disabled' : ''}>Unduh Semua</button>
        </div>
      </div>
      ${renderSongListHtml(localLiked, { emptyText: 'Belum ada lagu favorit lokal. Tekan ♥ pada lagu mana saja.' })}
      ${ytLiked.length ? `
        <div class="section-header"><div class="section-title" style="font-size:17px;">Favorit YouTube Music</div></div>
        <div id="ytLikedHost">${renderSongListHtml(ytLiked, { emptyText: '' })}</div>
      ` : ''}
    `;

    mainContent.querySelector('#playLikedBtn').onclick = () => {
      if (allForPlay.length) playSong(allForPlay[0], allForPlay, 'PLAYLIST');
    };
    mainContent.querySelector('#dlLikedBtn').onclick = () => enqueueDownloads(allForPlay);
    bindSongListEvents(mainContent, localLiked, { queueMode: 'PLAYLIST' });
    const ytHost = mainContent.querySelector('#ytLikedHost');
    if (ytHost) bindSongListEvents(ytHost, ytLiked, { queueMode: 'PLAYLIST' });
  }

  function renderPlaylistsView() {
    const remotePls = state.account.isLoggedIn ? (state.account.ytPlaylists || []) : [];
    mainContent.innerHTML = `
      <div class="section-header">
        <div>
          <div class="section-title">Playlist</div>
          <div class="section-subtitle">Kelola playlist lokal dan YouTube Music</div>
        </div>
        <button id="createPlBtn" class="btn-primary">+ Buat Playlist</button>
      </div>
      <div class="card-grid">
        ${state.playlists.map(pl => `
          <div class="media-card" data-open-local-pl="${pl.id}">
            <div class="media-card-img-wrap">
              ${pl.songs[0] ? `<img src="${esc(thumbUrl(pl.songs[0], 280))}" alt="" referrerpolicy="no-referrer" />` : '<div style="width:100%;height:100%;display:flex;align-items:center;justify-content:center;font-size:32px;color:#9BA0B0;">♫</div>'}
            </div>
            <div class="media-card-title">${esc(pl.name)}</div>
            <div class="media-card-sub">${pl.songs.length} lagu</div>
          </div>
        `).join('') || '<div class="muted">Belum ada playlist lokal.</div>'}
      </div>
      ${remotePls.length ? `
        <div class="section-header"><div class="section-title" style="font-size:17px;">Playlist YouTube Music</div></div>
        <div class="card-grid">
          ${remotePls.map((rp, i) => `
            <div class="media-card" data-open-remote-pl="${i}">
              <div class="media-card-img-wrap">
                <img src="${esc(thumbUrl(rp.thumbnailUrl, 280))}" alt="" referrerpolicy="no-referrer" />
              </div>
              <div class="media-card-title">${esc(rp.title)}</div>
              <div class="media-card-sub">${esc(rp.subtitle || 'YouTube Music')}</div>
            </div>
          `).join('')}
        </div>
      ` : ''}
    `;

    mainContent.querySelector('#createPlBtn').onclick = openCreatePlaylistModal;
    mainContent.querySelectorAll('[data-open-local-pl]').forEach(el => {
      el.addEventListener('click', () => {
        state.activePlaylistId = Number(el.getAttribute('data-open-local-pl'));
        setActiveTab('playlistDetail');
      });
    });
    mainContent.querySelectorAll('[data-open-remote-pl]').forEach(el => {
      el.addEventListener('click', async () => {
        const rp = remotePls[Number(el.getAttribute('data-open-remote-pl'))];
        state.activeRemotePlaylist = rp;
        state.activeRemoteSongs = [];
        setActiveTab('remotePlaylistDetail');
        try {
          state.activeRemoteSongs = await api(`/api/playlist/remote?browseId=${encodeURIComponent(rp.browseId)}`);
          if (state.activeTab === 'remotePlaylistDetail') renderMain();
        } catch { /* ignore */ }
      });
    });
  }

  function renderPlaylistDetailView() {
    const pl = state.playlists.find(p => p.id === state.activePlaylistId);
    if (!pl) {
      setActiveTab('playlists');
      return;
    }
    mainContent.innerHTML = `
      <button class="btn-ghost" id="backToPlBtn" style="margin-bottom:12px;">&larr; Semua Playlist</button>
      <div class="section-header">
        <div>
          <div class="section-title">${esc(pl.name)}</div>
          <div class="section-subtitle">${pl.songs.length} lagu</div>
        </div>
        <div style="display:flex;gap:8px;">
          <button id="playPlBtn" class="btn-primary" ${!pl.songs.length ? 'disabled' : ''}>Putar</button>
          <button id="dlPlBtn" class="btn-secondary" ${!pl.songs.length ? 'disabled' : ''}>Unduh Semua</button>
          <button id="delPlBtn" class="btn-danger">Hapus Playlist</button>
        </div>
      </div>
      ${renderSongListHtml(pl.songs, { emptyText: 'Playlist masih kosong.', removable: true })}
    `;

    mainContent.querySelector('#backToPlBtn').onclick = () => setActiveTab('playlists');
    mainContent.querySelector('#playPlBtn').onclick = () => {
      if (pl.songs.length) playSong(pl.songs[0], pl.songs, 'PLAYLIST');
    };
    mainContent.querySelector('#dlPlBtn').onclick = () => enqueueDownloads(pl.songs);
    mainContent.querySelector('#delPlBtn').onclick = () => {
      openConfirmModal(`Hapus playlist "${pl.name}"?`, 'Lagu di favorit/riwayat tetap aman.', async () => {
        await api(`/api/playlists/${pl.id}`, { method: 'DELETE' });
        await refreshLibraryState();
        setActiveTab('playlists');
      });
    };
    bindSongListEvents(mainContent, pl.songs, {
      queueMode: 'PLAYLIST',
      removable: true,
      onRemove: async song => {
        await api(`/api/playlists/${pl.id}/songs/${encodeURIComponent(song.videoId)}`, { method: 'DELETE' });
        await refreshLibraryState();
      }
    });
  }

  function renderRemotePlaylistDetailView() {
    const rp = state.activeRemotePlaylist;
    if (!rp) {
      setActiveTab('playlists');
      return;
    }
    mainContent.innerHTML = `
      <button class="btn-ghost" id="backToPlBtn2" style="margin-bottom:12px;">&larr; Semua Playlist</button>
      <div class="section-header">
        <div>
          <div class="section-title">${esc(rp.title)}</div>
          <div class="section-subtitle">${state.activeRemoteSongs.length} lagu • YouTube Music</div>
        </div>
        <div style="display:flex;gap:8px;">
          <button id="playRemotePlBtn" class="btn-primary" ${!state.activeRemoteSongs.length ? 'disabled' : ''}>Putar</button>
          <button id="dlRemotePlBtn" class="btn-secondary" ${!state.activeRemoteSongs.length ? 'disabled' : ''}>Unduh Semua</button>
        </div>
      </div>
      ${renderSongListHtml(state.activeRemoteSongs, { emptyText: 'Memuat daftar lagu playlist...' })}
    `;
    mainContent.querySelector('#backToPlBtn2').onclick = () => setActiveTab('playlists');
    mainContent.querySelector('#playRemotePlBtn').onclick = () => {
      if (state.activeRemoteSongs.length) playSong(state.activeRemoteSongs[0], state.activeRemoteSongs, 'PLAYLIST');
    };
    mainContent.querySelector('#dlRemotePlBtn').onclick = () => enqueueDownloads(state.activeRemoteSongs);
    bindSongListEvents(mainContent, state.activeRemoteSongs, { queueMode: 'PLAYLIST' });
  }

  function renderOfflineView() {
    const list = state.offlineSongs;
    mainContent.innerHTML = `
      <div class="section-header">
        <div>
          <div class="section-title">Musik Offline</div>
          <div class="section-subtitle">${list.length} lagu siap putar tanpa internet • Terpakai ${formatBytes(state.settings.cacheUsageBytes)} / ${state.settings.cacheLimitMb >= 1024 ? `${(state.settings.cacheLimitMb / 1024).toFixed(0)} GB` : `${state.settings.cacheLimitMb} MB`}</div>
        </div>
        <button id="playOfflineBtn" class="btn-primary" ${!list.length ? 'disabled' : ''}>Putar Semua</button>
      </div>
      ${renderSongListHtml(list, { emptyText: 'Belum ada lagu yang tersimpan utuh di cache offline.', removable: true })}
    `;

    mainContent.querySelector('#playOfflineBtn').onclick = () => {
      if (list.length) playSong(list[0], list, 'PLAYLIST');
    };
    bindSongListEvents(mainContent, list, {
      queueMode: 'PLAYLIST',
      removable: true,
      onRemove: async song => {
        await api(`/api/offline/songs/${encodeURIComponent(song.videoId)}`, { method: 'DELETE' });
        await refreshLibraryState();
        await refreshSettings();
        showToast(`Dihapus dari cache offline: ${song.title}`);
      }
    });
  }

  // ---- Modals ----
  function openModal(html) {
    modalCard.innerHTML = html;
    modalBackdrop.classList.remove('hidden');
  }

  function closeModal() {
    modalBackdrop.classList.add('hidden');
    modalCard.innerHTML = '';
  }

  modalBackdrop.addEventListener('click', e => {
    if (e.target === modalBackdrop) closeModal();
  });

  function openConfirmModal(title, message, onConfirm) {
    openModal(`
      <div class="modal-header"><div class="modal-title">${esc(title)}</div></div>
      <p class="muted" style="margin-bottom:20px;line-height:1.5;">${esc(message)}</p>
      <div style="display:flex;justify-content:flex-end;gap:10px;">
        <button class="btn-secondary" id="confirmNoBtn">Batal</button>
        <button class="btn-danger" id="confirmYesBtn">Ya, Lanjutkan</button>
      </div>
    `);
    modalCard.querySelector('#confirmNoBtn').onclick = closeModal;
    modalCard.querySelector('#confirmYesBtn').onclick = async () => {
      closeModal();
      await onConfirm();
    };
  }

  function openCreatePlaylistModal() {
    openModal(`
      <div class="modal-header">
        <div class="modal-title">Buat Playlist Baru</div>
        <button class="icon-btn small" id="mClose">&times;</button>
      </div>
      <input id="newPlNameInput" class="form-input" placeholder="Nama playlist..." style="margin-bottom:16px;" />
      <div style="display:flex;justify-content:flex-end;gap:10px;">
        <button class="btn-secondary" id="mCancel">Batal</button>
        <button class="btn-primary" id="mCreate">Buat</button>
      </div>
    `);
    const inp = modalCard.querySelector('#newPlNameInput');
    inp.focus();
    modalCard.querySelector('#mClose').onclick = closeModal;
    modalCard.querySelector('#mCancel').onclick = closeModal;
    const submit = async () => {
      const name = inp.value.trim();
      if (!name) return;
      await api('/api/playlists', { method: 'POST', body: JSON.stringify({ name }) });
      closeModal();
      await refreshLibraryState();
      showToast(`Playlist "${name}" dibuat`);
    };
    modalCard.querySelector('#mCreate').onclick = submit;
    inp.addEventListener('keydown', e => { if (e.key === 'Enter') submit(); });
  }

  document.getElementById('sidebarCreatePlBtn').addEventListener('click', openCreatePlaylistModal);

  function openAddToPlaylistModal(song) {
    openModal(`
      <div class="modal-header">
        <div class="modal-title">Simpan ke Playlist</div>
        <button class="icon-btn small" id="mClose">&times;</button>
      </div>
      <div class="muted" style="margin-bottom:12px;">${esc(song.title)} — ${esc(song.artist)}</div>
      <div style="display:flex;flex-direction:column;gap:8px;margin-bottom:16px;">
        ${state.playlists.map(pl => `
          <button class="setting-card" data-pick-pl="${pl.id}" style="margin:0;text-align:left;display:flex;justify-content:space-between;">
            <span><b>${esc(pl.name)}</b></span>
            <span class="muted">${pl.songs.length} lagu</span>
          </button>
        `).join('') || '<div class="muted">Belum ada playlist lokal. Buat baru di bawah.</div>'}
      </div>
      <div style="display:flex;gap:8px;">
        <input id="quickPlInput" class="form-input" placeholder="Buat playlist baru & simpan..." />
        <button class="btn-primary" id="quickPlBtn">Buat</button>
      </div>
    `);
    modalCard.querySelector('#mClose').onclick = closeModal;
    modalCard.querySelectorAll('[data-pick-pl]').forEach(btn => {
      btn.onclick = async () => {
        const plId = Number(btn.getAttribute('data-pick-pl'));
        await api(`/api/playlists/${plId}/songs`, { method: 'POST', body: JSON.stringify({ song }) });
        closeModal();
        await refreshLibraryState();
        showToast('Disimpan ke playlist');
      };
    });
    modalCard.querySelector('#quickPlBtn').onclick = async () => {
      const name = modalCard.querySelector('#quickPlInput').value.trim();
      if (!name) return;
      const created = await api('/api/playlists', { method: 'POST', body: JSON.stringify({ name }) });
      await api(`/api/playlists/${created.id}/songs`, { method: 'POST', body: JSON.stringify({ song }) });
      closeModal();
      await refreshLibraryState();
      showToast(`Disimpan ke "${name}"`);
    };
  }

  function openManualLyricsModal(song) {
    openModal(`
      <div class="modal-header">
        <div class="modal-title">Cari Lirik Manual</div>
        <button class="icon-btn small" id="mClose">&times;</button>
      </div>
      <label class="setting-label">Judul Lagu</label>
      <input id="mLyrTitle" class="form-input" value="${esc(song.title)}" style="margin-bottom:12px;" />
      <label class="setting-label">Artis</label>
      <input id="mLyrArtist" class="form-input" value="${esc(song.artist)}" style="margin-bottom:16px;" />
      <div style="display:flex;justify-content:flex-end;gap:10px;">
        <button class="btn-secondary" id="mCancel">Batal</button>
        <button class="btn-primary" id="mSearch">Cari Lirik</button>
      </div>
    `);
    modalCard.querySelector('#mClose').onclick = closeModal;
    modalCard.querySelector('#mCancel').onclick = closeModal;
    modalCard.querySelector('#mSearch').onclick = async () => {
      const title = modalCard.querySelector('#mLyrTitle').value.trim();
      const artist = modalCard.querySelector('#mLyrArtist').value.trim();
      closeModal();
      try {
        const res = await api('/api/lyrics/search-manual', {
          method: 'POST',
          body: JSON.stringify({ videoId: song.videoId, title, artist, durationSeconds: song.durationSeconds || 0 })
        });
        state.lyricsState = { status: 'loaded', videoId: song.videoId, data: res, error: '' };
        state.lyricsEnhancement = await api('/api/lyrics/enhance', { method: 'POST', body: JSON.stringify({ song, lyrics: res }) });
        renderRightPanel();
        if (state.fullscreenOpen) renderFullscreenLyrics();
      } catch {
        showToast('Lirik manual tidak ditemukan');
      }
    };
  }

  function openKanjiOverrideModal(videoId, surface, currentHira, currentRomaji) {
    openModal(`
      <div class="modal-header">
        <div class="modal-title">Edit Bacaan Kanji: ${esc(surface)}</div>
        <button class="icon-btn small" id="mClose">&times;</button>
      </div>
      <label class="setting-label">Bacaan Hiragana (Furigana)</label>
      <input id="kHiraInput" class="form-input" value="${esc(currentHira || '')}" style="margin-bottom:12px;" />
      <label class="setting-label">Romaji Kustom (opsional)</label>
      <input id="kRomInput" class="form-input" value="${esc(currentRomaji || '')}" placeholder="Kosongkan untuk konversi otomatis" style="margin-bottom:12px;" />
      <label style="display:flex;align-items:center;gap:8px;margin-bottom:16px;cursor:pointer;">
        <input id="kGlobalCheck" type="checkbox" />
        <span>Terapkan ke semua lagu (Global)</span>
      </label>
      <div style="display:flex;justify-content:space-between;">
        <button class="btn-danger" id="kDeleteBtn">Reset</button>
        <div style="display:flex;gap:10px;">
          <button class="btn-secondary" id="mCancel">Batal</button>
          <button class="btn-primary" id="kSaveBtn">Simpan</button>
        </div>
      </div>
    `);
    modalCard.querySelector('#mClose').onclick = closeModal;
    modalCard.querySelector('#mCancel').onclick = closeModal;
    modalCard.querySelector('#kSaveBtn').onclick = async () => {
      const readingHiragana = modalCard.querySelector('#kHiraInput').value.trim();
      const romaji = modalCard.querySelector('#kRomInput').value.trim() || null;
      const isGlobal = modalCard.querySelector('#kGlobalCheck').checked;
      await api('/api/lyrics/kanji-override', {
        method: 'POST',
        body: JSON.stringify({ videoId, surface, readingHiragana, romaji, isGlobal })
      });
      closeModal();
      const song = currentSong();
      if (song && state.lyricsState.data) {
        state.lyricsEnhancement = await api('/api/lyrics/enhance', { method: 'POST', body: JSON.stringify({ song, lyrics: state.lyricsState.data }) });
        renderRightPanel();
        if (state.fullscreenOpen) renderFullscreenLyrics();
      }
      showToast(`Bacaan "${surface}" disimpan`);
    };
    modalCard.querySelector('#kDeleteBtn').onclick = async () => {
      const isGlobal = modalCard.querySelector('#kGlobalCheck').checked;
      await api('/api/lyrics/kanji-override', {
        method: 'DELETE',
        body: JSON.stringify({ videoId, surface, isGlobal })
      });
      closeModal();
      const song = currentSong();
      if (song && state.lyricsState.data) {
        state.lyricsEnhancement = await api('/api/lyrics/enhance', { method: 'POST', body: JSON.stringify({ song, lyrics: state.lyricsState.data }) });
        renderRightPanel();
        if (state.fullscreenOpen) renderFullscreenLyrics();
      }
    };
  }

  function isSettingsModalVisible() {
    return !modalBackdrop.classList.contains('hidden') && Boolean(modalCard.querySelector('#accountSettingsBox'));
  }

  async function startGoogleLoginFlow(clearCookies = true) {
    try {
      const st = await api('/api/account/google-login/start', {
        method: 'POST',
        body: JSON.stringify({ clearCookies })
      });
      state.googleLogin = st;
      if (isSettingsModalVisible()) openSettingsModal();
      if (st.state === 'WAITING' || st.state === 'CAPTURING') {
        startGoogleLoginPolling();
      } else if (st.state === 'ERROR') {
        showToast(st.message || 'Gagal memulai login Google');
      }
    } catch (e) {
      showToast(`Gagal memulai login Google: ${e.message}`);
    }
  }

  async function cancelGoogleLoginFlow() {
    stopGoogleLoginPolling();
    try {
      state.googleLogin = await api('/api/account/google-login/cancel', { method: 'POST', body: '{}' });
    } catch {
      state.googleLogin = { state: 'CANCELLED', message: 'Login Google dibatalkan.' };
    }
    if (isSettingsModalVisible()) openSettingsModal();
  }

  function stopGoogleLoginPolling() {
    if (googleLoginPollTimer) {
      clearInterval(googleLoginPollTimer);
      googleLoginPollTimer = null;
    }
  }

  function startGoogleLoginPolling() {
    stopGoogleLoginPolling();
    googleLoginPollTimer = setInterval(async () => {
      try {
        const st = await api('/api/account/google-login/status');
        const changed = st.state !== state.googleLogin.state || st.message !== state.googleLogin.message;
        state.googleLogin = st;
        if (st.state === 'SUCCESS') {
          stopGoogleLoginPolling();
          await refreshAccount();
          showToast('Login Google berhasil! Menyinkronkan library...');
          if (isSettingsModalVisible()) openSettingsModal();
        } else if (st.state === 'ERROR' || st.state === 'CANCELLED' || st.state === 'IDLE') {
          stopGoogleLoginPolling();
          if (st.message) showToast(st.message);
          if (isSettingsModalVisible()) openSettingsModal();
        } else if (changed && isSettingsModalVisible()) {
          openSettingsModal();
        }
      } catch {
        stopGoogleLoginPolling();
      }
    }, 900);
  }

  async function openSettingsModal() {
    await refreshSettings();
    const glCheck = await api('/api/account/google-login/status').catch(() => state.googleLogin);
    state.googleLogin = glCheck;
    if ((glCheck.state === 'WAITING' || glCheck.state === 'CAPTURING') && !googleLoginPollTimer) {
      startGoogleLoginPolling();
    }

    const s = state.settings;
    const acc = state.account;
    const gl = state.googleLogin;
    const glActive = gl.state === 'WAITING' || gl.state === 'CAPTURING';

    openModal(`
      <div class="modal-header">
        <div class="modal-title">Akun & Pengaturan</div>
        <button class="icon-btn small" id="mClose">&times;</button>
      </div>

      <div id="accountSettingsBox" class="setting-card">
        <div style="display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;">
          <div style="display:flex;align-items:center;gap:10px;min-width:0;">
            <div class="avatar-circle">${acc.isLoggedIn && acc.account?.avatarUrl ? `<img src="${esc(acc.account.avatarUrl)}" alt="" referrerpolicy="no-referrer" />` : esc((acc.account?.name || 'F').charAt(0).toUpperCase())}</div>
            <div style="min-width:0;">
              <div style="font-weight:700;">${acc.isLoggedIn ? esc(acc.account?.name || 'Akun YouTube Music') : 'Mode Tamu'}</div>
              <div class="muted" style="font-size:12px;">${acc.isLoggedIn ? esc(acc.account?.handle || acc.account?.email || 'Sesi aktif') : 'Login akun Google untuk sinkron favorit & playlist YouTube Music'}</div>
            </div>
          </div>
          ${acc.isLoggedIn && !glActive ? `
            <div style="display:flex;gap:8px;flex-wrap:wrap;">
              <button class="btn-secondary" id="accSyncBtn">Sinkronkan</button>
              <button class="btn-secondary" id="accSwitchBtn">Ganti Akun</button>
              <button class="btn-danger" id="accLogoutBtn">Logout</button>
            </div>
          ` : ''}
        </div>

        ${glActive ? `
          <div class="login-progress-box">
            <div class="spinner" aria-hidden="true"></div>
            <div style="flex:1;min-width:0;">
              <div style="font-weight:600;font-size:13px;">${gl.state === 'CAPTURING' ? 'Menyimpan sesi...' : 'Menunggu login Google...'}</div>
              <div class="muted" style="font-size:12px;">${esc(gl.message || 'Selesaikan login di jendela browser yang terbuka')}</div>
            </div>
            <button class="btn-ghost" id="accGoogleCancelBtn">Batalkan</button>
          </div>
        ` : ''}

        ${!acc.isLoggedIn && !glActive ? `
          <div style="margin-top:12px;">
            <button class="btn-primary" id="accGoogleLoginBtn" style="width:100%;justify-content:center;">
              Login dengan Google (YouTube Music)
            </button>
            ${gl.state === 'ERROR' && gl.message ? `<div style="margin-top:8px;font-size:12px;color:var(--danger);">${esc(gl.message)}</div>` : ''}
            <details class="manual-cookie-details">
              <summary>Alternatif: Login Manual dengan Cookie</summary>
              <div style="margin-top:8px;">
                <div class="muted" style="font-size:12px;margin-bottom:6px;">Tempel header Cookie dari <code>music.youtube.com</code> (berisi <code>SAPISID</code> / <code>__Secure-3PAPISID</code>):</div>
                <textarea id="cookieInput" rows="3" class="form-textarea" placeholder="SAPISID=...; __Secure-3PAPISID=...; ..."></textarea>
                <div style="margin-top:8px;display:flex;justify-content:flex-end;">
                  <button class="btn-secondary" id="accCookieLoginBtn">Simpan Cookie</button>
                </div>
              </div>
            </details>
          </div>
        ` : ''}
      </div>

      <div class="setting-card">
        <span class="setting-label">Kualitas Audio Streaming & Unduhan</span>
        <div class="chip-row">
          ${[
            { id: 'LOW', label: 'Hemat (~56 kbps)' },
            { id: 'MEDIUM', label: 'Normal (~128 kbps)' },
            { id: 'HIGH', label: 'Tinggi (~160 kbps Opus/M4A)' }
          ].map(q => `<button class="chip-btn ${s.audioQuality === q.id ? 'active' : ''}" data-set-q="${q.id}">${q.label}</button>`).join('')}
        </div>
      </div>

      <div class="setting-card">
        <span class="setting-label">Cache Lagu & Mode Offline (${formatBytes(s.cacheUsageBytes)} terpakai)</span>
        <div class="chip-row" style="margin-bottom:12px;">
          ${(s.cacheLimitOptionsMb || [100, 250, 500, 1024, 2048, 5120]).map(mb => `
            <button class="chip-btn ${s.cacheLimitMb === mb ? 'active' : ''}" data-set-limit="${mb}">${mb >= 1024 ? `${mb / 1024} GB` : `${mb} MB`}</button>
          `).join('')}
        </div>
        <div style="display:flex;gap:8px;flex-wrap:wrap;">
          <button class="btn-danger" id="clearAudioCacheBtn">Hapus Cache Lagu</button>
          <button class="btn-secondary" id="clearLyricsCacheBtn">Hapus Cache Lirik</button>
        </div>
      </div>

      <div class="setting-card">
        <span class="setting-label">Tampilan & Tata Letak</span>
        <div class="muted" style="font-size:12px;margin-bottom:8px;">Skala Antarmuka</div>
        <div class="chip-row" style="margin-bottom:12px;">
          ${[90, 100, 110, 120].map(sc => `
            <button class="chip-btn ${state.layoutPrefs.uiScale === sc ? 'active' : ''}" data-set-scale="${sc}">${sc}%</button>
          `).join('')}
        </div>

        <div class="muted" style="font-size:12px;margin-bottom:8px;">Kepadatan Daftar Lagu</div>
        <div class="chip-row" style="margin-bottom:12px;">
          ${[
            { id: 'compact', label: 'Ringkas' },
            { id: 'normal', label: 'Normal' },
            { id: 'spacious', label: 'Lega' }
          ].map(d => `
            <button class="chip-btn ${state.layoutPrefs.density === d.id ? 'active' : ''}" data-set-density="${d.id}">${d.label}</button>
          `).join('')}
        </div>

        <div class="muted" style="font-size:12px;margin-bottom:8px;">Ukuran Kartu Grid</div>
        <div class="chip-row" style="margin-bottom:12px;">
          ${[
            { id: 'small', label: 'Kecil' },
            { id: 'medium', label: 'Sedang' },
            { id: 'large', label: 'Besar' }
          ].map(c => `
            <button class="chip-btn ${state.layoutPrefs.cardSize === c.id ? 'active' : ''}" data-set-card="${c.id}">${c.label}</button>
          `).join('')}
        </div>

        <div style="display:flex;align-items:center;justify-content:space-between;margin-bottom:6px;">
          <span class="muted" style="font-size:12px;">Ukuran Teks Lirik</span>
          <span id="lyricsFontSizeLabel" style="font-size:12px;font-weight:600;">${state.layoutPrefs.lyricsFontSize}px</span>
        </div>
        <input id="lyricsFontSizeSlider" type="range" min="13" max="28" value="${state.layoutPrefs.lyricsFontSize}" class="range-slider" style="width:100%;margin-bottom:12px;" />

        <div style="display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap;">
          <span class="muted" style="font-size:11.5px;">Tip: seret garis pemisah panel untuk ubah lebar</span>
          <button class="btn-secondary" id="resetLayoutBtn">Reset Tata Letak Default</button>
        </div>
      </div>

      <div class="setting-card">
        <label style="display:flex;align-items:center;justify-content:space-between;cursor:pointer;">
          <div>
            <div style="font-weight:600;">Minimize ke System Tray</div>
            <div class="muted" style="font-size:12px;">Tetap aktif di tray Windows saat jendela aplikasi ditutup</div>
          </div>
          <input id="trayToggle" type="checkbox" ${s.minimizeToTray ? 'checked' : ''} />
        </label>
      </div>

      <div class="setting-card" style="margin-bottom:0;">
        <div style="font-weight:700;margin-bottom:4px;">Tentang Aplikasi</div>
        <div style="font-size:13px;">ZukaTune Portable PC v${esc(s.appVersion)}</div>
        <div class="muted" style="font-size:12px;margin-top:2px;">Dirancang oleh Forby Zuka</div>
        <div class="muted" style="font-size:11.5px;margin-top:6px;word-break:break-all;">Folder Data Portable: <code>${esc(s.dataDir)}</code></div>
      </div>
    `);

    modalCard.querySelector('#mClose').onclick = closeModal;

    modalCard.querySelector('#accGoogleLoginBtn')?.addEventListener('click', () => startGoogleLoginFlow(true));
    modalCard.querySelector('#accSwitchBtn')?.addEventListener('click', () => startGoogleLoginFlow(true));
    modalCard.querySelector('#accGoogleCancelBtn')?.addEventListener('click', cancelGoogleLoginFlow);

    modalCard.querySelector('#accCookieLoginBtn')?.addEventListener('click', async () => {
      const cookie = modalCard.querySelector('#cookieInput').value.trim();
      if (!cookie) return;
      try {
        state.account = await api('/api/account/login-cookie', { method: 'POST', body: JSON.stringify({ cookie }) });
        updateSidebarAccount();
        showToast('Login berhasil! Menyinkronkan library...');
        await syncAccount(false);
        openSettingsModal();
      } catch (e) {
        showToast(e.message);
      }
    });

    modalCard.querySelector('#accSyncBtn')?.addEventListener('click', async () => {
      await syncAccount(false);
      openSettingsModal();
    });

    modalCard.querySelector('#accLogoutBtn')?.addEventListener('click', async () => {
      state.account = await api('/api/account/logout', { method: 'POST', body: '{}' });
      updateSidebarAccount();
      openSettingsModal();
      renderMain();
    });

    modalCard.querySelectorAll('[data-set-q]').forEach(btn => {
      btn.addEventListener('click', async () => {
        state.settings = await api('/api/settings', {
          method: 'POST',
          body: JSON.stringify({ audioQuality: btn.getAttribute('data-set-q') })
        });
        openSettingsModal();
      });
    });

    modalCard.querySelectorAll('[data-set-limit]').forEach(btn => {
      btn.addEventListener('click', async () => {
        state.settings = await api('/api/settings', {
          method: 'POST',
          body: JSON.stringify({ cacheLimitMb: Number(btn.getAttribute('data-set-limit')) })
        });
        await refreshLibraryState();
        openSettingsModal();
      });
    });

    modalCard.querySelector('#trayToggle').addEventListener('change', async e => {
      state.settings = await api('/api/settings', {
        method: 'POST',
        body: JSON.stringify({ minimizeToTray: e.target.checked })
      });
      showToast(e.target.checked ? 'Aplikasi tetap berjalan di System Tray saat jendela ditutup' : 'Aplikasi keluar otomatis saat jendela ditutup');
    });

    modalCard.querySelectorAll('[data-set-scale]').forEach(btn => {
      btn.addEventListener('click', () => {
        state.layoutPrefs.uiScale = Number(btn.getAttribute('data-set-scale'));
        applyLayoutPrefs();
        saveLayoutPrefs();
        openSettingsModal();
      });
    });

    modalCard.querySelectorAll('[data-set-density]').forEach(btn => {
      btn.addEventListener('click', () => {
        state.layoutPrefs.density = btn.getAttribute('data-set-density');
        applyLayoutPrefs();
        saveLayoutPrefs();
        openSettingsModal();
      });
    });

    modalCard.querySelectorAll('[data-set-card]').forEach(btn => {
      btn.addEventListener('click', () => {
        state.layoutPrefs.cardSize = btn.getAttribute('data-set-card');
        applyLayoutPrefs();
        saveLayoutPrefs();
        openSettingsModal();
      });
    });

    modalCard.querySelector('#lyricsFontSizeSlider').addEventListener('input', e => {
      const sz = Number(e.target.value);
      state.layoutPrefs.lyricsFontSize = sz;
      modalCard.querySelector('#lyricsFontSizeLabel').textContent = `${sz}px`;
      applyLayoutPrefs();
      saveLayoutPrefs();
    });

    modalCard.querySelector('#resetLayoutBtn').addEventListener('click', () => {
      state.layoutPrefs = { ...DEFAULT_LAYOUT_PREFS };
      applyLayoutPrefs();
      saveLayoutPrefs();
      showToast('Tata letak dikembalikan ke default');
      openSettingsModal();
    });

    modalCard.querySelector('#clearAudioCacheBtn').onclick = () => {
      openConfirmModal('Hapus cache lagu?', 'Semua lagu offline akan dihapus dan harus diunduh ulang.', async () => {
        state.settings = await api('/api/cache/clear-audio', { method: 'POST', body: '{}' });
        await refreshLibraryState();
        showToast('Cache lagu dihapus');
      });
    };

    modalCard.querySelector('#clearLyricsCacheBtn').onclick = () => {
      openConfirmModal('Hapus cache lirik?', 'Lirik, terjemahan, romaji, dan offset sinkron akan dihapus.', async () => {
        await api('/api/cache/clear-lyrics', { method: 'POST', body: '{}' });
        showToast('Cache lirik & terjemahan dihapus');
      });
    };
  }

  document.getElementById('accountBtn').addEventListener('click', openSettingsModal);
  document.getElementById('openSettingsTopBtn').addEventListener('click', openSettingsModal);

  // ---- Keyboard Shortcuts ----
  document.addEventListener('keydown', e => {
    const tag = (e.target?.tagName || '').toUpperCase();
    const typing = tag === 'INPUT' || tag === 'TEXTAREA';

    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
      e.preventDefault();
      searchInput.focus();
      searchInput.select();
      return;
    }

    if (e.key === 'Escape') {
      if (!modalBackdrop.classList.contains('hidden')) { closeModal(); return; }
      if (state.fullscreenOpen) { toggleFullscreen(false); return; }
    }

    if (typing) return;

    if (e.code === 'Space') {
      e.preventDefault();
      togglePlayPause();
    } else if (e.ctrlKey && e.key === 'ArrowRight') {
      e.preventDefault();
      playNext(false);
    } else if (e.ctrlKey && e.key === 'ArrowLeft') {
      e.preventDefault();
      playPrev();
    } else if (e.key === 'ArrowRight') {
      if (audio.duration) audio.currentTime = Math.min(audio.duration, audio.currentTime + 5);
    } else if (e.key === 'ArrowLeft') {
      audio.currentTime = Math.max(0, audio.currentTime - 5);
    } else if (e.key.toLowerCase() === 'm') {
      document.getElementById('muteBtn').click();
    } else if (e.key.toLowerCase() === 'l') {
      toggleRightPanel('lyrics');
    } else if (e.key.toLowerCase() === 'q') {
      toggleRightPanel('queue');
    } else if (e.key.toLowerCase() === 'f') {
      if (currentSong()) toggleFullscreen();
    } else if (e.key === '/') {
      e.preventDefault();
      searchInput.focus();
    }
  });

  // ---- Adjustable Layout & Resizable Splitters ----
  function closeMobileDrawer() {
    document.body.classList.remove('drawer-open');
    document.getElementById('sidebarDrawerBackdrop').classList.add('hidden');
  }

  document.getElementById('toggleSidebarBtn').addEventListener('click', () => {
    if (window.innerWidth <= 600) {
      const next = !document.body.classList.contains('drawer-open');
      document.body.classList.toggle('drawer-open', next);
      document.getElementById('sidebarDrawerBackdrop').classList.toggle('hidden', !next);
    } else {
      state.layoutPrefs.sidebarCollapsed = !state.layoutPrefs.sidebarCollapsed;
      applyLayoutPrefs();
      saveLayoutPrefs();
    }
  });

  document.getElementById('sidebarDrawerBackdrop').addEventListener('click', closeMobileDrawer);
  document.querySelectorAll('.nav-item').forEach(btn => {
    btn.addEventListener('click', () => {
      if (window.innerWidth <= 600) closeMobileDrawer();
    });
  });

  function bindVerticalResizer(resizerId, options) {
    const el = document.getElementById(resizerId);
    if (!el) return;
    el.addEventListener('dblclick', () => {
      options.onReset();
      applyLayoutPrefs();
      saveLayoutPrefs();
    });
    el.addEventListener('pointerdown', e => {
      if (e.button !== 0) return;
      e.preventDefault();
      const startX = e.clientX;
      const startWidth = options.getStart();
      el.classList.add('dragging');
      document.body.classList.add('is-resizing');

      const onMove = ev => {
        const dx = ev.clientX - startX;
        options.onDrag(startWidth, dx);
        applyLayoutPrefs();
      };
      const onUp = () => {
        el.classList.remove('dragging');
        document.body.classList.remove('is-resizing');
        window.removeEventListener('pointermove', onMove);
        window.removeEventListener('pointerup', onUp);
        saveLayoutPrefs();
      };
      window.addEventListener('pointermove', onMove);
      window.addEventListener('pointerup', onUp);
    });
  }

  bindVerticalResizer('sidebarResizer', {
    getStart: () => state.layoutPrefs.sidebarWidth,
    onDrag: (start, dx) => {
      const next = start + dx;
      if (next < 130) {
        state.layoutPrefs.sidebarCollapsed = true;
      } else {
        state.layoutPrefs.sidebarCollapsed = false;
        state.layoutPrefs.sidebarWidth = next;
      }
    },
    onReset: () => {
      state.layoutPrefs.sidebarCollapsed = false;
      state.layoutPrefs.sidebarWidth = DEFAULT_LAYOUT_PREFS.sidebarWidth;
    }
  });

  bindVerticalResizer('rightPanelResizer', {
    getStart: () => state.layoutPrefs.rightPanelWidth,
    onDrag: (start, dx) => {
      state.layoutPrefs.rightPanelWidth = start - dx;
    },
    onReset: () => {
      state.layoutPrefs.rightPanelWidth = DEFAULT_LAYOUT_PREFS.rightPanelWidth;
    }
  });

  bindVerticalResizer('fsResizer', {
    getStart: () => state.layoutPrefs.fsLeftWidth,
    onDrag: (start, dx) => {
      state.layoutPrefs.fsLeftWidth = start + dx;
    },
    onReset: () => {
      state.layoutPrefs.fsLeftWidth = DEFAULT_LAYOUT_PREFS.fsLeftWidth;
    }
  });

  window.addEventListener('resize', () => {
    if (window.innerWidth > 600) closeMobileDrawer();
    applyLayoutPrefs();
  });

  // Boot
  applyLayoutPrefs();
  connectSse();
  loadInitialData();
})();

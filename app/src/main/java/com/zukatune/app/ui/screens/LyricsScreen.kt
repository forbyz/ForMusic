package com.zukatune.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zukatune.app.R
import com.zukatune.app.data.lyrics.JapaneseRomajiEngine
import com.zukatune.app.data.lyrics.LrcParser
import com.zukatune.app.data.lyrics.LyricsQueryCleaner
import com.zukatune.app.model.ArtistRef
import com.zukatune.app.model.EnrichedLyricLine
import com.zukatune.app.model.LyricsDisplayPrefs
import com.zukatune.app.model.RomajiLongVowelMode
import com.zukatune.app.model.RubySegment
import com.zukatune.app.ui.LyricsUiState
import com.zukatune.app.ui.MainViewModel
import com.zukatune.app.ui.components.ArtistPickerSheet
import com.zukatune.app.ui.components.dispatchArtistNavigation
import com.zukatune.app.ui.theme.AccentCoral
import com.zukatune.app.ui.theme.AmoledBlack
import com.zukatune.app.ui.theme.SurfaceDark
import com.zukatune.app.ui.theme.SurfaceElevated
import com.zukatune.app.ui.theme.TextSecondary
import java.util.Locale

@Composable
fun LyricsScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
    onOpenArtist: (name: String, browseId: String?) -> Unit,
    onRequestNotificationPermission: () -> Unit
) {
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val lyricsState by viewModel.lyricsState.collectAsStateWithLifecycle()
    val lyricsEnhancement by viewModel.lyricsEnhancement.collectAsStateWithLifecycle()
    val displayPrefs by viewModel.lyricsDisplayPrefs.collectAsStateWithLifecycle()
    val notificationLyricsEnabled by viewModel.notificationLyricsEnabled.collectAsStateWithLifecycle()
    val lyricsOffsets by viewModel.lyricsOffsets.collectAsStateWithLifecycle()
    val song = playbackState.currentSong

    var showManualDialog by remember { mutableStateOf(false) }
    var artistPickerCandidates by remember { mutableStateOf<List<ArtistRef>?>(null) }
    var editingKanjiSegment by remember { mutableStateOf<RubySegment?>(null) }

    // Auto-load lyrics whenever the screen opens or the playing track changes
    LaunchedEffect(song?.videoId) {
        if (song != null) {
            viewModel.loadLyricsForCurrentSong(forceRefresh = false)
        }
    }

    if (showManualDialog && song != null) {
        val cleaned = remember(song.videoId, song.title, song.artist) {
            LyricsQueryCleaner.clean(song.title, song.artist)
        }
        ManualLyricsSearchDialog(
            initialTitle = cleaned.versionAwareTitle.ifBlank { cleaned.title },
            initialArtist = cleaned.artist,
            onDismiss = { showManualDialog = false },
            onSearch = { title, artist ->
                showManualDialog = false
                viewModel.searchLyricsManual(title, artist)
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

    val activeKanji = editingKanjiSegment
    if (activeKanji != null && song != null) {
        KanjiOverrideDialog(
            segment = activeKanji,
            romajiMode = displayPrefs.romajiMode,
            onDismiss = { editingKanjiSegment = null },
            onSave = { surface, readingHira, romaji, isGlobal ->
                editingKanjiSegment = null
                viewModel.saveKanjiOverride(
                    videoId = song.videoId,
                    surface = surface,
                    readingHiragana = readingHira,
                    romaji = romaji,
                    isGlobal = isGlobal
                )
            }
        )
    }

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
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali", tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song?.title ?: "Lirik",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (song != null) {
                        Text(
                            text = song.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .clickable {
                                    dispatchArtistNavigation(
                                        song = song,
                                        onNavigate = onOpenArtist,
                                        onPickMultiple = { artistPickerCandidates = it }
                                    )
                                }
                        )
                    }
                }
                IconButton(
                    onClick = {
                        val next = !notificationLyricsEnabled
                        if (next) onRequestNotificationPermission()
                        viewModel.setNotificationLyricsEnabled(next)
                    }
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_notifications),
                        contentDescription = if (notificationLyricsEnabled) "Matikan lirik di notifikasi" else "Aktifkan lirik di notifikasi",
                        tint = if (notificationLyricsEnabled) AccentCoral else TextSecondary
                    )
                }
                IconButton(onClick = { showManualDialog = true }, enabled = song != null) {
                    Icon(Icons.Default.Search, contentDescription = "Cari lirik manual", tint = Color.White)
                }
                IconButton(
                    onClick = { viewModel.loadLyricsForCurrentSong(forceRefresh = true) },
                    enabled = song != null
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Muat ulang lirik", tint = Color.White)
                }
            }
        },
        bottomBar = {
            if (song != null) {
                Surface(color = SurfaceDark) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                            .padding(horizontal = 24.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = viewModel::skipPrevious) {
                            Icon(
                                painter = painterResource(R.drawable.ic_skip_previous),
                                contentDescription = "Sebelumnya",
                                tint = Color.White
                            )
                        }
                        IconButton(onClick = viewModel::togglePlayPause) {
                            if (playbackState.isPlaying) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_pause),
                                    contentDescription = "Jeda",
                                    tint = AccentCoral,
                                    modifier = Modifier.size(32.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "Putar",
                                    tint = AccentCoral,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                        }
                        IconButton(onClick = viewModel::skipNext) {
                            Icon(
                                painter = painterResource(R.drawable.ic_skip_next),
                                contentDescription = "Berikutnya",
                                tint = Color.White
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (val state = lyricsState) {
                is LyricsUiState.Idle -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Putar lagu untuk melihat lirik.", color = TextSecondary)
                    }
                }

                is LyricsUiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = AccentCoral)
                            Spacer(Modifier.height(12.dp))
                            Text("Mencari lirik (LrcLib • SimpMusic • YT Music)...", color = TextSecondary)
                        }
                    }
                }

                is LyricsUiState.NotFound -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Text(
                                text = state.message,
                                color = TextSecondary,
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(16.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Button(
                                    onClick = { viewModel.loadLyricsForCurrentSong(forceRefresh = true) },
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)
                                ) {
                                    Text("Coba Lagi")
                                }
                                OutlinedButton(onClick = { showManualDialog = true }) {
                                    Text("Cari Manual")
                                }
                            }
                        }
                    }
                }

                is LyricsUiState.Loaded -> {
                    val result = state.result
                    val currentVideoId = song?.videoId ?: result.videoId
                    val offsetMs = lyricsOffsets[currentVideoId] ?: result.offsetMs
                    val enhancement = lyricsEnhancement?.takeIf { it.videoId == result.videoId }
                    val hasJapanese = enhancement?.hasJapanese
                        ?: JapaneseRomajiEngine.containsJapanese(result.plainText)

                    Column(Modifier.fillMaxSize()) {
                        // Source & Sync badge row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = SurfaceElevated
                            ) {
                                Text(
                                    text = "Sumber: ${result.source}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (result.isSynced) AccentCoral.copy(alpha = 0.2f) else SurfaceElevated
                            ) {
                                Text(
                                    text = if (result.isSynced) "Synced" else "Teks Biasa",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (result.isSynced) AccentCoral else TextSecondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            if (result.isSynced && result.syncedLines.isNotEmpty()) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (notificationLyricsEnabled) AccentCoral.copy(alpha = 0.22f) else SurfaceElevated,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            val next = !notificationLyricsEnabled
                                            if (next) onRequestNotificationPermission()
                                            viewModel.setNotificationLyricsEnabled(next)
                                        }
                                ) {
                                    Text(
                                        text = if (notificationLyricsEnabled) "Notif: ON" else "Notif: OFF",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (notificationLyricsEnabled) AccentCoral else TextSecondary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = SurfaceElevated
                                ) {
                                    Text(
                                        text = "Notif: Khusus Sync",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        // Romaji / Furigana / Ateji / Terjemahan ID controls (ala ytm-better-lyrics)
                        LyricsDisplayControlsRow(
                            hasJapanese = hasJapanese,
                            prefs = displayPrefs,
                            isEnhancing = enhancement?.isLoading == true,
                            onToggleFurigana = viewModel::toggleFurigana,
                            onToggleRomaji = viewModel::toggleRomaji,
                            onCycleRomajiMode = viewModel::cycleRomajiMode,
                            onToggleTranslation = viewModel::toggleTranslationId
                        )

                        if (result.isSynced && result.syncedLines.isNotEmpty()) {
                            // Manual Sync Offset controls (`FR-4.4`: -0.5s / +0.5s / Reset, persisted & synced to notification)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = SurfaceElevated,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { viewModel.adjustLyricsOffset(currentVideoId, -500L) }
                                ) {
                                    Text(
                                        text = "-0.5s",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }

                                val syncText = if (offsetMs == 0L) {
                                    "Sync: 0.0s"
                                } else {
                                    String.format(Locale.US, "Sync: %+.1fs", offsetMs / 1000.0)
                                }
                                Text(
                                    text = syncText,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (offsetMs != 0L) AccentCoral else TextSecondary,
                                    modifier = Modifier.weight(1f)
                                )

                                if (offsetMs != 0L) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = SurfaceElevated,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { viewModel.resetLyricsOffset(currentVideoId) }
                                    ) {
                                        Text(
                                            text = "Reset",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = AccentCoral,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = SurfaceElevated,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { viewModel.adjustLyricsOffset(currentVideoId, +500L) }
                                ) {
                                    Text(
                                        text = "+0.5s",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }
                            }

                            val displayLines: List<EnrichedLyricLine> = remember(result, enhancement) {
                                val enhancedList = enhancement?.lines
                                if (enhancedList != null && enhancedList.size == result.syncedLines.size) {
                                    enhancedList
                                } else {
                                    result.syncedLines.map { l ->
                                        EnrichedLyricLine(timestampMs = l.timestampMs, originalText = l.text)
                                    }
                                }
                            }

                            val effectivePositionMs = (playbackState.positionMs + offsetMs).coerceAtLeast(0L)
                            val activeIndex = remember(effectivePositionMs, result.syncedLines) {
                                LrcParser.findActiveLineIndex(result.syncedLines, effectivePositionMs)
                            }
                            val listState = rememberLazyListState()
                            var lastUserDragMs by remember { mutableLongStateOf(0L) }

                            LaunchedEffect(listState.interactionSource) {
                                listState.interactionSource.interactions.collect { interaction ->
                                    if (interaction is DragInteraction.Start || interaction is DragInteraction.Stop) {
                                        lastUserDragMs = System.currentTimeMillis()
                                    }
                                }
                            }

                            LaunchedEffect(activeIndex) {
                                val sinceDrag = System.currentTimeMillis() - lastUserDragMs
                                if (activeIndex >= 0 && !listState.isScrollInProgress && sinceDrag > 2_500L) {
                                    val target = (activeIndex - 3).coerceAtLeast(0)
                                    listState.animateScrollToItem(target)
                                }
                            }

                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                itemsIndexed(
                                    displayLines,
                                    key = { idx, line -> "${idx}_${line.timestampMs}" }
                                ) { idx, line ->
                                    val isActive = idx == activeIndex
                                    val isPast = activeIndex >= 0 && idx < activeIndex
                                    EnhancedLyricLineView(
                                        line = line,
                                        hasJapanese = hasJapanese,
                                        prefs = displayPrefs,
                                        isActive = isActive,
                                        isPast = isPast,
                                        onLineClick = {
                                            viewModel.seekTo((line.timestampMs - offsetMs).coerceAtLeast(0L))
                                        },
                                        onKanjiClick = { seg -> editingKanjiSegment = seg }
                                    )
                                }
                            }
                        } else {
                            // Plain lyrics view (with Furigana, Romaji, Ateji edit & Translate ID)
                            val plainLines: List<EnrichedLyricLine> = remember(result.plainText, enhancement) {
                                enhancement?.lines?.takeIf { it.isNotEmpty() } ?: result.plainText
                                    .lineSequence()
                                    .map { it.trim() }
                                    .filter { it.isNotEmpty() }
                                    .map { EnrichedLyricLine(timestampMs = 0L, originalText = it) }
                                    .toList()
                            }
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 18.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                itemsIndexed(
                                    plainLines,
                                    key = { idx, _ -> "plain_$idx" }
                                ) { _, line ->
                                    EnhancedLyricLineView(
                                        line = line,
                                        hasJapanese = hasJapanese,
                                        prefs = displayPrefs,
                                        isActive = true,
                                        isPast = false,
                                        onLineClick = null,
                                        onKanjiClick = { seg -> editingKanjiSegment = seg }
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

@Composable
private fun LyricsDisplayControlsRow(
    hasJapanese: Boolean,
    prefs: LyricsDisplayPrefs,
    isEnhancing: Boolean,
    onToggleFurigana: () -> Unit,
    onToggleRomaji: () -> Unit,
    onCycleRomajiMode: () -> Unit,
    onToggleTranslation: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (hasJapanese) {
            FilterChip(
                selected = prefs.showFurigana,
                onClick = onToggleFurigana,
                label = { Text("Furigana", style = MaterialTheme.typography.labelSmall) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = AccentCoral.copy(alpha = 0.25f),
                    selectedLabelColor = AccentCoral
                )
            )
            FilterChip(
                selected = prefs.showRomaji,
                onClick = onToggleRomaji,
                label = { Text("Romaji", style = MaterialTheme.typography.labelSmall) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = AccentCoral.copy(alpha = 0.25f),
                    selectedLabelColor = AccentCoral
                )
            )
            if (prefs.showRomaji) {
                FilterChip(
                    selected = false,
                    onClick = onCycleRomajiMode,
                    label = {
                        Text(
                            text = prefs.romajiMode.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White
                        )
                    }
                )
            }
        }
        FilterChip(
            selected = prefs.showTranslationId,
            onClick = onToggleTranslation,
            label = {
                Text(
                    text = if (hasJapanese) "Terjemahan" else "Terjemahan ID",
                    style = MaterialTheme.typography.labelSmall
                )
            },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = AccentCoral.copy(alpha = 0.25f),
                selectedLabelColor = AccentCoral
            )
        )
        if (isEnhancing) {
            CircularProgressIndicator(
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(14.dp),
                strokeWidth = 1.5.dp,
                color = AccentCoral
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EnhancedLyricLineView(
    line: EnrichedLyricLine,
    hasJapanese: Boolean,
    prefs: LyricsDisplayPrefs,
    isActive: Boolean,
    isPast: Boolean,
    onLineClick: (() -> Unit)?,
    onKanjiClick: (RubySegment) -> Unit
) {
    val mainColor = when {
        isActive -> Color.White
        isPast -> TextSecondary.copy(alpha = 0.55f)
        else -> TextSecondary
    }
    val fontSize = if (isActive) 21.sp else 17.sp
    val lineHeight = if (isActive) 28.sp else 24.sp
    val fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .then(if (onLineClick != null) Modifier.clickable(onClick = onLineClick) else Modifier)
            .padding(vertical = 4.dp, horizontal = 4.dp)
    ) {
        if (line.rubySegments.isNotEmpty() && hasJapanese) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                line.rubySegments.forEach { seg ->
                    val showRubyAbove = prefs.showFurigana &&
                        seg.isKanji &&
                        !seg.readingHiragana.isNullOrBlank()

                    if (showRubyAbove) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .align(Alignment.Bottom)
                                .clip(RoundedCornerShape(4.dp))
                                .clickable { onKanjiClick(seg) }
                                .padding(horizontal = 1.dp)
                        ) {
                            Text(
                                text = seg.readingHiragana.orEmpty(),
                                fontSize = if (isActive) 11.sp else 10.sp,
                                lineHeight = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (isActive) AccentCoral else AccentCoral.copy(alpha = 0.72f),
                                maxLines = 1
                            )
                            Text(
                                text = seg.surface,
                                fontSize = fontSize,
                                lineHeight = lineHeight,
                                fontWeight = fontWeight,
                                color = mainColor
                            )
                        }
                    } else {
                        val segModifier = if (seg.isKanji) {
                            Modifier
                                .align(Alignment.Bottom)
                                .clip(RoundedCornerShape(4.dp))
                                .clickable { onKanjiClick(seg) }
                        } else {
                            Modifier.align(Alignment.Bottom)
                        }
                        Text(
                            text = seg.surface,
                            fontSize = fontSize,
                            lineHeight = lineHeight,
                            fontWeight = fontWeight,
                            color = mainColor,
                            modifier = segModifier
                        )
                    }
                }
            }
        } else {
            Text(
                text = line.originalText,
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontWeight = fontWeight,
                color = mainColor
            )
        }

        val lineRomaji = line.romaji
        if (hasJapanese && prefs.showRomaji && !lineRomaji.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = lineRomaji,
                fontSize = if (isActive) 14.sp else 12.sp,
                lineHeight = 18.sp,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isActive) AccentCoral.copy(alpha = 0.92f) else AccentCoral.copy(alpha = 0.58f)
            )
        }

        val lineTranslationId = line.translationId
        if (prefs.showTranslationId && !lineTranslationId.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = lineTranslationId,
                fontSize = if (isActive) 14.sp else 12.sp,
                lineHeight = 18.sp,
                color = if (isActive) Color.White.copy(alpha = 0.85f) else TextSecondary.copy(alpha = 0.72f)
            )
        }
    }
}

@Composable
private fun KanjiOverrideDialog(
    segment: RubySegment,
    romajiMode: RomajiLongVowelMode,
    onDismiss: () -> Unit,
    onSave: (surface: String, readingHiragana: String, romaji: String?, isGlobal: Boolean) -> Unit
) {
    var surface by remember(segment) { mutableStateOf(segment.surface) }
    var reading by remember(segment) { mutableStateOf(segment.readingHiragana.orEmpty()) }
    var customRomaji by remember(segment) { mutableStateOf("") }
    var isGlobal by remember { mutableStateOf(false) }

    val previewRomaji = remember(reading, customRomaji, romajiMode) {
        if (customRomaji.isNotBlank()) {
            customRomaji.trim()
        } else if (reading.isNotBlank()) {
            JapaneseRomajiEngine.kanaToRomaji(reading, surface = surface, mode = romajiMode)
        } else {
            ""
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Koreksi Bacaan Kanji / Ateji") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = surface,
                    onValueChange = { surface = it },
                    label = { Text("Kanji / Kata") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = reading,
                    onValueChange = { reading = it },
                    label = { Text("Bacaan Hiragana (mis. そら / とき)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = customRomaji,
                    onValueChange = { customRomaji = it },
                    label = { Text("Romaji kustom (opsional)") },
                    placeholder = { Text(previewRomaji.ifBlank { "Otomatis dari Hiragana" }) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (previewRomaji.isNotBlank()) {
                    Text(
                        text = "Pratinjau Romaji: $previewRomaji",
                        style = MaterialTheme.typography.labelSmall,
                        color = AccentCoral
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { isGlobal = false }
                ) {
                    RadioButton(selected = !isGlobal, onClick = { isGlobal = false })
                    Text("Lagu ini saja", style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { isGlobal = true }
                ) {
                    RadioButton(selected = isGlobal, onClick = { isGlobal = true })
                    Text("Global (semua lagu)", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (surface.isNotBlank() && reading.isNotBlank()) {
                        onSave(
                            surface.trim(),
                            reading.trim(),
                            customRomaji.trim().takeIf { it.isNotEmpty() },
                            isGlobal
                        )
                    }
                }
            ) {
                Text("Simpan")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )
}

@Composable
private fun ManualLyricsSearchDialog(
    initialTitle: String,
    initialArtist: String,
    onDismiss: () -> Unit,
    onSearch: (title: String, artist: String) -> Unit
) {
    var title by remember { mutableStateOf(initialTitle) }
    var artist by remember { mutableStateOf(initialArtist) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cari Lirik Manual") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Judul Lagu") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it },
                    label = { Text("Artis") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (title.isNotBlank()) {
                        onSearch(title.trim(), artist.trim())
                    }
                }
            ) {
                Text("Cari")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )
}

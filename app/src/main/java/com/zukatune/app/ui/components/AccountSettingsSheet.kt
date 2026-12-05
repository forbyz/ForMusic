package com.zukatune.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.zukatune.app.BuildConfig
import com.zukatune.app.R
import com.zukatune.app.data.auth.AuthSession
import com.zukatune.app.model.AudioQuality
import com.zukatune.app.ui.theme.AccentCoral
import com.zukatune.app.ui.theme.DividerSubtle
import com.zukatune.app.ui.theme.SurfaceDark
import com.zukatune.app.ui.theme.SurfaceElevated
import com.zukatune.app.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountSettingsSheet(
    session: AuthSession?,
    isSyncing: Boolean,
    statusMessage: String?,
    authSessionExpired: Boolean,
    ytHistorySyncEnabled: Boolean,
    notificationLyricsEnabled: Boolean,
    audioQuality: AudioQuality,
    onDismiss: () -> Unit,
    onLoginWithWebView: (clearCookies: Boolean) -> Unit,
    onLoginWithManualCookie: (String) -> Unit,
    onSyncLibrary: () -> Unit,
    onLogout: () -> Unit,
    onToggleYtHistorySync: (Boolean) -> Unit,
    onToggleNotificationLyrics: (Boolean) -> Unit,
    onSelectAudioQuality: (AudioQuality) -> Unit,
    cacheLimitMb: Int,
    cacheUsageBytes: Long,
    cacheLimitOptionsMb: List<Int>,
    cacheMessage: String?,
    onSelectCacheLimit: (Int) -> Unit,
    onClearAudioCache: () -> Unit,
    onClearLyricsCache: () -> Unit
) {
    var showManualCookieDialog by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf<String?>(null) }
    var showAboutDialog by remember { mutableStateOf(false) }

    if (confirmClear != null) {
        val isAudio = confirmClear == "audio"
        AlertDialog(
            onDismissRequest = { confirmClear = null },
            title = { Text(if (isAudio) "Hapus cache lagu?" else "Hapus cache lirik?") },
            text = {
                Text(
                    if (isAudio) "Semua lagu offline akan dihapus dan harus diunduh ulang lewat streaming."
                    else "Lirik, terjemahan, romaji, dan penyesuaian sinkron lirik akan dihapus."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (isAudio) onClearAudioCache() else onClearLyricsCache()
                    confirmClear = null
                }) { Text("Hapus", color = AccentCoral) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = null }) { Text("Batal") } }
        )
    }

    if (showAboutDialog) {
        AboutDialog(onDismiss = { showAboutDialog = false })
    }

    if (showManualCookieDialog) {
        ManualCookieDialog(
            onDismiss = { showManualCookieDialog = false },
            onConfirm = { cookie ->
                showManualCookieDialog = false
                onLoginWithManualCookie(cookie)
            }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = SurfaceDark
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = "Akun & Pengaturan",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )

            Spacer(Modifier.height(14.dp))

            // YouTube Music Account Card
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = SurfaceElevated,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AccountAvatar(
                            avatarUrl = session?.account?.avatarUrl.orEmpty(),
                            isLoggedIn = session?.isLoggedIn == true,
                            sizeDp = 44
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            val account = session?.account
                            Text(
                                text = when {
                                    session?.isLoggedIn == true -> account?.name?.ifBlank { "Akun YouTube Music" } ?: "Akun YouTube Music"
                                    else -> "Belum Login YouTube Music"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when {
                                    session?.isLoggedIn == true ->
                                        account?.email?.ifBlank { account.handle.ifBlank { "Terhubung • Sinkronisasi aktif" } }
                                            ?: "Terhubung • Sinkronisasi aktif"
                                    else -> "Login untuk Quick Picks personal, Favorit & Playlist YT Music"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isSyncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = AccentCoral
                            )
                        }
                    }

                    if (session?.isLoggedIn == true && authSessionExpired) {
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = AccentCoral.copy(alpha = 0.16f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = "Sesi akun Google berakhir. Masuk kembali agar riwayat & favorit tetap tersinkron.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White
                                )
                                Spacer(Modifier.height(6.dp))
                                Button(
                                    onClick = {
                                        onDismiss()
                                        onLoginWithWebView(true)
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentCoral),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Masuk Kembali")
                                }
                            }
                        }
                    } else if (!statusMessage.isNullOrBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = statusMessage,
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentCoral
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    if (session?.isLoggedIn == true) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onSyncLibrary,
                                enabled = !isSyncing,
                                colors = ButtonDefaults.buttonColors(containerColor = AccentCoral),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Sinkronkan")
                            }
                            OutlinedButton(
                                onClick = onLogout,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Logout")
                            }
                        }
                    } else {
                        Button(
                            onClick = {
                                onDismiss()
                                onLoginWithWebView(true)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentCoral),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Login Akun YouTube Music")
                        }
                        Spacer(Modifier.height(6.dp))
                        TextButton(
                            onClick = { showManualCookieDialog = true },
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        ) {
                            Text("Atau tempel Cookie YT Music manual", color = TextSecondary)
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = DividerSubtle)
            Spacer(Modifier.height(12.dp))

            if (session?.isLoggedIn == true) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onToggleYtHistorySync(!ytHistorySyncEnabled) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        tint = if (ytHistorySyncEnabled) AccentCoral else TextSecondary,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Catat Riwayat ke YT Music",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = Color.White
                        )
                        Text(
                            text = "Sinkronkan lagu yang diputar online ke Riwayat & Recap akun YT Music",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = ytHistorySyncEnabled,
                        onCheckedChange = onToggleYtHistorySync,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = AccentCoral
                        )
                    )
                }
                Spacer(Modifier.height(4.dp))
            }

            // Notification Lyrics Option
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onToggleNotificationLyrics(!notificationLyricsEnabled) }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_notifications),
                    contentDescription = null,
                    tint = if (notificationLyricsEnabled) AccentCoral else TextSecondary,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Lirik di Notifikasi",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = Color.White
                    )
                    Text(
                        text = "Tampilkan lirik berjalan di notifikasi saat lagu diputar",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = notificationLyricsEnabled,
                    onCheckedChange = onToggleNotificationLyrics,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = AccentCoral
                    )
                )
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = DividerSubtle)
            Spacer(Modifier.height(12.dp))

            // Audio Quality Quick Selector
            Text(
                text = "Kualitas Audio",
                style = MaterialTheme.typography.labelLarge,
                color = TextSecondary
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AudioQuality.entries.forEach { quality ->
                    val selected = quality == audioQuality
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) AccentCoral else SurfaceElevated,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectAudioQuality(quality) }
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = quality.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = quality.description,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) Color.White.copy(alpha = 0.85f) else TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = DividerSubtle)
            Spacer(Modifier.height(12.dp))

            // Cache & Offline
            Text(
                text = "Cache & Offline",
                style = MaterialTheme.typography.labelLarge,
                color = TextSecondary
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Terpakai ${formatBytes(cacheUsageBytes)} dari batas ${formatLimit(cacheLimitMb)}. " +
                    "Lagu yang sudah diputar penuh bisa diputar offline.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                cacheLimitOptionsMb.forEach { option ->
                    val selected = option == cacheLimitMb
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) AccentCoral else SurfaceElevated,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectCacheLimit(option) }
                    ) {
                        Text(
                            text = formatLimit(option),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { confirmClear = "audio" },
                    modifier = Modifier.weight(1f)
                ) { Text("Hapus cache lagu") }
                OutlinedButton(
                    onClick = { confirmClear = "lyrics" },
                    modifier = Modifier.weight(1f)
                ) { Text("Hapus cache lirik") }
            }
            if (!cacheMessage.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(text = cacheMessage, style = MaterialTheme.typography.labelSmall, color = AccentCoral)
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = DividerSubtle)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { showAboutDialog = true }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = TextSecondary,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Tentang Aplikasi",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = Color.White
                    )
                    Text(
                        text = "ZukaTune v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        }
    }
}

internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(java.util.Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    else -> "${bytes / 1024L} KB"
}

private fun formatLimit(mb: Int): String =
    if (mb >= 1024) "${mb / 1024} GB" else "$mb MB"

@Composable
fun AccountAvatar(
    avatarUrl: String,
    isLoggedIn: Boolean,
    modifier: Modifier = Modifier,
    sizeDp: Int = 34
) {
    val context = LocalContext.current
    Box(
        modifier = modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(if (isLoggedIn) AccentCoral.copy(alpha = 0.25f) else SurfaceElevated),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Person,
            contentDescription = "Akun",
            tint = if (isLoggedIn) AccentCoral else TextSecondary,
            modifier = Modifier.size((sizeDp * 0.58f).dp)
        )
        if (avatarUrl.isNotBlank()) {
            val req = remember(avatarUrl) {
                ImageRequest.Builder(context)
                    .data(avatarUrl)
                    .size(Size(128, 128))
                    .build()
            }
            AsyncImage(
                model = req,
                contentDescription = "Foto akun",
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
        }
    }
}

@Composable
private fun AboutDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painter = painterResource(R.drawable.ic_app_logo),
                    contentDescription = "Logo ZukaTune",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
                Spacer(Modifier.width(12.dp))
                Text("Tentang ZukaTune", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AboutItem("Versi", "${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
                AboutItem("Perancang", "Forby Zuka")
                AboutItem("Pendiri", "Forby Zuka")
                Text(
                    text = "ZukaTune adalah pemutar musik dengan lirik berjalan, romaji, dan terjemahan, serta sinkronisasi dengan YouTube Music.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Text(
                    text = "Dirancang oleh Forby Zuka",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Tutup") }
        }
    )
}

@Composable
private fun AboutItem(label: String, value: String) {
    Column {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun ManualCookieDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var cookieInput by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tempel Cookie YouTube Music") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Salin header Cookie dari music.youtube.com yang mengandung SAPISID atau __Secure-3PAPISID.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                OutlinedTextField(
                    value = cookieInput,
                    onValueChange = { cookieInput = it },
                    label = { Text("Cookie") },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (cookieInput.isNotBlank()) onConfirm(cookieInput.trim())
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

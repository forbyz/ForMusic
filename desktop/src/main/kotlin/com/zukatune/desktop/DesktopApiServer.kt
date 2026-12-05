package com.zukatune.desktop

import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.model.AudioQuality
import com.zukatune.app.model.QueueMode
import com.zukatune.app.model.RomajiLongVowelMode
import com.zukatune.app.model.Song
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Localhost-only embedded HTTP server powering the Desktop Web UI and audio proxy.
 */
class DesktopApiServer(
    private val container: DesktopContainer,
    preferredPort: Int = 0,
    private val enableAutoShutdown: Boolean = true,
    private val onShutdownRequested: () -> Unit = {}
) : Closeable {

    private val json = Json(NetworkClient.json) {
        encodeDefaults = true
    }
    private val server: HttpServer = HttpServer.create(
        InetSocketAddress(InetAddress.getByName("127.0.0.1"), preferredPort),
        64
    )
    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "ZukaTune-HTTP").apply { isDaemon = true }
    }
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "ZukaTune-Lifecycle").apply { isDaemon = true }
    }
    private val activeEventClients = AtomicInteger(0)
    private val pendingShutdownLock = Any()
    private var pendingShutdownFuture: ScheduledFuture<*>? = null
    private val stopped = AtomicBoolean(false)

    val port: Int
        get() = server.address.port

    val baseUrl: String
        get() = "http://127.0.0.1:$port"

    init {
        server.executor = executor
        server.createContext("/api/") { exchange ->
            handleApiSafe(exchange)
        }
        server.createContext("/") { exchange ->
            handleStaticSafe(exchange)
        }
    }

    fun start() {
        server.start()
    }

    override fun close() {
        if (stopped.compareAndSet(false, true)) {
            synchronized(pendingShutdownLock) {
                pendingShutdownFuture?.cancel(false)
                pendingShutdownFuture = null
            }
            runCatching { server.stop(0) }
            runCatching { scheduler.shutdownNow() }
            runCatching { executor.shutdownNow() }
        }
    }

    private fun handleStaticSafe(exchange: HttpExchange) {
        try {
            val method = exchange.requestMethod.uppercase()
            if (method != "GET" && method != "HEAD") {
                sendEmpty(exchange, 405)
                return
            }
            val rawPath = exchange.requestURI.path.orEmpty()
            val (resourcePath, contentType) = when (rawPath) {
                "", "/", "/index.html" -> "web/index.html" to "text/html; charset=utf-8"
                "/styles.css" -> "web/styles.css" to "text/css; charset=utf-8"
                "/app.js" -> "web/app.js" to "application/javascript; charset=utf-8"
                "/icon.png" -> "web/icon.png" to "image/png"
                else -> {
                    sendEmpty(exchange, 404)
                    return
                }
            }

            val bytes = DesktopApiServer::class.java.classLoader
                ?.getResourceAsStream(resourcePath)
                ?.use { it.readBytes() }
                ?: if (rawPath == "/icon.png") {
                    DesktopIconGenerator.renderPngBytes(256)
                } else {
                    sendEmpty(exchange, 404)
                    return
                }

            exchange.responseHeaders.set("Content-Type", contentType)
            exchange.responseHeaders.set("Cache-Control", "no-store")
            exchange.responseHeaders.set("X-Content-Type-Options", "nosniff")
            exchange.responseHeaders.set("X-Frame-Options", "DENY")
            if (method == "HEAD") {
                exchange.responseHeaders.set("Content-Length", bytes.size.toString())
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
                return
            }
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        } catch (_: IOException) {
            runCatching { exchange.close() }
        } catch (_: Throwable) {
            runCatching { sendEmpty(exchange, 500) }
        }
    }

    private fun handleApiSafe(exchange: HttpExchange) {
        val path = exchange.requestURI.path.orEmpty()
        try {
            if (!isRequestAllowed(exchange)) {
                sendJson(exchange, 403, SimpleOkDto(ok = false, message = "Forbidden origin"))
                return
            }
            if (path.startsWith("/api/stream/")) {
                val videoId = decodePathSegment(path.removePrefix("/api/stream/"))
                container.audioStreamProxy.handle(exchange, videoId)
                return
            }
            if (path == "/api/events") {
                handleSseEvents(exchange)
                return
            }
            routeApi(exchange, path)
        } catch (_: IOException) {
            runCatching { exchange.close() }
        } catch (t: Throwable) {
            runCatching {
                sendJson(exchange, 500, SimpleOkDto(ok = false, message = t.message ?: "Server error"))
            }
        }
    }

    private fun routeApi(exchange: HttpExchange, path: String) {
        val method = exchange.requestMethod.uppercase()
        val query = parseQueryParams(exchange.requestURI.rawQuery)

        when {
            method == "GET" && path == "/api/health" -> {
                sendJson(
                    exchange,
                    200,
                    HealthDto(
                        ok = true,
                        version = DesktopContainer.APP_VERSION,
                        port = port,
                        dataDir = container.paths.dataDir.absolutePath
                    )
                )
            }

            method == "POST" && path == "/api/shutdown" -> {
                sendJson(exchange, 200, SimpleOkDto(ok = true, message = "Shutting down"))
                scheduler.schedule({
                    Thread({ onShutdownRequested() }, "ZukaTune-Shutdown").apply {
                        isDaemon = true
                        start()
                    }
                }, 120, TimeUnit.MILLISECONDS)
            }

            method == "GET" && path == "/api/home/quick-picks" -> {
                val songs = runBlocking { container.innerTube.getHomeQuickPicks() }
                sendJson(exchange, 200, songs)
            }

            method == "GET" && path == "/api/search/songs" -> {
                val q = query["q"].orEmpty()
                val songs = if (q.isBlank()) emptyList() else runBlocking { container.innerTube.searchSongs(q) }
                sendJson(exchange, 200, songs)
            }

            method == "GET" && path == "/api/search/artists" -> {
                val q = query["q"].orEmpty()
                val artists = if (q.isBlank()) {
                    emptyList()
                } else {
                    runBlocking { container.innerTube.searchArtists(q) }.map(ArtistSummaryDto::from)
                }
                sendJson(exchange, 200, artists)
            }

            method == "GET" && path == "/api/artist" -> {
                val browseId = query["browseId"]?.takeIf { it.isNotBlank() }
                val name = query["name"].orEmpty()
                val page = runBlocking { container.innerTube.getArtistPage(browseId, name) }
                sendJson(exchange, 200, ArtistPageDto.from(page))
            }

            method == "GET" && path == "/api/history" -> {
                val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 200) ?: 40
                sendJson(exchange, 200, container.database.getHistory(limit))
            }

            method == "POST" && path == "/api/songs/record-play" -> {
                val song = readJson<Song>(exchange)
                container.database.recordPlay(song)
                sendJson(exchange, 200, SimpleOkDto(ok = true))
            }

            method == "GET" && path == "/api/artists/local" -> {
                val frequent = container.database.getFrequentArtists(30)
                val liked = container.database.getLikedArtists(30)
                sendJson(exchange, 200, LocalArtistsResponseDto(frequent = frequent, liked = liked))
            }

            method == "GET" && path == "/api/liked" -> {
                sendJson(exchange, 200, container.database.getLikedSongs())
            }

            method == "POST" && path == "/api/liked/toggle" -> {
                val req = readJson<ToggleLikeRequestDto>(exchange)
                val liked = container.database.toggleLike(req.song)
                if (container.accountStore.isLoggedIn) {
                    runCatching { runBlocking { container.innerTube.setLikeStatus(req.song.videoId, liked) } }
                }
                sendJson(exchange, 200, ToggleLikeResponseDto(isLiked = liked))
            }

            method == "GET" && path == "/api/playlists" -> {
                sendJson(exchange, 200, container.database.getPlaylistsWithSongs())
            }

            method == "POST" && path == "/api/playlists" -> {
                val req = readJson<CreatePlaylistRequestDto>(exchange)
                val cleanName = req.name.trim()
                if (cleanName.isEmpty()) {
                    sendJson(exchange, 400, SimpleOkDto(ok = false, message = "Nama playlist tidak boleh kosong"))
                } else {
                    val id = container.database.createPlaylist(cleanName)
                    sendJson(exchange, 201, PlaylistDto(id = id, name = cleanName, createdAt = System.currentTimeMillis(), songs = emptyList()))
                }
            }

            method == "DELETE" && path.startsWith("/api/playlists/") && !path.contains("/songs/") -> {
                val id = path.removePrefix("/api/playlists/").toLongOrNull()
                if (id == null) {
                    sendJson(exchange, 400, SimpleOkDto(ok = false, message = "ID playlist tidak valid"))
                } else {
                    container.database.deletePlaylist(id)
                    sendJson(exchange, 200, SimpleOkDto(ok = true))
                }
            }

            method == "POST" && path.matches(Regex("^/api/playlists/\\d+/songs$")) -> {
                val id = path.removePrefix("/api/playlists/").substringBefore("/songs").toLongOrNull()
                val req = readJson<AddSongToPlaylistRequestDto>(exchange)
                if (id == null) {
                    sendJson(exchange, 400, SimpleOkDto(ok = false, message = "ID playlist tidak valid"))
                } else {
                    container.database.addSongToPlaylist(id, req.song)
                    sendJson(exchange, 200, SimpleOkDto(ok = true))
                }
            }

            method == "DELETE" && path.matches(Regex("^/api/playlists/\\d+/songs/.+$")) -> {
                val rest = path.removePrefix("/api/playlists/")
                val id = rest.substringBefore("/songs/").toLongOrNull()
                val videoId = decodePathSegment(rest.substringAfter("/songs/"))
                if (id == null || videoId.isBlank()) {
                    sendJson(exchange, 400, SimpleOkDto(ok = false, message = "Parameter tidak valid"))
                } else {
                    container.database.removeSongFromPlaylist(id, videoId)
                    sendJson(exchange, 200, SimpleOkDto(ok = true))
                }
            }

            method == "GET" && path == "/api/playlist/remote" -> {
                val browseId = query["browseId"].orEmpty()
                val songs = if (browseId.isBlank()) emptyList() else runBlocking { container.innerTube.getPlaylistSongs(browseId) }
                sendJson(exchange, 200, songs)
            }

            method == "GET" && path == "/api/offline/songs" -> {
                sendJson(exchange, 200, container.loadOfflineSongs())
            }

            method == "DELETE" && path.startsWith("/api/offline/songs/") -> {
                val videoId = decodePathSegment(path.removePrefix("/api/offline/songs/"))
                container.audioCache.removeSong(videoId)
                sendJson(exchange, 200, SimpleOkDto(ok = true))
            }

            method == "GET" && path == "/api/downloads/status" -> {
                sendJson(exchange, 200, container.songDownloader.currentStatus())
            }

            method == "POST" && path == "/api/downloads/enqueue" -> {
                val req = readJson<DownloadEnqueueRequestDto>(exchange)
                container.songDownloader.enqueue(req.songs)
                sendJson(exchange, 200, container.songDownloader.currentStatus())
            }

            method == "POST" && path == "/api/downloads/cancel" -> {
                container.songDownloader.cancelAll()
                sendJson(exchange, 200, container.songDownloader.currentStatus())
            }

            method == "POST" && path == "/api/downloads/dismiss" -> {
                container.songDownloader.dismissStatus()
                sendJson(exchange, 200, container.songDownloader.currentStatus())
            }

            method == "POST" && path.startsWith("/api/preload/") -> {
                val videoId = decodePathSegment(path.removePrefix("/api/preload/"))
                if (videoId.isNotBlank() && !container.audioCache.hasCompleteEntry(videoId)) {
                    container.streamResolver.preloadNext(videoId, container.audioQuality)
                }
                sendJson(exchange, 200, SimpleOkDto(ok = true))
            }

            method == "POST" && path == "/api/radio/start" -> {
                val req = readJson<RadioStartRequestDto>(exchange)
                val mode = runCatching { QueueMode.valueOf(req.mode) }.getOrDefault(QueueMode.NON_PLAYLIST_RADIO)
                val res = runBlocking {
                    container.radioController.startSession(mode, req.seedSong, req.existingQueue)
                }
                sendJson(exchange, 200, res)
            }

            method == "POST" && path == "/api/radio/more" -> {
                val req = readJson<RadioMoreRequestDto>(exchange)
                val songs = runBlocking {
                    container.radioController.fetchMore(req.sessionId, req.existingQueue)
                }
                sendJson(exchange, 200, RadioSessionResponseDto(sessionId = req.sessionId, songs = songs))
            }

            method == "GET" && path.startsWith("/api/lyrics/") -> {
                val sub = path.removePrefix("/api/lyrics/")
                if (sub == "prefs") {
                    sendJson(exchange, 200, LyricsDisplayPrefsDto.from(container.lyricsEnhancer.prefs.value))
                } else {
                    val videoId = decodePathSegment(sub)
                    val song = Song(
                        videoId = videoId,
                        title = query["title"].orEmpty(),
                        artist = query["artist"].orEmpty(),
                        album = query["album"].orEmpty(),
                        durationSeconds = query["duration"]?.toIntOrNull() ?: 0
                    )
                    val forceRefresh = query["forceRefresh"]?.toBooleanStrictOrNull() ?: false
                    val result = runBlocking {
                        container.lyricsRepository.getLyrics(
                            song = song,
                            knownLyricsBrowseId = container.getRememberedLyricsBrowseId(videoId),
                            forceRefresh = forceRefresh,
                            actualDurationSeconds = song.durationSeconds
                        )
                    }
                    if (result == null) {
                        sendJson(exchange, 404, SimpleOkDto(ok = false, message = "Lirik tidak ditemukan"))
                    } else {
                        sendJson(exchange, 200, LyricsResultDto.from(result))
                    }
                }
            }

            method == "POST" && path == "/api/lyrics/search-manual" -> {
                val req = readJson<ManualLyricsSearchRequestDto>(exchange)
                val result = runBlocking {
                    container.lyricsRepository.searchManual(
                        videoId = req.videoId,
                        customTitle = req.title,
                        customArtist = req.artist,
                        durationSeconds = req.durationSeconds
                    )
                }
                if (result == null) {
                    sendJson(exchange, 404, SimpleOkDto(ok = false, message = "Lirik tidak ditemukan"))
                } else {
                    sendJson(exchange, 200, LyricsResultDto.from(result))
                }
            }

            method == "POST" && path == "/api/lyrics/offset" -> {
                val req = readJson<LyricsOffsetRequestDto>(exchange)
                val clamped = req.offsetMs.coerceIn(-DesktopContainer.MAX_LYRICS_OFFSET_MS, DesktopContainer.MAX_LYRICS_OFFSET_MS)
                runBlocking { container.database.updateOffset(req.videoId, clamped) }
                sendJson(exchange, 200, LyricsOffsetRequestDto(videoId = req.videoId, offsetMs = clamped))
            }

            method == "POST" && path == "/api/lyrics/enhance" -> {
                val req = readJson<LyricsEnhanceRequestDto>(exchange)
                val enhanced = runBlocking {
                    container.lyricsEnhancer.enhanceLyrics(req.song, req.lyrics.toModel())
                }
                sendJson(exchange, 200, LyricsEnhancementDto.from(enhanced))
            }

            method == "POST" && path == "/api/lyrics/prefs" -> {
                val req = readJson<LyricsDisplayPrefsDto>(exchange)
                val updated = container.lyricsEnhancer.updatePrefs {
                    it.copy(
                        showFurigana = req.showFurigana,
                        showRomaji = req.showRomaji,
                        showTranslationId = req.showTranslationId,
                        romajiMode = RomajiLongVowelMode.fromName(req.romajiMode)
                    )
                }
                sendJson(exchange, 200, LyricsDisplayPrefsDto.from(updated))
            }

            method == "POST" && path == "/api/lyrics/kanji-override" -> {
                val req = readJson<KanjiOverrideRequestDto>(exchange)
                container.lyricsEnhancer.saveKanjiOverride(
                    videoId = req.videoId,
                    surface = req.surface,
                    readingHiragana = req.readingHiragana,
                    romaji = req.romaji,
                    isGlobal = req.isGlobal
                )
                sendJson(exchange, 200, SimpleOkDto(ok = true))
            }

            method == "DELETE" && path == "/api/lyrics/kanji-override" -> {
                val req = readJson<KanjiOverrideDeleteDto>(exchange)
                container.lyricsEnhancer.removeKanjiOverride(
                    videoId = req.videoId,
                    surface = req.surface,
                    isGlobal = req.isGlobal
                )
                sendJson(exchange, 200, SimpleOkDto(ok = true))
            }

            method == "GET" && path == "/api/account" -> {
                var session = container.accountStore.currentSession()
                if (session != null && session.isLoggedIn && session.account == null) {
                    val info = runCatching { runBlocking { container.innerTube.getAccountInfo() } }.getOrNull()
                    if (info != null) {
                        container.accountStore.updateAccountInfo(info)
                        session = container.accountStore.currentSession()
                    }
                }
                sendJson(exchange, 200, AccountStatusDto.fromSession(session))
            }

            method == "POST" && path == "/api/account/google-login/start" -> {
                val raw = exchange.requestBody.readBytes().toString(Charsets.UTF_8).trim()
                val req = if (raw.isNotEmpty()) json.decodeFromString<GoogleLoginStartRequestDto>(raw) else GoogleLoginStartRequestDto()
                val status = container.googleLoginManager.startLogin(clearCookies = req.clearCookies)
                sendJson(exchange, 200, status)
            }

            method == "GET" && path == "/api/account/google-login/status" -> {
                sendJson(exchange, 200, container.googleLoginManager.currentStatus())
            }

            method == "POST" && path == "/api/account/google-login/cancel" -> {
                sendJson(exchange, 200, container.googleLoginManager.cancelLogin())
            }

            method == "POST" && path == "/api/account/login-cookie" -> {
                val req = readJson<LoginCookieRequestDto>(exchange)
                val cleanCookie = DesktopGoogleLoginManager.sanitizeManualCookie(req.cookie)
                val saved = container.accountStore.saveLogin(cleanCookie)
                if (!saved) {
                    sendJson(
                        exchange,
                        400,
                        SimpleOkDto(ok = false, message = "Cookie tidak berisi SAPISID / __Secure-3PAPISID yang valid.")
                    )
                } else {
                    val info = runCatching { runBlocking { container.innerTube.getAccountInfo() } }.getOrNull()
                    if (info != null) {
                        container.accountStore.updateAccountInfo(info)
                    }
                    sendJson(
                        exchange,
                        200,
                        AccountStatusDto.fromSession(
                            session = container.accountStore.currentSession(),
                            statusMessage = "Cookie berhasil disimpan"
                        )
                    )
                }
            }

            method == "POST" && path == "/api/account/sync" -> {
                if (!container.accountStore.isLoggedIn) {
                    sendJson(exchange, 200, AccountStatusDto(isLoggedIn = false, statusMessage = "Belum login ke YouTube Music"))
                } else {
                    val status = runBlocking {
                        coroutineScope {
                            val accDef = async { runCatching { container.innerTube.getAccountInfo() }.getOrNull() }
                            val likedDef = async { runCatching { container.innerTube.getLikedSongs() }.getOrDefault(emptyList()) }
                            val plDef = async { runCatching { container.innerTube.getLibraryPlaylists() }.getOrDefault(emptyList()) }
                            val acc = accDef.await()
                            if (acc != null) container.accountStore.updateAccountInfo(acc)
                            val liked = likedDef.await()
                            val playlists = plDef.await().map(RemotePlaylistDto::from)
                            AccountStatusDto.fromSession(
                                session = container.accountStore.currentSession(),
                                ytLikedSongs = liked,
                                ytPlaylists = playlists,
                                statusMessage = "Tersinkron: ${liked.size} favorit, ${playlists.size} playlist"
                            )
                        }
                    }
                    sendJson(exchange, 200, status)
                }
            }

            method == "POST" && path == "/api/account/logout" -> {
                container.accountStore.logout()
                sendJson(exchange, 200, AccountStatusDto(isLoggedIn = false, statusMessage = "Logout berhasil"))
            }

            method == "GET" && path == "/api/settings" -> {
                sendJson(exchange, 200, container.buildSettingsDto())
            }

            method == "POST" && path == "/api/settings" -> {
                val req = readJson<UpdateSettingsRequestDto>(exchange)
                req.audioQuality?.let { container.setAudioQuality(AudioQuality.fromName(it)) }
                req.cacheLimitMb?.let { container.setCacheLimitMb(it) }
                req.minimizeToTray?.let { container.setMinimizeToTray(it) }
                sendJson(exchange, 200, container.buildSettingsDto())
            }

            method == "POST" && path == "/api/cache/clear-audio" -> {
                container.audioCache.clearAll()
                sendJson(exchange, 200, container.buildSettingsDto())
            }

            method == "POST" && path == "/api/cache/clear-lyrics" -> {
                runBlocking { container.database.clearAll() }
                container.database.clearLyricsExtra()
                container.lyricsRepository.clearMemoryCache()
                container.lyricsEnhancer.clearMemoryCache()
                sendJson(exchange, 200, SimpleOkDto(ok = true, message = "Cache lirik & terjemahan dihapus"))
            }

            else -> sendJson(exchange, 404, SimpleOkDto(ok = false, message = "Endpoint tidak ditemukan: $path"))
        }
    }

    private fun handleSseEvents(exchange: HttpExchange) {
        if (!exchange.requestMethod.equals("GET", ignoreCase = true)) {
            sendEmpty(exchange, 405)
            return
        }

        synchronized(pendingShutdownLock) {
            pendingShutdownFuture?.cancel(false)
            pendingShutdownFuture = null
        }
        activeEventClients.incrementAndGet()

        exchange.responseHeaders.set("Content-Type", "text/event-stream; charset=utf-8")
        exchange.responseHeaders.set("Cache-Control", "no-cache")
        exchange.responseHeaders.set("Connection", "keep-alive")
        exchange.sendResponseHeaders(200, 0)

        try {
            exchange.responseBody.use { out ->
                out.write("event: connected\ndata: {\"ok\":true}\n\n".toByteArray(Charsets.UTF_8))
                out.flush()
                while (!stopped.get()) {
                    Thread.sleep(15_000L)
                    out.write(": ping\n\n".toByteArray(Charsets.UTF_8))
                    out.flush()
                }
            }
        } catch (_: IOException) {
            // Client window closed
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            val remaining = activeEventClients.decrementAndGet()
            if (remaining <= 0 && enableAutoShutdown && !container.minimizeToTray && !stopped.get()) {
                synchronized(pendingShutdownLock) {
                    pendingShutdownFuture?.cancel(false)
                    pendingShutdownFuture = scheduler.schedule(
                        {
                            if (activeEventClients.get() <= 0 && !container.minimizeToTray && !stopped.get()) {
                                Thread({ onShutdownRequested() }, "ZukaTune-IdleShutdown").apply {
                                    isDaemon = true
                                    start()
                                }
                            }
                        },
                        4L,
                        TimeUnit.SECONDS
                    )
                }
            }
            runCatching { exchange.close() }
        }
    }

    private inline fun <reified T> readJson(exchange: HttpExchange): T {
        val raw = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
        return json.decodeFromString(raw)
    }

    private inline fun <reified T> sendJson(exchange: HttpExchange, status: Int, payload: T) {
        val bytes = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        exchange.responseHeaders.set("Cache-Control", "no-store")
        exchange.responseHeaders.set("X-Content-Type-Options", "nosniff")
        exchange.responseHeaders.set("X-Frame-Options", "DENY")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun isRequestAllowed(exchange: HttpExchange): Boolean {
        val localPort = port
        val host = exchange.requestHeaders.getFirst("Host")?.trim()
        if (!host.isNullOrEmpty() &&
            !host.equals("127.0.0.1:$localPort", ignoreCase = true) &&
            !host.equals("localhost:$localPort", ignoreCase = true)
        ) {
            return false
        }
        val origin = exchange.requestHeaders.getFirst("Origin")?.trim()
        if (!origin.isNullOrEmpty() &&
            !origin.equals("http://127.0.0.1:$localPort", ignoreCase = true) &&
            !origin.equals("http://localhost:$localPort", ignoreCase = true)
        ) {
            return false
        }
        val fetchSite = exchange.requestHeaders.getFirst("Sec-Fetch-Site")?.trim()
        if (!fetchSite.isNullOrEmpty() &&
            !fetchSite.equals("same-origin", ignoreCase = true) &&
            !fetchSite.equals("none", ignoreCase = true)
        ) {
            return false
        }
        return true
    }

    private fun sendEmpty(exchange: HttpExchange, status: Int) {
        exchange.sendResponseHeaders(status, -1)
        exchange.close()
    }

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            val eq = pair.indexOf('=')
            val k = if (eq >= 0) pair.substring(0, eq) else pair
            val v = if (eq >= 0) pair.substring(eq + 1) else ""
            val dk = URLDecoder.decode(k, Charsets.UTF_8)
            val dv = URLDecoder.decode(v, Charsets.UTF_8)
            if (dk.isNotEmpty()) map[dk] = dv
        }
        return map
    }

    private fun decodePathSegment(raw: String): String =
        URLDecoder.decode(raw, Charsets.UTF_8)
}

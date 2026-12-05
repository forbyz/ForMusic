package com.zukatune.app.data.innertube

import com.zukatune.app.data.auth.AuthSession
import com.zukatune.app.data.auth.SapisidAuth
import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.data.network.awaitResponse
import com.zukatune.app.model.AccountInfo
import com.zukatune.app.model.ArtistAlbum
import com.zukatune.app.model.ArtistPage
import com.zukatune.app.model.ArtistSummary
import com.zukatune.app.model.NextResult
import com.zukatune.app.model.PlaybackTrackingUrls
import com.zukatune.app.model.RelatedContext
import com.zukatune.app.model.ReleaseType
import com.zukatune.app.model.RemotePlaylist
import com.zukatune.app.model.Song
import com.zukatune.app.model.UnifiedSearchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Locale

data class PlayerClientProfile(
    val id: String,
    val clientName: String,
    val clientVersion: String,
    val clientNameHeader: String,
    val userAgent: String,
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val osName: String? = null,
    val osVersion: String? = null,
    val androidSdkVersion: Int? = null,
    val embedUrl: String? = null
)

class InnerTubeClient(
    private val httpClient: OkHttpClient = NetworkClient.okHttpClient,
    private val sessionProvider: () -> AuthSession? = { null },
    private val onInvalidDataSyncId: () -> Unit = {},
    private val onAuthExpired: () -> Unit = {}
) : PlaybackTrackingGateway {
    private data class PostOutcome(
        val statusCode: Int,
        val json: JsonObject?
    )
    @Volatile
    private var cachedVisitorData: String? = null

    private val hl: String
        get() = Locale.getDefault().language.ifBlank { "en" }

    private val gl: String
        get() = Locale.getDefault().country.ifBlank { "ID" }

    override val clientVersion: String
        get() = WEB_REMIX_VERSION

    override val languageCode: String
        get() = hl

    override val countryCode: String
        get() = gl

    suspend fun searchSongs(query: String): List<Song> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val response = postWebRemix(
            endpointPath = "search?prettyPrint=false",
            allowAnonymousFallback = true
        ) {
            put("query", trimmed)
            put("params", SEARCH_SONGS_PARAMS)
        } ?: return@withContext emptyList()

        InnerTubeParsers.extractVisitorData(response)?.let { cachedVisitorData = it }
        InnerTubeParsers.parseSearchSongs(response)
    }

    suspend fun searchArtists(query: String): List<ArtistSummary> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val response = postWebRemix(
            endpointPath = "search?prettyPrint=false",
            allowAnonymousFallback = true
        ) {
            put("query", trimmed)
            put("params", SEARCH_ARTISTS_PARAMS)
        } ?: return@withContext emptyList()

        InnerTubeParsers.extractVisitorData(response)?.let { cachedVisitorData = it }
        InnerTubeParsers.parseSearchArtists(response)
    }

    suspend fun searchAlbums(query: String): List<ArtistAlbum> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val response = postWebRemix(
            endpointPath = "search?prettyPrint=false",
            allowAnonymousFallback = true
        ) {
            put("query", trimmed)
            put("params", SEARCH_ALBUMS_PARAMS)
        } ?: return@withContext emptyList()

        InnerTubeParsers.extractVisitorData(response)?.let { cachedVisitorData = it }
        InnerTubeParsers.parseSearchAlbums(response)
    }

    suspend fun searchUnified(query: String): UnifiedSearchResult = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext UnifiedSearchResult()

        val response = postWebRemix(
            endpointPath = "search?prettyPrint=false",
            allowAnonymousFallback = true
        ) {
            put("query", trimmed)
        } ?: return@withContext UnifiedSearchResult()

        InnerTubeParsers.extractVisitorData(response)?.let { cachedVisitorData = it }
        val base = InnerTubeParsers.parseUnifiedSearch(response)

        val topArtist = base.artists.firstOrNull { it.browseId?.startsWith("UC") == true }
        val needsArtistDiscography = topArtist != null && (base.albums.size < 2 || base.singlesAndEps.size < 2)
        val needsAlbumFallback = topArtist == null && base.albums.isEmpty() && base.singlesAndEps.isEmpty()

        if (!needsArtistDiscography && !needsAlbumFallback) {
            return@withContext base
        }

        val (artistPage, searchedAlbums) = coroutineScope {
            val artistDeferred = if (needsArtistDiscography) {
                async<ArtistPage?> {
                    runCatching {
                        fetchBrowseArtistPage(topArtist!!.browseId!!, topArtist.name)
                    }.getOrNull()
                }
            } else {
                null
            }
            val albumsDeferred = if (needsAlbumFallback || (needsArtistDiscography && base.albums.isEmpty() && base.singlesAndEps.isEmpty())) {
                async<List<ArtistAlbum>> {
                    runCatching { searchAlbums(trimmed) }.getOrDefault(emptyList())
                }
            } else {
                null
            }
            artistDeferred?.await() to (albumsDeferred?.await() ?: emptyList())
        }

        mergeUnifiedEnrichment(
            base = base,
            artistPage = artistPage,
            searchedAlbums = searchedAlbums
        )
    }

    private fun mergeUnifiedEnrichment(
        base: UnifiedSearchResult,
        artistPage: ArtistPage?,
        searchedAlbums: List<ArtistAlbum>
    ): UnifiedSearchResult {
        val pageThumb = artistPage?.thumbnailUrl.orEmpty()
        val pageBrowseId = artistPage?.browseId
        val artists = if (pageThumb.isNotBlank()) {
            base.artists.mapIndexed { idx, summary ->
                val matchesTop = (pageBrowseId != null && summary.browseId == pageBrowseId) ||
                    (idx == 0 && summary.browseId?.startsWith("UC") == true)
                if (matchesTop && summary.thumbnailUrl.isBlank()) {
                    summary.copy(thumbnailUrl = pageThumb)
                } else {
                    summary
                }
            }
        } else {
            base.artists
        }

        val seenAlbumIds = HashSet<String>()
        val albums = mutableListOf<ArtistAlbum>()
        val singlesAndEps = mutableListOf<ArtistAlbum>()

        for (item in base.albums) {
            if (seenAlbumIds.add(item.browseId)) albums.add(item)
        }
        for (item in base.singlesAndEps) {
            if (seenAlbumIds.add(item.browseId)) singlesAndEps.add(item)
        }

        artistPage?.albums.orEmpty().forEach { item ->
            if (seenAlbumIds.add(item.browseId)) albums.add(item)
        }
        artistPage?.singles.orEmpty().forEach { item ->
            if (seenAlbumIds.add(item.browseId)) singlesAndEps.add(item)
        }
        searchedAlbums.forEach { item ->
            if (seenAlbumIds.add(item.browseId)) {
                if (item.releaseType == ReleaseType.ALBUM) {
                    albums.add(item)
                } else {
                    singlesAndEps.add(item)
                }
            }
        }

        val seenSongIds = HashSet<String>()
        val songs = mutableListOf<Song>()
        for (song in base.songs) {
            if (seenSongIds.add(song.videoId)) songs.add(song)
        }
        if (base.songs.size < 5 && artistPage != null) {
            for (song in artistPage.topSongs) {
                if (seenSongIds.add(song.videoId)) songs.add(song)
            }
        }

        return UnifiedSearchResult(
            artists = artists,
            songs = songs,
            albums = albums,
            singlesAndEps = singlesAndEps
        )
    }

    /**
     * 3-tier Artist lookup (`FR-2.4`):
     *  1. Direct `/browse(browseId)` if valid `UC...`
     *  2. `/search` Artists category to discover `UC...` -> `/browse(foundBrowseId)`
     *  3. Filtered `searchSongs(artistName)` fallback so ArtistScreen always renders songs
     */
    suspend fun getArtistPage(
        browseId: String?,
        artistName: String
    ): ArtistPage = withContext(Dispatchers.IO) {
        val cleanName = artistName.trim()
        val directId = browseId?.trim()?.takeIf { it.startsWith("UC") }

        // Tier 1: Direct /browse(browseId)
        if (directId != null) {
            val directPage = fetchBrowseArtistPage(directId, cleanName)
            if (directPage != null && directPage.hasContent()) {
                return@withContext directPage
            }
        }

        // Tier 2: /search Artists -> /browse(UC...)
        if (cleanName.isNotBlank()) {
            val artistHits = searchArtists(cleanName)
            val bestHit = artistHits.firstOrNull { hit ->
                !hit.browseId.isNullOrBlank() && hit.name.equals(cleanName, ignoreCase = true)
            } ?: artistHits.firstOrNull { !it.browseId.isNullOrBlank() }

            val discoveredId = bestHit?.browseId?.takeIf { it.startsWith("UC") && it != directId }
            if (discoveredId != null) {
                val searchedPage = fetchBrowseArtistPage(discoveredId, bestHit.name.ifBlank { cleanName })
                if (searchedPage != null && searchedPage.hasContent()) {
                    return@withContext searchedPage
                }
            }
        }

        // Tier 3: Filtered searchSongs fallback
        val fallbackSongs = if (cleanName.isNotBlank()) {
            val rawHits = searchSongs(cleanName)
            val filtered = rawHits.filter { song ->
                song.artist.contains(cleanName, ignoreCase = true) ||
                    song.resolvedArtists().any { it.name.equals(cleanName, ignoreCase = true) }
            }
            filtered.ifEmpty { rawHits }
        } else {
            emptyList()
        }

        val fallbackThumb = fallbackSongs.firstOrNull()?.thumbnailUrl.orEmpty()
        ArtistPage(
            browseId = directId,
            name = cleanName.ifBlank { "Artis" },
            thumbnailUrl = fallbackThumb,
            topSongs = fallbackSongs
        )
    }

    private suspend fun fetchBrowseArtistPage(browseId: String, fallbackName: String): ArtistPage? {
        val response = postWebRemix(
            endpointPath = "browse?prettyPrint=false",
            allowAnonymousFallback = true
        ) {
            put("browseId", browseId)
        } ?: return null

        InnerTubeParsers.extractVisitorData(response)?.let { cachedVisitorData = it }
        return InnerTubeParsers.parseArtistPage(response, fallbackBrowseId = browseId, fallbackName = fallbackName)
    }

    private fun ArtistPage.hasContent(): Boolean =
        topSongs.isNotEmpty() || albums.isNotEmpty() || singles.isNotEmpty() || relatedArtists.isNotEmpty()

    suspend fun getHomeQuickPicks(): List<Song> = withContext(Dispatchers.IO) {
        val homeSongs = fetchBrowseSongs("FEmusic_home")
        if (homeSongs.size >= 5) {
            return@withContext homeSongs
        }
        // Anonymous FEmusic_home sometimes serves only playlist carousels; merge FEmusic_explore Trending songs.
        val exploreSongs = fetchBrowseSongs("FEmusic_explore")
        if (homeSongs.isEmpty()) return@withContext exploreSongs

        val seen = HashSet<String>(homeSongs.size + exploreSongs.size)
        buildList {
            for (s in homeSongs) if (seen.add(s.videoId)) add(s)
            for (s in exploreSongs) if (seen.add(s.videoId)) add(s)
        }
    }

    suspend fun getAccountInfo(): AccountInfo? = withContext(Dispatchers.IO) {
        if (sessionProvider()?.takeIf { it.isLoggedIn } == null) return@withContext null
        val response = postWebRemix(
            endpointPath = "account/account_menu?prettyPrint=false",
            allowAnonymousFallback = false
        ) {
            put("deviceTheme", "DEVICE_THEME_SUPPORTED")
            put("userInterfaceTheme", "USER_INTERFACE_THEME_DARK")
        } ?: return@withContext null

        InnerTubeParsers.extractVisitorData(response)?.let { cachedVisitorData = it }
        InnerTubeParsers.parseAccountInfo(response)
    }

    suspend fun getLikedSongs(): List<Song> = withContext(Dispatchers.IO) {
        if (sessionProvider()?.takeIf { it.isLoggedIn } == null) return@withContext emptyList()
        val likedFromLm = getPlaylistSongs("VLLM")
        if (likedFromLm.isNotEmpty()) return@withContext likedFromLm
        getPlaylistSongs("FEmusic_liked_videos")
    }

    suspend fun getLibraryPlaylists(): List<RemotePlaylist> = withContext(Dispatchers.IO) {
        if (sessionProvider()?.takeIf { it.isLoggedIn } == null) return@withContext emptyList()
        val response = postWebRemix(
            endpointPath = "browse?prettyPrint=false",
            allowAnonymousFallback = false
        ) {
            put("browseId", "FEmusic_liked_playlists")
        } ?: return@withContext emptyList()

        InnerTubeParsers.extractVisitorData(response)?.let { cachedVisitorData = it }
        InnerTubeParsers.parseLibraryPlaylists(response)
    }

    suspend fun getListeningHistory(): List<Song> = withContext(Dispatchers.IO) {
        if (sessionProvider()?.takeIf { it.isLoggedIn } == null) return@withContext emptyList()
        val response = postWebRemix(
            endpointPath = "browse?prettyPrint=false",
            allowAnonymousFallback = false
        ) {
            put("browseId", "FEmusic_history")
        } ?: return@withContext emptyList()

        InnerTubeParsers.extractVisitorData(response)?.let { cachedVisitorData = it }
        InnerTubeParsers.parseHistorySongs(response)
    }

    override suspend fun fetchAuthenticatedPlaybackTracking(
        videoId: String,
        cpn: String
    ): PlaybackTrackingUrls? = withContext(Dispatchers.IO) {
        if (sessionProvider()?.takeIf { it.isLoggedIn } == null) return@withContext null
        if (videoId.isBlank() || cpn.isBlank()) return@withContext null
        val response = postWebRemix(
            endpointPath = "player?prettyPrint=false",
            allowAnonymousFallback = false
        ) {
            put("videoId", videoId)
            put("cpn", cpn)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        } ?: return@withContext null

        InnerTubeParsers.extractVisitorData(response)?.let { cachedVisitorData = it }
        InnerTubeParsers.parsePlaybackTracking(response)
    }

    override suspend fun sendAuthenticatedPlaybackPing(
        url: String,
        params: Map<String, String>
    ): Int = withContext(Dispatchers.IO) {
        val session = sessionProvider()?.takeIf { it.isLoggedIn } ?: return@withContext -1
        val parsed = url.toHttpUrlOrNull() ?: return@withContext -1
        if (parsed.scheme != "https" || !isAllowedAuthHost(parsed.host)) {
            return@withContext -1
        }
        val urlBuilder = parsed.newBuilder()
        params.forEach { (k, v) -> urlBuilder.setQueryParameter(k, v) }
        val finalUrl = urlBuilder.build()

        val firstCode = getStatus(finalUrl, webRemixHeaders(authenticated = true, includeDataSyncId = true))
        if (firstCode in 200..299) return@withContext firstCode

        if (firstCode in setOf(400, 401, 403) && !session.dataSyncId.isNullOrBlank()) {
            val retryCode = getStatus(finalUrl, webRemixHeaders(authenticated = true, includeDataSyncId = false))
            if (retryCode in 200..299) {
                onInvalidDataSyncId()
                return@withContext retryCode
            }
            if (retryCode in setOf(401, 403)) {
                onAuthExpired()
            }
            return@withContext retryCode
        }

        if (firstCode in setOf(401, 403)) {
            onAuthExpired()
        }
        firstCode
    }

    suspend fun getPlaylistSongs(browseId: String): List<Song> = withContext(Dispatchers.IO) {
        val isPrivateLibrary = browseId == "VLLM" || browseId == "FEmusic_liked_videos"
        val response = postWebRemix(
            endpointPath = "browse?prettyPrint=false",
            allowAnonymousFallback = !isPrivateLibrary
        ) {
            put("browseId", browseId)
        } ?: return@withContext emptyList()

        InnerTubeParsers.extractVisitorData(response)?.let { cachedVisitorData = it }
        InnerTubeParsers.parsePlaylistSongs(response)
    }

    suspend fun getRelatedContext(relatedBrowseId: String): RelatedContext = withContext(Dispatchers.IO) {
        if (relatedBrowseId.isBlank()) return@withContext RelatedContext()
        val response = postWebRemix(
            endpointPath = "browse?prettyPrint=false",
            allowAnonymousFallback = true
        ) {
            put("browseId", relatedBrowseId)
        } ?: return@withContext RelatedContext()

        InnerTubeParsers.extractVisitorData(response)?.let { cachedVisitorData = it }
        InnerTubeParsers.parseRelatedContext(response)
    }

    suspend fun setLikeStatus(videoId: String, liked: Boolean): Boolean = withContext(Dispatchers.IO) {
        if (sessionProvider()?.takeIf { it.isLoggedIn } == null || videoId.isBlank()) return@withContext false
        val endpoint = if (liked) "like/like" else "like/removelike"
        postWebRemix(
            endpointPath = "$endpoint?prettyPrint=false",
            allowAnonymousFallback = false
        ) {
            putJsonObject("target") {
                put("videoId", videoId)
            }
        } != null
    }

    private suspend fun fetchBrowseSongs(browseId: String): List<Song> {
        val response = postWebRemix(
            endpointPath = "browse?prettyPrint=false",
            allowAnonymousFallback = true
        ) {
            put("browseId", browseId)
        } ?: return emptyList()

        InnerTubeParsers.extractVisitorData(response)?.let { cachedVisitorData = it }
        return InnerTubeParsers.parseHomeQuickPicks(response)
    }

    suspend fun getNextQueueAndLyricsId(
        videoId: String,
        includeRadio: Boolean = true,
        playlistIdOverride: String? = null,
        continuationToken: String? = null
    ): NextResult = withContext(Dispatchers.IO) {
        val response = postWebRemix(
            endpointPath = "next?prettyPrint=false",
            allowAnonymousFallback = true
        ) {
            if (!continuationToken.isNullOrBlank()) {
                put("continuation", continuationToken)
            } else {
                put("videoId", videoId)
                if (includeRadio) {
                    val pl = playlistIdOverride?.takeIf { it.isNotBlank() } ?: "RDAMVM$videoId"
                    put("playlistId", pl)
                    put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
                }
            }
            put("isAudioOnly", true)
            put("enablePersistentPlaylistPanel", true)
        } ?: return@withContext NextResult(emptyList(), null)

        InnerTubeParsers.extractVisitorData(response)?.let { cachedVisitorData = it }
        InnerTubeParsers.parseNextResult(response)
    }

    suspend fun getYouTubeLyrics(browseId: String): Pair<String, String?>? = withContext(Dispatchers.IO) {
        val response = postWebRemix(
            endpointPath = "browse?prettyPrint=false",
            allowAnonymousFallback = true
        ) {
            put("browseId", browseId)
        } ?: return@withContext null

        InnerTubeParsers.parseYouTubeLyrics(response)
    }

    suspend fun ensureVisitorData(): String? = withContext(Dispatchers.IO) {
        cachedVisitorData?.let { return@withContext it }
        sessionProvider()?.visitorData?.takeIf { it.isNotBlank() }?.let {
            cachedVisitorData = it
            return@withContext it
        }
        val response = postWebRemix(
            endpointPath = "browse?prettyPrint=false",
            allowAnonymousFallback = true
        ) {
            put("browseId", "FEmusic_home")
        }
        val vd = response?.let(InnerTubeParsers::extractVisitorData)
        if (!vd.isNullOrBlank()) {
            cachedVisitorData = vd
        }
        vd
    }

    /**
     * Player endpoint intentionally stays unauthenticated for ANDROID_VR / IOS direct audio URLs
     * (ANDROID_VR rejects cookies with LOGIN_REQUIRED).
     */
    suspend fun fetchPlayerResponse(
        videoId: String,
        profile: PlayerClientProfile
    ): JsonObject? = withContext(Dispatchers.IO) {
        val visitorData = cachedVisitorData ?: ensureVisitorData()
        val payload = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", profile.clientName)
                    put("clientVersion", profile.clientVersion)
                    put("hl", "en")
                    put("gl", gl)
                    visitorData?.let { put("visitorData", it) }
                    profile.deviceMake?.let { put("deviceMake", it) }
                    profile.deviceModel?.let { put("deviceModel", it) }
                    profile.osName?.let { put("osName", it) }
                    profile.osVersion?.let { put("osVersion", it) }
                    profile.androidSdkVersion?.let { put("androidSdkVersion", it) }
                }
                profile.embedUrl?.let { embed ->
                    putJsonObject("thirdParty") {
                        put("embedUrl", embed)
                    }
                }
            }
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }

        val headers = mutableMapOf(
            "User-Agent" to profile.userAgent,
            "X-YouTube-Client-Name" to profile.clientNameHeader,
            "X-YouTube-Client-Version" to profile.clientVersion
        )
        visitorData?.let { headers["X-Goog-Visitor-Id"] = it }

        postJson(
            url = "$YOUTUBEI_API_URL/player?prettyPrint=false",
            body = payload,
            headers = headers
        )
    }

    private suspend fun postWebRemix(
        endpointPath: String,
        allowAnonymousFallback: Boolean,
        buildBody: JsonObjectBuilder.() -> Unit
    ): JsonObject? {
        val url = "$YTM_BASE_URL/$endpointPath"
        val session = sessionProvider()?.takeIf { it.isLoggedIn }

        if (session == null) {
            val payload = buildJsonObject {
                put("context", buildWebRemixContext(authenticated = false, includeDataSyncId = false))
                buildBody()
            }
            return postJsonWithStatus(
                url = url,
                body = payload,
                headers = webRemixHeaders(authenticated = false, includeDataSyncId = false)
            ).json
        }

        val firstPayload = buildJsonObject {
            put("context", buildWebRemixContext(authenticated = true, includeDataSyncId = true))
            buildBody()
        }
        val first = postJsonWithStatus(
            url = url,
            body = firstPayload,
            headers = webRemixHeaders(authenticated = true, includeDataSyncId = true)
        )
        if (first.json != null) return first.json

        val authRejected = first.statusCode in setOf(400, 401, 403)
        if (authRejected && !session.dataSyncId.isNullOrBlank()) {
            val noPagePayload = buildJsonObject {
                put("context", buildWebRemixContext(authenticated = true, includeDataSyncId = false))
                buildBody()
            }
            val retried = postJsonWithStatus(
                url = url,
                body = noPagePayload,
                headers = webRemixHeaders(authenticated = true, includeDataSyncId = false)
            )
            if (retried.json != null) {
                onInvalidDataSyncId()
                return retried.json
            }
            if (allowAnonymousFallback && retried.statusCode in setOf(400, 401, 403)) {
                val anonPayload = buildJsonObject {
                    put("context", buildWebRemixContext(authenticated = false, includeDataSyncId = false))
                    buildBody()
                }
                return postJsonWithStatus(
                    url = url,
                    body = anonPayload,
                    headers = webRemixHeaders(authenticated = false, includeDataSyncId = false)
                ).json
            }
            if (!allowAnonymousFallback && retried.statusCode in setOf(401, 403)) {
                onAuthExpired()
            }
            return null
        }

        if (allowAnonymousFallback && authRejected) {
            val anonPayload = buildJsonObject {
                put("context", buildWebRemixContext(authenticated = false, includeDataSyncId = false))
                buildBody()
            }
            return postJsonWithStatus(
                url = url,
                body = anonPayload,
                headers = webRemixHeaders(authenticated = false, includeDataSyncId = false)
            ).json
        }
        if (!allowAnonymousFallback && first.statusCode in setOf(401, 403)) {
            onAuthExpired()
        }
        return null
    }

    private fun buildWebRemixContext(
        authenticated: Boolean = true,
        includeDataSyncId: Boolean = true
    ): JsonObject {
        val session = if (authenticated) sessionProvider()?.takeIf { it.isLoggedIn } else null
        val visitor = cachedVisitorData ?: session?.visitorData
        return buildJsonObject {
            putJsonObject("client") {
                put("clientName", "WEB_REMIX")
                put("clientVersion", WEB_REMIX_VERSION)
                put("hl", hl)
                put("gl", gl)
                visitor?.let { put("visitorData", it) }
            }
            val delegated = if (includeDataSyncId) session?.dataSyncId else null
            if (!delegated.isNullOrBlank()) {
                putJsonObject("user") {
                    put("onBehalfOfUser", delegated)
                }
            }
        }
    }

    private fun webRemixHeaders(
        authenticated: Boolean = true,
        includeDataSyncId: Boolean = true
    ): Map<String, String> = buildMap {
        put("Origin", SapisidAuth.YTM_ORIGIN)
        put("Referer", "${SapisidAuth.YTM_ORIGIN}/")
        put("User-Agent", WEB_USER_AGENT)
        put("X-YouTube-Client-Name", "67")
        put("X-YouTube-Client-Version", WEB_REMIX_VERSION)

        val session = if (authenticated) sessionProvider()?.takeIf { it.isLoggedIn } else null
        val visitor = cachedVisitorData ?: session?.visitorData
        visitor?.let { put("X-Goog-Visitor-Id", it) }

        if (session != null) {
            put("Cookie", session.cookie)
            put("X-Origin", SapisidAuth.YTM_ORIGIN)
            put("X-Goog-AuthUser", "0")
            SapisidAuth.buildAuthorizationHeader(session.cookie)?.let { auth ->
                put("Authorization", auth)
            }
            if (includeDataSyncId) {
                session.dataSyncId?.takeIf { it.isNotBlank() }?.let { pageId ->
                    put("X-Goog-PageId", pageId)
                }
            }
        }
    }

    private suspend fun getStatus(
        url: HttpUrl,
        headers: Map<String, String>
    ): Int {
        return try {
            val reqBuilder = Request.Builder()
                .url(url)
                .get()
            headers.forEach { (k, v) -> reqBuilder.header(k, v) }

            httpClient.newCall(reqBuilder.build()).awaitResponse().use { resp ->
                resp.code
            }
        } catch (_: IOException) {
            -1
        } catch (_: Exception) {
            -1
        }
    }

    private suspend fun postJson(
        url: String,
        body: JsonObject,
        headers: Map<String, String>
    ): JsonObject? = postJsonWithStatus(url, body, headers).json

    private suspend fun postJsonWithStatus(
        url: String,
        body: JsonObject,
        headers: Map<String, String>
    ): PostOutcome {
        return try {
            val requestBody = body.toString().toRequestBody(JSON_MEDIA_TYPE)
            val reqBuilder = Request.Builder()
                .url(url)
                .post(requestBody)
            headers.forEach { (k, v) -> reqBuilder.header(k, v) }

            httpClient.newCall(reqBuilder.build()).awaitResponse().use { resp ->
                if (!resp.isSuccessful) {
                    return PostOutcome(resp.code, null)
                }
                val raw = resp.body?.string() ?: return PostOutcome(resp.code, null)
                PostOutcome(resp.code, NetworkClient.json.parseToJsonElement(raw) as? JsonObject)
            }
        } catch (_: IOException) {
            PostOutcome(-1, null)
        } catch (_: Exception) {
            PostOutcome(-1, null)
        }
    }

    companion object {
        private const val YTM_BASE_URL = "https://music.youtube.com/youtubei/v1"
        private const val YOUTUBEI_API_URL = "https://youtubei.googleapis.com/youtubei/v1"
        private const val WEB_REMIX_VERSION = "1.20250310.01.00"
        private const val SEARCH_SONGS_PARAMS = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
        private const val SEARCH_ARTISTS_PARAMS = "EgWKAQIgAWoKEAkQBRAKEAMQBA%3D%3D"
        private const val SEARCH_ALBUMS_PARAMS = "EgWKAQIYAWoKEAkQBRAKEAMQBA%3D%3D"
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun isAllowedAuthHost(host: String): Boolean {
            val normalized = host.trim().lowercase(Locale.US)
            return normalized == "youtube.com" || normalized.endsWith(".youtube.com")
        }

        val CLIENT_VISIONOS = PlayerClientProfile(
            id = "VISIONOS",
            clientName = "VISIONOS",
            clientVersion = "0.1",
            clientNameHeader = "101",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15",
            deviceMake = "Apple",
            deviceModel = "RealityDevice14,1",
            osName = "visionOS",
            osVersion = "1.3.21O771"
        )

        val CLIENT_ANDROID_VR = PlayerClientProfile(
            id = "ANDROID_VR",
            clientName = "ANDROID_VR",
            clientVersion = "1.65.10",
            clientNameHeader = "28",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            osName = "Android",
            osVersion = "12L",
            androidSdkVersion = 32
        )

        val CLIENT_IOS = PlayerClientProfile(
            id = "IOS",
            clientName = "IOS",
            clientVersion = "20.10.4",
            clientNameHeader = "5",
            userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
            osName = "iPhone",
            osVersion = "18.3.2.22D82"
        )

        val CLIENT_TV_EMBEDDED = PlayerClientProfile(
            id = "TVHTML5_SIMPLY_EMBEDDED",
            clientName = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
            clientVersion = "2.0",
            clientNameHeader = "85",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            embedUrl = "https://www.youtube.com/"
        )
    }
}

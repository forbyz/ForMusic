package com.zukatune.app.data.innertube

import com.zukatune.app.model.AccountInfo
import com.zukatune.app.model.ArtistAlbum
import com.zukatune.app.model.ArtistPage
import com.zukatune.app.model.ArtistRef
import com.zukatune.app.model.ArtistSummary
import com.zukatune.app.model.NextResult
import com.zukatune.app.model.PlaybackTrackingUrls
import com.zukatune.app.model.RelatedContext
import com.zukatune.app.model.RelatedPlaylistRef
import com.zukatune.app.model.ReleaseType
import com.zukatune.app.model.RemotePlaylist
import com.zukatune.app.model.Song
import com.zukatune.app.model.UnifiedSearchResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Defensive JSON parsers for YouTube Music WEB_REMIX responses.
 * Pure Kotlin (JVM-testable without Android dependencies).
 */
object InnerTubeParsers {

    private val DURATION_REGEX = Regex("^\\d{1,2}:\\d{2}(:\\d{2})?$")
    private val YEAR_REGEX = Regex("^\\d{4}$")
    private val STATS_REGEX = Regex("(?i).*(views|plays|likes|subscribers|listeners|pendengar|tayangan|kali diputar|lagu|songs).*")
    private val CONNECTOR_TOKENS = setOf("&", ",", "x", "×", "feat.", "feat", "ft.", "ft", "featuring", "with", "and", "/", ";", "-")
    private val ARTIST_SPLIT_REGEX = Regex(
        """\s*(?:,|;|\s+&\s+|\s+feat\.?\s+|\s+ft\.?\s+|\s+featuring\s+|\s+[x×]\s+)\s*""",
        RegexOption.IGNORE_CASE
    )
    private val NON_ARTIST_SEGMENT_LABELS = setOf(
        "song", "video", "lagu", "ep", "single", "album", "podcast", "episode", "artist", "artis"
    )
    private val EP_TOKEN_REGEX = Regex("""\bep\b""", RegexOption.IGNORE_CASE)
    private val SINGLE_TOKEN_REGEX = Regex("""\b(?:single|singel|singles)\b""", RegexOption.IGNORE_CASE)
    private val ALBUM_TOKEN_REGEX = Regex("""\b(?:album|albums)\b""", RegexOption.IGNORE_CASE)
    private val RELEASE_TYPE_SEGMENT_TOKENS = setOf(
        "album", "albums", "ep", "mini album", "single", "singel", "singles"
    )
    private val NON_MUSIC_SKIP_PAGE_TYPES = setOf(
        "MUSIC_PAGE_TYPE_PLAYLIST",
        "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE",
        "MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE",
        "MUSIC_PAGE_TYPE_AUDIOBOOK"
    )
    private val SKIP_SUBTITLE_LABELS = setOf("playlist", "podcast", "episode", "audiobook")

    data class ParsedRun(
        val text: String,
        val browseId: String? = null,
        val pageType: String? = null
    ) {
        val isArtistEndpoint: Boolean
            get() = pageType == "MUSIC_PAGE_TYPE_ARTIST" ||
                pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL" ||
                (browseId?.startsWith("UC") == true)

        val isAlbumEndpoint: Boolean
            get() = pageType == "MUSIC_PAGE_TYPE_ALBUM" ||
                (browseId?.startsWith("MPREb_") == true)
    }

    data class ExtractedSongMeta(
        val artistDisplay: String,
        val artists: List<ArtistRef>,
        val artistBrowseId: String?,
        val album: String,
        val durationSeconds: Int
    )

    fun parseSearchSongs(root: JsonObject): List<Song> {
        val result = mutableListOf<Song>()
        val seenIds = HashSet<String>()

        val tabs = root.obj("contents")
            ?.obj("tabbedSearchResultsRenderer")
            ?.arr("tabs") ?: return emptyList()

        for (tabEl in tabs) {
            val sections = tabEl.asObj()
                ?.obj("tabRenderer")
                ?.obj("content")
                ?.obj("sectionListRenderer")
                ?.arr("contents") ?: continue

            for (secEl in sections) {
                val shelfItems = secEl.asObj()
                    ?.obj("musicShelfRenderer")
                    ?.arr("contents") ?: continue

                for (itemEl in shelfItems) {
                    val renderer = itemEl.asObj()?.obj("musicResponsiveListItemRenderer") ?: continue
                    val song = parseResponsiveListItem(renderer) ?: continue
                    if (seenIds.add(song.videoId)) {
                        result.add(song)
                    }
                }
            }
        }
        return result
    }

    fun parseSearchArtists(root: JsonObject): List<ArtistSummary> {
        val result = mutableListOf<ArtistSummary>()
        val seenKeys = HashSet<String>()

        val tabs = root.obj("contents")
            ?.obj("tabbedSearchResultsRenderer")
            ?.arr("tabs") ?: return emptyList()

        for (tabEl in tabs) {
            val sections = tabEl.asObj()
                ?.obj("tabRenderer")
                ?.obj("content")
                ?.obj("sectionListRenderer")
                ?.arr("contents") ?: continue

            for (secEl in sections) {
                val shelfItems = secEl.asObj()
                    ?.obj("musicShelfRenderer")
                    ?.arr("contents") ?: continue

                for (itemEl in shelfItems) {
                    val renderer = itemEl.asObj()?.obj("musicResponsiveListItemRenderer") ?: continue
                    val nav = renderer.obj("navigationEndpoint")?.obj("browseEndpoint")
                    val browseId = nav?.str("browseId")?.takeIf { it.isNotBlank() }
                    val pageType = nav?.obj("browseEndpointContextSupportedConfigs")
                        ?.obj("browseEndpointContextMusicConfig")
                        ?.str("pageType")

                    if (pageType != null && pageType != "MUSIC_PAGE_TYPE_ARTIST" && pageType != "MUSIC_PAGE_TYPE_USER_CHANNEL") {
                        continue
                    }

                    val flexColumns = renderer.arr("flexColumns") ?: continue
                    val name = flexColumns.getOrNull(0)
                        ?.asObj()
                        ?.obj("musicResponsiveListItemFlexColumnRenderer")
                        ?.obj("text")
                        ?.runsText()
                        ?.trim()
                        .orEmpty()
                    if (name.isEmpty()) continue

                    val subtitle = flexColumns.getOrNull(1)
                        ?.asObj()
                        ?.obj("musicResponsiveListItemFlexColumnRenderer")
                        ?.obj("text")
                        ?.runsText()
                        ?.trim()
                        .orEmpty()

                    val thumb = renderer.obj("thumbnail")
                        ?.obj("musicThumbnailRenderer")
                        ?.obj("thumbnail")
                        ?.extractBestThumbUrl()
                        .orEmpty()

                    val dedupKey = browseId ?: name.lowercase()
                    if (seenKeys.add(dedupKey)) {
                        result.add(
                            ArtistSummary(
                                name = name,
                                browseId = browseId,
                                subtitle = subtitle,
                                thumbnailUrl = thumb
                            )
                        )
                    }
                }
            }
        }
        return result
    }

    fun parseSearchAlbums(root: JsonObject): List<ArtistAlbum> {
        val result = mutableListOf<ArtistAlbum>()
        val seenBrowseIds = HashSet<String>()

        for (secEl in extractSearchSections(root)) {
            val shelf = secEl.asObj()?.obj("musicShelfRenderer") ?: continue
            val shelfTitle = shelf.obj("title")?.runsText()?.trim().orEmpty()
            val shelfItems = shelf.arr("contents") ?: continue

            for (itemEl in shelfItems) {
                val renderer = itemEl.asObj()?.obj("musicResponsiveListItemRenderer") ?: continue
                val album = parseAlbumListItem(renderer, shelfTitle) ?: continue
                if (seenBrowseIds.add(album.browseId)) {
                    result.add(album)
                }
            }
        }
        return result
    }

    fun parseUnifiedSearch(root: JsonObject): UnifiedSearchResult {
        val artists = mutableListOf<ArtistSummary>()
        val seenArtistKeys = HashSet<String>()
        val songs = mutableListOf<Song>()
        val seenSongIds = HashSet<String>()
        val albums = mutableListOf<ArtistAlbum>()
        val singlesAndEps = mutableListOf<ArtistAlbum>()
        val seenAlbumIds = HashSet<String>()

        fun addArtist(summary: ArtistSummary) {
            if (summary.name.isBlank()) return
            val key = summary.browseId?.takeIf { it.isNotBlank() } ?: summary.name.lowercase()
            if (seenArtistKeys.add(key)) {
                artists.add(summary)
            }
        }

        fun addAlbum(album: ArtistAlbum) {
            if (album.browseId.isBlank() || album.title.isBlank()) return
            if (seenAlbumIds.add(album.browseId)) {
                if (album.releaseType == ReleaseType.ALBUM) {
                    albums.add(album)
                } else {
                    singlesAndEps.add(album)
                }
            }
        }

        fun addSong(song: Song) {
            if (song.videoId.isBlank() || song.title.isBlank()) return
            if (seenSongIds.add(song.videoId)) {
                songs.add(song)
            }
        }

        fun classifyAndAddResponsiveItem(
            renderer: JsonObject,
            shelfTitle: String,
            fallbackArtistName: String? = null,
            fallbackArtistBrowseId: String? = null
        ) {
            val topBrowseEp = renderer.obj("navigationEndpoint")?.obj("browseEndpoint")
            val flexColumns = renderer.arr("flexColumns")
            val titleBrowseEp = flexColumns?.getOrNull(0)
                ?.asObj()
                ?.obj("musicResponsiveListItemFlexColumnRenderer")
                ?.obj("text")
                ?.arr("runs")
                ?.firstOrNull()
                ?.asObj()
                ?.obj("navigationEndpoint")
                ?.obj("browseEndpoint")
            val browseEp = topBrowseEp ?: titleBrowseEp
            val browseId = browseEp?.str("browseId")?.takeIf { it.isNotBlank() }
            val pageType = browseEp?.obj("browseEndpointContextSupportedConfigs")
                ?.obj("browseEndpointContextMusicConfig")
                ?.str("pageType")

            if (pageType in NON_MUSIC_SKIP_PAGE_TYPES ||
                browseId?.startsWith("VL") == true ||
                (browseId?.startsWith("PL") == true && pageType != "MUSIC_PAGE_TYPE_ALBUM")
            ) {
                return
            }

            val isArtist = pageType == "MUSIC_PAGE_TYPE_ARTIST" ||
                pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL" ||
                (browseId?.startsWith("UC") == true)

            if (isArtist) {
                parseArtistListItem(renderer, browseId)?.let(::addArtist)
                return
            }

            val isAlbum = browseId != null && (
                pageType == "MUSIC_PAGE_TYPE_ALBUM" ||
                    browseId.startsWith("MPREb_") ||
                    browseId.startsWith("OLAK")
                )

            if (isAlbum) {
                parseAlbumListItem(renderer, shelfTitle)?.let { parsed ->
                    val enriched = if (parsed.artistName.isBlank() && !fallbackArtistName.isNullOrBlank()) {
                        parsed.copy(artistName = fallbackArtistName)
                    } else {
                        parsed
                    }
                    addAlbum(enriched)
                }
                return
            }

            val subtitleText = flexColumns?.getOrNull(1)
                ?.asObj()
                ?.obj("musicResponsiveListItemFlexColumnRenderer")
                ?.obj("text")
                ?.runsText()
                ?.trim()
                .orEmpty()
            if (hasSkippedSubtitleLabel(subtitleText)) {
                return
            }

            parseResponsiveListItem(renderer)?.let { parsed ->
                val enriched = if (!fallbackArtistName.isNullOrBlank()) {
                    enrichArtistFallback(parsed, fallbackArtistName, fallbackArtistBrowseId)
                } else {
                    parsed
                }
                addSong(enriched)
            }
        }

        for (secEl in extractSearchSections(root)) {
            val secObj = secEl.asObj() ?: continue

            val card = secObj.obj("musicCardShelfRenderer")
            if (card != null) {
                val titleObj = card.obj("title")
                val title = titleObj?.runsText()?.trim().orEmpty()
                val subtitleObj = card.obj("subtitle")
                val subtitleRuns = subtitleObj?.extractRuns().orEmpty()
                val subtitleText = subtitleObj?.runsText()?.trim().orEmpty()
                val thumb = card.obj("thumbnail")
                    ?.obj("musicThumbnailRenderer")
                    ?.obj("thumbnail")
                    ?.extractBestThumbUrl()
                    .orEmpty()

                val titleNav = titleObj?.arr("runs")?.firstOrNull()?.asObj()?.obj("navigationEndpoint")
                val onTapNav = card.obj("onTap")
                val browseEp = titleNav?.obj("browseEndpoint") ?: onTapNav?.obj("browseEndpoint")
                val browseId = browseEp?.str("browseId")?.takeIf { it.isNotBlank() }
                val pageType = browseEp?.obj("browseEndpointContextSupportedConfigs")
                    ?.obj("browseEndpointContextMusicConfig")
                    ?.str("pageType")

                val watchVideoId = titleNav?.obj("watchEndpoint")?.str("videoId")?.takeIf { it.isNotBlank() }
                    ?: onTapNav?.obj("watchEndpoint")?.str("videoId")?.takeIf { it.isNotBlank() }
                    ?: card.obj("thumbnailOverlay")
                        ?.obj("musicItemThumbnailOverlayRenderer")
                        ?.obj("content")
                        ?.obj("musicPlayButtonRenderer")
                        ?.obj("playNavigationEndpoint")
                        ?.obj("watchEndpoint")
                        ?.str("videoId")
                        ?.takeIf { it.isNotBlank() }
                    ?: card.arr("buttons")?.firstNotNullOfOrNull { btnEl ->
                        btnEl.asObj()
                            ?.obj("buttonRenderer")
                            ?.obj("command")
                            ?.obj("watchEndpoint")
                            ?.str("videoId")
                            ?.takeIf { it.isNotBlank() }
                    }

                val isCardArtist = pageType == "MUSIC_PAGE_TYPE_ARTIST" ||
                    pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL" ||
                    (browseId?.startsWith("UC") == true)
                val isCardAlbum = browseId != null && (
                    pageType == "MUSIC_PAGE_TYPE_ALBUM" ||
                        browseId.startsWith("MPREb_") ||
                        (browseId.startsWith("OLAK") && pageType != "MUSIC_PAGE_TYPE_PLAYLIST")
                    )

                if (title.isNotEmpty()) {
                    when {
                        isCardArtist -> {
                            addArtist(
                                ArtistSummary(
                                    name = title,
                                    browseId = browseId,
                                    subtitle = subtitleText,
                                    thumbnailUrl = thumb
                                )
                            )
                        }
                        isCardAlbum -> {
                            val albumBrowseId = browseId ?: continue
                            val (artistName, yearOrType, releaseType) = extractAlbumSubtitleMeta(
                                runs = subtitleRuns,
                                subtitleText = subtitleText
                            )
                            addAlbum(
                                ArtistAlbum(
                                    browseId = albumBrowseId,
                                    title = title,
                                    yearOrType = yearOrType,
                                    thumbnailUrl = thumb,
                                    artistName = artistName,
                                    releaseType = releaseType
                                )
                            )
                        }
                        pageType !in NON_MUSIC_SKIP_PAGE_TYPES &&
                            browseId?.startsWith("VL") != true &&
                            !hasSkippedSubtitleLabel(subtitleText) &&
                            watchVideoId != null -> {
                            val meta = extractMetadataFromRuns(
                                runs = subtitleRuns,
                                menuArtistBrowseId = extractMenuArtistBrowseId(card)
                            )
                            addSong(
                                Song(
                                    videoId = watchVideoId,
                                    title = title,
                                    artist = meta.artistDisplay,
                                    album = meta.album,
                                    durationSeconds = meta.durationSeconds,
                                    thumbnailUrl = thumb,
                                    artistBrowseId = meta.artistBrowseId,
                                    artists = meta.artists
                                )
                            )
                        }
                    }
                }

                for (nestedEl in card.arr("contents").orEmpty()) {
                    val nestedResp = nestedEl.asObj()?.obj("musicResponsiveListItemRenderer") ?: continue
                    classifyAndAddResponsiveItem(
                        renderer = nestedResp,
                        shelfTitle = "",
                        fallbackArtistName = if (isCardArtist) title else null,
                        fallbackArtistBrowseId = if (isCardArtist) browseId else null
                    )
                }
            }

            val shelf = secObj.obj("musicShelfRenderer")
            if (shelf != null) {
                val shelfTitle = shelf.obj("title")?.runsText()?.trim().orEmpty()
                val shelfLower = shelfTitle.lowercase()
                if ("playlist" in shelfLower ||
                    "podcast" in shelfLower ||
                    "episode" in shelfLower ||
                    "audiobook" in shelfLower
                ) {
                    continue
                }

                for (itemEl in shelf.arr("contents").orEmpty()) {
                    val renderer = itemEl.asObj()?.obj("musicResponsiveListItemRenderer") ?: continue
                    classifyAndAddResponsiveItem(renderer, shelfTitle = shelfTitle)
                }
            }
        }

        return UnifiedSearchResult(
            artists = artists,
            songs = songs,
            albums = albums,
            singlesAndEps = singlesAndEps
        )
    }

    private fun parseArtistListItem(renderer: JsonObject, browseId: String?): ArtistSummary? {
        val flexColumns = renderer.arr("flexColumns") ?: return null
        val name = flexColumns.getOrNull(0)
            ?.asObj()
            ?.obj("musicResponsiveListItemFlexColumnRenderer")
            ?.obj("text")
            ?.runsText()
            ?.trim()
            .orEmpty()
        if (name.isEmpty()) return null

        val subtitle = flexColumns.getOrNull(1)
            ?.asObj()
            ?.obj("musicResponsiveListItemFlexColumnRenderer")
            ?.obj("text")
            ?.runsText()
            ?.trim()
            .orEmpty()

        val thumb = renderer.obj("thumbnail")
            ?.obj("musicThumbnailRenderer")
            ?.obj("thumbnail")
            ?.extractBestThumbUrl()
            .orEmpty()

        return ArtistSummary(
            name = name,
            browseId = browseId,
            subtitle = subtitle,
            thumbnailUrl = thumb
        )
    }

    private fun parseAlbumListItem(renderer: JsonObject, shelfTitle: String = ""): ArtistAlbum? {
        val flexColumns = renderer.arr("flexColumns") ?: return null
        val topBrowseEp = renderer.obj("navigationEndpoint")?.obj("browseEndpoint")
        val titleBrowseEp = flexColumns.getOrNull(0)
            ?.asObj()
            ?.obj("musicResponsiveListItemFlexColumnRenderer")
            ?.obj("text")
            ?.arr("runs")
            ?.firstOrNull()
            ?.asObj()
            ?.obj("navigationEndpoint")
            ?.obj("browseEndpoint")
        val browseEp = topBrowseEp ?: titleBrowseEp
        val browseId = browseEp?.str("browseId")?.takeIf { it.isNotBlank() } ?: return null
        val pageType = browseEp.obj("browseEndpointContextSupportedConfigs")
            ?.obj("browseEndpointContextMusicConfig")
            ?.str("pageType")

        if (pageType in NON_MUSIC_SKIP_PAGE_TYPES) return null
        val looksLikeAlbum = pageType == "MUSIC_PAGE_TYPE_ALBUM" ||
            browseId.startsWith("MPREb_") ||
            browseId.startsWith("OLAK")
        if (!looksLikeAlbum) return null

        val title = flexColumns.getOrNull(0)
            ?.asObj()
            ?.obj("musicResponsiveListItemFlexColumnRenderer")
            ?.obj("text")
            ?.runsText()
            ?.trim()
            .orEmpty()
        if (title.isEmpty()) return null

        val subtitleTextObj = flexColumns.getOrNull(1)
            ?.asObj()
            ?.obj("musicResponsiveListItemFlexColumnRenderer")
            ?.obj("text")
        val subtitleRuns = subtitleTextObj?.extractRuns().orEmpty()
        val subtitleText = subtitleTextObj?.runsText()?.trim().orEmpty()

        val thumb = renderer.obj("thumbnail")
            ?.obj("musicThumbnailRenderer")
            ?.obj("thumbnail")
            ?.extractBestThumbUrl()
            .orEmpty()

        val (artistName, yearOrType, releaseType) = extractAlbumSubtitleMeta(
            runs = subtitleRuns,
            subtitleText = subtitleText,
            shelfTitle = shelfTitle
        )

        return ArtistAlbum(
            browseId = browseId,
            title = title,
            yearOrType = yearOrType,
            thumbnailUrl = thumb,
            artistName = artistName,
            releaseType = releaseType
        )
    }

    fun detectReleaseType(
        runs: List<ParsedRun>,
        subtitleText: String,
        shelfTitle: String = ""
    ): ReleaseType {
        val nonArtistSegments = if (runs.isNotEmpty()) {
            splitRunsByBullet(runs)
                .filter { seg -> seg.none { it.isArtistEndpoint } }
                .map { seg -> seg.joinToString("") { it.text }.trim() }
                .filter { it.isNotEmpty() }
        } else {
            subtitleText.split("•", "·")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        }

        // First pass: exact segment token match (prevents artist names like "The Singles" after "Album • " from overriding)
        for (seg in nonArtistSegments) {
            when (seg.lowercase()) {
                "ep", "mini album" -> return ReleaseType.EP
                "single", "singel" -> return ReleaseType.SINGLE
                "album" -> return ReleaseType.ALBUM
            }
        }

        // Second pass: regex token match across non-artist segments
        val joined = nonArtistSegments.joinToString(" • ")
        if (joined.isNotBlank()) {
            when {
                EP_TOKEN_REGEX.containsMatchIn(joined) -> return ReleaseType.EP
                SINGLE_TOKEN_REGEX.containsMatchIn(joined) -> return ReleaseType.SINGLE
                ALBUM_TOKEN_REGEX.containsMatchIn(joined) -> return ReleaseType.ALBUM
            }
        }

        // Fallback to shelf header title
        if (shelfTitle.isNotBlank()) {
            when {
                SINGLE_TOKEN_REGEX.containsMatchIn(shelfTitle) -> return ReleaseType.SINGLE
                EP_TOKEN_REGEX.containsMatchIn(shelfTitle) -> return ReleaseType.EP
                ALBUM_TOKEN_REGEX.containsMatchIn(shelfTitle) -> return ReleaseType.ALBUM
            }
        }

        return ReleaseType.ALBUM
    }

    private fun extractAlbumSubtitleMeta(
        runs: List<ParsedRun>,
        subtitleText: String,
        shelfTitle: String = ""
    ): Triple<String, String, ReleaseType> {
        val segments = splitRunsByBullet(runs).ifEmpty {
            subtitleText.split("•", "·")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { listOf(ParsedRun(text = it)) }
        }
        val releaseType = detectReleaseType(runs, subtitleText, shelfTitle)

        var year = ""
        val artistNames = mutableListOf<String>()
        for (seg in segments) {
            val segText = seg.joinToString("") { it.text }.trim()
            if (segText.isEmpty()) continue
            val segLower = segText.lowercase()
            val hasArtistEndpoint = seg.any { it.isArtistEndpoint }

            when {
                hasArtistEndpoint -> artistNames.add(segText)
                YEAR_REGEX.matches(segText) -> if (year.isEmpty()) year = segText
                segLower in RELEASE_TYPE_SEGMENT_TOKENS -> Unit
                DURATION_REGEX.matches(segText) || STATS_REGEX.matches(segText) -> Unit
                else -> artistNames.add(segText)
            }
        }

        val artistName = artistNames.joinToString(", ").trim()
        val yearOrType = year.ifBlank { subtitleText.trim() }
        return Triple(artistName, yearOrType, releaseType)
    }

    private fun splitRunsByBullet(runs: List<ParsedRun>): List<List<ParsedRun>> {
        if (runs.isEmpty()) return emptyList()
        val segments = mutableListOf<List<ParsedRun>>()
        val current = mutableListOf<ParsedRun>()

        for (run in runs) {
            val trimmed = run.text.trim()
            if (trimmed == "•" || trimmed == "·") {
                if (current.isNotEmpty()) {
                    segments.add(current.toList())
                    current.clear()
                }
            } else if (run.browseId == null && ('•' in run.text || '·' in run.text)) {
                val parts = run.text.split('•', '·')
                parts.forEachIndexed { idx, part ->
                    if (part.isNotBlank()) {
                        current.add(run.copy(text = part.trim()))
                    }
                    if (idx < parts.lastIndex && current.isNotEmpty()) {
                        segments.add(current.toList())
                        current.clear()
                    }
                }
            } else {
                current.add(run)
            }
        }
        if (current.isNotEmpty()) {
            segments.add(current.toList())
        }
        return segments
    }

    private fun hasSkippedSubtitleLabel(subtitleText: String): Boolean {
        if (subtitleText.isBlank()) return false
        return subtitleText.split("•", "·")
            .any { it.trim().lowercase() in SKIP_SUBTITLE_LABELS }
    }

    private fun extractSearchSections(root: JsonObject): List<JsonElement> {
        val contents = root.obj("contents") ?: return emptyList()
        val sections = mutableListOf<JsonElement>()

        contents.obj("tabbedSearchResultsRenderer")
            ?.arr("tabs")
            ?.forEach { tabEl ->
                tabEl.asObj()
                    ?.obj("tabRenderer")
                    ?.obj("content")
                    ?.obj("sectionListRenderer")
                    ?.arr("contents")
                    ?.let { sections.addAll(it) }
            }

        if (sections.isEmpty()) {
            contents.obj("sectionListRenderer")
                ?.arr("contents")
                ?.let { sections.addAll(it) }
        }

        return sections
    }

    fun parseArtistPage(
        root: JsonObject,
        fallbackBrowseId: String? = null,
        fallbackName: String = ""
    ): ArtistPage {
        val headerObj = root.obj("header")
        val immersive = headerObj?.obj("musicImmersiveHeaderRenderer")
        val visual = headerObj?.obj("musicVisualHeaderRenderer")
        val standard = headerObj?.obj("musicHeaderRenderer")

        val name = immersive?.obj("title")?.runsText()?.trim()
            ?: visual?.obj("title")?.runsText()?.trim()
            ?: standard?.obj("title")?.runsText()?.trim()
            ?: fallbackName.ifBlank { "Artis" }

        var description = immersive?.obj("description")?.runsText()?.trim()?.takeIf { it.isNotBlank() }
            ?: visual?.obj("description")?.runsText()?.trim()
            ?: ""
        var views = ""

        val monthlyAudience = immersive?.obj("monthlyListenerCount")?.runsText()?.trim()
            ?: visual?.obj("monthlyListenerCount")?.runsText()?.trim()
            ?: ""

        val subButton = immersive?.obj("subscriptionButton")?.obj("subscribeButtonRenderer")
            ?: visual?.obj("subscriptionButton")?.obj("subscribeButtonRenderer")
        val subscribers = subButton?.obj("subscriberCountText")?.runsText()?.trim()
            ?: subButton?.obj("shortSubscriberCountText")?.runsText()?.trim()
            ?: subButton?.obj("longSubscriberCountText")?.runsText()?.trim()
            ?: ""

        val thumbnailUrl = immersive?.obj("thumbnail")?.obj("musicThumbnailRenderer")?.obj("thumbnail")?.extractBestThumbUrl()
            ?: visual?.obj("foregroundThumbnail")?.obj("musicThumbnailRenderer")?.obj("thumbnail")?.extractBestThumbUrl()
            ?: visual?.obj("thumbnail")?.obj("musicThumbnailRenderer")?.obj("thumbnail")?.extractBestThumbUrl()
            ?: standard?.obj("thumbnail")?.obj("musicThumbnailRenderer")?.obj("thumbnail")?.extractBestThumbUrl()
            ?: ""

        val topSongs = mutableListOf<Song>()
        val seenSongIds = HashSet<String>()
        val albums = mutableListOf<ArtistAlbum>()
        val singles = mutableListOf<ArtistAlbum>()
        val seenAlbumIds = HashSet<String>()
        val relatedArtists = mutableListOf<ArtistSummary>()
        val seenArtistKeys = HashSet<String>()

        val sections = extractBrowseSections(root)
        for (secEl in sections) {
            val secObj = secEl.asObj() ?: continue

            val descShelf = secObj.obj("musicDescriptionShelfRenderer")
            if (descShelf != null) {
                if (description.isBlank()) {
                    description = descShelf.obj("description")?.runsText()?.trim().orEmpty()
                }
                if (views.isBlank()) {
                    views = descShelf.obj("subheader")?.runsText()?.trim().orEmpty()
                }
            }

            val shelf = secObj.obj("musicShelfRenderer")
            if (shelf != null) {
                val shelfTitle = shelf.obj("title")?.runsText()?.trim().orEmpty()
                val items = shelf.arr("contents").orEmpty()
                for (itemEl in items) {
                    val renderer = itemEl.asObj()?.obj("musicResponsiveListItemRenderer") ?: continue
                    val parsed = parseResponsiveListItem(renderer) ?: continue
                    val enriched = enrichArtistFallback(parsed, name, fallbackBrowseId)
                    if (seenSongIds.add(enriched.videoId)) {
                        topSongs.add(enriched)
                    }
                }
                if (shelfTitle.isNotEmpty() && items.isEmpty()) continue
            }

            val carousel = secObj.obj("musicCarouselShelfRenderer")
            if (carousel != null) {
                val headerTitle = carousel.obj("header")
                    ?.obj("musicCarouselShelfBasicHeaderRenderer")
                    ?.obj("title")
                    ?.runsText()
                    ?.trim()
                    .orEmpty()
                val headerLower = headerTitle.lowercase()
                val isSimilarArtistsSection = "like" in headerLower ||
                    "similar" in headerLower ||
                    "serupa" in headerLower ||
                    "artist" in headerLower ||
                    "artis" in headerLower
                val isPlaylistSection = "playlist" in headerLower || "featured" in headerLower

                val contents = carousel.arr("contents").orEmpty()
                for (itemEl in contents) {
                    val itemObj = itemEl.asObj() ?: continue
                    val twoRow = itemObj.obj("musicTwoRowItemRenderer")
                    if (twoRow != null) {
                        val nav = twoRow.obj("navigationEndpoint")
                        val browseEp = nav?.obj("browseEndpoint")
                        val itemBrowseId = browseEp?.str("browseId")?.takeIf { it.isNotBlank() }
                        val pageType = browseEp?.obj("browseEndpointContextSupportedConfigs")
                            ?.obj("browseEndpointContextMusicConfig")
                            ?.str("pageType")
                        val watchVideoId = nav?.obj("watchEndpoint")?.str("videoId")?.takeIf { it.isNotBlank() }

                        val itemTitle = twoRow.obj("title")?.runsText()?.trim().orEmpty()
                        val itemSubtitle = twoRow.obj("subtitle")?.runsText()?.trim().orEmpty()
                        val thumb = twoRow.obj("thumbnailRenderer")
                            ?.obj("musicThumbnailRenderer")
                            ?.obj("thumbnail")
                            ?.extractBestThumbUrl()
                            .orEmpty()

                        val looksLikeArtist = pageType == "MUSIC_PAGE_TYPE_ARTIST" ||
                            pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL" ||
                            (itemBrowseId?.startsWith("UC") == true) ||
                            (isSimilarArtistsSection && itemBrowseId != null && !itemBrowseId.startsWith("MPREb_"))

                        val looksLikeAlbum = pageType == "MUSIC_PAGE_TYPE_ALBUM" ||
                            (itemBrowseId?.startsWith("MPREb_") == true) ||
                            (itemBrowseId?.startsWith("OLAK") == true)

                        when {
                            looksLikeArtist && itemTitle.isNotEmpty() -> {
                                val key = itemBrowseId ?: itemTitle.lowercase()
                                if (seenArtistKeys.add(key)) {
                                    relatedArtists.add(
                                        ArtistSummary(
                                            name = itemTitle,
                                            browseId = itemBrowseId,
                                            subtitle = itemSubtitle,
                                            thumbnailUrl = thumb
                                        )
                                    )
                                }
                            }
                            looksLikeAlbum && itemBrowseId != null && itemTitle.isNotEmpty() -> {
                                if (seenAlbumIds.add(itemBrowseId)) {
                                    val subtitleRuns = twoRow.obj("subtitle")?.extractRuns().orEmpty()
                                    val releaseType = detectReleaseType(subtitleRuns, itemSubtitle, headerTitle)
                                    val albumObj = ArtistAlbum(
                                        browseId = itemBrowseId,
                                        title = itemTitle,
                                        yearOrType = itemSubtitle,
                                        thumbnailUrl = thumb,
                                        artistName = name,
                                        releaseType = releaseType
                                    )
                                    if (releaseType == ReleaseType.SINGLE || releaseType == ReleaseType.EP) {
                                        singles.add(albumObj)
                                    } else {
                                        albums.add(albumObj)
                                    }
                                }
                            }
                            watchVideoId != null && !isPlaylistSection -> {
                                val song = parseTwoRowItem(twoRow)?.let { enrichArtistFallback(it, name, fallbackBrowseId) }
                                if (song != null && seenSongIds.add(song.videoId)) {
                                    topSongs.add(song)
                                }
                            }
                        }
                    }

                    val resp = itemObj.obj("musicResponsiveListItemRenderer")
                    if (resp != null && !isPlaylistSection) {
                        val song = parseResponsiveListItem(resp)?.let { enrichArtistFallback(it, name, fallbackBrowseId) }
                        if (song != null && seenSongIds.add(song.videoId)) {
                            topSongs.add(song)
                        }
                    }
                }
            }

            val grid = secObj.obj("gridRenderer")
            if (grid != null) {
                val items = grid.arr("items").orEmpty()
                for (itemEl in items) {
                    val twoRow = itemEl.asObj()?.obj("musicTwoRowItemRenderer") ?: continue
                    val browseEp = twoRow.obj("navigationEndpoint")?.obj("browseEndpoint")
                    val itemBrowseId = browseEp?.str("browseId")?.takeIf { it.isNotBlank() } ?: continue
                    val pageType = browseEp.obj("browseEndpointContextSupportedConfigs")
                        ?.obj("browseEndpointContextMusicConfig")
                        ?.str("pageType")
                    val itemTitle = twoRow.obj("title")?.runsText()?.trim().orEmpty()
                    if (itemTitle.isEmpty()) continue
                    val itemSubtitle = twoRow.obj("subtitle")?.runsText()?.trim().orEmpty()
                    val thumb = twoRow.obj("thumbnailRenderer")
                        ?.obj("musicThumbnailRenderer")
                        ?.obj("thumbnail")
                        ?.extractBestThumbUrl()
                        .orEmpty()

                    if (pageType == "MUSIC_PAGE_TYPE_ARTIST" || itemBrowseId.startsWith("UC")) {
                        if (seenArtistKeys.add(itemBrowseId)) {
                            relatedArtists.add(ArtistSummary(itemTitle, itemBrowseId, itemSubtitle, thumb))
                        }
                    } else if (pageType == "MUSIC_PAGE_TYPE_ALBUM" || itemBrowseId.startsWith("MPREb_") || itemBrowseId.startsWith("OLAK")) {
                        if (seenAlbumIds.add(itemBrowseId)) {
                            val subtitleRuns = twoRow.obj("subtitle")?.extractRuns().orEmpty()
                            val releaseType = detectReleaseType(subtitleRuns, itemSubtitle)
                            val albumObj = ArtistAlbum(
                                browseId = itemBrowseId,
                                title = itemTitle,
                                yearOrType = itemSubtitle,
                                thumbnailUrl = thumb,
                                artistName = name,
                                releaseType = releaseType
                            )
                            if (releaseType == ReleaseType.SINGLE || releaseType == ReleaseType.EP) {
                                singles.add(albumObj)
                            } else {
                                albums.add(albumObj)
                            }
                        }
                    }
                }
            }
        }

        return ArtistPage(
            browseId = fallbackBrowseId,
            name = name,
            description = description,
            subscribers = subscribers,
            monthlyAudience = monthlyAudience,
            views = views,
            thumbnailUrl = thumbnailUrl,
            topSongs = topSongs,
            albums = albums,
            singles = singles,
            relatedArtists = relatedArtists
        )
    }

    private fun enrichArtistFallback(song: Song, artistName: String, browseId: String?): Song {
        val resolvedArtist = if (song.artist.isBlank() || song.artist.equals("Unknown Artist", ignoreCase = true)) {
            artistName
        } else {
            song.artist
        }
        val resolvedBrowse = song.artistBrowseId ?: browseId
        val resolvedList = if (song.artists.isNotEmpty()) {
            song.artists.mapIndexed { idx, ref ->
                if (idx == 0 && ref.browseId == null && resolvedBrowse != null &&
                    ref.name.equals(artistName, ignoreCase = true)
                ) {
                    ref.copy(browseId = resolvedBrowse)
                } else {
                    ref
                }
            }
        } else if (resolvedArtist.isNotBlank() && !resolvedArtist.equals("Unknown Artist", ignoreCase = true)) {
            listOf(ArtistRef(name = resolvedArtist, browseId = resolvedBrowse))
        } else {
            emptyList()
        }
        return song.copy(
            artist = resolvedArtist,
            artistBrowseId = resolvedBrowse,
            artists = resolvedList
        )
    }

    fun parseHomeQuickPicks(root: JsonObject): List<Song> {
        val result = mutableListOf<Song>()
        val seenIds = HashSet<String>()

        val tabs = root.obj("contents")
            ?.obj("singleColumnBrowseResultsRenderer")
            ?.arr("tabs") ?: return emptyList()

        for (tabEl in tabs) {
            val sections = tabEl.asObj()
                ?.obj("tabRenderer")
                ?.obj("content")
                ?.obj("sectionListRenderer")
                ?.arr("contents") ?: continue

            for (secEl in sections) {
                val secObj = secEl.asObj() ?: continue
                val carouselItems = secObj.obj("musicCarouselShelfRenderer")?.arr("contents")
                if (carouselItems != null) {
                    for (itemEl in carouselItems) {
                        val itemObj = itemEl.asObj() ?: continue
                        val song = itemObj.obj("musicResponsiveListItemRenderer")
                            ?.let(::parseResponsiveListItem)
                            ?: itemObj.obj("musicTwoRowItemRenderer")
                                ?.let(::parseTwoRowItem)
                        if (song != null && seenIds.add(song.videoId)) {
                            result.add(song)
                        }
                    }
                }
                val shelfItems = secObj.obj("musicShelfRenderer")?.arr("contents")
                if (shelfItems != null) {
                    for (itemEl in shelfItems) {
                        val song = itemEl.asObj()
                            ?.obj("musicResponsiveListItemRenderer")
                            ?.let(::parseResponsiveListItem)
                        if (song != null && seenIds.add(song.videoId)) {
                            result.add(song)
                        }
                    }
                }
            }
        }
        return result
    }

    fun parseNextResult(root: JsonObject): NextResult {
        val songs = mutableListOf<Song>()
        val seenIds = HashSet<String>()
        var lyricsBrowseId: String? = null
        var relatedBrowseId: String? = null
        var continuationToken: String? = null
        var automixPlaylistId: String? = null

        // Handle continuation responses (`continuationContents.playlistPanelContinuation`)
        val contPanel = root.obj("continuationContents")?.obj("playlistPanelContinuation")
        if (contPanel != null) {
            continuationToken = extractContinuationToken(contPanel)
            val entries = contPanel.arr("contents").orEmpty()
            for (entryEl in entries) {
                val entryObj = entryEl.asObj() ?: continue
                val videoRenderer = entryObj.obj("playlistPanelVideoRenderer")
                    ?: entryObj.obj("playlistPanelVideoWrapperRenderer")
                        ?.obj("primaryRenderer")
                        ?.obj("playlistPanelVideoRenderer")
                    ?: continue
                val song = parsePlaylistPanelVideo(videoRenderer) ?: continue
                if (seenIds.add(song.videoId)) {
                    songs.add(song)
                }
            }
            return NextResult(
                songs = songs,
                lyricsBrowseId = null,
                continuationToken = continuationToken,
                automixPlaylistId = null,
                relatedBrowseId = null
            )
        }

        val tabs = root.obj("contents")
            ?.obj("singleColumnMusicWatchNextResultsRenderer")
            ?.obj("tabbedRenderer")
            ?.obj("watchNextTabbedResultsRenderer")
            ?.arr("tabs") ?: return NextResult(emptyList(), null)

        for (tabEl in tabs) {
            val tabRenderer = tabEl.asObj()?.obj("tabRenderer") ?: continue
            val browseId = tabRenderer.obj("endpoint")
                ?.obj("browseEndpoint")
                ?.str("browseId")

            if (browseId != null) {
                when {
                    browseId.startsWith("MPLYt_") -> lyricsBrowseId = browseId
                    browseId.startsWith("MPTRt_") -> relatedBrowseId = browseId
                }
            }

            val panel = tabRenderer.obj("content")
                ?.obj("musicQueueRenderer")
                ?.obj("content")
                ?.obj("playlistPanelRenderer") ?: continue

            if (continuationToken == null) {
                continuationToken = extractContinuationToken(panel)
            }

            val panelContents = panel.arr("contents") ?: continue
            for (entryEl in panelContents) {
                val entryObj = entryEl.asObj() ?: continue
                val automixId = entryObj.obj("automixPreviewVideoRenderer")
                    ?.obj("content")
                    ?.obj("automixPlaylistVideoRenderer")
                    ?.obj("navigationEndpoint")
                    ?.obj("watchPlaylistEndpoint")
                    ?.str("playlistId")
                    ?.takeIf { it.isNotBlank() }
                if (automixId != null && automixPlaylistId == null) {
                    automixPlaylistId = automixId
                }

                val videoRenderer = entryObj.obj("playlistPanelVideoRenderer")
                    ?: entryObj.obj("playlistPanelVideoWrapperRenderer")
                        ?.obj("primaryRenderer")
                        ?.obj("playlistPanelVideoRenderer")
                    ?: continue

                val song = parsePlaylistPanelVideo(videoRenderer) ?: continue
                if (seenIds.add(song.videoId)) {
                    songs.add(song)
                }
            }
        }

        return NextResult(
            songs = songs,
            lyricsBrowseId = lyricsBrowseId,
            continuationToken = continuationToken,
            automixPlaylistId = automixPlaylistId,
            relatedBrowseId = relatedBrowseId
        )
    }

    private fun extractContinuationToken(panel: JsonObject): String? {
        val continuations = panel.arr("continuations") ?: return null
        for (contEl in continuations) {
            val contObj = contEl.asObj() ?: continue
            val token = contObj.obj("nextRadioContinuationData")?.str("continuation")
                ?: contObj.obj("nextContinuationData")?.str("continuation")
            if (!token.isNullOrBlank()) return token
        }
        return null
    }

    fun parseRelatedContext(root: JsonObject): RelatedContext {
        val songs = mutableListOf<Song>()
        val seenSongIds = HashSet<String>()
        val similarArtists = mutableListOf<ArtistSummary>()
        val seenArtistKeys = HashSet<String>()
        val playlistTitles = mutableListOf<String>()
        val seenPlaylistTitles = HashSet<String>()
        val playlists = mutableListOf<RelatedPlaylistRef>()
        val seenPlaylistIds = HashSet<String>()

        val sections = extractBrowseSections(root)
        for (secEl in sections) {
            val secObj = secEl.asObj() ?: continue
            val itemArrays = listOfNotNull(
                secObj.obj("musicCarouselShelfRenderer")?.arr("contents"),
                secObj.obj("musicShelfRenderer")?.arr("contents"),
                secObj.obj("gridRenderer")?.arr("items")
            )
            for (items in itemArrays) {
                for (itemEl in items) {
                    val itemObj = itemEl.asObj() ?: continue

                    itemObj.obj("musicResponsiveListItemRenderer")?.let { resp ->
                        val song = parseResponsiveListItem(resp)
                        if (song != null && seenSongIds.add(song.videoId)) {
                            songs.add(song)
                        }
                    }

                    itemObj.obj("musicTwoRowItemRenderer")?.let { twoRow ->
                        val nav = twoRow.obj("navigationEndpoint")
                        val browseEp = nav?.obj("browseEndpoint")
                        val browseId = browseEp?.str("browseId")?.takeIf { it.isNotBlank() }
                        val pageType = browseEp?.obj("browseEndpointContextSupportedConfigs")
                            ?.obj("browseEndpointContextMusicConfig")
                            ?.str("pageType")
                        val title = twoRow.obj("title")?.runsText()?.trim().orEmpty()
                        val subtitle = twoRow.obj("subtitle")?.runsText()?.trim().orEmpty()
                        val thumb = twoRow.obj("thumbnailRenderer")
                            ?.obj("musicThumbnailRenderer")
                            ?.obj("thumbnail")
                            ?.extractBestThumbUrl()
                            .orEmpty()

                        val isArtist = pageType == "MUSIC_PAGE_TYPE_ARTIST" ||
                            pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL" ||
                            (browseId?.startsWith("UC") == true)
                        val isPlaylist = pageType == "MUSIC_PAGE_TYPE_PLAYLIST" ||
                            (browseId?.startsWith("VL") == true) ||
                            (browseId?.startsWith("RD") == true) ||
                            (browseId?.startsWith("OLAK") == true)

                        when {
                            isArtist && title.isNotEmpty() -> {
                                val key = browseId ?: title.lowercase()
                                if (seenArtistKeys.add(key)) {
                                    similarArtists.add(
                                        ArtistSummary(
                                            name = title,
                                            browseId = browseId,
                                            subtitle = subtitle,
                                            thumbnailUrl = thumb
                                        )
                                    )
                                }
                            }
                            isPlaylist && title.isNotEmpty() -> {
                                if (seenPlaylistTitles.add(title.lowercase())) {
                                    playlistTitles.add(title)
                                }
                                if (!browseId.isNullOrBlank() && seenPlaylistIds.add(browseId)) {
                                    playlists.add(RelatedPlaylistRef(title = title, browseId = browseId))
                                }
                            }
                            nav?.obj("watchEndpoint")?.str("videoId")?.isNotBlank() == true -> {
                                val song = parseTwoRowItem(twoRow)
                                if (song != null && seenSongIds.add(song.videoId)) {
                                    songs.add(song)
                                }
                            }
                        }
                    }
                }
            }
        }

        return RelatedContext(
            songs = songs,
            similarArtists = similarArtists,
            playlistTitles = playlistTitles,
            playlists = playlists
        )
    }

    fun parseYouTubeLyrics(root: JsonObject): Pair<String, String?>? {
        val sections = root.obj("contents")
            ?.obj("sectionListRenderer")
            ?.arr("contents") ?: return null

        for (secEl in sections) {
            val shelf = secEl.asObj()?.obj("musicDescriptionShelfRenderer") ?: continue
            val text = shelf.obj("description")?.runsText()?.trim()
            if (!text.isNullOrEmpty()) {
                val footer = shelf.obj("footer")?.runsText()?.trim()
                return text to footer
            }
        }
        return null
    }

    fun parseAccountInfo(root: JsonObject): AccountInfo? {
        val actions = root.arr("actions") ?: return null
        for (actionEl in actions) {
            val header = actionEl.asObj()
                ?.obj("openPopupAction")
                ?.obj("popup")
                ?.obj("multiPageMenuRenderer")
                ?.obj("header")
                ?.obj("activeAccountHeaderRenderer")
                ?: continue

            val name = header.obj("accountName")?.runsText()?.trim().orEmpty()
            if (name.isEmpty()) continue
            val email = header.obj("accountEmail")?.runsText()?.trim().orEmpty()
            val handle = header.obj("channelHandle")?.runsText()?.trim().orEmpty()
            val avatar = header.obj("accountPhoto")
                ?.extractBestThumbUrl()
                .orEmpty()

            return AccountInfo(
                name = name,
                email = email,
                handle = handle,
                avatarUrl = avatar
            )
        }
        return null
    }

    fun parseLibraryPlaylists(root: JsonObject): List<RemotePlaylist> {
        val result = mutableListOf<RemotePlaylist>()
        val seen = HashSet<String>()

        val sections = extractBrowseSections(root)
        for (secEl in sections) {
            val secObj = secEl.asObj() ?: continue
            val itemArrays = listOfNotNull(
                secObj.obj("gridRenderer")?.arr("items"),
                secObj.obj("musicCarouselShelfRenderer")?.arr("contents"),
                secObj.obj("musicShelfRenderer")?.arr("contents")
            )
            for (items in itemArrays) {
                for (itemEl in items) {
                    val obj = itemEl.asObj() ?: continue
                    val twoRow = obj.obj("musicTwoRowItemRenderer")
                    if (twoRow != null) {
                        val browseId = twoRow.obj("navigationEndpoint")
                            ?.obj("browseEndpoint")
                            ?.str("browseId")
                            ?.takeIf { it.isNotBlank() }
                            ?: continue
                        // Skip "New playlist" placeholder buttons
                        if (!browseId.startsWith("VL") && !browseId.startsWith("FE")) continue
                        val title = twoRow.obj("title")?.runsText()?.trim().orEmpty()
                        if (title.isEmpty()) continue
                        val subtitle = twoRow.obj("subtitle")?.runsText()?.trim().orEmpty()
                        val thumb = twoRow.obj("thumbnailRenderer")
                            ?.obj("musicThumbnailRenderer")
                            ?.obj("thumbnail")
                            ?.extractBestThumbUrl()
                            .orEmpty()

                        if (seen.add(browseId)) {
                            result.add(
                                RemotePlaylist(
                                    browseId = browseId,
                                    title = title,
                                    subtitle = subtitle,
                                    thumbnailUrl = thumb
                                )
                            )
                        }
                    }
                }
            }
        }
        return result
    }

    fun parsePlaylistSongs(root: JsonObject): List<Song> = extractSongsFromBrowseSections(root)

    fun parseHistorySongs(root: JsonObject): List<Song> = extractSongsFromBrowseSections(root)

    fun parsePlaybackTracking(root: JsonObject): PlaybackTrackingUrls? {
        val tracking = root.obj("playbackTracking") ?: return null
        val playbackUrl = tracking.obj("videostatsPlaybackUrl")
            ?.str("baseUrl")
            ?.let(Song::normalizeThumbnailUrl)
            .orEmpty()
        val watchtimeUrl = tracking.obj("videostatsWatchtimeUrl")
            ?.str("baseUrl")
            ?.let(Song::normalizeThumbnailUrl)
            .orEmpty()
        if (playbackUrl.isBlank() && watchtimeUrl.isBlank()) return null

        val lengthSeconds = root.obj("videoDetails")
            ?.str("lengthSeconds")
            ?.toIntOrNull()
            ?.coerceAtLeast(0)
            ?: 0

        return PlaybackTrackingUrls(
            videostatsPlaybackUrl = playbackUrl,
            videostatsWatchtimeUrl = watchtimeUrl,
            lengthSeconds = lengthSeconds
        )
    }

    private fun extractSongsFromBrowseSections(root: JsonObject): List<Song> {
        val result = mutableListOf<Song>()
        val seen = HashSet<String>()

        val sections = extractBrowseSections(root)
        for (secEl in sections) {
            val secObj = secEl.asObj() ?: continue
            val itemArrays = listOfNotNull(
                secObj.obj("musicShelfRenderer")?.arr("contents"),
                secObj.obj("musicPlaylistShelfRenderer")?.arr("contents"),
                secObj.obj("musicCarouselShelfRenderer")?.arr("contents")
            )
            for (items in itemArrays) {
                for (itemEl in items) {
                    val itemObj = itemEl.asObj() ?: continue
                    val song = itemObj.obj("musicResponsiveListItemRenderer")
                        ?.let(::parseResponsiveListItem)
                        ?: itemObj.obj("musicTwoRowItemRenderer")
                            ?.let(::parseTwoRowItem)
                    if (song != null && seen.add(song.videoId)) {
                        result.add(song)
                    }
                }
            }
        }
        return result
    }

    private fun extractBrowseSections(root: JsonObject): List<JsonElement> {
        val contents = root.obj("contents") ?: return emptyList()
        val sections = mutableListOf<JsonElement>()

        // Single-column layout (mobile / standard browse)
        contents.obj("singleColumnBrowseResultsRenderer")
            ?.arr("tabs")
            ?.forEach { tabEl ->
                tabEl.asObj()
                    ?.obj("tabRenderer")
                    ?.obj("content")
                    ?.obj("sectionListRenderer")
                    ?.arr("contents")
                    ?.let { sections.addAll(it) }
            }

        // Two-column layout (modern WEB_REMIX playlists, albums & liked songs)
        val twoCol = contents.obj("twoColumnBrowseResultsRenderer")
        twoCol?.obj("secondaryContents")
            ?.obj("sectionListRenderer")
            ?.arr("contents")
            ?.let { sections.addAll(it) }
        twoCol?.arr("tabs")
            ?.forEach { tabEl ->
                tabEl.asObj()
                    ?.obj("tabRenderer")
                    ?.obj("content")
                    ?.obj("sectionListRenderer")
                    ?.arr("contents")
                    ?.let { sections.addAll(it) }
            }

        // Direct sectionListRenderer fallback
        contents.obj("sectionListRenderer")
            ?.arr("contents")
            ?.let { sections.addAll(it) }

        return sections
    }

    fun extractVisitorData(root: JsonObject): String? {
        return root.obj("responseContext")?.str("visitorData")?.takeIf { it.isNotBlank() }
    }

    fun parseDurationToSeconds(text: String?): Int {
        val trimmed = text?.trim() ?: return 0
        if (!DURATION_REGEX.matches(trimmed)) return 0
        val parts = trimmed.split(":")
        return try {
            when (parts.size) {
                2 -> parts[0].toInt() * 60 + parts[1].toInt()
                3 -> parts[0].toInt() * 3600 + parts[1].toInt() * 60 + parts[2].toInt()
                else -> 0
            }
        } catch (_: NumberFormatException) {
            0
        }
    }

    private fun parseResponsiveListItem(renderer: JsonObject): Song? {
        val videoId = renderer.obj("playlistItemData")?.str("videoId")?.takeIf { it.isNotBlank() }
            ?: renderer.obj("overlay")
                ?.obj("musicItemThumbnailOverlayRenderer")
                ?.obj("content")
                ?.obj("musicPlayButtonRenderer")
                ?.obj("playNavigationEndpoint")
                ?.obj("watchEndpoint")
                ?.str("videoId")
                ?.takeIf { it.isNotBlank() }
            ?: renderer.obj("navigationEndpoint")
                ?.obj("watchEndpoint")
                ?.str("videoId")
                ?.takeIf { it.isNotBlank() }
            ?: renderer.arr("flexColumns")
                ?.firstOrNull()
                ?.asObj()
                ?.obj("musicResponsiveListItemFlexColumnRenderer")
                ?.obj("text")
                ?.arr("runs")
                ?.firstOrNull()
                ?.asObj()
                ?.obj("navigationEndpoint")
                ?.obj("watchEndpoint")
                ?.str("videoId")
                ?.takeIf { it.isNotBlank() }
            ?: return null

        if (videoId.isBlank()) return null

        val flexColumns = renderer.arr("flexColumns") ?: return null
        val title = flexColumns.getOrNull(0)
            ?.asObj()
            ?.obj("musicResponsiveListItemFlexColumnRenderer")
            ?.obj("text")
            ?.runsText()
            ?.trim()
            .orEmpty()
        if (title.isEmpty()) return null

        val subtitleRuns = flexColumns.getOrNull(1)
            ?.asObj()
            ?.obj("musicResponsiveListItemFlexColumnRenderer")
            ?.obj("text")
            ?.extractRuns()
            .orEmpty()

        val thirdColRuns = flexColumns.getOrNull(2)
            ?.asObj()
            ?.obj("musicResponsiveListItemFlexColumnRenderer")
            ?.obj("text")
            ?.extractRuns()
            .orEmpty()

        // Also check fixedColumns for duration if present
        val fixedDuration = renderer.arr("fixedColumns")
            ?.firstOrNull()
            ?.asObj()
            ?.obj("musicResponsiveListItemFixedColumnRenderer")
            ?.obj("text")
            ?.runsText()
            ?.trim()

        val menuArtistBrowseId = extractMenuArtistBrowseId(renderer)
        val meta = extractMetadataFromRuns(
            runs = subtitleRuns,
            extraAlbumRuns = thirdColRuns,
            menuArtistBrowseId = menuArtistBrowseId,
            explicitDuration = fixedDuration
        )

        val thumb = renderer.obj("thumbnail")
            ?.obj("musicThumbnailRenderer")
            ?.obj("thumbnail")
            ?.extractBestThumbUrl()
            .orEmpty()

        return Song(
            videoId = videoId,
            title = title,
            artist = meta.artistDisplay,
            album = meta.album,
            durationSeconds = meta.durationSeconds,
            thumbnailUrl = thumb,
            artistBrowseId = meta.artistBrowseId,
            artists = meta.artists
        )
    }

    private fun parseTwoRowItem(renderer: JsonObject): Song? {
        val videoId = renderer.obj("navigationEndpoint")
            ?.obj("watchEndpoint")
            ?.str("videoId")
            ?.takeIf { it.isNotBlank() }
            ?: return null

        val title = renderer.obj("title")?.runsText()?.trim().orEmpty()
        if (title.isEmpty()) return null

        val subtitleRuns = renderer.obj("subtitle")?.extractRuns().orEmpty()
        val menuArtistBrowseId = extractMenuArtistBrowseId(renderer)
        val meta = extractMetadataFromRuns(
            runs = subtitleRuns,
            menuArtistBrowseId = menuArtistBrowseId,
            explicitDuration = null
        )

        val thumb = renderer.obj("thumbnailRenderer")
            ?.obj("musicThumbnailRenderer")
            ?.obj("thumbnail")
            ?.extractBestThumbUrl()
            .orEmpty()

        return Song(
            videoId = videoId,
            title = title,
            artist = meta.artistDisplay,
            album = meta.album,
            durationSeconds = meta.durationSeconds,
            thumbnailUrl = thumb,
            artistBrowseId = meta.artistBrowseId,
            artists = meta.artists
        )
    }

    private fun parsePlaylistPanelVideo(renderer: JsonObject): Song? {
        val videoId = renderer.str("videoId")?.takeIf { it.isNotBlank() } ?: return null
        val title = renderer.obj("title")?.runsText()?.trim().orEmpty()
        if (title.isEmpty()) return null

        val durationText = renderer.obj("lengthText")?.runsText()?.trim()
        val bylineRuns = (renderer.obj("longBylineText") ?: renderer.obj("shortBylineText"))
            ?.extractRuns()
            .orEmpty()
        val menuArtistBrowseId = extractMenuArtistBrowseId(renderer)

        val meta = extractMetadataFromRuns(
            runs = bylineRuns,
            menuArtistBrowseId = menuArtistBrowseId,
            explicitDuration = durationText
        )

        val thumb = renderer.obj("thumbnail")
            ?.extractBestThumbUrl()
            .orEmpty()

        return Song(
            videoId = videoId,
            title = title,
            artist = meta.artistDisplay,
            album = meta.album,
            durationSeconds = meta.durationSeconds,
            thumbnailUrl = thumb,
            artistBrowseId = meta.artistBrowseId,
            artists = meta.artists
        )
    }

    private fun extractMenuArtistBrowseId(renderer: JsonObject): String? {
        val items = renderer.obj("menu")
            ?.obj("menuRenderer")
            ?.arr("items")
            ?: return null

        for (itemEl in items) {
            val nav = itemEl.asObj()
                ?.obj("menuNavigationItemRenderer")
                ?.obj("navigationEndpoint")
                ?.obj("browseEndpoint")
                ?: continue
            val browseId = nav.str("browseId")?.takeIf { it.isNotBlank() } ?: continue
            val pageType = nav.obj("browseEndpointContextSupportedConfigs")
                ?.obj("browseEndpointContextMusicConfig")
                ?.str("pageType")
            if (pageType == "MUSIC_PAGE_TYPE_ARTIST" || browseId.startsWith("UC")) {
                return browseId
            }
        }
        return null
    }

    private fun extractMetadataFromRuns(
        runs: List<ParsedRun>,
        extraAlbumRuns: List<ParsedRun> = emptyList(),
        menuArtistBrowseId: String? = null,
        explicitDuration: String? = null
    ): ExtractedSongMeta {
        var duration = parseDurationToSeconds(explicitDuration)

        // Split runs into segments separated by bullet markers ("•" / "·")
        val segments = mutableListOf<List<ParsedRun>>()
        val current = mutableListOf<ParsedRun>()
        for (run in runs) {
            val trimmed = run.text.trim()
            if (trimmed == "•" || trimmed == "·") {
                if (current.isNotEmpty()) {
                    segments.add(current.toList())
                    current.clear()
                }
            } else {
                current.add(run)
            }
        }
        if (current.isNotEmpty()) {
            segments.add(current.toList())
        }

        val artistSegments = mutableListOf<List<ParsedRun>>()
        var albumText = ""
        val fallbackTextSegments = mutableListOf<List<ParsedRun>>()

        for (seg in segments) {
            val segText = seg.joinToString("") { it.text }.trim()
            if (segText.isEmpty()) continue
            val segLower = segText.lowercase()
            if (segLower in NON_ARTIST_SEGMENT_LABELS) continue
            if (DURATION_REGEX.matches(segText)) {
                if (duration == 0) duration = parseDurationToSeconds(segText)
                continue
            }
            if (STATS_REGEX.matches(segText)) continue
            if (YEAR_REGEX.matches(segText)) continue

            val hasArtistEndpoint = seg.any { it.isArtistEndpoint }
            val hasAlbumEndpoint = seg.any { it.isAlbumEndpoint }

            when {
                hasArtistEndpoint -> artistSegments.add(seg)
                hasAlbumEndpoint -> if (albumText.isEmpty()) albumText = segText
                else -> fallbackTextSegments.add(seg)
            }
        }

        // Resolve unlabeled segments: first non-endpoint segment becomes artist if no explicit artist segment was found
        var usedFallbackIdx = 0
        if (artistSegments.isEmpty() && fallbackTextSegments.isNotEmpty()) {
            artistSegments.add(fallbackTextSegments[0])
            usedFallbackIdx = 1
        }
        if (albumText.isEmpty() && usedFallbackIdx < fallbackTextSegments.size) {
            albumText = fallbackTextSegments[usedFallbackIdx].joinToString("") { it.text }.trim()
        }
        if (albumText.isEmpty() && extraAlbumRuns.isNotEmpty()) {
            val extraText = extraAlbumRuns.joinToString("") { it.text }.trim()
            if (extraText.isNotEmpty() &&
                !DURATION_REGEX.matches(extraText) &&
                !STATS_REGEX.matches(extraText) &&
                !YEAR_REGEX.matches(extraText)
            ) {
                albumText = extraText
            }
        }

        val parsedArtists = mutableListOf<ArtistRef>()
        val seenArtistNames = HashSet<String>()
        val displayBuilder = StringBuilder()

        for ((segIdx, seg) in artistSegments.withIndex()) {
            val segJoined = seg.joinToString("") { it.text }.trim()
            if (segJoined.isNotEmpty()) {
                if (displayBuilder.isNotEmpty()) displayBuilder.append(", ")
                displayBuilder.append(segJoined)
            }

            val endpointRuns = seg.filter { it.isArtistEndpoint && it.text.trim().isNotEmpty() }
            if (endpointRuns.isNotEmpty()) {
                // Collect explicit artist endpoint runs AND any unlinked non-connector artist runs in the same collaboration segment
                for (run in seg) {
                    val t = run.text.trim()
                    if (t.isEmpty() || t.lowercase() in CONNECTOR_TOKENS) continue
                    if (run.isArtistEndpoint || run.browseId == null) {
                        val subParts = if (run.isArtistEndpoint) {
                            listOf(t)
                        } else {
                            t.split(ARTIST_SPLIT_REGEX).map { it.trim() }.filter { it.isNotEmpty() }
                        }
                        for (part in subParts) {
                            if (seenArtistNames.add(part.lowercase())) {
                                parsedArtists.add(ArtistRef(name = part, browseId = run.browseId))
                            }
                        }
                    }
                }
            } else {
                // Plain text segment without browseId links
                val splitParts = segJoined.split(ARTIST_SPLIT_REGEX)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && it.lowercase() !in CONNECTOR_TOKENS }
                for ((partIdx, part) in splitParts.withIndex()) {
                    if (seenArtistNames.add(part.lowercase())) {
                        val bId = if (segIdx == 0 && partIdx == 0) menuArtistBrowseId else null
                        parsedArtists.add(ArtistRef(name = part, browseId = bId))
                    }
                }
            }
        }

        // Apply menuArtistBrowseId fallback if primary artist still lacks a browseId
        val finalArtists = if (parsedArtists.isNotEmpty() &&
            parsedArtists[0].browseId == null &&
            !menuArtistBrowseId.isNullOrBlank()
        ) {
            listOf(parsedArtists[0].copy(browseId = menuArtistBrowseId)) + parsedArtists.drop(1)
        } else {
            parsedArtists
        }

        val primaryBrowseId = finalArtists.firstNotNullOfOrNull { it.browseId } ?: menuArtistBrowseId
        val artistDisplay = displayBuilder.toString().trim().ifEmpty { "Unknown Artist" }

        return ExtractedSongMeta(
            artistDisplay = artistDisplay,
            artists = finalArtists,
            artistBrowseId = primaryBrowseId,
            album = albumText,
            durationSeconds = duration
        )
    }

    // Minimal zero-overhead Json helpers
    private fun JsonElement.asObj(): JsonObject? = this as? JsonObject
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.extractBestThumbUrl(): String? =
        arr("thumbnails")
            ?.lastOrNull()
            ?.asObj()
            ?.str("url")

    private fun JsonObject.runsText(): String? {
        val runs = arr("runs") ?: return str("simpleText")
        val sb = StringBuilder()
        for (el in runs) {
            val t = el.asObj()?.str("text") ?: continue
            sb.append(t)
        }
        return sb.toString().ifEmpty { null }
    }

    private fun JsonObject.extractRuns(): List<ParsedRun> {
        val runs = arr("runs")
        if (runs == null) {
            val simple = str("simpleText")?.takeIf { it.isNotBlank() } ?: return emptyList()
            return listOf(ParsedRun(text = simple))
        }
        return runs.mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            val text = obj.str("text") ?: return@mapNotNull null
            val browseEp = obj.obj("navigationEndpoint")?.obj("browseEndpoint")
            val browseId = browseEp?.str("browseId")?.takeIf { it.isNotBlank() }
            val pageType = browseEp?.obj("browseEndpointContextSupportedConfigs")
                ?.obj("browseEndpointContextMusicConfig")
                ?.str("pageType")
            ParsedRun(text = text, browseId = browseId, pageType = pageType)
        }
    }
}

package com.zukatune.app.data.innertube

import com.zukatune.app.model.PlaybackTrackingUrls
import com.zukatune.app.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.SecureRandom
import java.util.Locale
import java.util.Random

interface PlaybackTrackingGateway {
    val clientVersion: String
    val languageCode: String
    val countryCode: String

    suspend fun fetchAuthenticatedPlaybackTracking(videoId: String, cpn: String): PlaybackTrackingUrls?

    suspend fun sendAuthenticatedPlaybackPing(url: String, params: Map<String, String>): Int
}

/**
 * Reports authentic online YT Music playback (`stats/playback` after >= 3s real playback)
 * and periodic/final watchtime (`stats/watchtime` for Recap & cross-device `FEmusic_history`)
 * without adding latency to `StreamResolver` or queuing offline retries.
 */
class PlaybackHistoryReporter(
    private val gateway: PlaybackTrackingGateway,
    private val isLoggedInProvider: () -> Boolean,
    private val isEnabledProvider: () -> Boolean,
    private val isOnlineProvider: () -> Boolean,
    private val scope: CoroutineScope,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val initialFetchDelayMs: Long = DEFAULT_INITIAL_FETCH_DELAY_MS,
    private val playbackThresholdMs: Long = DEFAULT_PLAYBACK_THRESHOLD_MS,
    private val firstWatchtimeCheckpointMs: Long = DEFAULT_FIRST_WATCHTIME_CHECKPOINT_MS,
    private val subsequentWatchtimeIntervalMs: Long = DEFAULT_SUBSEQUENT_WATCHTIME_INTERVAL_MS,
    private val cpnGenerator: () -> String = { generateCpn() },
    private val logger: (String) -> Unit = {}
) {

    private data class ActiveSession(
        val sessionToken: Long,
        val videoId: String,
        val cpn: String,
        val sessionStartWallMs: Long,
        var durationMs: Long,
        val positionProvider: () -> Long,
        val durationProvider: () -> Long,
        var isPlaying: Boolean,
        var lastPlayStartWallMs: Long,
        var accumulatedPlayMs: Long = 0L,
        var playbackPingSent: Boolean = false,
        var finalSent: Boolean = false,
        var trackingUrls: PlaybackTrackingUrls? = null,
        var segmentStartMediaMs: Long = 0L,
        var lastSegmentStartWallMs: Long = sessionStartWallMs,
        var lastPausedMediaMs: Long? = null,
        var nextCheckpointPlayMs: Long = 0L,
        var loopJob: Job? = null
    )

    private data class PendingWatchtimeDispatch(
        val url: String,
        val params: Map<String, String>,
        val videoId: String,
        val state: String,
        val isFinal: Boolean
    )

    private val lock = Any()
    private var nextSessionToken = 0L
    private var activeSession: ActiveSession? = null

    fun onTrackStarted(
        videoId: String,
        durationMs: Long,
        isPlaying: Boolean,
        positionProvider: () -> Long,
        durationProvider: () -> Long
    ) {
        val now = clockMs()
        val finalDispatch: PendingWatchtimeDispatch?
        var newSession: ActiveSession? = null

        synchronized(lock) {
            finalDispatch = finalizeLocked(activeSession, explicitEndPosMs = null, now = now)
            activeSession = null

            if (videoId.isBlank() || !canReport()) {
                return@synchronized
            }

            val token = ++nextSessionToken
            val initialPos = runCatching { positionProvider() }.getOrDefault(0L).coerceAtLeast(0L)
            newSession = ActiveSession(
                sessionToken = token,
                videoId = videoId,
                cpn = cpnGenerator(),
                sessionStartWallMs = now,
                durationMs = durationMs.coerceAtLeast(0L),
                positionProvider = positionProvider,
                durationProvider = durationProvider,
                isPlaying = isPlaying,
                lastPlayStartWallMs = now,
                segmentStartMediaMs = initialPos,
                lastSegmentStartWallMs = now,
                nextCheckpointPlayMs = firstWatchtimeCheckpointMs
            ).also { session ->
                activeSession = session
                if (isPlaying) {
                    session.loopJob = launchSessionLoop(session)
                }
            }
        }

        if (finalDispatch != null) {
            dispatchWatchtimePing(finalDispatch)
        }
        if (newSession != null) {
            logger("Playback session started videoId=${newSession!!.videoId} cpn=${newSession!!.cpn} playing=$isPlaying")
        }
    }

    fun onIsPlayingChanged(isPlaying: Boolean, currentPositionMs: Long) {
        val now = clockMs()
        val pauseDispatch: PendingWatchtimeDispatch?

        synchronized(lock) {
            val session = activeSession ?: return
            if (session.finalSent) return

            if (isPlaying) {
                if (!session.isPlaying) {
                    session.isPlaying = true
                    session.lastPlayStartWallMs = now
                    session.segmentStartMediaMs = currentPositionMs.coerceAtLeast(0L)
                    session.lastSegmentStartWallMs = now
                    session.lastPausedMediaMs = null
                    if (session.loopJob?.isActive != true && canReport()) {
                        session.loopJob = launchSessionLoop(session)
                    }
                }
                pauseDispatch = null
            } else {
                if (session.isPlaying) {
                    session.accumulatedPlayMs += (now - session.lastPlayStartWallMs).coerceAtLeast(0L)
                    session.isPlaying = false
                }
                session.loopJob?.cancel()
                session.loopJob = null
                val pos = currentPositionMs.coerceAtLeast(0L)
                session.lastPausedMediaMs = pos

                pauseDispatch = if (session.playbackPingSent && !session.finalSent && canReport()) {
                    buildWatchtimeDispatchLocked(
                        session = session,
                        stMs = session.segmentStartMediaMs,
                        etMs = maxOf(session.segmentStartMediaMs, pos),
                        cmtMs = pos,
                        state = STATE_PAUSED,
                        isFinal = false,
                        now = now
                    )?.also {
                        session.segmentStartMediaMs = pos
                        session.lastSegmentStartWallMs = now
                    }
                } else {
                    null
                }
            }
        }

        if (pauseDispatch != null) {
            dispatchWatchtimePing(pauseDispatch)
        }
    }

    fun onSeeked(oldPositionMs: Long, newPositionMs: Long) {
        val now = clockMs()
        val seekDispatch: PendingWatchtimeDispatch?

        synchronized(lock) {
            val session = activeSession ?: return
            if (session.finalSent) return

            val safeOld = oldPositionMs.coerceAtLeast(0L)
            val safeNew = newPositionMs.coerceAtLeast(0L)

            seekDispatch = if (
                session.playbackPingSent &&
                session.isPlaying &&
                canReport() &&
                safeOld > session.segmentStartMediaMs
            ) {
                buildWatchtimeDispatchLocked(
                    session = session,
                    stMs = session.segmentStartMediaMs,
                    etMs = safeOld,
                    cmtMs = safeOld,
                    state = STATE_PLAYING,
                    isFinal = false,
                    now = now
                )
            } else {
                null
            }

            session.segmentStartMediaMs = safeNew
            session.lastSegmentStartWallMs = now
            if (!session.isPlaying) {
                session.lastPausedMediaMs = safeNew
            }
        }

        if (seekDispatch != null) {
            dispatchWatchtimePing(seekDispatch)
        }
    }

    fun onTrackEnded(finalPositionMs: Long) {
        val now = clockMs()
        val finalDispatch: PendingWatchtimeDispatch?

        synchronized(lock) {
            finalDispatch = finalizeLocked(
                session = activeSession,
                explicitEndPosMs = finalPositionMs.coerceAtLeast(0L),
                now = now
            )
            activeSession = null
        }

        if (finalDispatch != null) {
            dispatchWatchtimePing(finalDispatch)
        }
    }

    private fun launchSessionLoop(session: ActiveSession): Job = scope.launch {
        while (isActive) {
            val snapshot = synchronized(lock) {
                if (activeSession !== session || !session.isPlaying || session.finalSent) return@launch
                if (!canReport()) return@launch
                val now = clockMs()
                Triple(
                    session.trackingUrls,
                    session.playbackPingSent,
                    totalPlayedMsLocked(session, now)
                )
            }

            val (trackingUrls, playbackSent, totalPlayedMs) = snapshot

            if (trackingUrls == null) {
                val delayToFetch = (initialFetchDelayMs - totalPlayedMs).coerceAtLeast(0L)
                if (delayToFetch > 0L) {
                    delay(delayToFetch)
                    continue
                }

                if (!canReport()) return@launch
                val fetched = runCatching {
                    gateway.fetchAuthenticatedPlaybackTracking(session.videoId, session.cpn)
                }.getOrNull()

                synchronized(lock) {
                    if (activeSession !== session || session.finalSent) return@launch
                    if (fetched == null) {
                        logger("No authenticated playbackTracking for ${session.videoId}; skipping history pings")
                        return@launch
                    }
                    session.trackingUrls = fetched
                    if (fetched.lengthSeconds > 0 && session.durationMs <= 0L) {
                        session.durationMs = fetched.lengthSeconds * 1000L
                    }
                }
                continue
            }

            if (!playbackSent) {
                val delayToThreshold = (playbackThresholdMs - totalPlayedMs).coerceAtLeast(0L)
                if (delayToThreshold > 0L) {
                    delay(delayToThreshold)
                    continue
                }

                if (!canReport()) return@launch
                val playbackPing = synchronized(lock) {
                    if (activeSession !== session || !session.isPlaying || session.finalSent || session.playbackPingSent) {
                        return@launch
                    }
                    val now = clockMs()
                    val rawUrl = session.trackingUrls?.videostatsPlaybackUrl.orEmpty()
                    val targetUrl = rewriteTrackingUrl(rawUrl)
                    if (targetUrl.isBlank()) {
                        session.playbackPingSent = true
                        null
                    } else {
                        val pos = safePositionMs(session)
                        val lenMs = effectiveLengthMsLocked(session)
                        val params = buildCommonParams(
                            videoId = session.videoId,
                            cpn = session.cpn,
                            lenMs = lenMs,
                            cmtMs = pos,
                            rtMs = (now - session.sessionStartWallMs).coerceAtLeast(0L),
                            state = STATE_PLAYING
                        )
                        session.playbackPingSent = true
                        targetUrl to params
                    }
                }

                if (playbackPing != null) {
                    val code = runCatching {
                        gateway.sendAuthenticatedPlaybackPing(playbackPing.first, playbackPing.second)
                    }.getOrDefault(-1)
                    logger("stats/playback videoId=${session.videoId} cpn=${session.cpn} http=$code")
                }
                continue
            }

            // Heartbeat watchtime loop
            val nextCheckpointPlayMs = synchronized(lock) { session.nextCheckpointPlayMs }
            val delayToCheckpoint = (nextCheckpointPlayMs - totalPlayedMs).coerceAtLeast(0L)
            if (delayToCheckpoint > 0L) {
                delay(delayToCheckpoint)
                continue
            }

            if (!canReport()) return@launch
            val heartbeatDispatch = synchronized(lock) {
                if (activeSession !== session || !session.isPlaying || session.finalSent || !session.playbackPingSent) {
                    return@launch
                }
                val now = clockMs()
                val pos = safePositionMs(session).let { candidate ->
                    val elapsedSinceStart = (now - session.lastSegmentStartWallMs).coerceAtLeast(0L)
                    maxOf(candidate, session.segmentStartMediaMs + elapsedSinceStart).let { adjusted ->
                        val lenMs = effectiveLengthMsLocked(session)
                        if (lenMs > 0L) adjusted.coerceAtMost(lenMs) else adjusted
                    }
                }
                val dispatch = buildWatchtimeDispatchLocked(
                    session = session,
                    stMs = session.segmentStartMediaMs,
                    etMs = maxOf(session.segmentStartMediaMs, pos),
                    cmtMs = pos,
                    state = STATE_PLAYING,
                    isFinal = false,
                    now = now
                )
                session.segmentStartMediaMs = pos
                session.lastSegmentStartWallMs = now
                session.nextCheckpointPlayMs += subsequentWatchtimeIntervalMs
                dispatch
            }

            if (heartbeatDispatch != null) {
                dispatchWatchtimePing(heartbeatDispatch)
            }
        }
    }

    private fun finalizeLocked(
        session: ActiveSession?,
        explicitEndPosMs: Long?,
        now: Long
    ): PendingWatchtimeDispatch? {
        if (session == null) return null
        session.loopJob?.cancel()
        session.loopJob = null
        if (session.isPlaying) {
            session.accumulatedPlayMs += (now - session.lastPlayStartWallMs).coerceAtLeast(0L)
            session.isPlaying = false
        }
        if (!session.playbackPingSent || session.finalSent) {
            return null
        }
        session.finalSent = true
        if (!canReport()) {
            return null
        }

        val endPos = resolveFinalPositionLocked(session, explicitEndPosMs, now)
        return buildWatchtimeDispatchLocked(
            session = session,
            stMs = session.segmentStartMediaMs,
            etMs = maxOf(session.segmentStartMediaMs, endPos),
            cmtMs = endPos,
            state = STATE_ENDED,
            isFinal = true,
            now = now
        )
    }

    private fun resolveFinalPositionLocked(
        session: ActiveSession,
        explicitEndPosMs: Long?,
        now: Long
    ): Long {
        if (explicitEndPosMs != null) return explicitEndPosMs
        session.lastPausedMediaMs?.let { pausedPos ->
            return pausedPos
        }
        val providerPos = safePositionMs(session)
        if (providerPos > session.segmentStartMediaMs) {
            return providerPos
        }
        val elapsedSinceSegStart = (now - session.lastSegmentStartWallMs).coerceAtLeast(0L)
        val estimated = session.segmentStartMediaMs + elapsedSinceSegStart
        val lenMs = effectiveLengthMsLocked(session)
        val clamped = if (lenMs > 0L) estimated.coerceAtMost(lenMs) else estimated
        return maxOf(providerPos, clamped)
    }

    private fun buildWatchtimeDispatchLocked(
        session: ActiveSession,
        stMs: Long,
        etMs: Long,
        cmtMs: Long,
        state: String,
        isFinal: Boolean,
        now: Long
    ): PendingWatchtimeDispatch? {
        val rawUrl = session.trackingUrls?.videostatsWatchtimeUrl.orEmpty()
        val targetUrl = rewriteTrackingUrl(rawUrl)
        if (targetUrl.isBlank()) return null

        val lenMs = effectiveLengthMsLocked(session)
        val params = buildCommonParams(
            videoId = session.videoId,
            cpn = session.cpn,
            lenMs = lenMs,
            cmtMs = cmtMs,
            rtMs = (now - session.sessionStartWallMs).coerceAtLeast(0L),
            state = state
        ).toMutableMap()
        params["st"] = formatSeconds(stMs)
        params["et"] = formatSeconds(maxOf(stMs, etMs))
        if (isFinal) {
            params["final"] = "1"
        }

        return PendingWatchtimeDispatch(
            url = targetUrl,
            params = params,
            videoId = session.videoId,
            state = state,
            isFinal = isFinal
        )
    }

    private fun buildCommonParams(
        videoId: String,
        cpn: String,
        lenMs: Long,
        cmtMs: Long,
        rtMs: Long,
        state: String
    ): Map<String, String> = buildMap {
        put("ver", "2")
        put("c", "WEB_REMIX")
        put("cver", gateway.clientVersion)
        put("cpn", cpn)
        put("el", "detailpage")
        put("ns", "yt")
        put("hl", gateway.languageCode)
        put("gl", gateway.countryCode)
        put("docid", videoId)
        if (lenMs > 0L) {
            put("len", formatSeconds(lenMs))
        }
        put("cmt", formatSeconds(cmtMs))
        put("rt", formatSeconds(rtMs))
        put("state", state)
    }

    private fun dispatchWatchtimePing(dispatch: PendingWatchtimeDispatch) {
        scope.launch {
            if (!canReport()) return@launch
            val code = runCatching {
                gateway.sendAuthenticatedPlaybackPing(dispatch.url, dispatch.params)
            }.getOrDefault(-1)
            logger(
                "stats/watchtime videoId=${dispatch.videoId} state=${dispatch.state} " +
                    "final=${dispatch.isFinal} http=$code"
            )
        }
    }

    private fun totalPlayedMsLocked(session: ActiveSession, now: Long): Long {
        val activeStretch = if (session.isPlaying) (now - session.lastPlayStartWallMs).coerceAtLeast(0L) else 0L
        return session.accumulatedPlayMs + activeStretch
    }

    private fun safePositionMs(session: ActiveSession): Long =
        runCatching { session.positionProvider() }.getOrDefault(0L).coerceAtLeast(0L)

    private fun effectiveLengthMsLocked(session: ActiveSession): Long {
        val fromProvider = runCatching { session.durationProvider() }.getOrDefault(0L).coerceAtLeast(0L)
        if (fromProvider > 0L) {
            session.durationMs = fromProvider
            return fromProvider
        }
        val trackingSec = session.trackingUrls?.lengthSeconds ?: 0
        if (trackingSec > 0 && session.durationMs <= 0L) {
            session.durationMs = trackingSec * 1000L
        }
        return session.durationMs
    }

    private fun canReport(): Boolean =
        isLoggedInProvider() && isEnabledProvider() && isOnlineProvider()

    companion object {
        const val DEFAULT_INITIAL_FETCH_DELAY_MS = 1_500L
        const val DEFAULT_PLAYBACK_THRESHOLD_MS = 3_000L
        const val DEFAULT_FIRST_WATCHTIME_CHECKPOINT_MS = 30_000L
        const val DEFAULT_SUBSEQUENT_WATCHTIME_INTERVAL_MS = 60_000L

        private const val STATE_PLAYING = "playing"
        private const val STATE_PAUSED = "paused"
        private const val STATE_ENDED = "ended"

        private const val CPN_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        private const val CPN_LENGTH = 16
        private val REWRITE_HOSTS = setOf("s.youtube.com", "www.youtube.com", "m.youtube.com")

        fun generateCpn(random: Random = SecureRandom()): String {
            val chars = CharArray(CPN_LENGTH)
            for (i in 0 until CPN_LENGTH) {
                chars[i] = CPN_ALPHABET[random.nextInt(CPN_ALPHABET.length)]
            }
            return String(chars)
        }

        fun rewriteTrackingUrl(rawUrl: String): String {
            val normalized = Song.normalizeThumbnailUrl(rawUrl)
            if (normalized.isEmpty()) return ""
            val parsed = normalized.toHttpUrlOrNull() ?: return normalized
            val lowerHost = parsed.host.lowercase(Locale.US)
            return if (lowerHost in REWRITE_HOSTS) {
                parsed.newBuilder()
                    .scheme("https")
                    .host("music.youtube.com")
                    .build()
                    .toString()
            } else if (parsed.scheme != "https") {
                parsed.newBuilder()
                    .scheme("https")
                    .build()
                    .toString()
            } else {
                parsed.toString()
            }
        }

        fun formatSeconds(ms: Long): String {
            val safeMs = ms.coerceAtLeast(0L)
            return String.format(Locale.US, "%.3f", safeMs / 1000.0)
        }
    }
}

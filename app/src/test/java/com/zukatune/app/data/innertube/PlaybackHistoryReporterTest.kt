package com.zukatune.app.data.innertube

import com.zukatune.app.data.auth.AuthSession
import com.zukatune.app.model.PlaybackTrackingUrls
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackHistoryReporterTest {

    private data class CapturedPing(
        val url: String,
        val params: Map<String, String>
    )

    private class FakeTrackingGateway(
        var trackingToReturn: PlaybackTrackingUrls? = PlaybackTrackingUrls(
            videostatsPlaybackUrl = "https://s.youtube.com/api/stats/playback?plid=PLID_1",
            videostatsWatchtimeUrl = "https://s.youtube.com/api/stats/watchtime?plid=PLID_1",
            lengthSeconds = 200
        ),
        var statusToReturn: Int = 204
    ) : PlaybackTrackingGateway {
        override val clientVersion: String = "1.20250310.01.00"
        override val languageCode: String = "id"
        override val countryCode: String = "ID"

        val fetchedPlayerCalls = mutableListOf<Pair<String, String>>()
        val sentPings = mutableListOf<CapturedPing>()

        override suspend fun fetchAuthenticatedPlaybackTracking(
            videoId: String,
            cpn: String
        ): PlaybackTrackingUrls? {
            fetchedPlayerCalls.add(videoId to cpn)
            return trackingToReturn
        }

        override suspend fun sendAuthenticatedPlaybackPing(
            url: String,
            params: Map<String, String>
        ): Int {
            sentPings.add(CapturedPing(url, params))
            return statusToReturn
        }
    }

    @Test
    fun `generates 16-char CPN and keeps it identical across player, playback, and watchtime`() = runTest {
        val cpnRegex = Regex("^[A-Za-z0-9_-]{16}$")
        repeat(50) {
            val generated = PlaybackHistoryReporter.generateCpn()
            assertTrue("Invalid CPN: $generated", cpnRegex.matches(generated))
        }

        val gateway = FakeTrackingGateway()
        var posMs = 0L
        val reporter = PlaybackHistoryReporter(
            gateway = gateway,
            isLoggedInProvider = { true },
            isEnabledProvider = { true },
            isOnlineProvider = { true },
            scope = TestScope(StandardTestDispatcher(testScheduler)),
            clockMs = { testScheduler.currentTime }
        )

        reporter.onTrackStarted(
            videoId = "vid_cpn_1",
            durationMs = 200_000L,
            isPlaying = true,
            positionProvider = { posMs },
            durationProvider = { 200_000L }
        )

        posMs = 3_500L
        advanceTimeBy(3_500L)
        runCurrent()

        reporter.onTrackEnded(finalPositionMs = 5_000L)
        runCurrent()

        assertEquals(1, gateway.fetchedPlayerCalls.size)
        val cpn = gateway.fetchedPlayerCalls[0].second
        assertTrue(cpnRegex.matches(cpn))
        assertEquals(2, gateway.sentPings.size)
        assertEquals(cpn, gateway.sentPings[0].params["cpn"])
        assertEquals(cpn, gateway.sentPings[1].params["cpn"])
    }

    @Test
    fun `quick skip under 3 seconds cancels without sending stats_playback or watchtime`() = runTest {
        val gateway = FakeTrackingGateway()
        var posMs = 0L
        val reporter = PlaybackHistoryReporter(
            gateway = gateway,
            isLoggedInProvider = { true },
            isEnabledProvider = { true },
            isOnlineProvider = { true },
            scope = TestScope(StandardTestDispatcher(testScheduler)),
            clockMs = { testScheduler.currentTime }
        )

        reporter.onTrackStarted(
            videoId = "vid_skip",
            durationMs = 180_000L,
            isPlaying = true,
            positionProvider = { posMs },
            durationProvider = { 180_000L }
        )

        posMs = 2_000L
        advanceTimeBy(2_000L)
        runCurrent()

        reporter.onTrackEnded(finalPositionMs = 2_000L)
        advanceTimeBy(10_000L)
        runCurrent()

        assertEquals(1, gateway.fetchedPlayerCalls.size)
        assertTrue("Expected zero pings for <3s skip", gateway.sentPings.isEmpty())
    }

    @Test
    fun `rewrites s_youtube_com and www_youtube_com hosts to music_youtube_com`() {
        assertEquals(
            "https://music.youtube.com/api/stats/playback?ns=yt&plid=abc",
            PlaybackHistoryReporter.rewriteTrackingUrl("https://s.youtube.com/api/stats/playback?ns=yt&plid=abc")
        )
        assertEquals(
            "https://music.youtube.com/api/stats/watchtime?foo=1",
            PlaybackHistoryReporter.rewriteTrackingUrl("http://www.youtube.com/api/stats/watchtime?foo=1")
        )
        assertEquals(
            "https://music.youtube.com/api/stats/playback?v=1",
            PlaybackHistoryReporter.rewriteTrackingUrl("//m.youtube.com/api/stats/playback?v=1")
        )
    }

    @Test
    fun `sends complete stats_playback and stats_watchtime across 30s checkpoint, pause, seek, and final end`() = runTest {
        val gateway = FakeTrackingGateway()
        var currentPosMs = 0L
        val reporter = PlaybackHistoryReporter(
            gateway = gateway,
            isLoggedInProvider = { true },
            isEnabledProvider = { true },
            isOnlineProvider = { true },
            scope = TestScope(StandardTestDispatcher(testScheduler)),
            clockMs = { testScheduler.currentTime },
            cpnGenerator = { "CPN1234567890123" }
        )

        reporter.onTrackStarted(
            videoId = "E7kHvjvU6JY",
            durationMs = 200_000L,
            isPlaying = true,
            positionProvider = { currentPosMs },
            durationProvider = { 200_000L }
        )

        // Reach 3s threshold -> stats/playback
        currentPosMs = 3_000L
        advanceTimeBy(3_000L)
        runCurrent()

        assertEquals(1, gateway.sentPings.size)
        val playback = gateway.sentPings[0]
        assertTrue(playback.url.startsWith("https://music.youtube.com/api/stats/playback"))
        assertEquals("2", playback.params["ver"])
        assertEquals("WEB_REMIX", playback.params["c"])
        assertEquals("CPN1234567890123", playback.params["cpn"])
        assertEquals("detailpage", playback.params["el"])
        assertEquals("yt", playback.params["ns"])
        assertEquals("E7kHvjvU6JY", playback.params["docid"])
        assertEquals("200.000", playback.params["len"])
        assertEquals("playing", playback.params["state"])
        assertNull(playback.params["final"])

        // Reach 30s checkpoint -> stats/watchtime playing
        currentPosMs = 30_000L
        advanceTimeBy(27_000L)
        runCurrent()

        assertEquals(2, gateway.sentPings.size)
        val heartbeat = gateway.sentPings[1]
        assertTrue(heartbeat.url.startsWith("https://music.youtube.com/api/stats/watchtime"))
        assertEquals("0.000", heartbeat.params["st"])
        assertEquals("30.000", heartbeat.params["et"])
        assertEquals("30.000", heartbeat.params["cmt"])
        assertEquals("200.000", heartbeat.params["len"])
        assertEquals("CPN1234567890123", heartbeat.params["cpn"])
        assertEquals("playing", heartbeat.params["state"])
        assertNull(heartbeat.params["final"])

        // Pause at 40s -> stats/watchtime paused
        currentPosMs = 40_000L
        advanceTimeBy(10_000L)
        reporter.onIsPlayingChanged(isPlaying = false, currentPositionMs = 40_000L)
        runCurrent()

        assertEquals(3, gateway.sentPings.size)
        val pausedPing = gateway.sentPings[2]
        assertEquals("30.000", pausedPing.params["st"])
        assertEquals("40.000", pausedPing.params["et"])
        assertEquals("40.000", pausedPing.params["cmt"])
        assertEquals("paused", pausedPing.params["state"])
        assertNull(pausedPing.params["final"])

        // Advance 20s while paused -> 0 pings
        advanceTimeBy(20_000L)
        runCurrent()
        assertEquals(3, gateway.sentPings.size)

        // Resume at 40s, play 5s to 45s, then seek to 120s
        reporter.onIsPlayingChanged(isPlaying = true, currentPositionMs = 40_000L)
        currentPosMs = 45_000L
        advanceTimeBy(5_000L)
        reporter.onSeeked(oldPositionMs = 45_000L, newPositionMs = 120_000L)
        currentPosMs = 120_000L
        runCurrent()

        assertEquals(4, gateway.sentPings.size)
        val preSeekPing = gateway.sentPings[3]
        assertEquals("40.000", preSeekPing.params["st"])
        assertEquals("45.000", preSeekPing.params["et"])
        assertEquals("playing", preSeekPing.params["state"])

        // Play 5s to 125s and finish track -> stats/watchtime final=1
        currentPosMs = 125_000L
        advanceTimeBy(5_000L)
        reporter.onTrackEnded(finalPositionMs = 125_000L)
        runCurrent()

        assertEquals(5, gateway.sentPings.size)
        val finalPing = gateway.sentPings[4]
        assertEquals("120.000", finalPing.params["st"])
        assertEquals("125.000", finalPing.params["et"])
        assertEquals("125.000", finalPing.params["cmt"])
        assertEquals("ended", finalPing.params["state"])
        assertEquals("1", finalPing.params["final"])
    }

    @Test
    fun `does not report or queue retries when disabled, logged out, or offline`() = runTest {
        val gateway = FakeTrackingGateway()
        var loggedIn = true
        var enabled = false
        var online = true
        val reporter = PlaybackHistoryReporter(
            gateway = gateway,
            isLoggedInProvider = { loggedIn },
            isEnabledProvider = { enabled },
            isOnlineProvider = { online },
            scope = TestScope(StandardTestDispatcher(testScheduler)),
            clockMs = { testScheduler.currentTime }
        )

        // 1. Disabled
        reporter.onTrackStarted("v1", 180_000L, true, { 5_000L }, { 180_000L })
        advanceTimeBy(10_000L)
        runCurrent()
        assertTrue(gateway.fetchedPlayerCalls.isEmpty())
        assertTrue(gateway.sentPings.isEmpty())

        // 2. Logged out
        enabled = true
        loggedIn = false
        reporter.onTrackStarted("v2", 180_000L, true, { 5_000L }, { 180_000L })
        advanceTimeBy(10_000L)
        runCurrent()
        assertTrue(gateway.fetchedPlayerCalls.isEmpty())
        assertTrue(gateway.sentPings.isEmpty())

        // 3. Offline -> comes back online later (no offline retry queue!)
        loggedIn = true
        online = false
        reporter.onTrackStarted("v3", 180_000L, true, { 5_000L }, { 180_000L })
        advanceTimeBy(5_000L)
        runCurrent()
        online = true
        advanceTimeBy(40_000L)
        reporter.onTrackEnded(45_000L)
        runCurrent()
        assertTrue(gateway.fetchedPlayerCalls.isEmpty())
        assertTrue(gateway.sentPings.isEmpty())
    }

    @Test
    fun `triggers onAuthExpired on HTTP 401 or 403 for private endpoints after dataSyncId retry fails`() = runTest {
        val statusToReturn = AtomicInteger(401)
        val authExpiredCount = AtomicInteger(0)
        val invalidDataSyncCount = AtomicInteger(0)
        var currentDataSyncId: String? = "BRAND_PAGE_1"

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val hasPageId = req.header("X-Goog-PageId") != null
                val code = if (statusToReturn.get() == 200 && hasPageId) 401 else statusToReturn.get()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("Mock")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val client = InnerTubeClient(
            httpClient = mockHttp,
            sessionProvider = {
                AuthSession(
                    cookie = "SAPISID=mock_sapisid; __Secure-3PAPISID=mock_3p",
                    dataSyncId = currentDataSyncId
                )
            },
            onInvalidDataSyncId = {
                invalidDataSyncCount.incrementAndGet()
                currentDataSyncId = null
            },
            onAuthExpired = {
                authExpiredCount.incrementAndGet()
            }
        )

        // 1. account/account_menu -> 401 triggers onAuthExpired
        assertNull(client.getAccountInfo())
        assertEquals(1, authExpiredCount.get())

        // 2. FEmusic_history -> 403 triggers onAuthExpired
        statusToReturn.set(403)
        assertTrue(client.getListeningHistory().isEmpty())
        assertEquals(2, authExpiredCount.get())

        // 3. VLLM -> 401 triggers onAuthExpired
        statusToReturn.set(401)
        assertTrue(client.getPlaylistSongs("VLLM").isEmpty())
        assertEquals(3, authExpiredCount.get())

        // 4. stats/playback GET -> 403 triggers onAuthExpired
        statusToReturn.set(403)
        assertEquals(
            403,
            client.sendAuthenticatedPlaybackPing(
                "https://music.youtube.com/api/stats/playback",
                mapOf("docid" to "vid1", "cpn" to "1234567890123456")
            )
        )
        assertEquals(4, authExpiredCount.get())

        // 5. Invalid dataSyncId where retry without dataSyncId returns 200 -> clears dataSyncId, does NOT expire auth
        statusToReturn.set(200)
        assertEquals(
            200,
            client.sendAuthenticatedPlaybackPing(
                "https://music.youtube.com/api/stats/playback",
                mapOf("docid" to "vid1", "cpn" to "1234567890123456")
            )
        )
        assertEquals(1, invalidDataSyncCount.get())
        assertEquals(4, authExpiredCount.get())
        assertFalse(currentDataSyncId != null)
    }

    @Test
    fun `rejects non-HTTPS or non-YouTube hosts in sendAuthenticatedPlaybackPing`() = runTest {
        assertTrue(InnerTubeClient.isAllowedAuthHost("music.youtube.com"))
        assertTrue(InnerTubeClient.isAllowedAuthHost("s.youtube.com"))
        assertTrue(InnerTubeClient.isAllowedAuthHost("youtube.com"))
        assertFalse(InnerTubeClient.isAllowedAuthHost("evil.com"))
        assertFalse(InnerTubeClient.isAllowedAuthHost("youtube.com.evil.com"))

        val requestCount = AtomicInteger(0)
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestCount.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()

        val client = InnerTubeClient(
            httpClient = okHttp,
            sessionProvider = { AuthSession(cookie = "SAPISID=secret_sapisid; SID=secret_sid") }
        )

        assertEquals(-1, client.sendAuthenticatedPlaybackPing("http://music.youtube.com/api/stats/playback", emptyMap()))
        assertEquals(-1, client.sendAuthenticatedPlaybackPing("https://evil.com/steal", emptyMap()))
        assertEquals(-1, client.sendAuthenticatedPlaybackPing("https://youtube.com.evil.com/steal", emptyMap()))
        assertEquals(0, requestCount.get())
    }
}

package com.zukatune.desktop

import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.model.AudioQuality
import com.zukatune.app.model.Song
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL

class DesktopApiServerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `serves static UI, library endpoints, and HTTP 206 partial content from local cache`() {
        val paths = PortablePaths.forDataDir(tempFolder.newFolder("srv-data"))
        val container = DesktopContainer(paths)
        val server = DesktopApiServer(container, preferredPort = 0, enableAutoShutdown = false)
        server.start()

        try {
            val base = server.baseUrl

            // 1. Health check
            val healthResp = request(base, "GET", "/api/health")
            assertEquals(200, healthResp.first)
            assertTrue(healthResp.second.toString(Charsets.UTF_8).contains("\"ok\":true"))

            // 2. Static web UI
            val htmlResp = request(base, "GET", "/")
            assertEquals(200, htmlResp.first)
            val htmlText = htmlResp.second.toString(Charsets.UTF_8)
            assertTrue(htmlText.contains("ZukaTune"))
            assertTrue(htmlText.contains("sidebarResizer"))
            assertTrue(htmlText.contains("rightPanelResizer"))

            val cssResp = request(base, "GET", "/styles.css")
            assertEquals(200, cssResp.first)
            assertTrue(cssResp.second.toString(Charsets.UTF_8).contains("--lyric-font-size"))

            val jsResp = request(base, "GET", "/app.js")
            assertEquals(200, jsResp.first)
            assertTrue(jsResp.second.toString(Charsets.UTF_8).contains("fm_layout_prefs"))

            val iconResp = request(base, "GET", "/icon.png")
            assertEquals(200, iconResp.first)
            assertTrue(iconResp.second.size > 100)

            // 3. Playlist & Like CRUD
            val song = Song(videoId = "xyz123", title = "Lagu Uji", artist = "Artis Uji", durationSeconds = 180)
            val likeResp = request(
                base,
                "POST",
                "/api/liked/toggle",
                """{"song":{"videoId":"xyz123","title":"Lagu Uji","artist":"Artis Uji","durationSeconds":180}}"""
            )
            assertEquals(200, likeResp.first)
            assertTrue(likeResp.second.toString(Charsets.UTF_8).contains("true"))

            val plCreate = request(base, "POST", "/api/playlists", """{"name":"Santai"}""")
            assertEquals(201, plCreate.first)
            val created = json.decodeFromString<PlaylistDto>(plCreate.second.toString(Charsets.UTF_8))
            assertEquals("Santai", created.name)

            val addPl = request(
                base,
                "POST",
                "/api/playlists/${created.id}/songs",
                """{"song":{"videoId":"xyz123","title":"Lagu Uji","artist":"Artis Uji","durationSeconds":180}}"""
            )
            assertEquals(200, addPl.first)

            // 4. Cached audio range serving (HTTP 206 Partial Content)
            val audioPayload = ByteArray(1024) { idx -> (idx and 0xFF).toByte() }
            val key = container.audioCache.cacheKey("xyz123", AudioQuality.HIGH)
            val part = container.audioCache.createPartFile(key)
            part.writeBytes(audioPayload)
            assertTrue(
                container.audioCache.commitTempFile(
                    part,
                    AudioQuality.HIGH,
                    DesktopAudioCache.CacheMeta(
                        videoId = "xyz123",
                        quality = AudioQuality.HIGH.name,
                        mimeType = "audio/webm",
                        contentLength = audioPayload.size.toLong()
                    )
                )
            )

            val conn = URL("$base/api/stream/xyz123").openConnection() as HttpURLConnection
            conn.setRequestProperty("Range", "bytes=100-199")
            assertEquals(206, conn.responseCode)
            assertEquals("bytes 100-199/1024", conn.getHeaderField("Content-Range"))
            val slice = conn.inputStream.readBytes()
            conn.disconnect()
            assertArrayEquals(audioPayload.copyOfRange(100, 200), slice)
        } finally {
            server.close()
            container.close()
        }
    }

    @Test
    fun `ui boots without JS errors and interactive layout and account controls work in Chromium`() {
        val exe = findChromiumExecutable() ?: return
        val paths = PortablePaths.forDataDir(tempFolder.newFolder("ui-srv-data"))
        val container = DesktopContainer(paths)
        val server = DesktopApiServer(container, preferredPort = 0, enableAutoShutdown = false)
        server.start()

        val cdpPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val profile = tempFolder.newFolder("ui-cdp-profile")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val cdpHelper = DesktopGoogleLoginManager(paths, container.accountStore, container.innerTube, scope)

        val proc = ProcessBuilder(
            exe,
            "--headless=new",
            "--remote-debugging-port=$cdpPort",
            "--window-size=1280,840",
            "--user-data-dir=${profile.absolutePath}",
            "--no-first-run",
            "--no-default-browser-check",
            server.baseUrl
        ).start()

        try {
            var pageWs: String? = null
            var browserWs: String? = null
            for (i in 0 until 45) {
                val verBody = runCatching { URL("http://127.0.0.1:$cdpPort/json/version").readText() }.getOrNull()
                val listBody = runCatching { URL("http://127.0.0.1:$cdpPort/json/list").readText() }.getOrNull()
                if (verBody != null && listBody != null) {
                    val verObj = json.parseToJsonElement(verBody) as? JsonObject
                    browserWs = (verObj?.get("webSocketDebuggerUrl") as? JsonPrimitive)?.contentOrNull
                    val arr = json.parseToJsonElement(listBody) as? JsonArray
                    val pageObj = arr?.mapNotNull { it as? JsonObject }?.firstOrNull {
                        (it["type"] as? JsonPrimitive)?.contentOrNull == "page" &&
                            (it["url"] as? JsonPrimitive)?.contentOrNull?.startsWith(server.baseUrl) == true &&
                            (it["webSocketDebuggerUrl"] as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true
                    }
                    pageWs = (pageObj?.get("webSocketDebuggerUrl") as? JsonPrimitive)?.contentOrNull
                    if (!browserWs.isNullOrBlank() && !pageWs.isNullOrBlank()) break
                }
                Thread.sleep(200)
            }
            assertTrue("Expected CDP page target for ${server.baseUrl}", !pageWs.isNullOrBlank() && !browserWs.isNullOrBlank())

            // 1. Wait until app.js renders #mainContent (Pilihan Cepat / Terakhir Diputar)
            var mainRendered = false
            for (i in 0 until 30) {
                val txt = evalString(cdpHelper, pageWs!!, "document.getElementById('mainContent')?.innerText || ''").orEmpty()
                if (txt.contains("Pilihan Cepat") || txt.contains("Terakhir Diputar")) {
                    mainRendered = true
                    break
                }
                Thread.sleep(150)
            }
            assertTrue("Expected #mainContent to render initial Home view", mainRendered)

            // 2. Toggle Sidebar button toggles .sidebar-collapsed
            assertEquals(false, evalBool(cdpHelper, pageWs!!, "document.getElementById('app').classList.contains('sidebar-collapsed')"))
            evalString(cdpHelper, pageWs, "document.getElementById('toggleSidebarBtn').click(); 'ok'")
            assertEquals(true, evalBool(cdpHelper, pageWs, "document.getElementById('app').classList.contains('sidebar-collapsed')"))

            // 3. Toggle Lyrics Panel shows #rightPanel and #rightPanelResizer
            evalString(cdpHelper, pageWs, "document.getElementById('toggleLyricsPanelBtn').click(); 'ok'")
            assertEquals(false, evalBool(cdpHelper, pageWs, "document.getElementById('rightPanel').classList.contains('hidden')"))
            assertEquals(false, evalBool(cdpHelper, pageWs, "document.getElementById('rightPanelResizer').classList.contains('hidden')"))

            // 4. Account & Settings button opens modal with Google Login & Tampilan & Tata Letak
            evalString(cdpHelper, pageWs, "document.getElementById('accountBtn').click(); 'ok'")
            var modalText = ""
            for (i in 0 until 25) {
                val isHidden = evalBool(cdpHelper, pageWs, "document.getElementById('modalBackdrop').classList.contains('hidden')")
                if (isHidden == false) {
                    modalText = evalString(cdpHelper, pageWs, "document.getElementById('modalCard')?.innerText || ''").orEmpty()
                    if (modalText.contains("Tampilan & Tata Letak")) break
                }
                Thread.sleep(120)
            }
            assertTrue("Expected modal to contain Google Login button, got: $modalText", modalText.contains("Login dengan Google"))
            assertTrue("Expected modal to contain Tampilan & Tata Letak, got: $modalText", modalText.contains("Tampilan & Tata Letak"))

            cdpHelper.sendCdpCommand(browserWs!!, "Browser.close", timeoutMs = 2_000L)
        } finally {
            if (proc.isAlive) proc.destroyForcibly()
            cdpHelper.close()
            scope.cancel()
            server.close()
            container.close()
        }
    }

    private fun evalString(helper: DesktopGoogleLoginManager, wsUrl: String, expr: String): String? {
        val res = helper.sendCdpCommand(
            wsUrl = wsUrl,
            method = "Runtime.evaluate",
            params = buildJsonObject {
                put("expression", expr)
                put("returnByValue", true)
            }
        )
        return ((res?.get("result") as? JsonObject)?.get("value") as? JsonPrimitive)?.contentOrNull
    }

    private fun evalBool(helper: DesktopGoogleLoginManager, wsUrl: String, expr: String): Boolean? {
        val res = helper.sendCdpCommand(
            wsUrl = wsUrl,
            method = "Runtime.evaluate",
            params = buildJsonObject {
                put("expression", expr)
                put("returnByValue", true)
            }
        )
        return ((res?.get("result") as? JsonObject)?.get("value") as? JsonPrimitive)?.booleanOrNull
    }

    @Test
    fun `rejects cross-origin, cross-site, and foreign Host API requests with 403`() {
        val paths = PortablePaths.forDataDir(tempFolder.newFolder("csrf-data"))
        val container = DesktopContainer(paths)
        val server = DesktopApiServer(container, preferredPort = 0, enableAutoShutdown = false)
        server.start()

        try {
            val base = server.baseUrl
            val client = NetworkClient.okHttpClient

            val okResp = client.newCall(Request.Builder().url("$base/api/health").get().build()).execute()
            assertEquals(200, okResp.code)
            assertEquals("nosniff", okResp.header("X-Content-Type-Options"))
            assertEquals("DENY", okResp.header("X-Frame-Options"))
            okResp.close()

            val badOrigin = client.newCall(
                Request.Builder()
                    .url("$base/api/account/logout")
                    .post("{}".toRequestBody("application/json".toMediaType()))
                    .header("Origin", "https://evil.example")
                    .build()
            ).execute()
            assertEquals(403, badOrigin.code)
            badOrigin.close()

            val badFetchSite = client.newCall(
                Request.Builder()
                    .url("$base/api/account")
                    .get()
                    .header("Sec-Fetch-Site", "cross-site")
                    .build()
            ).execute()
            assertEquals(403, badFetchSite.code)
            badFetchSite.close()

            val badHost = client.newCall(
                Request.Builder()
                    .url("$base/api/account")
                    .get()
                    .header("Host", "evil.example:${server.port}")
                    .build()
            ).execute()
            assertEquals(403, badHost.code)
            badHost.close()
        } finally {
            server.close()
            container.close()
        }
    }

    private fun request(
        base: String,
        method: String,
        path: String,
        jsonBody: String? = null,
        headers: Map<String, String> = emptyMap()
    ): Pair<Int, ByteArray> {
        val conn = URL("$base$path").openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 3000
        conn.readTimeout = 3000
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        if (jsonBody != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val stream = if (code >= 400) conn.errorStream else conn.inputStream
        val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
        conn.disconnect()
        return code to bytes
    }
}

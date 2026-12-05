package com.zukatune.desktop

import com.zukatune.app.data.auth.AuthSession
import com.zukatune.app.data.auth.SapisidAuth
import com.zukatune.app.data.innertube.InnerTubeClient
import com.zukatune.app.data.network.NetworkClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL

class DesktopGoogleLoginManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `builds deduplicated Cookie header from CDP cookies skipping expired entries`() {
        val now = 1_750_000_000L
        val cookies = buildJsonArray {
            add(buildJsonObject {
                put("name", "SAPISID")
                put("value", "old_root_val")
                put("domain", ".youtube.com")
                put("expires", (now + 3600).toDouble())
            })
            add(buildJsonObject {
                put("name", "SAPISID")
                put("value", "exact_ytm_val")
                put("domain", "music.youtube.com")
                put("expires", (now + 3600).toDouble())
            })
            add(buildJsonObject {
                put("name", "EXPIRED_TOK")
                put("value", "stale")
                put("domain", ".youtube.com")
                put("expires", (now - 10).toDouble())
            })
            add(buildJsonObject {
                put("name", "SID")
                put("value", "session_sid")
                put("domain", ".youtube.com")
                put("expires", -1.0)
            })
        }

        val header = DesktopGoogleLoginManager.buildCookieHeaderFromCdp(cookies, nowEpochSec = now)
        assertTrue(SapisidAuth.hasValidAuthCookies(header))
        assertEquals("exact_ytm_val", SapisidAuth.extractSapisid(header))
        assertTrue(header.contains("SID=session_sid"))
        assertTrue(!header.contains("EXPIRED_TOK"))
    }

    @Test
    fun `parses ytcfg pairs ignoring personal DATASYNC_ID and sanitizes manual Cookie header`() {
        assertEquals(
            null to "vis123",
            DesktopGoogleLoginManager.parseYtCfgPair("""{"delegated":"","dataSync":"108273645102938475612||","visitor":"vis123"}""")
        )
        assertEquals(
            "brand77" to "vis123",
            DesktopGoogleLoginManager.parseYtCfgPair("""{"delegated":"brand77","dataSync":"108273645||","visitor":"vis123"}""")
        )
        assertEquals("ds123" to "vd456", DesktopGoogleLoginManager.parseYtCfgPair("ds123|||vd456"))
        assertEquals(null to "vd456", DesktopGoogleLoginManager.parseYtCfgPair("|||vd456"))
        assertEquals(null to null, DesktopGoogleLoginManager.parseYtCfgPair("null|||"))

        val dirty = "Cookie: \"SAPISID=abc_123\nSID=xyz_789\""
        val clean = DesktopGoogleLoginManager.sanitizeManualCookie(dirty)
        assertTrue(SapisidAuth.hasValidAuthCookies(clean))
        assertEquals("abc_123", SapisidAuth.extractSapisid(clean))
    }

    @Test
    fun `recovers searchSongs when saved session has invalid personal dataSyncId`() = runBlocking {
        val paths = PortablePaths.forDataDir(tempFolder.newFolder("auth-fallback-data"))
        DesktopDatabase(paths.dbFile).use { db ->
            val store = DesktopAccountStore(db)
            store.saveLogin(
                cookie = "SAPISID=fake_sapisid; SID=fake_sid",
                dataSyncId = "108273645102938475612"
            )
            val innerTube = InnerTubeClient(
                httpClient = NetworkClient.okHttpClient,
                sessionProvider = { store.currentSession() },
                onInvalidDataSyncId = { store.clearDataSyncId() }
            )
            val songs = innerTube.searchSongs("ave Mujica")
            assertTrue("Expected searchSongs('ave Mujica') to succeed even with stale auth/dataSyncId", songs.isNotEmpty())
        }
    }

    @Test
    fun `exposes google-login status endpoint and accepts prefixed Cookie header`() {
        val paths = PortablePaths.forDataDir(tempFolder.newFolder("gl-srv"))
        val container = DesktopContainer(paths)
        val server = DesktopApiServer(container, preferredPort = 0, enableAutoShutdown = false)
        server.start()

        try {
            val base = server.baseUrl
            val statusConn = URL("$base/api/account/google-login/status").openConnection() as HttpURLConnection
            assertEquals(200, statusConn.responseCode)
            val statusDto = json.decodeFromString<GoogleLoginStatusDto>(statusConn.inputStream.readBytes().toString(Charsets.UTF_8))
            statusConn.disconnect()
            assertEquals("IDLE", statusDto.state)

            val loginConn = URL("$base/api/account/login-cookie").openConnection() as HttpURLConnection
            loginConn.requestMethod = "POST"
            loginConn.doOutput = true
            loginConn.setRequestProperty("Content-Type", "application/json")
            loginConn.outputStream.use {
                it.write("""{"cookie":"Cookie: SAPISID=my_test_sapisid; SID=s1"}""".toByteArray(Charsets.UTF_8))
            }
            assertEquals(200, loginConn.responseCode)
            loginConn.disconnect()
            assertTrue(container.accountStore.isLoggedIn)
        } finally {
            server.close()
            container.close()
        }
    }

    @Test
    fun `communicates with live Chromium CDP WebSocket to evaluate JS, read cookies, and close`() {
        val exe = findChromiumExecutable() ?: return
        val cdpPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val profile = tempFolder.newFolder("cdp-edge-profile")

        val paths = PortablePaths.forDataDir(tempFolder.newFolder("cdp-data"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val container = DesktopContainer(paths)
        val manager = DesktopGoogleLoginManager(paths, container.accountStore, container.innerTube, scope)

        val proc = ProcessBuilder(
            exe,
            "--headless=new",
            "--remote-debugging-port=$cdpPort",
            "--user-data-dir=${profile.absolutePath}",
            "--no-first-run",
            "--no-default-browser-check",
            "https://example.com"
        ).start()

        try {
            var pageWs: String? = null
            var browserWs: String? = null
            for (i in 0 until 40) {
                val verBody = runCatching { URL("http://127.0.0.1:$cdpPort/json/version").readText() }.getOrNull()
                val listBody = runCatching { URL("http://127.0.0.1:$cdpPort/json/list").readText() }.getOrNull()
                if (verBody != null && listBody != null) {
                    val verObj = json.parseToJsonElement(verBody) as? JsonObject
                    browserWs = (verObj?.get("webSocketDebuggerUrl") as? JsonPrimitive)?.content
                    val arr = json.parseToJsonElement(listBody) as? kotlinx.serialization.json.JsonArray
                    val pageObj = arr?.mapNotNull { it as? JsonObject }?.firstOrNull {
                        (it["type"] as? JsonPrimitive)?.content == "page" &&
                            (it["webSocketDebuggerUrl"] as? JsonPrimitive)?.content?.isNotBlank() == true
                    }
                    pageWs = (pageObj?.get("webSocketDebuggerUrl") as? JsonPrimitive)?.content
                    if (!browserWs.isNullOrBlank() && !pageWs.isNullOrBlank()) break
                }
                Thread.sleep(200)
            }

            assertTrue("Expected CDP page & browser WebSocket URLs from $exe", !pageWs.isNullOrBlank() && !browserWs.isNullOrBlank())

            val evalRes = manager.sendCdpCommand(
                wsUrl = pageWs!!,
                method = "Runtime.evaluate",
                params = buildJsonObject {
                    put("expression", "21 * 2")
                    put("returnByValue", true)
                }
            )
            val evalVal = ((evalRes?.get("result") as? JsonObject)?.get("value") as? JsonPrimitive)?.intOrNull
            assertEquals(42, evalVal)

            val cookiesRes = manager.sendCdpCommand(
                wsUrl = pageWs,
                method = "Network.getCookies",
                params = buildJsonObject {
                    put("urls", buildJsonArray { add(JsonPrimitive("https://example.com")) })
                }
            )
            assertTrue(cookiesRes?.containsKey("cookies") == true)

            manager.sendCdpCommand(browserWs!!, "Browser.close", timeoutMs = 2_000L)
            assertNull(DesktopGoogleLoginManager.parseYtCfgPair(null).first)
            assertNull(manager.sendCdpCommand("ws://evil.example:9222/devtools/page/1", "Runtime.evaluate"))
        } finally {
            if (proc.isAlive) proc.destroyForcibly()
            manager.close()
            container.close()
            scope.cancel()
        }
    }

    @Test
    fun `encrypts stored auth session with DPAPI on Windows and migrates legacy plaintext`() {
        val paths = PortablePaths.forDataDir(tempFolder.newFolder("dpapi-data"))
        DesktopDatabase(paths.dbFile).use { db ->
            val store = DesktopAccountStore(db)
            val saved = store.saveLogin("SAPISID=secret_cookie_token_999; SID=sid_abc")
            assertTrue(saved)

            val rawSetting = db.getSetting("auth_session_json").orEmpty()
            if (DesktopSecretCrypto.isWindows()) {
                assertTrue("Expected DPAPI-encrypted payload", rawSetting.startsWith("dpapi:v1:"))
                assertTrue("Plaintext cookie must not appear in DB", !rawSetting.contains("secret_cookie_token_999"))
            }

            val reloaded = DesktopAccountStore(db)
            assertEquals("SAPISID=secret_cookie_token_999; SID=sid_abc", reloaded.currentSession()?.cookie)

            // Legacy plaintext JSON migrates to encrypted on load
            db.setSetting(
                "auth_session_json",
                """{"cookie":"SAPISID=legacy_cookie_123; SID=legacy_sid"}"""
            )
            val migrated = DesktopAccountStore(db)
            assertEquals("SAPISID=legacy_cookie_123; SID=legacy_sid", migrated.currentSession()?.cookie)
            if (DesktopSecretCrypto.isWindows()) {
                val migratedRaw = db.getSetting("auth_session_json").orEmpty()
                assertTrue(migratedRaw.startsWith("dpapi:v1:"))
                assertTrue(!migratedRaw.contains("legacy_cookie_123"))
            }
        }
    }
}

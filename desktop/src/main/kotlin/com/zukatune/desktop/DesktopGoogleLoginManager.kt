package com.zukatune.desktop

import com.zukatune.app.data.auth.SapisidAuth
import com.zukatune.app.data.innertube.InnerTubeClient
import com.zukatune.app.data.network.NetworkClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Launches a clean, isolated Edge/Chrome/Brave `--app` login window (without `--enable-automation`,
 * so Google Sign-In works normally) and captures YouTube Music auth cookies + `DATASYNC_ID` +
 * `VISITOR_DATA` over Chrome DevTools Protocol (CDP) WebSocket.
 */
class DesktopGoogleLoginManager(
    private val paths: PortablePaths,
    private val accountStore: DesktopAccountStore,
    private val innerTube: InnerTubeClient,
    private val scope: CoroutineScope,
    private val httpClient: OkHttpClient = NetworkClient.okHttpClient
) : Closeable {

    private val stateLock = Any()
    private var loginJob: Job? = null
    private var activeProcess: Process? = null
    private var activeCdpPort: Int = 0
    private val loginProfileDir = File(paths.dataDir, "login-profile")

    @Volatile
    private var status = GoogleLoginStatusDto(
        state = "IDLE",
        message = "",
        isLoggedIn = accountStore.isLoggedIn,
        account = accountStore.currentSession()?.account?.let(AccountInfoDto::from)
    )

    fun currentStatus(): GoogleLoginStatusDto {
        val session = accountStore.currentSession()
        return status.copy(
            isLoggedIn = session?.isLoggedIn == true,
            account = session?.account?.let(AccountInfoDto::from)
        )
    }

    fun startLogin(clearCookies: Boolean = true): GoogleLoginStatusDto {
        cancelInternal(newState = null, newMessage = null)

        val exe = findChromiumExecutable()
            ?: return updateStatus(
                state = "ERROR",
                message = "Browser Chromium (Edge/Chrome/Brave) tidak ditemukan. Gunakan Login Cookie Manual."
            )

        if (clearCookies && loginProfileDir.exists()) {
            runCatching { loginProfileDir.deleteRecursively() }
        }
        loginProfileDir.mkdirs()

        val cdpPort = runCatching {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        }.getOrNull() ?: return updateStatus("ERROR", "Gagal mengalokasikan port CDP lokal.")

        val proc = try {
            ProcessBuilder(
                exe,
                "--app=$YTM_SIGNIN_URL",
                "--user-data-dir=${loginProfileDir.absolutePath}",
                "--remote-debugging-port=$cdpPort",
                "--window-size=540,740",
                "--no-first-run",
                "--no-default-browser-check",
                "--disable-features=TranslateUI"
            ).start()
        } catch (t: Throwable) {
            return updateStatus("ERROR", "Gagal membuka jendela login: ${t.message ?: "Error"}")
        }

        synchronized(stateLock) {
            activeProcess = proc
            activeCdpPort = cdpPort
            status = GoogleLoginStatusDto(
                state = "WAITING",
                message = "Silakan selesaikan login Google di jendela yang terbuka...",
                isLoggedIn = accountStore.isLoggedIn,
                account = accountStore.currentSession()?.account?.let(AccountInfoDto::from)
            )
            loginJob = scope.launch(Dispatchers.IO) {
                pollLoginProcess(proc, cdpPort)
            }
        }
        return currentStatus()
    }

    fun cancelLogin(): GoogleLoginStatusDto {
        cancelInternal(newState = "CANCELLED", newMessage = "Login Google dibatalkan.")
        return currentStatus()
    }

    private fun cancelInternal(newState: String?, newMessage: String?) {
        val jobToCancel: Job?
        val procToStop: Process?
        val portToClose: Int
        synchronized(stateLock) {
            jobToCancel = loginJob
            loginJob = null
            procToStop = activeProcess
            activeProcess = null
            portToClose = activeCdpPort
            activeCdpPort = 0
        }
        jobToCancel?.cancel()
        closeBrowserGracefully(portToClose, procToStop)
        runCatching { loginProfileDir.deleteRecursively() }
        if (newState != null) {
            updateStatus(newState, newMessage.orEmpty())
        }
    }

    private suspend fun pollLoginProcess(proc: Process, cdpPort: Int) {
        val startedAt = System.currentTimeMillis()
        var cdpSeenAlive = false
        var emptyPageCount = 0

        try {
            while (scope.isActive) {
                if (System.currentTimeMillis() - startedAt > LOGIN_TIMEOUT_MS) {
                    closeBrowserGracefully(cdpPort, proc)
                    runCatching { loginProfileDir.deleteRecursively() }
                    updateStatus("ERROR", "Waktu login habis (5 menit). Silakan coba lagi.")
                    return
                }

                val targets = fetchJsonArray("http://127.0.0.1:$cdpPort/json/list")
                if (targets == null) {
                    if (cdpSeenAlive && !proc.isAlive) {
                        runCatching { loginProfileDir.deleteRecursively() }
                        updateStatus("CANCELLED", "Jendela login ditutup sebelum selesai.")
                        return
                    }
                    if (!cdpSeenAlive && (System.currentTimeMillis() - startedAt > CDP_STARTUP_GRACE_MS) && !proc.isAlive) {
                        runCatching { loginProfileDir.deleteRecursively() }
                        updateStatus("ERROR", "Browser login tidak merespons CDP.")
                        return
                    }
                    delay(POLL_INTERVAL_MS)
                    continue
                }

                cdpSeenAlive = true
                val pages = targets.mapNotNull { el -> el as? JsonObject }
                    .filter { obj -> obj["type"]?.let { (it as? JsonPrimitive)?.contentOrNull } == "page" }

                if (pages.isEmpty()) {
                    emptyPageCount++
                    if (emptyPageCount >= 3) {
                        closeBrowserGracefully(cdpPort, proc)
                        runCatching { loginProfileDir.deleteRecursively() }
                        updateStatus("CANCELLED", "Jendela login ditutup sebelum selesai.")
                        return
                    }
                } else {
                    emptyPageCount = 0
                }

                val ytmTarget = pages.firstOrNull { obj ->
                    val url = (obj["url"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val ws = (obj["webSocketDebuggerUrl"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    ws.isNotBlank() && isSignedInYtmUrl(url)
                }

                if (ytmTarget != null) {
                    val wsUrl = (ytmTarget["webSocketDebuggerUrl"] as JsonPrimitive).content
                    val captured = attemptCaptureFromPage(wsUrl)
                    if (captured) {
                        closeBrowserGracefully(cdpPort, proc)
                        runCatching { loginProfileDir.deleteRecursively() }
                        return
                    }
                }

                delay(POLL_INTERVAL_MS)
            }
        } catch (_: CancellationException) {
            // Cancelled cleanly via cancelLogin() / close()
        } catch (t: Throwable) {
            closeBrowserGracefully(cdpPort, proc)
            runCatching { loginProfileDir.deleteRecursively() }
            updateStatus("ERROR", "Login gagal: ${t.message ?: "Error tidak diketahui"}")
        }
    }

    private suspend fun attemptCaptureFromPage(pageWsUrl: String): Boolean {
        val cookieRes = sendCdpCommand(
            wsUrl = pageWsUrl,
            method = "Network.getCookies",
            params = buildJsonObject {
                put("urls", buildJsonArray { add(JsonPrimitive(SapisidAuth.YTM_ORIGIN)) })
            }
        )
        var cookiesArr = cookieRes?.get("cookies") as? JsonArray
        var cookieHeader = cookiesArr?.let { buildCookieHeaderFromCdp(it) }.orEmpty()

        if (!SapisidAuth.hasValidAuthCookies(cookieHeader)) {
            val storageRes = sendCdpCommand(
                wsUrl = pageWsUrl,
                method = "Storage.getCookies",
                params = buildJsonObject {}
            )
            val allCookies = storageRes?.get("cookies") as? JsonArray
            if (allCookies != null) {
                val ytCookies = JsonArray(allCookies.filter { el ->
                    val domain = ((el as? JsonObject)?.get("domain") as? JsonPrimitive)?.contentOrNull.orEmpty().lowercase()
                    domain == "music.youtube.com" || domain == ".youtube.com" || domain == "youtube.com" || domain == "www.youtube.com"
                })
                cookieHeader = buildCookieHeaderFromCdp(ytCookies)
            }
        }
        if (!SapisidAuth.hasValidAuthCookies(cookieHeader)) {
            return false
        }

        updateStatus("CAPTURING", "Menyimpan sesi akun YouTube Music...")

        var ytcfg = evaluateYtCfg(pageWsUrl)
        if (ytcfg.first == null && ytcfg.second == null) {
            delay(650L)
            ytcfg = evaluateYtCfg(pageWsUrl)
        }

        val saved = accountStore.saveLogin(
            cookie = cookieHeader,
            dataSyncId = ytcfg.first,
            visitorData = ytcfg.second
        )
        if (!saved) {
            updateStatus("ERROR", "Cookie SAPISID tidak valid.")
            return true
        }

        var info = runCatching { innerTube.getAccountInfo() }.getOrNull()
        if (info == null && !accountStore.currentSession()?.dataSyncId.isNullOrBlank()) {
            accountStore.clearDataSyncId()
            info = runCatching { innerTube.getAccountInfo() }.getOrNull()
        }
        if (info != null) {
            accountStore.updateAccountInfo(info)
        }
        updateStatus("SUCCESS", "Berhasil login ke YouTube Music!")
        return true
    }

    private fun evaluateYtCfg(pageWsUrl: String): Pair<String?, String?> {
        val expr = """
            (function() {
                try {
                    var cfg = window.ytcfg;
                    var del = cfg && cfg.get ? (cfg.get('DELEGATED_SESSION_ID') || '') : '';
                    var ds = cfg && cfg.get ? (cfg.get('DATASYNC_ID') || '') : '';
                    var vd = cfg && cfg.get ? (cfg.get('VISITOR_DATA') || '') : '';
                    return JSON.stringify({ delegated: String(del || ''), dataSync: String(ds || ''), visitor: String(vd || '') });
                } catch (e) {
                    return '{}';
                }
            })();
        """.trimIndent()
        val evalRes = sendCdpCommand(
            wsUrl = pageWsUrl,
            method = "Runtime.evaluate",
            params = buildJsonObject {
                put("expression", expr)
                put("returnByValue", true)
            }
        )
        val rawValue = (evalRes?.get("result") as? JsonObject)
            ?.get("value")
            ?.let { (it as? JsonPrimitive)?.contentOrNull }
        return parseYtCfgPair(rawValue)
    }

    private fun closeBrowserGracefully(cdpPort: Int, proc: Process?) {
        if (cdpPort > 0) {
            runCatching {
                val versionObj = fetchJsonObject("http://127.0.0.1:$cdpPort/json/version")
                val browserWs = (versionObj?.get("webSocketDebuggerUrl") as? JsonPrimitive)?.contentOrNull
                if (!browserWs.isNullOrBlank()) {
                    sendCdpCommand(browserWs, "Browser.close", timeoutMs = 2_000L)
                }
            }
        }
        if (proc != null && proc.isAlive) {
            runCatching {
                proc.waitFor(1200, TimeUnit.MILLISECONDS)
                if (proc.isAlive) proc.destroy()
                proc.waitFor(800, TimeUnit.MILLISECONDS)
                if (proc.isAlive) proc.destroyForcibly()
            }
        }
    }

    private fun fetchJsonArray(url: String): JsonArray? = runCatching {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string() ?: return null
            NetworkClient.json.parseToJsonElement(body) as? JsonArray
        }
    }.getOrNull()

    private fun fetchJsonObject(url: String): JsonObject? = runCatching {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string() ?: return null
            NetworkClient.json.parseToJsonElement(body) as? JsonObject
        }
    }.getOrNull()

    fun sendCdpCommand(
        wsUrl: String,
        method: String,
        params: JsonObject = buildJsonObject {},
        timeoutMs: Long = 5_000L
    ): JsonObject? {
        if (!wsUrl.startsWith("ws://127.0.0.1:")) {
            return null
        }
        val future = CompletableFuture<JsonObject?>()
        val payload = buildJsonObject {
            put("id", 1)
            put("method", method)
            put("params", params)
        }.toString()

        val req = Request.Builder().url(wsUrl).build()
        val ws = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(payload)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val obj = NetworkClient.json.parseToJsonElement(text).jsonObject
                    if ((obj["id"] as? JsonPrimitive)?.intOrNull == 1) {
                        val result = obj["result"] as? JsonObject
                        future.complete(result)
                        webSocket.close(1000, "done")
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                future.complete(null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!future.isDone) future.complete(null)
            }
        })

        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
            ws.cancel()
            null
        }
    }

    private fun updateStatus(state: String, message: String): GoogleLoginStatusDto {
        val session = accountStore.currentSession()
        val next = GoogleLoginStatusDto(
            state = state,
            message = message,
            isLoggedIn = session?.isLoggedIn == true,
            account = session?.account?.let(AccountInfoDto::from)
        )
        status = next
        return next
    }

    override fun close() {
        cancelInternal(newState = null, newMessage = null)
    }

    companion object {
        private const val YTM_SIGNIN_URL =
            "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&passive=true&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26next%3Dhttps%253A%252F%252Fmusic.youtube.com%252F"
        private const val POLL_INTERVAL_MS = 700L
        private const val CDP_STARTUP_GRACE_MS = 8_000L
        private const val LOGIN_TIMEOUT_MS = 5L * 60L * 1000L

        fun isSignedInYtmUrl(url: String): Boolean =
            url.startsWith("https://music.youtube.com") || url.startsWith("http://music.youtube.com")

        fun buildCookieHeaderFromCdp(
            cookies: JsonArray,
            nowEpochSec: Long = System.currentTimeMillis() / 1000L
        ): String {
            // Preserve order while preferring exact `music.youtube.com` domain over `.youtube.com`
            val byName = LinkedHashMap<String, Pair<String, String>>()
            for (el in cookies) {
                val obj = el as? JsonObject ?: continue
                val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim() ?: continue
                val value = (obj["value"] as? JsonPrimitive)?.contentOrNull ?: continue
                if (name.isEmpty() || value.isEmpty()) continue
                if (!isValidHeaderChars(name) || !isValidHeaderChars(value)) continue
                val expires = (obj["expires"] as? JsonPrimitive)?.doubleOrNull ?: -1.0
                if (expires > 0.0 && expires <= nowEpochSec.toDouble()) continue
                val domain = (obj["domain"] as? JsonPrimitive)?.contentOrNull.orEmpty()

                val prev = byName[name]
                if (prev == null || (domain == "music.youtube.com" && prev.second != "music.youtube.com")) {
                    byName[name] = value to domain
                }
            }
            return byName.entries.joinToString("; ") { (k, pair) -> "$k=${pair.first}" }
        }

        private fun isValidHeaderChars(s: String): Boolean =
            s.all { ch -> ch.code in 0x20..0x7E }

        fun parseYtCfgPair(raw: String?): Pair<String?, String?> {
            if (raw.isNullOrBlank()) return null to null
            val trimmed = raw.trim()
            if (trimmed.startsWith("{")) {
                val obj = runCatching { NetworkClient.json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
                if (obj != null) {
                    val delegated = (obj["delegated"] as? JsonPrimitive)?.contentOrNull
                    val dataSync = (obj["dataSync"] as? JsonPrimitive)?.contentOrNull
                    val visitor = (obj["visitor"] as? JsonPrimitive)?.contentOrNull
                        ?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
                    val resolvedSync = SapisidAuth.normalizeDelegatedDataSyncId(delegated)
                        ?: SapisidAuth.normalizeDelegatedDataSyncId(dataSync)
                    return resolvedSync to visitor
                }
            }
            val parts = trimmed.split("|||", limit = 2)
            val ds = SapisidAuth.normalizeDelegatedDataSyncId(parts.getOrNull(0))
            val vd = parts.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() && it != "null" }
            return ds to vd
        }

        fun sanitizeManualCookie(raw: String): String {
            var s = raw.trim()
            if (s.startsWith("cookie:", ignoreCase = true)) {
                s = s.substringAfter(':').trim()
            }
            s = s.removeSurrounding("\"").removeSurrounding("'")
            return s.replace("\r", "").replace("\n", "; ")
        }
    }
}

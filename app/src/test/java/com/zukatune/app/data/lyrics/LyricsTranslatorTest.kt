package com.zukatune.app.data.lyrics

import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class LyricsTranslatorTest {

    @Test
    fun `fetches combined dt=t and dt=rm for Japanese lines with chorus deduplication`() = runBlocking {
        val capturedPayloads = CopyOnWriteArrayList<String>()
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val running = AtomicBoolean(true)

        val serverThread = thread(isDaemon = true) {
            while (running.get()) {
                val sock = try { server.accept() } catch (_: Exception) { break }
                sock.use { s ->
                    val input = BufferedInputStream(s.getInputStream())
                    val firstLine = readLine(input) ?: return@use
                    var contentLen = 0
                    while (true) {
                        val line = readLine(input) ?: break
                        if (line.isEmpty()) break
                        if (line.lowercase().startsWith("content-length:")) {
                            contentLen = line.substringAfter(":").trim().toIntOrNull() ?: 0
                        }
                    }
                    val bodyBytes = ByteArray(contentLen)
                    var readTotal = 0
                    while (readTotal < contentLen) {
                        val n = input.read(bodyBytes, readTotal, contentLen - readTotal)
                        if (n <= 0) break
                        readTotal += n
                    }
                    val bodyText = String(bodyBytes, Charsets.UTF_8)
                    val decodedQ = URLDecoder.decode(bodyText.removePrefix("q="), "UTF-8")
                    capturedPayloads.add("$firstLine|$decodedQ")

                    val json = """
                        [
                          [
                            ["[0] Senyuman yang tak terkalahkan\n", "[0] 無敵の笑顔で\n", null, null, 1],
                            ["[1] Membuka pintu rahasia", "[1] 秘密の扉", null, null, 1],
                            [null, null, null, "[0] Muteki no egao de\n[1] Himitsu no tobira"]
                          ],
                          null,
                          "ja"
                        ]
                    """.trimIndent()
                    val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${json.toByteArray().size}\r\nConnection: close\r\n\r\n$json"
                    s.getOutputStream().write(resp.toByteArray())
                    s.getOutputStream().flush()
                }
            }
        }

        try {
            val client = OkHttpClient.Builder().connectionPool(ConnectionPool(2, 1, TimeUnit.MINUTES)).build()
            val baseUrl = "http://127.0.0.1:${server.localPort}"
            val translator = LyricsTranslator(client, clients5BaseUrl = baseUrl, gtxBaseUrl = baseUrl)

            val res = translator.translateAndRomaji(
                lines = listOf(
                    "無敵の笑顔で",
                    "♪",
                    "秘密の扉",
                    "無敵の笑顔で" // repeated chorus line
                ),
                hasJapanese = true,
                needTranslation = true,
                needRomaji = true
            )

            // Chorus deduplication: only 2 unique lines sent, symbol-only ♪ skipped
            // Pivot ja -> en (with romaji), then en -> id = 2 requests
            assertEquals(2, capturedPayloads.size)
            assertTrue(capturedPayloads[0].contains("sl=ja&tl=en&dt=t&dt=rm"))
            assertTrue(capturedPayloads[0].contains("[0] 無敵の笑顔で"))
            assertTrue(capturedPayloads[0].contains("[1] 秘密の扉"))
            assertTrue(capturedPayloads[1].contains("sl=en&tl=id&dt=t"))

            // Results fanned out to indices 0, 2, AND repeated index 3
            assertEquals("Senyuman yang tak terkalahkan", res.translationsId[0])
            assertEquals("Membuka pintu rahasia", res.translationsId[2])
            assertEquals("Senyuman yang tak terkalahkan", res.translationsId[3])
            assertNull(res.translationsId[1])

            assertEquals("Muteki no egao de", res.googleRomaji[0])
            assertEquals("Himitsu no tobira", res.googleRomaji[2])
            assertEquals("Muteki no egao de", res.googleRomaji[3])
        } finally {
            running.set(false)
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun `falls back from clients5 to gtx and suppresses identical Indonesian lines`() = runBlocking {
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val running = AtomicBoolean(true)

        val serverThread = thread(isDaemon = true) {
            while (running.get()) {
                val sock = try { server.accept() } catch (_: Exception) { break }
                sock.use { s ->
                    val input = BufferedInputStream(s.getInputStream())
                    val firstLine = readLine(input) ?: return@use
                    var contentLen = 0
                    while (true) {
                        val line = readLine(input) ?: break
                        if (line.isEmpty()) break
                        if (line.lowercase().startsWith("content-length:")) {
                            contentLen = line.substringAfter(":").trim().toIntOrNull() ?: 0
                        }
                    }
                    val bodyBytes = ByteArray(contentLen)
                    var readTotal = 0
                    while (readTotal < contentLen) {
                        val n = input.read(bodyBytes, readTotal, contentLen - readTotal)
                        if (n <= 0) break
                        readTotal += n
                    }

                    if (firstLine.contains("/translate_a/t")) {
                        val err = "HTTP/1.1 500 Server Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        s.getOutputStream().write(err.toByteArray())
                        s.getOutputStream().flush()
                    } else {
                        val json = """
                            [
                              [
                                ["[0] Aku memanggilmu\n", "[0] I've been tryna call\n"],
                                ["[1] Hati-hati di jalan", "[1] Hati-hati di jalan"]
                              ]
                            ]
                        """.trimIndent()
                        val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${json.toByteArray().size}\r\nConnection: close\r\n\r\n$json"
                        s.getOutputStream().write(resp.toByteArray())
                        s.getOutputStream().flush()
                    }
                }
            }
        }

        try {
            val client = OkHttpClient.Builder().connectionPool(ConnectionPool(2, 1, TimeUnit.MINUTES)).build()
            val baseUrl = "http://127.0.0.1:${server.localPort}"
            val translator = LyricsTranslator(client, clients5BaseUrl = baseUrl, gtxBaseUrl = baseUrl)

            val res = translator.translateAndRomaji(
                lines = listOf("I've been tryna call", "Hati-hati di jalan"),
                hasJapanese = false,
                needTranslation = true,
                needRomaji = false
            )

            assertEquals("Aku memanggilmu", res.translationsId[0])
            // Identical Indonesian text must be suppressed
            assertNull(res.translationsId[1])
        } finally {
            running.set(false)
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun `extracts flattened single-line Google dt=rm markers with spaces`() {
        val translator = LyricsTranslator(OkHttpClient())
        val chunk = listOf(
            IndexedValue(0, "無敵の笑顔で荒らすメディア"),
            IndexedValue(2, "一番星の生まれ変わり"),
            IndexedValue(5, "君は完璧で")
        )
        val flattened = "[0] Muteki no egao de arasu media [1 ] ichibanhoshi no umarekawari [ 2 ] kimi wa kanpeki de"

        val parsed = translator.extractLinesFromBlock(flattened, chunk)

        assertEquals(3, parsed.size)
        assertEquals("Muteki no egao de arasu media", parsed[0])
        assertEquals("ichibanhoshi no umarekawari", parsed[2])
        assertEquals("kimi wa kanpeki de", parsed[5])
    }

    @Test
    fun `recovers missing dt=rm romaji lines via ja to id fallback`() = runBlocking {
        val capturedRequests = CopyOnWriteArrayList<String>()
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val running = AtomicBoolean(true)

        val serverThread = thread(isDaemon = true) {
            while (running.get()) {
                val sock = try { server.accept() } catch (_: Exception) { break }
                sock.use { s ->
                    val input = BufferedInputStream(s.getInputStream())
                    val firstLine = readLine(input) ?: return@use
                    var contentLen = 0
                    while (true) {
                        val line = readLine(input) ?: break
                        if (line.isEmpty()) break
                        if (line.lowercase().startsWith("content-length:")) {
                            contentLen = line.substringAfter(":").trim().toIntOrNull() ?: 0
                        }
                    }
                    val bodyBytes = ByteArray(contentLen)
                    var readTotal = 0
                    while (readTotal < contentLen) {
                        val n = input.read(bodyBytes, readTotal, contentLen - readTotal)
                        if (n <= 0) break
                        readTotal += n
                    }
                    val decodedQ = URLDecoder.decode(String(bodyBytes, Charsets.UTF_8).removePrefix("q="), "UTF-8")
                    capturedRequests.add("$firstLine|$decodedQ")

                    val json = when {
                        firstLine.contains("sl=ja&tl=en") -> """
                            [
                              [
                                ["[0] Ah compare\n", "[0] あ 比べる\n", null, null, 1],
                                ["[1] Overflowing", "[1] 溢れ出る", null, null, 1],
                                [null, null, null, "[0] A kuraberu"]
                              ],
                              null,
                              "ja"
                            ]
                        """.trimIndent()
                        firstLine.contains("sl=en&tl=id") -> """
                            [
                              [
                                ["[0] Ah membandingkan\n", "[0] Ah compare\n"],
                                ["[1] Meluap", "[1] Overflowing"]
                              ]
                            ]
                        """.trimIndent()
                        else -> """
                            [
                              [
                                ["[0] Meluap", "[0] 溢れ出る", null, null, 1],
                                [null, null, null, "[0] afure deru"]
                              ],
                              null,
                              "ja"
                            ]
                        """.trimIndent()
                    }
                    val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${json.toByteArray().size}\r\nConnection: close\r\n\r\n$json"
                    s.getOutputStream().write(resp.toByteArray())
                    s.getOutputStream().flush()
                }
            }
        }

        try {
            val client = OkHttpClient.Builder().connectionPool(ConnectionPool(2, 1, TimeUnit.MINUTES)).build()
            val baseUrl = "http://127.0.0.1:${server.localPort}"
            val translator = LyricsTranslator(client, clients5BaseUrl = baseUrl, gtxBaseUrl = baseUrl)

            val res = translator.translateAndRomaji(
                lines = listOf("あ 比べる", "溢れ出る"),
                hasJapanese = true,
                needTranslation = true,
                needRomaji = true
            )

            assertEquals(3, capturedRequests.size)
            assertTrue(capturedRequests[2].contains("sl=ja&tl=id&dt=t&dt=rm"))
            assertTrue(capturedRequests[2].contains("[0] 溢れ出る"))
            assertEquals("A kuraberu", res.googleRomaji[0])
            assertEquals("afure deru", res.googleRomaji[1])
            assertEquals("Ah membandingkan", res.translationsId[0])
            assertEquals("Meluap", res.translationsId[1])
        } finally {
            running.set(false)
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    private fun readLine(input: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toString("US-ASCII")
            if (b == '\n'.code) return buf.toString("US-ASCII").trimEnd('\r')
            buf.write(b)
        }
    }
}

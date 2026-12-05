package com.zukatune.app.data.stream

import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class ChunkedAudioDataSourceTest {

    private class SpyCallFactory(
        private val delegate: OkHttpClient,
        private val onExecuteAttempt: ((attemptNumber: Int, request: Request, realCall: Call) -> Response)? = null
    ) : Call.Factory {
        val totalCalls = AtomicInteger(0)
        val cancelCount = AtomicInteger(0)

        override fun newCall(request: Request): Call {
            val attempt = totalCalls.incrementAndGet()
            val realCall = delegate.newCall(request)
            return object : Call by realCall {
                override fun execute(): Response {
                    return onExecuteAttempt?.invoke(attempt, request, realCall) ?: realCall.execute()
                }

                override fun cancel() {
                    cancelCount.incrementAndGet()
                    realCall.cancel()
                }

                override fun clone(): Call = newCall(request)
            }
        }
    }

    private data class RecordedHttpRequest(
        val rangeHeader: String?,
        val headers: Map<String, String>
    )

    private class LocalRangeServer(
        private val payload: ByteArray,
        private val statusOverrideByCallIndex: Map<Int, Int> = emptyMap(),
        private val rejectRangesLargerThanBytes: Long? = null
    ) : AutoCloseable {
        val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val acceptedConnections = AtomicInteger(0)
        val requestCounter = AtomicInteger(0)
        val recordedRequests = CopyOnWriteArrayList<RecordedHttpRequest>()

        @Volatile
        private var running = true

        private val workerThread = thread(isDaemon = true, name = "MockRangeServer") {
            while (running) {
                val socket = try {
                    serverSocket.accept()
                } catch (_: Exception) {
                    break
                }
                acceptedConnections.incrementAndGet()
                thread(isDaemon = true, name = "MockRangeConn") {
                    try {
                        socket.use { sock ->
                            val input = BufferedInputStream(sock.getInputStream())
                            val output = sock.getOutputStream()
                            while (running) {
                                val reqLine = readLine(input) ?: break
                                if (reqLine.isEmpty()) continue
                                val headers = LinkedHashMap<String, String>()
                                while (true) {
                                    val line = readLine(input) ?: break
                                    if (line.isEmpty()) break
                                    val colon = line.indexOf(':')
                                    if (colon > 0) {
                                        headers[line.substring(0, colon).trim().lowercase()] =
                                            line.substring(colon + 1).trim()
                                    }
                                }

                                val callIdx = requestCounter.incrementAndGet()
                                recordedRequests.add(
                                    RecordedHttpRequest(
                                        rangeHeader = headers["range"],
                                        headers = headers
                                    )
                                )

                                val overrideStatus = statusOverrideByCallIndex[callIdx]
                                if (overrideStatus != null) {
                                    writeSimpleResponse(output, overrideStatus)
                                    continue
                                }

                                val range = headers["range"]?.removePrefix("bytes=")
                                val parts = range?.split("-")
                                val start = parts?.getOrNull(0)?.toIntOrNull() ?: 0
                                val reqEnd = parts?.getOrNull(1)?.toIntOrNull() ?: (payload.size - 1)
                                if (rejectRangesLargerThanBytes != null && (reqEnd - start + 1) > rejectRangesLargerThanBytes) {
                                    writeSimpleResponse(output, 403)
                                    continue
                                }
                                if (start >= payload.size) {
                                    writeSimpleResponse(output, 416)
                                    continue
                                }
                                val end = minOf(reqEnd, payload.size - 1)
                                val chunkLen = end - start + 1

                                val respHeader = buildString {
                                    append("HTTP/1.1 206 Partial Content\r\n")
                                    append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(payload.size).append("\r\n")
                                    append("Content-Length: ").append(chunkLen).append("\r\n")
                                    append("Connection: keep-alive\r\n")
                                    append("\r\n")
                                }
                                output.write(respHeader.toByteArray(Charsets.US_ASCII))
                                output.write(payload, start, chunkLen)
                                output.flush()
                            }
                        }
                    } catch (_: IOException) {
                        // Expected when client or server closes socket cleanly on teardown
                    }
                }
            }
        }

        val url: String get() = "http://127.0.0.1:${serverSocket.localPort}/audio"

        private fun writeSimpleResponse(output: OutputStream, status: Int) {
            val msg = when (status) {
                403 -> "Forbidden"
                416 -> "Range Not Satisfiable"
                503 -> "Service Unavailable"
                else -> "Error"
            }
            val resp = "HTTP/1.1 $status $msg\r\nContent-Length: 0\r\nConnection: keep-alive\r\n\r\n"
            output.write(resp.toByteArray(Charsets.US_ASCII))
            output.flush()
        }

        private fun readLine(input: BufferedInputStream): String? {
            val buf = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b == -1) {
                    return if (buf.size() == 0) null else buf.toString("US-ASCII")
                }
                if (b == '\n'.code) {
                    val raw = buf.toString("US-ASCII")
                    return raw.trimEnd('\r')
                }
                buf.write(b)
            }
        }

        override fun close() {
            running = false
            runCatching { serverSocket.close() }
            workerThread.join(1000)
        }
    }

    private fun testClient(): OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(4, 1, TimeUnit.MINUTES))
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    @Test
    fun `reads adaptive 512KB then 2MB chunks, reuses single keep-alive connection with 0 cancels, and prevents 416`() {
        val totalSize = (512 * 1024) + (2 * 1024 * 1024) + (100 * 1024)
        val payload = ByteArray(totalSize) { i -> ((i * 31 + 7) and 0xFF).toByte() }
        val client = testClient()
        val spy = SpyCallFactory(client)

        LocalRangeServer(payload).use { server ->
            val session = ChunkedStreamSession(
                callFactory = spy,
                retryDelaysMs = longArrayOf(1L, 1L)
            )
            val openedLen = session.open(
                url = server.url,
                position = 0L,
                length = ChunkedStreamSession.LENGTH_UNSET,
                headers = mapOf(
                    "User-Agent" to "ZukaTuneTest/2.0",
                    ChunkedAudioDataSource.HEADER_CONTENT_LENGTH_HINT to totalSize.toString()
                )
            )
            assertEquals(totalSize.toLong(), openedLen)

            val output = ByteArrayOutputStream(totalSize)
            val buf = ByteArray(32 * 1024)
            while (true) {
                val read = session.read(buf, 0, buf.size)
                if (read == -1) break
                output.write(buf, 0, read)
            }
            session.close()

            assertArrayEquals(payload, output.toByteArray())
            assertEquals(3, server.recordedRequests.size)
            assertEquals("bytes=0-524287", server.recordedRequests[0].rangeHeader)
            assertEquals("bytes=524288-2621439", server.recordedRequests[1].rangeHeader)
            assertEquals("bytes=2621440-${totalSize - 1}", server.recordedRequests[2].rangeHeader)

            // X-ZukaTune-Content-Length must be stripped before hitting HTTP wire
            server.recordedRequests.forEach { req ->
                assertFalse(req.headers.containsKey(ChunkedAudioDataSource.HEADER_CONTENT_LENGTH_HINT.lowercase()))
                assertFalse(req.rangeHeader?.startsWith("bytes=$totalSize") == true)
            }

            // Keep-alive socket reused cleanly across all 3 chunks with 0 Call.cancel() calls on normal completion
            assertEquals(1, server.acceptedConnections.get())
            assertEquals(0, spy.cancelCount.get())
        }
    }

    @Test
    fun `early close invokes Call cancel to immediately abort in-flight request`() {
        val totalSize = 2 * 1024 * 1024
        val payload = ByteArray(totalSize) { 0x5A }
        val client = testClient()
        val spy = SpyCallFactory(client)

        LocalRangeServer(payload).use { server ->
            val session = ChunkedStreamSession(callFactory = spy)
            session.open(server.url, position = 0L, length = ChunkedStreamSession.LENGTH_UNSET, headers = emptyMap())
            val buf = ByteArray(1024)
            val read = session.read(buf, 0, buf.size)
            assertEquals(1024, read)

            // Closing mid-chunk MUST cancel activeCall
            session.close()
            assertTrue("Expected cancel() to be invoked on early close", spy.cancelCount.get() >= 1)
        }
    }

    @Test
    fun `fault injection SocketTimeoutException and HTTP 503 on chunk 2 recover cleanly from exact readPosition`() {
        val totalSize = (512 * 1024) + (256 * 1024)
        val payload = ByteArray(totalSize) { i -> ((i * 17 + 3) and 0xFF).toByte() }
        val client = testClient()

        // Attempt 1 -> chunk #1 succeeds (206).
        // Attempt 2 -> throws SocketTimeoutException on chunk #2.
        // Attempt 3 -> server returns HTTP 503 on chunk #2.
        // Attempt 4 -> chunk #2 succeeds (206) from exact readPosition 524288.
        val serverStatusOverrides = mapOf(2 to 503)
        LocalRangeServer(payload, statusOverrideByCallIndex = serverStatusOverrides).use { server ->
            val spy = SpyCallFactory(client) { attempt, _, realCall ->
                if (attempt == 2) {
                    throw SocketTimeoutException("Simulated timeout on chunk #2")
                }
                realCall.execute()
            }
            val session = ChunkedStreamSession(
                callFactory = spy,
                retryDelaysMs = longArrayOf(1L, 1L)
            )
            session.open(
                url = server.url,
                position = 0L,
                length = ChunkedStreamSession.LENGTH_UNSET,
                headers = mapOf(ChunkedAudioDataSource.HEADER_CONTENT_LENGTH_HINT to totalSize.toString())
            )

            val output = ByteArrayOutputStream(totalSize)
            val buf = ByteArray(64 * 1024)
            while (true) {
                val r = session.read(buf, 0, buf.size)
                if (r == -1) break
                output.write(buf, 0, r)
            }
            session.close()

            assertArrayEquals(payload, output.toByteArray())
            assertEquals(4, spy.totalCalls.get())
            // Every retry on chunk #2 must resume from exact readPosition 524288
            assertEquals("bytes=0-524287", server.recordedRequests[0].rangeHeader)
            assertTrue(server.recordedRequests[1].rangeHeader!!.startsWith("bytes=524288-"))
            assertTrue(server.recordedRequests[2].rangeHeader!!.startsWith("bytes=524288-"))
        }
    }

    @Test
    fun `HTTP 403 does not trigger transient retry and surfaces immediately for cross-client fallback`() {
        val payload = ByteArray(1024)
        val client = testClient()
        val spy = SpyCallFactory(client)

        LocalRangeServer(payload, statusOverrideByCallIndex = mapOf(1 to 403)).use { server ->
            val session = ChunkedStreamSession(callFactory = spy, retryDelaysMs = longArrayOf(1L, 1L))
            try {
                session.open(server.url, position = 0L, length = -1L, headers = emptyMap())
                fail("Expected ChunkedHttpStatusException for HTTP 403")
            } catch (e: ChunkedHttpStatusException) {
                assertEquals(403, e.code)
            }
            assertEquals(1, spy.totalCalls.get())
        }
    }

    @Test
    fun `chunk 2 HTTP 403 on 2MB range downshifts cleanly to 512KB without dropping stream`() {
        val totalSize = (512 * 1024) + (768 * 1024)
        val payload = ByteArray(totalSize) { i -> ((i * 13 + 5) and 0xFF).toByte() }
        val client = testClient()
        val spy = SpyCallFactory(client)

        LocalRangeServer(payload, rejectRangesLargerThanBytes = 512L * 1024L).use { server ->
            val session = ChunkedStreamSession(callFactory = spy, retryDelaysMs = longArrayOf(1L, 1L))
            session.open(
                url = server.url,
                position = 0L,
                length = ChunkedStreamSession.LENGTH_UNSET,
                headers = mapOf(ChunkedAudioDataSource.HEADER_CONTENT_LENGTH_HINT to totalSize.toString())
            )
            val out = ByteArrayOutputStream(totalSize)
            val buf = ByteArray(64 * 1024)
            while (true) {
                val r = session.read(buf, 0, buf.size)
                if (r == -1) break
                out.write(buf, 0, r)
            }
            session.close()

            assertArrayEquals(payload, out.toByteArray())
            // Req 0: 512KB (206), Req 1: 768KB (403 -> downshift), Req 2: 512KB (206), Req 3: 256KB (206)
            assertEquals("bytes=0-524287", server.recordedRequests[0].rangeHeader)
            assertEquals("bytes=524288-${totalSize - 1}", server.recordedRequests[1].rangeHeader)
            assertEquals("bytes=524288-1048575", server.recordedRequests[2].rangeHeader)
            assertEquals("bytes=1048576-${totalSize - 1}", server.recordedRequests[3].rangeHeader)
        }
    }
}

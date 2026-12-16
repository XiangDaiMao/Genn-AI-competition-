package com.luma.local.data.download

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RangeDownloadClientTest {

    private data class TestResponse(val code: Int, val body: ByteArray, val headers: Map<String, String> = emptyMap())

    private val servers = mutableListOf<TestHttpServer>()
    private val files = mutableListOf<File>()

    private val payload = ByteArray(16) { ('a'.code + it).toByte() }

    @After fun tearDown() {
        servers.forEach { it.close() }
        files.forEach { runCatching { it.delete() } }
    }

    private fun serve(handler: (Int, String?) -> TestResponse): String {
        val server = TestHttpServer(handler)
        servers += server
        return server.url
    }

    private fun tempPart(bytes: ByteArray? = null): File {
        val file = File.createTempFile("range-test", ".part")
        files += file
        if (bytes != null) file.writeBytes(bytes)
        return file
    }

    @Test fun `HTTP 200 完整下载`() {
        val url = serve { _, _ -> TestResponse(200, payload) }
        val part = tempPart()
        assertEquals(payload.size.toLong(), RangeDownloadClient().download(url, part, payload.size.toLong()))
        assertArrayEquals(payload, part.readBytes())
    }

    @Test fun `HTTP 206 从本地偏移续传并校验 Content-Range`() {
        val requestedRanges = CopyOnWriteArrayList<String>()
        val url = serve { _, range ->
            requestedRanges += range.orEmpty()
            if (range == "bytes=4-") {
                TestResponse(
                    206,
                    payload.copyOfRange(4, payload.size),
                    mapOf("Content-Range" to "bytes 4-${payload.size - 1}/${payload.size}"),
                )
            } else {
                TestResponse(200, payload)
            }
        }
        val part = tempPart(payload.copyOfRange(0, 4))
        assertEquals(payload.size.toLong(), RangeDownloadClient().download(url, part, payload.size.toLong()))
        assertArrayEquals(payload, part.readBytes())
        assertTrue(requestedRanges.contains("bytes=4-"))
    }

    @Test fun `服务端忽略 Range 时丢弃残片从头覆盖`() {
        val url = serve { _, _ -> TestResponse(200, payload) }
        val part = tempPart(payload.copyOfRange(0, 4))
        assertEquals(payload.size.toLong(), RangeDownloadClient().download(url, part, payload.size.toLong()))
        assertArrayEquals(payload, part.readBytes())
    }

    @Test fun `HTTP 416 后重置残片重新请求完整文件`() {
        val ranges = CopyOnWriteArrayList<String>()
        val url = serve { _, range ->
            ranges += range.orEmpty()
            if (range != null) {
                TestResponse(416, ByteArray(0), mapOf("Content-Range" to "bytes */${payload.size}"))
            } else {
                TestResponse(200, payload)
            }
        }
        val part = tempPart(payload.copyOfRange(0, 6))
        assertEquals(payload.size.toLong(), RangeDownloadClient().download(url, part, payload.size.toLong()))
        assertArrayEquals(payload, part.readBytes())
        assertEquals(listOf("bytes=6-", ""), ranges)
    }

    @Test fun `HTTP 416 声明总长度不一致时拒绝覆盖`() {
        val url = serve { _, _ -> TestResponse(416, ByteArray(0), mapOf("Content-Range" to "bytes */99")) }
        val part = tempPart(payload.copyOfRange(0, 6))
        val error = runCatching {
            RangeDownloadClient().download(url, part, payload.size.toLong())
        }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("99"))
        assertEquals(payload.take(6).toByteArray().size, part.length().toInt())
    }

    @Test fun `206 起点不一致时重置并重新下载`() {
        val ranges = CopyOnWriteArrayList<String>()
        val url = serve { _, range ->
            ranges += range.orEmpty()
            if (range != null) {
                // 故意返回错误起点，客户端必须丢弃这部分而不是拼接。
                TestResponse(206, payload, mapOf("Content-Range" to "bytes 0-${payload.size - 1}/${payload.size}"))
            } else {
                TestResponse(200, payload)
            }
        }
        val part = tempPart(payload.copyOfRange(0, 5))
        assertEquals(payload.size.toLong(), RangeDownloadClient().download(url, part, payload.size.toLong()))
        assertArrayEquals(payload, part.readBytes())
        assertEquals(listOf("bytes=5-", ""), ranges)
    }

    @Test fun `本地已等于期望长度时不再发起 HTTP 请求`() {
        val requests = AtomicInteger()
        val url = serve { _, _ -> requests.incrementAndGet(); TestResponse(200, payload) }
        val part = tempPart(payload)
        assertEquals(payload.size.toLong(), RangeDownloadClient().download(url, part, payload.size.toLong()))
        assertEquals(0, requests.get())
    }

    @Test fun `Content-Range 解析覆盖 206 与 416`() {
        assertEquals(ContentRange(4L, 9L, 10L), ContentRangeParser.parse("bytes 4-9/10"))
        assertEquals(ContentRange(null, null, 10L), ContentRangeParser.parse("bytes */10"))
        assertNull(ContentRangeParser.parse("garbage"))
    }

    /** 极简 HTTP/1.1 服务端，只用于验证 Range 语义；每次响应后关闭连接。 */
    private class TestHttpServer(handler: (Int, String?) -> TestResponse) {
        private val server = ServerSocket(0, 8, java.net.InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${server.localPort}/model"
        private val count = AtomicInteger()
        @Volatile private var running = true
        private val worker = thread(isDaemon = true, name = "range-test-http") {
            while (running) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    socket.use { exchange(it, handler, count.incrementAndGet()) }
                }
            }
        }

        private fun exchange(socket: Socket, handler: (Int, String?) -> TestResponse, requestNo: Int) {
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.US_ASCII))
            val requestLine = reader.readLine() ?: return
            var range: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0 && line.substring(0, colon).trim().equals("Range", ignoreCase = true)) {
                    range = line.substring(colon + 1).trim()
                }
            }
            val response = handler(requestNo, range)
            val output: OutputStream = socket.getOutputStream()
            val reason = when (response.code) {
                200 -> "OK"
                206 -> "Partial Content"
                416 -> "Range Not Satisfiable"
                else -> "Error"
            }
            val headers = buildString {
                append("HTTP/1.1 ${response.code} $reason\r\n")
                append("Content-Length: ${response.body.size}\r\n")
                append("Connection: close\r\n")
                response.headers.forEach { (name, value) -> append("$name: $value\r\n") }
                append("\r\n")
            }
            output.write(headers.toByteArray(Charsets.US_ASCII))
            if (response.body.isNotEmpty()) output.write(response.body)
            output.flush()
        }

        fun close() {
            running = false
            runCatching { server.close() }
            worker.join(1000)
        }
    }

    @Test fun `redirect to public cleartext host is rejected before the second request`() {
        val url = serve { _, _ -> TestResponse(302, ByteArray(0), mapOf("Location" to "http://93.184.216.34/model.bin")) }
        val part = tempPart()
        val error = runCatching { RangeDownloadClient().download(url, part, payload.size.toLong()) }.exceptionOrNull()
        assertTrue("expected IOException, got $error", error is java.io.IOException)
        assertTrue(error?.message.orEmpty().contains("HTTPS"))
        assertTrue(part.length() == 0L)
    }
}

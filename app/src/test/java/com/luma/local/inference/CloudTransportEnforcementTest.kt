package com.luma.local.inference

import com.luma.local.domain.CloudProviderKind
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 传输护栏必须在**网络边界**生效：公网明文被拦在建立连接之前，
 * 3xx 不被跟随，因此凭据不会被转发到重定向目标。
 */
class CloudTransportEnforcementTest {

    private fun request(baseUrl: String) = CloudChatClient.Request(
        baseUrl = baseUrl,
        apiKey = "test-key-should-not-leak",
        model = "test-model",
        systemPrompt = "",
        history = emptyList(),
        userMessage = "ping",
        temperature = 0.2f,
        topP = 1f,
        maxTokens = 16,
        provider = CloudProviderKind.CUSTOM,
    )

    private fun failure(request: CloudChatClient.Request): Throwable = runBlocking {
        runCatching { CloudChatClient().streamEvents(request).collect() }.exceptionOrNull()
            ?: error("expected failure")
    }

    @Test
    fun `public plaintext endpoint is rejected before any socket is opened`() {
        var connected = false
        val client = CloudChatClient { url ->
            connected = true
            throw IOException("factory must not be used for ${url.host}")
        }
        val error = runBlocking {
            runCatching { client.streamEvents(request("http://api.example.com/v1")).collect() }
                .exceptionOrNull()
        }
        assertTrue(error is IOException)
        assertFalse("public HTTP must be blocked before connection", connected)
        assertTrue(error!!.message.orEmpty().contains("HTTPS", ignoreCase = true))
    }

    @Test
    fun `lan redirect is not followed so credentials stay on the first hop`() {
        val targetHit = AtomicBoolean(false)
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { target ->
            target.soTimeout = 1500
            val targetWorker = Thread {
                runCatching {
                    target.accept().use { targetHit.set(true) }
                }
            }.apply { isDaemon = true; start() }
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { origin ->
                val originWorker = respondRedirect(origin, "http://127.0.0.1:${target.localPort}/v1/chat/completions")
                try {
                    val error = failure(request("http://127.0.0.1:${origin.localPort}/v1"))
                    assertTrue(error is IOException)
                    assertTrue(
                        "redirect must be refused, got: ${error.message}",
                        error.message.orEmpty().contains("Redirect", ignoreCase = true),
                    )
                } finally {
                    originWorker.join(2000)
                    targetWorker.join(2000)
                }
            }
        }
        assertFalse("credentials must not reach the redirect target", targetHit.get())
    }

    @Test
    fun `service error responses never surface the api key`() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val worker = respond(
                server,
                status = "401 Unauthorized",
                body = "{\"error\":{\"message\":\"invalid key test-key-should-not-leak\"}}",
            )
            try {
                val error = failure(request("http://127.0.0.1:${server.localPort}/v1"))
                assertTrue(error is IOException)
                assertFalse(
                    "API key must never appear in surfaced errors: ${error.message}",
                    error.message.orEmpty().contains("test-key-should-not-leak"),
                )
                // 服务端回显的密钥绝不能出现在面向用户的错误文本中。
                assertTrue(error.message.orEmpty().isNotBlank())
            } finally {
                worker.join(2000)
            }
        }
    }

    private fun respondRedirect(server: ServerSocket, location: String): Thread =
        respond(server, "302 Found", "redirect", extraHeaders = "Location: $location\r\n")

    /** Minimal loopback server: read request head + body, then answer with fixed status/body. */
    private fun respond(
        server: ServerSocket,
        status: String,
        body: String,
        extraHeaders: String = "",
    ): Thread {
        val worker = Thread {
            runCatching {
                server.accept().use { conn ->
                    conn.soTimeout = 5000
                    val input = conn.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) {
                        val b = input.read()
                        if (b < 0) break
                        head.append(b.toChar())
                    }
                    val length = Regex("(?i)Content-Length: *([0-9]+)").find(head)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    repeat(length) { if (input.read() < 0) return@repeat }
                    val payload = body.toByteArray()
                    conn.getOutputStream().write(
                        ("HTTP/1.1 $status\r\n" +
                            extraHeaders +
                            "Content-Length: ${payload.size}\r\n" +
                            "Connection: close\r\n\r\n").toByteArray() + payload,
                    )
                    conn.getOutputStream().flush()
                }
            }
        }.apply { isDaemon = true; start() }
        return worker
    }
}

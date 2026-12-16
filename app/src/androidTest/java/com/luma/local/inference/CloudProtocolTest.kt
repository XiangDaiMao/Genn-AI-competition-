package com.luma.local.inference

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.luma.local.domain.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.*
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** All requests use loopback fixtures or injected connections, never a paid provider. */
@RunWith(AndroidJUnit4::class)
class CloudProtocolTest {
    internal class Server(private val status: Int, private val body: String, private val holdOpen: Boolean = false) : AutoCloseable {
        private val socket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val base = "http://127.0.0.1:${socket.localPort}/v1"
        val request = AtomicReference<String>()
        val headers = AtomicReference<String>()
        val error = AtomicReference<Throwable>()
        val peerClosed = CountDownLatch(1)
        private val worker = Thread {
            try {
                socket.accept().use { conn ->
                    conn.soTimeout = 5000
                    val input = conn.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) {
                        val b = input.read()
                        check(b >= 0)
                        head.append(b.toChar())
                    }
                    headers.set(head.toString())
                    val length = Regex("(?i)Content-Length: *([0-9]+)").find(head)!!.groupValues[1].toInt()
                    val bytes = ByteArray(length)
                    var read = 0
                    while (read < length) {
                        val n = input.read(bytes, read, length - read)
                        check(n > 0)
                        read += n
                    }
                    request.set(bytes.toString(Charsets.UTF_8))
                    val payload = body.toByteArray(Charsets.UTF_8)
                    val lengthHeader = if (holdOpen) "" else "Content-Length: ${payload.size}\r\n"
                    val response = "HTTP/1.1 $status Test\r\nContent-Type: text/event-stream; charset=utf-8\r\n${lengthHeader}Connection: close\r\n\r\n"
                    conn.getOutputStream().apply { write(response.toByteArray()); write(payload); flush() }
                    if (holdOpen) {
                        try {
                            assertEquals(-1, input.read())
                        } catch (_: SocketException) {
                            // A TCP reset also confirms that cancellation closed the connection.
                        }
                        peerClosed.countDown()
                    }
                }
            } catch (t: Throwable) { error.set(t) }
        }.apply { isDaemon = true; start() }
        fun header(name: String): String? = headers.get().lineSequence()
            .firstOrNull { it.startsWith("$name:", ignoreCase = true) }?.substringAfter(':')?.trim()
        override fun close() {
            socket.close()
            worker.join(6000)
            assertFalse("Fixture thread must exit", worker.isAlive)
            error.get()?.let { throw AssertionError("Loopback fixture failed", it) }
        }
    }

    private val openAiAnswer = "data: {\"choices\":[{\"delta\":{\"content\":\"Hello\"}}]}\n\ndata: [DONE]\n\n"
    private val anthropicAnswer = "event: ping\ndata: {\"type\":\"ping\"}\n\n" +
        "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"Hello\"}}\n\n" +
        "event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n"

    private fun request(base: String) = CloudChatClient.Request(base, "test-key", "cloud-test",
        PromptComposer.buildForCloud(LumaSettings.DEFAULT_SYSTEM_PROMPT, null, null),
        listOf(SeedMessage(true, "以前的问题"), SeedMessage(false, "以前的回复")), "最新的问题",
        temperature = 0.5f, topP = 0.9f, maxTokens = 64, thinking = false)

    private suspend fun expectFailure(request: CloudChatClient.Request, marker: String, client: CloudChatClient = CloudChatClient()) {
        try { client.stream(request).toList(); fail("Request must fail") }
        catch (e: IOException) { assertTrue(e.message.orEmpty(), e.message.orEmpty().contains(marker)) }
    }

    @Test fun cloudKeepsCorrectModelLanguageAndConversationOrder() = runBlocking {
        val body = "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"，云端\"}}]}\n\ndata: [DONE]\n\n"
        Server(200, body).use { server ->
            assertEquals(listOf("你好", "，云端"), CloudChatClient().stream(request(server.base)).toList())
            val sent = JSONObject(server.request.get())
            assertEquals("cloud-test", sent.getString("model"))
            assertEquals("disabled", sent.getJSONObject("thinking").getString("type"))
            assertEquals(0.5, sent.getDouble("temperature"), 0.0001)
            assertEquals(0.9, sent.getDouble("top_p"), 0.0001)
            assertEquals(64, sent.getInt("max_tokens"))
            assertTrue(sent.getBoolean("stream"))
            val messages = sent.getJSONArray("messages")
            assertEquals(4, messages.length())
            assertEquals("system", messages.getJSONObject(0).getString("role"))
            assertFalse(messages.getJSONObject(0).getString("content").contains("fully offline"))
            assertEquals("以前的问题", messages.getJSONObject(1).getString("content"))
            assertEquals("assistant", messages.getJSONObject(2).getString("role"))
            assertEquals("最新的问题", messages.getJSONObject(3).getString("content"))
            assertTrue(server.headers.get().startsWith("POST /v1/chat/completions "))
            assertEquals("Bearer test-key", server.header("Authorization"))
            assertEquals("text/event-stream", server.header("Accept"))
            assertNull(server.header("anthropic-version"))
        }
    }

    @Test fun nativeMessagesHasTopLevelSystemLatestVersionAndNoSamplingParameters() = runBlocking {
        Server(200, anthropicAnswer).use { server ->
            val r = request(server.base).copy(provider = CloudProviderKind.ANTHROPIC, model = "claude-haiku-5-5",
                systemPrompt = "System \"quote\"\nline\u0001", thinking = true)
            assertEquals(listOf("Hello"), CloudChatClient().stream(r).toList())
            val sent = JSONObject(server.request.get())
            assertEquals(r.systemPrompt, sent.getString("system"))
            assertEquals(r.model, sent.getString("model"))
            assertEquals(64, sent.getInt("max_tokens"))
            assertTrue(sent.getBoolean("stream"))
            listOf("temperature", "top_p", "top_k", "thinking", "max_completion_tokens").forEach { assertFalse(sent.has(it)) }
            val messages = sent.getJSONArray("messages")
            assertEquals(3, messages.length())
            assertEquals("user", messages.getJSONObject(0).getString("role"))
            assertEquals("以前的问题", messages.getJSONObject(0).getString("content"))
            assertEquals("assistant", messages.getJSONObject(1).getString("role"))
            assertEquals("最新的问题", messages.getJSONObject(2).getString("content"))
            assertTrue(server.headers.get().startsWith("POST /v1/messages "))
            assertEquals("Bearer test-key", server.header("Authorization"))
            assertEquals("2026-10-21", server.header("anthropic-version"))
        }
    }

    @Test fun imagesUseProtocolSpecificBase64AndMagicRatherThanFileExtension() = runBlocking {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        check(cache.isDirectory)
        val image = File.createTempFile("cloud-protocol-", ".jpg", cache)
        val bytes = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+j1ioAAAAASUVORK5CYII=")
        try {
            image.writeBytes(bytes)
            listOf(CloudProviderKind.CUSTOM, CloudProviderKind.ANTHROPIC).forEach { kind ->
                Server(200, if (kind == CloudProviderKind.ANTHROPIC) anthropicAnswer else openAiAnswer).use { server ->
                    val r = request(server.base).copy(provider = kind, userImages = listOf(image.absolutePath, image.absolutePath))
                    CloudChatClient().stream(r).toList()
                    val messages = JSONObject(server.request.get()).getJSONArray("messages")
                    val content = messages.getJSONObject(messages.length() - 1).getJSONArray("content")
                    assertEquals(3, content.length())
                    assertEquals("text", content.getJSONObject(0).getString("type"))
                    assertEquals(r.userMessage, content.getJSONObject(0).getString("text"))
                    for (i in 1..2) {
                        val block = content.getJSONObject(i)
                        if (kind == CloudProviderKind.ANTHROPIC) {
                            assertEquals("image", block.getString("type"))
                            val source = block.getJSONObject("source")
                            assertEquals("base64", source.getString("type"))
                            assertEquals("image/png", source.getString("media_type"))
                            assertArrayEquals(bytes, Base64.getDecoder().decode(source.getString("data")))
                            assertFalse(block.has("image_url"))
                        } else {
                            assertEquals("image_url", block.getString("type"))
                            val url = block.getJSONObject("image_url").getString("url")
                            assertTrue(url.startsWith("data:image/png;base64,"))
                            assertArrayEquals(bytes, Base64.getDecoder().decode(url.substringAfter(',')))
                        }
                    }
                }
            }
            Server(200, anthropicAnswer).use { server ->
                CloudChatClient().stream(request(server.base).copy(provider = CloudProviderKind.ANTHROPIC,
                    userImages = listOf(image.absolutePath), userMessage = "")).toList()
                val messages = JSONObject(server.request.get()).getJSONArray("messages")
                assertEquals(1, messages.getJSONObject(messages.length() - 1).getJSONArray("content").length())
            }
        } finally { image.delete() }
    }

    @Test fun deepSeekExplicitlyEnablesOrDisablesBothCurrentModels() = runBlocking {
        listOf("deepseek-flash", "deepseek-v4-pro").forEach { model ->
            listOf(true, false, null).forEach { thinking ->
                Server(200, openAiAnswer).use { server ->
                    CloudChatClient().stream(request(server.base).copy(provider = CloudProviderKind.DEEPSEEK, model = model, thinking = thinking)).toList()
                    val sent = JSONObject(server.request.get())
                    assertEquals(model, sent.getString("model"))
                    assertEquals(if (thinking == true) "enabled" else "disabled", sent.getJSONObject("thinking").getString("type"))
                }
            }
        }
    }

    @Test fun openAiDefaultUsesModernTokenBudgetWithoutUnsupportedSamplingOrThinking() = runBlocking {
        listOf(true, false, null).forEach { thinking ->
            Server(200, openAiAnswer).use { server ->
                CloudChatClient().stream(request(server.base).copy(provider = CloudProviderKind.OPENAI,
                    model = CloudProviderKind.OPENAI.defaultModel, thinking = thinking)).toList()
                val sent = JSONObject(server.request.get())
                assertEquals("gpt-6-luna", sent.getString("model"))
                assertEquals(64, sent.getInt("max_completion_tokens"))
                assertEquals("none", sent.getString("reasoning_effort"))
                listOf("max_tokens", "temperature", "top_p", "top_k", "thinking").forEach { assertFalse(sent.has(it)) }
            }
        }
    }

    @Test fun ordinaryDoubaoUsesVerifiedApiModelAndExplicitThinking() = runBlocking {
        listOf(true, false).forEach { thinking ->
            Server(200, openAiAnswer).use { server ->
                val config = CloudSettings(provider = CloudProviderKind.DOUBAO, apiKey = "test-key")
                CloudChatClient().stream(request(server.base).copy(provider = config.provider,
                    model = config.effectiveModel, thinking = thinking)).toList()
                val sent = JSONObject(server.request.get())
                assertEquals("doubao-seed-2-1-pro-260915", sent.getString("model"))
                assertEquals(if (thinking) "enabled" else "disabled", sent.getJSONObject("thinking").getString("type"))
                assertTrue(server.headers.get().startsWith("POST /v1/chat/completions "))
            }
        }
    }

    @Test fun customKeepsArbitraryModelAndMayBeUnauthenticated() = runBlocking {
        Server(200, openAiAnswer).use { server ->
            CloudChatClient().stream(request(server.base).copy(apiKey = "", model = "arbitrary/model:tag", thinking = null)).toList()
            val sent = JSONObject(server.request.get())
            assertEquals("arbitrary/model:tag", sent.getString("model"))
            assertTrue(sent.has("max_tokens"))
            assertTrue(sent.has("temperature"))
            assertNull(server.header("Authorization"))
        }
    }

    @Test fun sseHandlesCommentsMultilineDataUnicodeAndNullContentWithoutLeakingReasoning() = runBlocking {
        val body = ": keepalive\r\ndata: {\"choices\":[\r\ndata: {\"delta\":{\"content\":null,\"reasoning_content\":\"hidden\"}}]}\r\n\r\n" +
            "data: {\"choices\":[{\"delta\":{\"content\":\"A\\n\\\"\\u4f60\\ud83d\\ude00\",\"reasoning_content\":\"hidden\"}}]}\n\ndata: [DONE]\n\n"
        Server(200, body).use { server ->
            assertEquals(listOf("A\n\"你\uD83D\uDE00"), CloudChatClient().stream(request(server.base)).toList())
        }
    }

    @Test fun nativeMessagesIgnoresPingThinkingAndUnknownEventsAndEndsAtMessageStop() = runBlocking {
        val body = "event: future_event\ndata: {\"type\":\"future_event\"}\n\n" +
            "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"hidden\",\"text\":\"not text\"}}\n\n" +
            anthropicAnswer + "event: error\ndata: {\"type\":\"error\",\"error\":{\"message\":\"after stop\"}}\n\n"
        Server(200, body).use { server ->
            assertEquals(listOf("Hello"), CloudChatClient().stream(request(server.base).copy(provider = CloudProviderKind.ANTHROPIC)).toList())
        }
    }

    @Test fun streamErrorsAfterPartialTextAreNotSuccessfulCompletion() = runBlocking {
        listOf(CloudProviderKind.CUSTOM, CloudProviderKind.ANTHROPIC).forEach { kind ->
            val partial = if (kind == CloudProviderKind.ANTHROPIC) anthropicAnswer.substringBefore("event: message_stop")
                else openAiAnswer.substringBefore("data: [DONE]")
            val body = partial + "event: error\ndata: {\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"overloaded\"}}\n\n"
            Server(200, body).use { server ->
                val chunks = mutableListOf<String>()
                try {
                    CloudChatClient().stream(request(server.base).copy(provider = kind)).collect { chunks.add(it) }
                    fail("SSE error must fail even after an answer chunk")
                } catch (e: IOException) { assertTrue(e.message.orEmpty().contains("overloaded")) }
                assertEquals(listOf("Hello"), chunks)
            }
        }
    }

    @Test fun prematureEofAndMalformedJsonAreExplicitFailures() = runBlocking {
        listOf(CloudProviderKind.CUSTOM, CloudProviderKind.ANTHROPIC).forEach { kind ->
            val partial = if (kind == CloudProviderKind.ANTHROPIC) anthropicAnswer.substringBefore("event: message_stop")
                else openAiAnswer.substringBefore("data: [DONE]")
            Server(200, partial).use { server ->
                expectFailure(request(server.base).copy(provider = kind), "completion event")
            }
            Server(200, "data: {not-json}\n\n").use { server ->
                expectFailure(request(server.base).copy(provider = kind), "Malformed SSE")
            }
        }
    }

    @Test fun messagesDoesNotAcceptOpenAiDoneMarker() = runBlocking {
        Server(200, openAiAnswer).use { server ->
            expectFailure(request(server.base).copy(provider = CloudProviderKind.ANTHROPIC), "Unexpected Messages")
        }
    }

    @Test fun emptySuccessfulStreamDoesNotMasqueradeAsAnAnswer() = runBlocking {
        listOf(CloudProviderKind.CUSTOM, CloudProviderKind.ANTHROPIC).forEach { kind ->
            val body = if (kind == CloudProviderKind.ANTHROPIC) "event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n" else "data: [DONE]\n\n"
            Server(200, body).use { server -> expectFailure(request(server.base).copy(provider = kind), "没有返回可显示的文本") }
        }
    }

    @Test fun httpErrorsPropagateAndEchoedTestCredentialsAreRedacted() = runBlocking {
        listOf(401, 403, 404, 429, 500, 529).forEach { code ->
            Server(code, "{\"error\":{\"message\":\"rejected test-key\"}}").use { server ->
                try { CloudChatClient().stream(request(server.base).copy(provider = CloudProviderKind.ANTHROPIC)).toList(); fail("HTTP error must fail") }
                catch (e: IOException) {
                    assertTrue(e.message.orEmpty().startsWith("云端请求失败："))
                    assertFalse(e.message.orEmpty().contains("test-key"))
                    assertNull(e.cause)
                }
            }
        }
        Server(200, "event: error\ndata: {\"error\":{\"message\":\"rejected test-key\"}}\n\n").use { server ->
            expectFailure(request(server.base), "[redacted]")
        }
    }

    @Test fun planPresetsUseTheSameCompatibleProtocolWithoutMixingCredentials() = runBlocking {
        listOf(CloudProviderKind.ARK_AGENT_PLAN, CloudProviderKind.ARK_CODING_PLAN).forEach { kind ->
            Server(200, openAiAnswer).use { server ->
                val key = "synthetic-${kind.id}-key"
                val r = request(server.base).copy(provider = kind, apiKey = key, model = kind.defaultModel)
                assertEquals(listOf("Hello"), CloudChatClient().stream(r).toList())
                assertEquals("Bearer $key", server.header("Authorization"))
                assertTrue(server.headers.get().startsWith("POST /v1/chat/completions "))
                assertEquals(kind.defaultModel, JSONObject(server.request.get()).getString("model"))
                assertNull(server.header("anthropic-version"))
            }
        }
    }

    private class BlockingConnection(private val stage: String) : HttpURLConnection(URL("http://fixture.test/v1")) {
        val blocked = CountDownLatch(1)
        val disconnected = CountDownLatch(1)
        private fun block(): Nothing {
            blocked.countDown()
            check(disconnected.await(5, TimeUnit.SECONDS)) { "Disconnect must release blocking I/O" }
            throw IOException("Disconnected")
        }
        override fun connect() {}
        override fun usingProxy() = false
        override fun disconnect() { disconnected.countDown() }
        override fun getOutputStream(): OutputStream = if (stage == "write") object : OutputStream() {
            override fun write(b: Int) { block() }
            override fun write(b: ByteArray, off: Int, len: Int) { block() }
        } else ByteArrayOutputStream()
        override fun getResponseCode(): Int = if (stage == "headers") block() else 200
        override fun getInputStream(): InputStream = object : InputStream() {
            override fun read(): Int = block()
            override fun read(b: ByteArray, off: Int, len: Int): Int = block()
        }
    }

    @Test fun cancellationDisconnectsBlockedUploadHeadersAndSseReadAndPreservesCancellation() = runBlocking {
        listOf("write", "headers", "read").forEach { stage ->
            val connection = BlockingConnection(stage)
            val cancelled = CompletableDeferred<Boolean>()
            val client = CloudChatClient { connection }
            val job = launch(Dispatchers.Default) {
                try { client.stream(request("http://fixture.test/v1")).toList(); cancelled.complete(false) }
                catch (_: CancellationException) { cancelled.complete(true) }
                catch (_: IOException) { cancelled.complete(false) }
            }
            try {
                val started = withContext(Dispatchers.IO) { connection.blocked.await(3, TimeUnit.SECONDS) }
                assertTrue("I/O must start: $stage", started)
                withTimeout(3000) { job.cancelAndJoin() }
                assertEquals(0L, connection.disconnected.count)
                assertTrue("Cancellation must not become an IOException", cancelled.await())
            } finally { connection.disconnect(); job.cancelAndJoin() }
        }
    }

    @Test fun cancellationClosesRealLoopbackSseSocketBeforeReadTimeout() = runBlocking {
        val partial = openAiAnswer.substringBefore("data: [DONE]")
        Server(200, partial, holdOpen = true).use { server ->
            val firstChunk = CompletableDeferred<String>()
            val job = launch(Dispatchers.Default) {
                CloudChatClient().stream(request(server.base)).collect { firstChunk.complete(it) }
            }
            try {
                assertEquals("Hello", withTimeout(3000) { firstChunk.await() })
                withTimeout(3000) { job.cancelAndJoin() }
                assertTrue(withContext(Dispatchers.IO) { server.peerClosed.await(3, TimeUnit.SECONDS) })
            } finally { job.cancelAndJoin() }
        }
    }

    @Test fun redirectIsRefusedWithoutForwardingTheKey() = runBlocking {
        val connection = object : HttpURLConnection(URL("http://fixture.test/v1")) {
            override fun connect() {}
            override fun usingProxy() = false
            override fun disconnect() {}
            override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
            override fun getResponseCode() = 307
            override fun getErrorStream(): InputStream? = null
        }
        expectFailure(request("http://fixture.test/v1"), "Redirect refused", CloudChatClient { connection })
        assertFalse(connection.instanceFollowRedirects)
    }
}

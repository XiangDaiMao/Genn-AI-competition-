package com.luma.local.inference

import com.luma.local.domain.CloudProviderKind
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/** 云端工具调用：请求体里的 tools / 工具记录，以及流式 tool_calls 分片的拼接。 */
class CloudToolCallingTest {

    /** 记录发出的请求体并返回预设 SSE 响应的假连接。 */
    private class FakeConnection(private val response: String) : HttpURLConnection(URL("https://api.example.com/v1/chat/completions")) {
        val sent = ByteArrayOutputStream()
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy(): Boolean = false
        override fun getOutputStream(): OutputStream = sent
        override fun getResponseCode(): Int = 200
        override fun getInputStream(): InputStream = ByteArrayInputStream(response.toByteArray(Charsets.UTF_8))
    }

    private fun request(tools: List<ToolSpec> = emptyList(), transcript: List<ToolTranscript> = emptyList()) = CloudChatClient.Request(
        baseUrl = "https://api.example.com/v1",
        apiKey = "test-key",
        model = "test-model",
        systemPrompt = "sys",
        history = listOf(SeedMessage(fromUser = true, text = "你好")),
        userMessage = "2^10 是多少",
        temperature = 0.3f,
        topP = 1f,
        maxTokens = 64,
        provider = CloudProviderKind.CUSTOM,
        tools = tools,
        toolTranscript = transcript,
    )

    private fun run(connection: FakeConnection, request: CloudChatClient.Request): List<CloudChatClient.StreamEvent> = runBlocking {
        CloudChatClient { connection }.streamEvents(request).toList()
    }

    @Test
    fun `plain chat request carries no tools field`() {
        val conn = FakeConnection("data: {\"choices\":[{\"delta\":{\"content\":\"hi\"}}]}\n\ndata: [DONE]\n\n")
        val events = run(conn, request())
        assertEquals(listOf<CloudChatClient.StreamEvent>(CloudChatClient.StreamEvent.Text("hi")), events)
        val body = JSONObject(conn.sent.toString("UTF-8"))
        assertFalse(body.has("tools"))
        assertFalse(body.has("tool_choice"))
        assertTrue(body.getBoolean("stream"))
    }

    @Test
    fun `fragmented tool calls are reassembled in order`() {
        val sse = buildString {
            append("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"type\":\"function\",\"function\":{\"name\":\"calculator\",\"arguments\":\"\"}}]}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"{\\\"expression\\\":\"}}]}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":1,\"id\":\"call_2\",\"function\":{\"name\":\"current_time\",\"arguments\":\"{}\"}}]}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"\\\"2^10\\\"}\"}}]}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"我来算一下\"},\"finish_reason\":\"tool_calls\"}]}\n\n")
            append("data: [DONE]\n\n")
        }
        val events = run(FakeConnection(sse), request(tools = listOf(ToolSpec("calculator", "math", """{"type":"object","properties":{}}"""))))
        assertEquals(CloudChatClient.StreamEvent.Text("我来算一下"), events[0])
        val calls = events.filterIsInstance<CloudChatClient.StreamEvent.ToolCall>()
        assertEquals(listOf("call_1", "call_2"), calls.map { it.id })
        assertEquals("calculator", calls[0].name)
        assertEquals("""{"expression":"2^10"}""", calls[0].argumentsJson)
        assertEquals("current_time", calls[1].name)
    }

    @Test
    fun `tool call rounds are accepted even without visible text`() {
        val sse = "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c\",\"function\":{\"name\":\"calculator\",\"arguments\":\"{}\"}}]}}]}\n\n" +
            "data: [DONE]\n\n"
        val events = run(FakeConnection(sse), request(tools = listOf(ToolSpec("calculator", "math", """{"type":"object","properties":{}}"""))))
        assertEquals(1, events.size)
        assertTrue(events[0] is CloudChatClient.StreamEvent.ToolCall)
    }

    @Test
    fun `request body contains tool definitions and the transcript in order`() {
        val conn = FakeConnection("data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\ndata: [DONE]\n\n")
        run(
            conn,
            request(
                tools = listOf(ToolSpec("calculator", "math \"quoted\"", """{"type":"object","properties":{"expression":{"type":"string"}},"required":["expression"]}""")),
                transcript = listOf(
                    ToolTranscript.AssistantCalls(listOf(ToolCallSpec("call_1", "calculator", """{"expression":"1+1"}"""))),
                    ToolTranscript.ToolResult("call_1", "calculator", "2\n第二行 \"引号\""),
                ),
            ),
        )
        val body = JSONObject(conn.sent.toString("UTF-8"))
        assertEquals("auto", body.getString("tool_choice"))
        val tool = body.getJSONArray("tools").getJSONObject(0)
        assertEquals("function", tool.getString("type"))
        assertEquals("calculator", tool.getJSONObject("function").getString("name"))
        assertEquals("math \"quoted\"", tool.getJSONObject("function").getString("description"))
        assertEquals("object", tool.getJSONObject("function").getJSONObject("parameters").getString("type"))
        val messages = body.getJSONArray("messages")
        val roles = (0 until messages.length()).map { messages.getJSONObject(it).getString("role") }
        assertEquals(listOf("system", "user", "assistant", "tool", "user"), roles)
        val assistant = messages.getJSONObject(2)
        assertTrue(assistant.isNull("content"))
        val call = assistant.getJSONArray("tool_calls").getJSONObject(0)
        assertEquals("call_1", call.getString("id"))
        assertEquals("calculator", call.getJSONObject("function").getString("name"))
        assertEquals("1+1", call.getJSONObject("function").getJSONObject("arguments").getString("expression"))
        val toolMessage = messages.getJSONObject(3)
        assertEquals("call_1", toolMessage.getString("tool_call_id"))
        assertEquals("2\n第二行 \"引号\"", toolMessage.getString("content"))
    }
}

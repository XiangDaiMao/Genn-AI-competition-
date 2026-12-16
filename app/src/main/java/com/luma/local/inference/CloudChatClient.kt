package com.luma.local.inference

import com.luma.local.domain.CloudProviderKind
import com.luma.local.domain.CloudSettings
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job
import org.json.JSONObject

/** 工具定义（OpenAI 兼容 function calling）。 */
data class ToolSpec(val name: String, val description: String, val parametersJsonSchema: String)

/** 模型发起的一次工具调用。 */
data class ToolCallSpec(val id: String, val name: String, val argumentsJson: String)

/** 多轮工具调用的中间记录；顺序为「助手发起调用 → 工具返回结果」交替。 */
sealed interface ToolTranscript {
    data class AssistantCalls(val calls: List<ToolCallSpec>) : ToolTranscript
    data class ToolResult(val callId: String, val name: String, val content: String) : ToolTranscript
}

/** 流式分片累积用：同一个 index 的 id / name / arguments 拼成一次完整调用。 */
private class ToolCallSlot(var index: Int = 0) {
    var id: String = ""
    val name = StringBuilder()
    val arguments = StringBuilder()
}

/** Chat Completions and native Anthropic Messages, with cancellation-safe SSE. */
class CloudChatClient internal constructor(
    private val connectionFactory: (URL) -> HttpURLConnection,
) {
    constructor() : this({ it.openConnection() as HttpURLConnection })

    data class Request(
        val baseUrl: String,
        val apiKey: String,
        val model: String,
        val systemPrompt: String,
        val history: List<SeedMessage>,
        val userMessage: String,
        val userImages: List<String> = emptyList(),
        val temperature: Float,
        val topP: Float,
        val maxTokens: Int,
        val thinking: Boolean? = null,
        val provider: CloudProviderKind = CloudProviderKind.CUSTOM,
        /** 智能体工具定义（OpenAI 兼容 function calling）；为空即普通对话，请求体不出现 tools 字段。 */
        val tools: List<ToolSpec> = emptyList(),
        /** 多轮工具调用的中间记录，按顺序插在历史之后、本轮用户消息之前。 */
        val toolTranscript: List<ToolTranscript> = emptyList(),
    )

    sealed interface StreamEvent {
        data class Text(val delta: String) : StreamEvent
        data class Thinking(val delta: String, val providerLabel: String) : StreamEvent
        /** 模型发起的工具调用（仅当请求携带 tools 时出现；在流结束后按调用顺序逐个发出）。 */
        data class ToolCall(val id: String, val name: String, val argumentsJson: String) : StreamEvent
    }

    @OptIn(InternalCoroutinesApi::class)
    fun stream(request: Request): Flow<String> = flow {
        streamEvents(request).collect { event ->
            if (event is StreamEvent.Text) emit(event.delta)
        }
    }

    @OptIn(InternalCoroutinesApi::class)
    fun streamEvents(request: Request): Flow<StreamEvent> = flow {
        coroutineContext.ensureActive()
        val config = CloudSettings(
            provider = request.provider, baseUrl = request.baseUrl,
            model = request.model, apiKey = request.apiKey,
        )
        config.configurationIssue?.let { throw IOException("云端请求失败：$it") }
        val r = request.copy(baseUrl = config.effectiveBaseUrl.trim(), model = config.effectiveModel)
        // Re-check at the network boundary: UI validation alone must never authorize plaintext public requests.
        com.luma.local.domain.CloudTransportPolicy.issue(r.baseUrl)?.let {
            throw IOException("Cloud request blocked: " + it)
        }
        // 字面检查之外再做一次 DNS 解析校验，防止局域网域名被解析到公网。
        com.luma.local.domain.CloudTransportPolicy.resolvedCleartextIssue(r.baseUrl)?.let {
            throw IOException("Cloud request blocked: " + it)
        }
        val nativeMessages = r.provider == CloudProviderKind.ANTHROPIC
        val body = buildRequestBody(r).toByteArray(Charsets.UTF_8)
        val endpoint = r.baseUrl.trimEnd('/') + if (nativeMessages) "/messages" else "/chat/completions"
        val conn = try {
            connectionFactory(URL(endpoint))
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            coroutineContext.ensureActive()
            throw IOException("云端请求失败：" + friendlyConnectError(t))
        }
        // Completion-only handlers run too late: blocking reads must be released when cancellation starts.
        val cancellation = coroutineContext.job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
            if (cause != null) runCatching { conn.disconnect() }
        }
        try {
            coroutineContext.ensureActive()
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 120_000
            conn.instanceFollowRedirects = false
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "text/event-stream")
            if (r.apiKey.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer ${r.apiKey}")
            if (nativeMessages) conn.setRequestProperty("anthropic-version", "2026-10-21")
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
            coroutineContext.ensureActive()
            val code = conn.responseCode
            if (code !in 200..299) {
                val errorBody = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                    val chars = CharArray(4096)
                    val n = reader.read(chars)
                    if (n > 0) String(chars, 0, n) else ""
                }.orEmpty()
                throw IOException("云端请求失败：" + redactKey(friendlyHttpError(code, errorBody), r.apiKey))
            }

            var receivedText = false
            var terminated = false
            var eventName = ""
            val toolCallSlots = HashMap<Int, ToolCallSlot>()
            val data = StringBuilder()
            suspend fun dispatchEvent() {
                val payload = data.toString().trim()
                data.setLength(0)
                val namedType = eventName
                eventName = ""
                if (payload.isEmpty()) {
                    if (namedType == "error") throw IOException("云端请求失败：SSE error event")
                    return
                }
                if (payload == "[DONE]") {
                    if (nativeMessages) throw IOException("云端请求失败：Unexpected Messages completion marker")
                    terminated = true
                    return
                }
                val json = try {
                    JSONObject(payload)
                } catch (_: org.json.JSONException) {
                    throw IOException("云端请求失败：Malformed SSE JSON")
                }
                val type = json.optString("type", namedType)
                if (namedType == "error" || type == "error" || (json.has("error") && !json.isNull("error"))) {
                    val error = json.optJSONObject("error")
                    val detail = error?.optString("message")?.takeIf { it.isNotBlank() }
                        ?: error?.optString("type")?.takeIf { it.isNotBlank() } ?: "SSE stream error"
                    throw IOException("云端请求失败：" + redactKey(detail, r.apiKey).take(180))
                }
                if (nativeMessages) {
                    when (type) {
                        "message_stop" -> terminated = true
                        "content_block_delta" -> json.optJSONObject("delta")?.let { delta ->
                            when (delta.optString("type")) {
                                "text_delta" -> (delta.opt("text") as? String)?.takeIf { it.isNotEmpty() }?.let {
                                    receivedText = true
                                    emit(StreamEvent.Text(it))
                                }
                                "thinking_delta" -> (delta.opt("thinking") as? String)?.takeIf { it.isNotEmpty() }?.let {
                                    emit(StreamEvent.Thinking(it, com.luma.local.util.AppLanguage.tr("Claude 思考摘要", "Claude thinking")))
                                }
                            }
                        }
                    }
                } else {
                    val delta = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")
                    val reasoning = (delta?.opt("reasoning_content") as? String)
                        ?: (delta?.opt("reasoning") as? String)
                    if (!reasoning.isNullOrEmpty()) {
                        val label = if (r.provider == CloudProviderKind.DEEPSEEK) {
                            com.luma.local.util.AppLanguage.tr("DeepSeek 思考过程", "DeepSeek thinking")
                        } else {
                            com.luma.local.util.AppLanguage.tr("模型思考过程", "Model thinking")
                        }
                        emit(StreamEvent.Thinking(reasoning, label))
                    }
                    val chunk = delta?.opt("content") as? String
                    if (!chunk.isNullOrEmpty()) {
                        receivedText = true
                        emit(StreamEvent.Text(chunk))
                    }
                    // OpenAI 兼容 function calling：tool_calls 按 index 分片下发，id / name 只在首片出现，arguments 逐片拼接。
                    if (r.tools.isNotEmpty() && !nativeMessages) {
                        delta?.optJSONArray("tool_calls")?.let { fragments ->
                            for (i in 0 until fragments.length()) {
                                val fragment = fragments.optJSONObject(i) ?: continue
                                val slot = fragment.optInt("index", i).let { idx -> toolCallSlots.getOrPut(idx) { ToolCallSlot(idx) } }
                                fragment.optString("id").takeIf { it.isNotBlank() && it != "null" }?.let { slot.id = it }
                                fragment.optJSONObject("function")?.let { fn ->
                                    fn.optString("name").takeIf { it.isNotBlank() && it != "null" }?.let { slot.name.append(it) }
                                    fn.optString("arguments").takeIf { it.isNotBlank() && it != "null" }?.let { slot.arguments.append(it) }
                                }
                            }
                        }
                    }
                }
            }
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (!terminated) {
                    coroutineContext.ensureActive()
                    val line = reader.readLine()
                    if (line == null) {
                        dispatchEvent()
                        break
                    }
                    when {
                        line.isEmpty() -> dispatchEvent()
                        line.startsWith("event:") -> eventName = line.removePrefix("event:").trim()
                        line.startsWith("data:") -> {
                            if (data.isNotEmpty()) data.append('\n')
                            data.append(line.removePrefix("data:").removePrefix(" "))
                        }
                    }
                }
            }
            coroutineContext.ensureActive()
            if (!terminated) throw IOException("云端请求失败：Stream ended before its completion event")
            val toolCalls = toolCallSlots.values.filter { it.name.isNotBlank() }.sortedBy { it.index }
            if (toolCalls.isNotEmpty()) {
                toolCalls.forEach { emit(StreamEvent.ToolCall(it.id, it.name.toString(), it.arguments.toString().ifBlank { "{}" })) }
            } else if (!receivedText) {
                throw IOException("云端请求失败：服务没有返回可显示的文本，请检查模型与接口格式。")
            }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            coroutineContext.ensureActive()
            val message = t.message.orEmpty()
            val detail = if (message.startsWith("云端请求失败：")) message else "云端请求失败：" + friendlyConnectError(t)
            // Do not retain an exception cause that could contain echoed credentials.
            throw IOException(redactKey(detail, r.apiKey))
        } finally {
            cancellation.dispose()
            runCatching { conn.disconnect() }
        }
    }.flowOn(Dispatchers.IO)

    private fun friendlyConnectError(t: Throwable): String = when (t) {
        is java.net.SocketTimeoutException -> "Network timeout; check the endpoint and service status."
        is java.net.UnknownHostException -> "Cannot resolve the service host."
        is java.net.ConnectException -> "Cannot connect to the service."
        is javax.net.ssl.SSLException -> "Secure connection failed."
        else -> "Network request failed (${t.javaClass.simpleName})."
    }

    private fun buildRequestBody(r: Request): String {
        val nativeMessages = r.provider == CloudProviderKind.ANTHROPIC
        val modernOpenAi = r.provider == CloudProviderKind.OPENAI && r.model == "gpt-6-luna"
        val sb = StringBuilder(256 + r.history.size * 48)
        sb.append("{\"model\":\"").append(escapeJson(r.model)).append('"')
        sb.append(",\"stream\":true")
        if (!nativeMessages && !modernOpenAi) {
            sb.append(",\"temperature\":").append(r.temperature)
            sb.append(",\"top_p\":").append(r.topP)
        }
        sb.append(if (modernOpenAi) ",\"max_completion_tokens\":" else ",\"max_tokens\":").append(r.maxTokens)
        if (modernOpenAi) sb.append(",\"reasoning_effort\":\"none\"")
        if (nativeMessages) {
            if (r.systemPrompt.isNotBlank()) sb.append(",\"system\":\"").append(escapeJson(r.systemPrompt)).append('"')
        } else if (!modernOpenAi) {
            val thinking = if (r.provider == CloudProviderKind.DEEPSEEK && r.model in setOf("deepseek-flash", "deepseek-v4-pro")) {
                r.thinking ?: false
            } else r.thinking
            thinking?.let {
                sb.append(",\"thinking\":{\"type\":\"").append(if (it) "enabled" else "disabled").append("\"}")
            }
        }
        // 工具定义只发给 OpenAI 兼容端点；原生 Messages 协议的请求体保持原样。
        if (!nativeMessages && r.tools.isNotEmpty()) {
            sb.append(",\"tools\":[")
            r.tools.forEachIndexed { index, tool ->
                if (index > 0) sb.append(',')
                sb.append("{\"type\":\"function\",\"function\":{\"name\":\"").append(escapeJson(tool.name))
                    .append("\",\"description\":\"").append(escapeJson(tool.description)).append("\",\"parameters\":")
                    .append(tool.parametersJsonSchema.ifBlank { "{\"type\":\"object\",\"properties\":{}}" }).append("}}")
            }
            sb.append("],\"tool_choice\":\"auto\"")
        }
        sb.append(",\"messages\":[")
        var first = true
        fun add(role: String, text: String) {
            if (!first) sb.append(',')
            first = false
            sb.append("{\"role\":\"").append(role)
                .append("\",\"content\":\"").append(escapeJson(text)).append("\"}")
        }
        if (!nativeMessages && r.systemPrompt.isNotBlank()) add("system", r.systemPrompt)
        r.history.forEach { m -> add(if (m.fromUser) "user" else "assistant", m.text) }
        // 工具调用的中间记录：助手发起的调用（content 为 null）与工具返回结果，顺序不能打乱。
        if (!nativeMessages && r.toolTranscript.isNotEmpty()) {
            r.toolTranscript.forEach { entry ->
                if (!first) sb.append(',')
                first = false
                when (entry) {
                    is ToolTranscript.AssistantCalls -> sb.append("{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[")
                        .append(entry.calls.joinToString(",") { call ->
                            "{\"id\":\"" + escapeJson(call.id) + "\",\"type\":\"function\",\"function\":{\"name\":\"" +
                                escapeJson(call.name) + "\",\"arguments\":" + call.argumentsJson.ifBlank { "{}" } + "}}"
                        }).append("]}")
                    is ToolTranscript.ToolResult -> sb.append("{\"role\":\"tool\",\"tool_call_id\":\"").append(escapeJson(entry.callId))
                        .append("\",\"content\":\"").append(escapeJson(entry.content)).append("\"}")
                }
            }
        }
        if (r.userImages.isEmpty()) {
            add("user", r.userMessage)
        } else {
            if (!first) sb.append(',')
            sb.append("{\"role\":\"user\",\"content\":[")
            if (r.userMessage.isNotBlank()) {
                sb.append("{\"type\":\"text\",\"text\":\"").append(escapeJson(r.userMessage)).append("\"},")
            }
            r.userImages.forEachIndexed { idx, path ->
                if (idx > 0) sb.append(',')
                val bytes = java.io.File(path).readBytes()
                val mime = when {
                    bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() -> "image/png"
                    bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "image/jpeg"
                    bytes.size >= 6 && bytes.copyOfRange(0, 3).toString(Charsets.US_ASCII) == "GIF" -> "image/gif"
                    bytes.size >= 12 && bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII) == "RIFF" &&
                        bytes.copyOfRange(8, 12).toString(Charsets.US_ASCII) == "WEBP" -> "image/webp"
                    else -> throw IOException("Unsupported image format; use JPEG, PNG, GIF or WebP.")
                }
                val base64 = java.util.Base64.getEncoder().encodeToString(bytes)
                if (nativeMessages) {
                    sb.append("{\"type\":\"image\",\"source\":{\"type\":\"base64\",\"media_type\":\"")
                        .append(mime).append("\",\"data\":\"").append(base64).append("\"}}")
                } else {
                    sb.append("{\"type\":\"image_url\",\"image_url\":{\"url\":\"data:")
                        .append(mime).append(";base64,").append(base64).append("\"}}")
                }
            }
            sb.append("]}")
        }
        sb.append("]}")
        return sb.toString()
    }

    private fun escapeJson(raw: String): String {
        val sb = StringBuilder(raw.length + 16)
        raw.forEach { c ->
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun redactKey(text: String, key: String): String =
        if (key.isBlank()) text else text.replace(escapeJson(key), "[redacted]").replace(key, "[redacted]")

    private fun friendlyHttpError(code: Int, body: String): String {
        val snippet = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }
            .getOrNull().orEmpty()
        val generic = when (code) {
            401 -> "API key invalid or unauthorized"
            403 -> "Access to this model is forbidden"
            404 -> "Endpoint or model not found"
            429 -> "Rate limit or quota exceeded"
            in 300..399 -> "Redirect refused; credentials will not be forwarded"
            in 500..599 -> "Service error ($code)"
            else -> "HTTP $code"
        }
        return if (snippet.isNotBlank()) "$generic: $snippet" else generic
    }
}

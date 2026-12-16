package com.luma.local.agent

import com.luma.local.domain.CloudProviderKind
import com.luma.local.inference.CloudChatClient
import com.luma.local.inference.SeedMessage
import com.luma.local.inference.ToolCallSpec
import com.luma.local.inference.ToolSpec
import com.luma.local.inference.ToolTranscript
import kotlinx.coroutines.flow.Flow

/** 一轮模型调用的输入：系统提示、历史、本轮用户消息、可用工具，以及此前的工具调用记录。 */
data class AgentRound(
    val systemPrompt: String,
    val history: List<SeedMessage>,
    val userMessage: String,
    val tools: List<ToolSpec>,
    val transcript: List<ToolTranscript>,
)

data class AgentRoundResult(val text: String, val toolCalls: List<ToolCallSpec>)

/**
 * 模型抽象：编排器只依赖它，因此单测可以用脚本化的假模型覆盖全部控制流，
 * 云端（原生 function calling）与本地（文本协议）各提供一个实现。
 */
fun interface AgentLlm {
    /** 执行一轮；文本增量通过 [onText] 实时回调，同时累积到返回值中。 */
    suspend fun round(input: AgentRound, onText: suspend (String) -> Unit): AgentRoundResult
}

/**
 * 云端模型适配：OpenAI 兼容 function calling。
 *
 * 仅支持 OpenAI 兼容协议的服务商；原生 Messages 协议（Anthropic）的请求体不带工具字段，
 * 因此显式拒绝而不是悄悄退化成「不调用工具的普通对话」。
 * 图片只在第一轮（无工具记录）随消息发送，后续轮次不再重复上传，节省流量与费用。
 */
class CloudAgentLlm(
    private val client: CloudChatClient,
    /** 请求模板：携带 Base URL、密钥、模型、采样参数与服务商类型。 */
    private val template: CloudChatClient.Request,
) : AgentLlm {

    override suspend fun round(input: AgentRound, onText: suspend (String) -> Unit): AgentRoundResult {
        require(template.provider != CloudProviderKind.ANTHROPIC) { "当前服务商使用原生 Messages 协议，暂不支持工具调用" }
        val request = template.copy(
            systemPrompt = input.systemPrompt,
            history = input.history,
            userMessage = input.userMessage,
            userImages = if (input.transcript.isEmpty()) template.userImages else emptyList(),
            tools = input.tools,
            toolTranscript = input.transcript,
        )
        val text = StringBuilder()
        val calls = ArrayList<ToolCallSpec>()
        client.streamEvents(request).collect { event ->
            when (event) {
                is CloudChatClient.StreamEvent.Text -> {
                    text.append(event.delta)
                    onText(event.delta)
                }
                is CloudChatClient.StreamEvent.ToolCall -> calls += ToolCallSpec(event.id, event.name, event.argumentsJson)
                is CloudChatClient.StreamEvent.Thinking -> Unit
            }
        }
        return AgentRoundResult(text.toString(), calls)
    }
}

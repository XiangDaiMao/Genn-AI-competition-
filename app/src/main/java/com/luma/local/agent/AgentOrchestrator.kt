package com.luma.local.agent

import com.luma.local.inference.ToolCallSpec
import com.luma.local.inference.ToolTranscript
import com.luma.local.util.AppLanguage
import org.json.JSONObject

/** 工具执行的一步记录：用于界面提示与实验指标（调用次数、耗时、成败）。 */
data class AgentStep(
    val tool: String,
    val argumentsSummary: String,
    val ok: Boolean,
    val durationMs: Long,
)

/** 编排过程中的事件；聊天界面用它显示「正在调用什么工具」。 */
sealed interface AgentEvent {
    data class ToolStarted(val name: String, val argumentsSummary: String) : AgentEvent
    data class ToolFinished(val name: String, val ok: Boolean, val durationMs: Long) : AgentEvent
    data class StageChanged(val label: String) : AgentEvent
}

enum class AgentStopReason {
    /** 模型直接给出了最终回答。 */
    ANSWER,

    /** 达到最大轮数后，强制不带工具再问一轮得到的收尾回答。 */
    FORCED_ANSWER,
}

data class AgentRun(
    val text: String,
    val steps: List<AgentStep>,
    val rounds: Int,
    val toolCalls: Int,
    val stopReason: AgentStopReason,
)

/**
 * 单智能体编排循环（ReAct 式，轮数有界）：
 *
 * ```
 * round 1: 模型(系统提示 + 历史 + 用户消息 + 工具定义)
 *   ├─ 无工具调用 → 输出即最终回答，结束
 *   └─ 有工具调用 → 依次执行 → 把「助手调用 + 工具结果」写入记录 → 下一轮
 * ...
 * 达到最大轮数：最后再问一轮且不带工具，强制模型给出收尾回答，避免无限循环。
 * ```
 *
 * 模型在中间轮给出的说明性文字会实时透出（用户能看到「我先算一下…」），最终回答紧随其后。
 * 取消（CancellationException）原样向上抛出，不吞掉。
 */
class AgentOrchestrator(
    private val llm: AgentLlm,
    private val registry: ToolRegistry,
    private val maxRounds: Int = 4,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val onEvent: (suspend (AgentEvent) -> Unit)? = null,
) {
    init {
        require(maxRounds >= 1) { "maxRounds 必须 ≥ 1" }
    }

    suspend fun run(input: AgentRound, emitText: suspend (String) -> Unit): AgentRun {
        val transcript = ArrayList<ToolTranscript>()
        val steps = ArrayList<AgentStep>()
        var rounds = 0
        var shownText = false
        // 只有模型已经输出过可见文字时，才在工具调用前换行，避免回复开头多出一个空行。
        val emitVisible: suspend (String) -> Unit = { text ->
            if (text.isNotEmpty()) {
                shownText = true
                emitText(text)
            }
        }
        while (rounds < maxRounds) {
            rounds++
            val result = llm.round(input.copy(tools = registry.specs(), transcript = transcript.toList()), emitVisible)
            if (result.toolCalls.isEmpty()) return AgentRun(result.text, steps, rounds, steps.size, AgentStopReason.ANSWER)
            transcript += ToolTranscript.AssistantCalls(result.toolCalls)
            result.toolCalls.forEachIndexed { index, call ->
                if (shownText && index == 0) emitText("\n")
                onEvent?.invoke(AgentEvent.ToolStarted(call.name, summarize(call)))
                val started = clock()
                val output = registry.execute(call)
                val ok = !output.startsWith(FAILURE_PREFIX)
                steps += AgentStep(call.name, summarize(call), ok, clock() - started)
                onEvent?.invoke(AgentEvent.ToolFinished(call.name, ok, clock() - started))
                transcript += ToolTranscript.ToolResult(call.id, call.name, output)
            }
        }
        // 超出轮数上限：不带工具收尾。
        val final = llm.round(input.copy(tools = emptyList(), transcript = transcript.toList()), emitVisible)
        return AgentRun(final.text, steps, rounds + 1, steps.size, AgentStopReason.FORCED_ANSWER)
    }

    private fun summarize(call: ToolCallSpec): String {
        val args = try {
            val obj = JSONObject(call.argumentsJson.ifBlank { "{}" })
            obj.keys().asSequence().take(3).joinToString(", ") { key -> "$key=${obj.optString(key).take(40)}" }
        } catch (_: org.json.JSONException) {
            call.argumentsJson.take(60)
        }
        return if (args.isBlank()) AppLanguage.tr("无参数", "no arguments") else args
    }

    companion object {
        const val FAILURE_PREFIX = "工具执行失败"

        /** 供单智能体使用的系统提示附加段：告诉模型工具的使用规范。 */
        fun systemPromptAddendum(): String = AppLanguage.tr(
            "你可以调用工具。需要精确计算、查询当前时间或回看对话历史时，先调用相应工具，再根据工具结果作答；" +
                "工具失败时如实说明，不要编造工具结果。无关的问题直接回答，不必调用工具。",
            "You can call tools. For exact math, the current time, or looking back at the conversation, call the matching tool first " +
                "and answer from its result; if a tool fails, say so instead of inventing a result. Answer directly when no tool is needed.",
        )
    }
}

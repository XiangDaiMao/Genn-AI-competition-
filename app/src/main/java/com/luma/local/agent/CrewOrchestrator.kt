package com.luma.local.agent

import com.luma.local.inference.SeedMessage
import com.luma.local.inference.ToolCallSpec
import com.luma.local.util.AppLanguage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.json.JSONException
import org.json.JSONObject

/** 任务领域：决定多智能体协作时由哪个专业智能体主笔。 */
enum class AgentDomain(val labelZh: String, val labelEn: String, val guidanceZh: String, val guidanceEn: String) {
    GENERAL("通用", "General", "", ""),
    STUDY(
        "学习辅导", "Study tutor",
        "你在做学习辅导：先判断提问者的知识水平，用其能理解的方式讲清概念；给出可操作的步骤与自检方法，" +
            "涉及公式或计算时先调用计算器核对，不凭记忆给出数值结论。",
        "You are tutoring: gauge the learner's level, explain in terms they can follow, give actionable steps and self-checks; " +
            "verify any formula or number with the calculator tool instead of guessing.",
    ),
    CODING(
        "编程助手", "Coding assistant",
        "你在做编程辅助：先澄清需求与运行环境，再给出完整可运行的代码；说明关键取舍与可能的错误，" +
            "不要只给片段；涉及复杂度或数值时调用计算器。",
        "You are assisting with programming: clarify requirements and runtime first, then give complete runnable code; " +
            "explain key trade-offs and pitfalls rather than snippets; use the calculator for complexity or numbers.",
    ),
    DOCUMENT(
        "文档分析", "Document analysis",
        "你在做文档分析：结论必须能在原文中找到依据，引用时标明出处段落；区分「原文陈述」与「你的推断」，" +
            "信息不足时明确指出缺口。",
        "You are analyzing documents: every conclusion must be traceable to the source, cite the passage; separate what the " +
            "document states from your own inference and name any missing information.",
    ),
    RESEARCH(
        "科研辅助", "Research assistant",
        "你在做科研辅助：区分已被广泛接受的知识、存在争议的结论与你的推测；不编造文献、作者或数据；" +
            "建议可验证的下一步（检索关键词、实验设计或数据来源）。",
        "You are assisting research: separate established knowledge, contested claims and speculation; never invent citations, " +
            "authors or data; propose verifiable next steps (search keywords, experiment design, data sources).",
    ),
    ;

    val label: String get() = AppLanguage.tr(labelZh, labelEn)
    val guidance: String get() = AppLanguage.tr(guidanceZh, guidanceEn)
}

/** 任务分类（规则式，确定性）：按领域关键词计数取最高者；都不命中归为通用。 */
object TaskClassifier {
    private val rules: List<Pair<AgentDomain, List<String>>> = listOf(
        AgentDomain.CODING to listOf("代码", "编程", "函数", "bug", "报错", "调试", "算法", "python", "java", "kotlin", "sql", "编译", "前端", "后端", "接口"),
        AgentDomain.DOCUMENT to listOf("文档", "论文", "报告", "合同", "总结这篇", "概括", "提取", "翻译这段", "pdf", "word", "原文", "条款"),
        AgentDomain.RESEARCH to listOf("研究", "文献", "综述", "实验设计", "假设", "显著性", "相关", "回归", "调研", "方法论", "数据集", "引用"),
        AgentDomain.STUDY to listOf("怎么学", "复习", "备考", "考试", "知识点", "讲解", "练习题", "作业", "理解", "概念", "习题", "四级", "考研"),
    )

    fun classify(input: String): AgentDomain {
        val text = input.lowercase()
        var best = AgentDomain.GENERAL
        var bestScore = 0
        rules.forEach { (domain, words) ->
            val score = words.count { text.contains(it) }
            if (score > bestScore) {
                best = domain
                bestScore = score
            }
        }
        return best
    }
}

/** 审核结果：通过，或需要修改（附具体问题）。 */
data class ReviewVerdict(val passed: Boolean, val issues: String) {
    companion object {
        /** 审核模型被要求只输出一行「PASS」或「REVISE: 问题…」；解析失败时按通过处理并保留原文，避免死循环。 */
        fun parse(text: String): ReviewVerdict {
            val line = text.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: return ReviewVerdict(true, "")
            return when {
                line.startsWith("PASS", ignoreCase = true) -> ReviewVerdict(true, "")
                line.startsWith("REVISE", ignoreCase = true) -> {
                    // 中英文冒号都认；只截取第一个冒号之后的内容。
                    val sep = line.indexOfFirst { it == ':' || it == '：' }
                    val issues = if (sep < 0) "" else line.substring(sep + 1).trim()
                    ReviewVerdict(false, issues.ifBlank { line })
                }
                else -> ReviewVerdict(true, "")
            }
        }
    }
}

data class CrewRun(
    val finalText: String,
    val domain: AgentDomain,
    val draft: String,
    val review: ReviewVerdict,
    val steps: List<AgentStep>,
    val modelCalls: Int,
)

/**
 * 多智能体协作（有界流水线，至多 4 次模型调用）：
 *
 * ```
 * 任务分类 → 专业智能体起草（可用工具） → 审核智能体（只读，不用工具）
 *                                        ├─ PASS → 草案即终稿
 *                                        └─ REVISE → 修订员按审核意见改写 → 终稿
 * ```
 *
 * 取舍：协作模式不逐字流式输出（否则用户会先看到草案再看到改写后的终稿），而是通过 [onEvent] 报告阶段，
 * 终稿一次性给出。每个子智能体只拿到「系统提示 + 当前任务 + 上一环节产物」，不共享完整对话历史。
 */
class CrewOrchestrator(
    private val llm: AgentLlm,
    private val registry: ToolRegistry,
    private val maxDraftRounds: Int = 3,
    private val onEvent: (suspend (AgentEvent) -> Unit)? = null,
) {
    private val clock: () -> Long = { System.currentTimeMillis() }

    suspend fun run(task: String, history: List<SeedMessage> = emptyList()): CrewRun {
        val domain = TaskClassifier.classify(task)
        var calls = 0
        // 包装一层统计模型调用次数（实验指标：协作开销）。
        val counted = AgentLlm { input, onText ->
            calls++
            llm.round(input, onText)
        }
        onEvent?.invoke(AgentEvent.StageChanged(AppLanguage.tr("专业智能体起草中", "Specialist drafting")))
        val draft = AgentOrchestrator(counted, registry, maxDraftRounds, clock, onEvent).run(
            AgentRound(
                systemPrompt = domain.guidance,
                history = history,
                userMessage = task,
                tools = emptyList(),
                transcript = emptyList(),
            ),
        ) {}
        onEvent?.invoke(AgentEvent.StageChanged(AppLanguage.tr("审核智能体检查中", "Reviewer checking")))
        calls++
        val review = ReviewVerdict.parse(llm.round(reviewRound(task, draft.text)) {}.text)
        var finalText = draft.text
        if (!review.passed) {
            onEvent?.invoke(AgentEvent.StageChanged(AppLanguage.tr("按审核意见修订中", "Revising after review")))
            calls++
            finalText = llm.round(reviseRound(task, draft.text, review.issues)) {}.text
        }
        return CrewRun(finalText, domain, draft.text, review, draft.steps, calls)
    }

    private fun reviewRound(task: String, draft: String) = AgentRound(
        systemPrompt = AppLanguage.tr(
            "你是审核智能体。对照任务检查草案是否存在事实错误、遗漏要求或无依据的断言。" +
                "只输出一行：没有问题输出 PASS；有问题输出 REVISE: 并用分号列出需要修改的具体问题。",
            "You are the reviewer. Check the draft against the task for factual errors, missed requirements or unsupported claims. " +
                "Output exactly one line: PASS if fine, otherwise REVISE: followed by the specific problems separated by semicolons.",
        ),
        history = emptyList(),
        userMessage = "任务：\n$task\n\n草案：\n$draft",
        tools = emptyList(),
        transcript = emptyList(),
    )

    private fun reviseRound(task: String, draft: String, issues: String) = AgentRound(
        systemPrompt = AppLanguage.tr(
            "你是修订员。在不改变草案正确部分的前提下，逐条解决审核意见，输出完整的修订稿，不要解释你改了什么。",
            "You are the reviser. Keep the correct parts of the draft, resolve every review issue, and output the full revised text without meta commentary.",
        ),
        history = emptyList(),
        userMessage = "任务：\n$task\n\n草案：\n$draft\n\n审核意见：\n$issues",
        tools = emptyList(),
        transcript = emptyList(),
    )
}

/**
 * 文本协议工具调用解析：供不支持原生 function calling 的本地模型使用。
 * 约定模型输出 `<tool_call>{"name":"calculator","arguments":{"expression":"1+1"}}</tool_call>`；块外的文字视为可见回答。
 */
object TextProtocolToolParser {
    private val NAME_PATTERN = Regex("\"name\"\\s*:\\s*\"([A-Za-z0-9_]+)\"")
    const val OPEN = "<tool_call>"
    const val CLOSE = "</tool_call>"

    fun parse(text: String): Pair<String, List<com.luma.local.inference.ToolCallSpec>> {
        val visible = StringBuilder()
        val calls = ArrayList<com.luma.local.inference.ToolCallSpec>()
        var cursor = 0
        while (true) {
            val open = text.indexOf(OPEN, cursor)
            if (open < 0) {
                visible.append(text, cursor, text.length)
                break
            }
            val close = text.indexOf(CLOSE, open + OPEN.length)
            if (close < 0) {
                // 未闭合的块：按普通文字处理，不当作工具调用（避免半截 JSON 被执行）。
                visible.append(text, cursor, text.length)
                break
            }
            visible.append(text, cursor, open)
            val body = text.substring(open + OPEN.length, close).trim()
            try {
                val json = JSONObject(body)
                // 不依赖 org.json 的宽松程度：name 必须是带双引号的字符串，否则按非法块处理。
                val name = NAME_PATTERN.find(body)?.groupValues?.get(1) ?: throw JSONException("name must be a quoted string")
                val args = json.opt("arguments")
                val argumentsJson = when (args) {
                    is JSONObject -> args.toString()
                    null -> "{}"
                    else -> throw JSONException("arguments must be an object")
                }
                calls += ToolCallSpec("local_${calls.size}", name, argumentsJson)
            } catch (_: JSONException) {
                // JSON 不合法：忽略该块，原文不进入可见文本。
            }
            cursor = close + CLOSE.length
        }
        return visible.toString() to calls
    }
}

/**
 * 本地模型的智能体循环：模型没有原生工具调用能力，改用文本协议。
 *
 * 每一轮把「可用工具清单」追加到提示里；模型输出工具调用块时执行工具，并把结果作为下一轮输入。
 * 小参数模型对文本协议的遵循并不稳定，因此轮数上限默认 2，超限后直接把模型的文字作为回答。
 * [generate] 由调用方提供（通常是本地引擎的 generate），签名：(提示词) → 文本增量流。
 */
class LocalAgentRunner(
    private val registry: ToolRegistry,
    private val maxRounds: Int = 2,
    private val onEvent: (suspend (AgentEvent) -> Unit)? = null,
) {
    fun run(task: String, generate: suspend (String) -> Flow<String>): Flow<String> = flow {
        val toolDocs = registry.tools.joinToString("\n") { "- ${it.name}: ${it.description} 参数：${it.parametersJsonSchema}" }
        var prompt = "$task\n\n可用工具：\n$toolDocs\n如需使用工具，请只输出一个 " + TextProtocolToolParser.OPEN +
            "{\"name\":\"工具名\",\"arguments\":{...}}" + TextProtocolToolParser.CLOSE + "；否则直接用文字回答。"
        val results = StringBuilder()
        repeat(maxRounds) {
            val raw = StringBuilder()
            generate(prompt).collect { raw.append(it) }
            val (visible, calls) = TextProtocolToolParser.parse(raw.toString())
            if (calls.isEmpty()) {
                emit(visible.trim())
                return@flow
            }
            calls.forEach { call ->
                onEvent?.invoke(AgentEvent.ToolStarted(call.name, call.argumentsJson.take(60)))
                val output = registry.execute(call)
                onEvent?.invoke(AgentEvent.ToolFinished(call.name, !output.startsWith(AgentOrchestrator.FAILURE_PREFIX), 0))
                results.append(call.name).append(" → ").append(output.replace('\n', ' ')).append('\n')
            }
            prompt = "${task}\n\n工具结果：\n${results}不要再调用工具，请根据以上结果用文字回答。"
        }
    }
}

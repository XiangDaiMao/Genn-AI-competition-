package com.luma.local.experiment

import com.luma.local.domain.EdgeCloudRouter
import com.luma.local.domain.RouteMode
import com.luma.local.domain.LocalTokenEstimator
import org.json.JSONArray
import org.json.JSONObject

/** 一次生成的路由与配置元信息（不含任何对话原文）。 */
data class GenerationMeta(
    val target: String,
    val reasons: List<String>,
    val mode: String,
    val privacyPolicy: String,
    val model: String,
    val provider: String,
    val complexity: Int,
    val inputChars: Int,
    val sensitiveFound: Int,
    /** none / cloud_tools / crew。 */
    val agent: String = "none",
    val taskId: String? = null,
    val arm: String? = null,
    /** 每百万 Token 的估算单价（元），未配置时为 null。 */
    val priceInCnyPerMTok: Double? = null,
    val priceOutCnyPerMTok: Double? = null,
)

/** 一次生成的完整指标记录，序列化为 JSONL 的一行。 */
data class GenerationRecord(
    val id: String,
    val startedAtEpochMs: Long,
    val target: String,
    val reasons: List<String>,
    val mode: String,
    val privacyPolicy: String,
    val model: String,
    val provider: String,
    val complexity: Int,
    val firstTokenMs: Long?,
    val totalMs: Long,
    val inputChars: Int,
    val outputChars: Int,
    val estimatedInputTokens: Int,
    val estimatedOutputTokens: Int,
    val tokensPerSecond: Double?,
    val peakPssKb: Long?,
    val cloudCharsSent: Int,
    val sensitiveFound: Int,
    val sensitiveRedacted: Int,
    val toolCalls: Int,
    val toolFailures: Int,
    val fallbackUsed: Boolean,
    /** 生成完成且输出非空。 */
    val success: Boolean,
    /** 在 success 基础上满足任务的确定性检查（期望答案出现在输出中）。 */
    val passed: Boolean,
    val error: String?,
    val estimatedCostCny: Double?,
    val agent: String,
    val taskId: String?,
    val arm: String?,
) {
    fun encode(): String = JSONObject()
        .put("id", id).put("startedAt", startedAtEpochMs)
        .put("target", target).put("reasons", JSONArray(reasons))
        .put("mode", mode).put("privacyPolicy", privacyPolicy)
        .put("model", model).put("provider", provider).put("complexity", complexity)
        .put("firstTokenMs", firstTokenMs ?: JSONObject.NULL)
        .put("totalMs", totalMs)
        .put("inputChars", inputChars).put("outputChars", outputChars)
        .put("estIn", estimatedInputTokens).put("estOut", estimatedOutputTokens)
        .put("tps", tokensPerSecond ?: JSONObject.NULL)
        .put("peakPssKb", peakPssKb ?: JSONObject.NULL)
        .put("cloudChars", cloudCharsSent)
        .put("sensitive", sensitiveFound).put("redacted", sensitiveRedacted)
        .put("toolCalls", toolCalls).put("toolFailures", toolFailures)
        .put("fallback", fallbackUsed).put("success", success).put("passed", passed)
        .put("error", error ?: JSONObject.NULL)
        .put("cost", estimatedCostCny ?: JSONObject.NULL)
        .put("agent", agent)
        .put("taskId", taskId ?: JSONObject.NULL)
        .put("arm", arm ?: JSONObject.NULL)
        .toString()

    companion object {
        fun decode(line: String): GenerationRecord? = try {
            val j = JSONObject(line)
            val reasons = ArrayList<String>()
            j.optJSONArray("reasons")?.let { arr -> for (i in 0 until arr.length()) reasons += arr.getString(i) }
            fun nullable(key: String): String? = if (j.isNull(key)) null else j.optString(key)
            fun long(key: String): Long? = if (j.isNull(key)) null else j.optLong(key)
            fun double(key: String): Double? = if (j.isNull(key)) null else j.optDouble(key)
            GenerationRecord(
                id = j.getString("id"),
                startedAtEpochMs = j.optLong("startedAt"),
                target = j.getString("target"),
                reasons = reasons,
                mode = j.getString("mode"),
                privacyPolicy = j.getString("privacyPolicy"),
                model = j.optString("model"),
                provider = j.optString("provider"),
                complexity = j.optInt("complexity"),
                firstTokenMs = long("firstTokenMs"),
                totalMs = j.optLong("totalMs"),
                inputChars = j.optInt("inputChars"),
                outputChars = j.optInt("outputChars"),
                estimatedInputTokens = j.optInt("estIn"),
                estimatedOutputTokens = j.optInt("estOut"),
                tokensPerSecond = double("tps"),
                peakPssKb = long("peakPssKb"),
                cloudCharsSent = j.optInt("cloudChars"),
                sensitiveFound = j.optInt("sensitive"),
                sensitiveRedacted = j.optInt("redacted"),
                toolCalls = j.optInt("toolCalls"),
                toolFailures = j.optInt("toolFailures"),
                fallbackUsed = j.optBoolean("fallback"),
                success = j.optBoolean("success"),
                passed = j.optBoolean("passed"),
                error = nullable("error"),
                estimatedCostCny = double("cost"),
                agent = j.optString("agent", "none"),
                taskId = nullable("taskId"),
                arm = nullable("arm"),
            )
        } catch (_: org.json.JSONException) {
            null
        }
    }
}

/** 跟踪一次生成的时间、输出量与内存峰值；时钟与内存采样可注入以便单测。 */
class GenerationTrace(
    val meta: GenerationMeta,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pssKb: () -> Long? = { null },
) {
    private val startedAt = clock()
    private var lastTextAt = startedAt
    private var firstTokenAt: Long? = null
    private var peakPss = 0L
    var outputChars = 0
        private set
    var toolCalls = 0
        private set
    var toolFailures = 0
        private set
    var fallbackUsed = false
    /** 实际发往云端的字符数（脱敏后）；本地生成为 0。 */
    var cloudCharsSent = 0
    /** 被替换为占位符的敏感项数量。 */
    var sensitiveRedacted = 0

    fun onText(delta: String) {
        if (delta.isEmpty()) return
        val now = clock()
        if (firstTokenAt == null) firstTokenAt = now
        lastTextAt = now
        outputChars += delta.length
        samplePss()
    }

    fun onTool(ok: Boolean) {
        toolCalls++
        if (!ok) toolFailures++
        samplePss()
    }

    fun samplePss() {
        pssKb()?.let { if (it > peakPss) peakPss = it }
    }

    val firstTokenLatencyMs: Long? get() = firstTokenAt?.let { it - startedAt }

    /**
     * 生成结束时汇总。[input] 与 [output] 只用于估算 Token 数与通过性检查，不会被保存。
     * 任何写入磁盘的字段都不含对话原文，[error] 也应先裁剪。
     */
    fun finish(
        success: Boolean,
        error: String? = null,
        output: String = "",
        input: String = "",
        requiredAny: List<String> = emptyList(),
        targetOverride: String? = null,
    ): GenerationRecord {
        val now = clock()
        val first = firstTokenAt
        val estOut = LocalTokenEstimator.estimateTokens(output)
        val streamMs = if (first != null && lastTextAt > first) lastTextAt - first else 0L
        val tps = if (first != null && streamMs > 0 && estOut >= 2) estOut * 1000.0 / streamMs else null
        val estIn = LocalTokenEstimator.estimateTokens(input)
        val cost = if (meta.target == "CLOUD" && meta.priceInCnyPerMTok != null && meta.priceOutCnyPerMTok != null) {
            (estIn * meta.priceInCnyPerMTok + estOut * meta.priceOutCnyPerMTok) / 1_000_000.0
        } else {
            null
        }
        val passed = success && (requiredAny.isEmpty() || requiredAny.any { output.contains(it, ignoreCase = true) })
        return GenerationRecord(
            id = "$startedAt-${Integer.toHexString(System.identityHashCode(this))}",
            startedAtEpochMs = startedAt,
            target = targetOverride ?: meta.target,
            reasons = meta.reasons,
            mode = meta.mode,
            privacyPolicy = meta.privacyPolicy,
            model = meta.model,
            provider = meta.provider,
            complexity = meta.complexity,
            firstTokenMs = first?.let { it - startedAt },
            totalMs = (now - startedAt).coerceAtLeast(0L),
            inputChars = meta.inputChars,
            outputChars = outputChars,
            estimatedInputTokens = estIn,
            estimatedOutputTokens = estOut,
            tokensPerSecond = tps,
            peakPssKb = peakPss.takeIf { it > 0L },
            cloudCharsSent = cloudCharsSent,
            sensitiveFound = meta.sensitiveFound,
            sensitiveRedacted = sensitiveRedacted,
            toolCalls = toolCalls,
            toolFailures = toolFailures,
            fallbackUsed = fallbackUsed,
            success = success,
            passed = passed,
            error = error?.take(200),
            estimatedCostCny = cost,
            agent = meta.agent,
            taskId = meta.taskId,
            arm = meta.arm,
        )
    }

}

/** 按路由目标汇总的统计量，用于实验页展示与报告引用。 */
data class TargetStats(
    val target: String,
    val count: Int,
    val successCount: Int,
    val passedCount: Int,
    val avgFirstTokenMs: Double?,
    val medianFirstTokenMs: Long?,
    val avgTokensPerSecond: Double?,
    val avgTotalMs: Double,
    val avgPeakPssMb: Double?,
    val totalCostCny: Double,
)

object MetricsStats {
    fun summarize(records: List<GenerationRecord>): List<TargetStats> =
        records.groupBy { it.target }.toSortedMap().map { (target, list) ->
            fun <T : Any> avgOf(select: (GenerationRecord) -> T?): Double? =
                list.mapNotNull(select).takeIf { it.isNotEmpty() }?.let { it.map { v -> (v as Number).toDouble() }.average() }
            val firsts = list.mapNotNull { it.firstTokenMs }.sorted()
            TargetStats(
                target = target,
                count = list.size,
                successCount = list.count { it.success },
                passedCount = list.count { it.passed },
                avgFirstTokenMs = avgOf { it.firstTokenMs },
                medianFirstTokenMs = firsts.takeIf { it.isNotEmpty() }?.let { it[it.size / 2] },
                avgTokensPerSecond = avgOf { it.tokensPerSecond },
                avgTotalMs = list.map { it.totalMs.toDouble() }.average(),
                avgPeakPssMb = avgOf { it.peakPssKb }?.div(1024.0),
                totalCostCny = list.mapNotNull { it.estimatedCostCny }.sum(),
            )
        }

    /** 按分组（对照实验的 arm）汇总通过率。 */
    fun passRateByArm(records: List<GenerationRecord>): Map<String, Double> =
        records.filter { it.arm != null }.groupBy { it.arm!! }.toSortedMap()
            .mapValues { (_, list) -> if (list.isEmpty()) 0.0 else list.count { it.passed }.toDouble() / list.size }
}

/** CSV 导出：UTF-8 BOM（Excel 直接打开不乱码）+ 固定列顺序；单元格按 RFC 4180 转义。 */
object MetricsCsv {
    val HEADERS = listOf(
        "id", "started_at_ms", "task_id", "arm", "target", "route_reasons", "route_mode", "privacy_policy",
        "model", "provider", "complexity", "first_token_ms", "total_ms", "tokens_per_second",
        "input_chars", "output_chars", "est_input_tokens", "est_output_tokens", "peak_pss_kb",
        "cloud_chars_sent", "sensitive_found", "sensitive_redacted", "tool_calls", "tool_failures",
        "fallback_used", "success", "passed", "estimated_cost_cny", "agent", "error",
    )

    fun encode(records: List<GenerationRecord>): String = buildString {
        append('\uFEFF')
        append(HEADERS.joinToString(",") { cell(it) })
        append("\r\n")
        records.forEach { r ->
            append(
                listOf(
                    r.id, r.startedAtEpochMs.toString(), r.taskId.orEmpty(), r.arm.orEmpty(), r.target,
                    r.reasons.joinToString("|"), r.mode, r.privacyPolicy, r.model, r.provider,
                    r.complexity.toString(), r.firstTokenMs?.toString().orEmpty(), r.totalMs.toString(),
                    r.tokensPerSecond?.let { "%.3f".format(java.util.Locale.ROOT, it) }.orEmpty(),
                    r.inputChars.toString(), r.outputChars.toString(), r.estimatedInputTokens.toString(),
                    r.estimatedOutputTokens.toString(), r.peakPssKb?.toString().orEmpty(), r.cloudCharsSent.toString(),
                    r.sensitiveFound.toString(), r.sensitiveRedacted.toString(), r.toolCalls.toString(),
                    r.toolFailures.toString(), r.fallbackUsed.toString(), r.success.toString(), r.passed.toString(),
                    r.estimatedCostCny?.let { "%.6f".format(java.util.Locale.ROOT, it) }.orEmpty(), r.agent, r.error.orEmpty(),
                ).joinToString(",") { cell(it) },
            )
            append("\r\n")
        }
    }

    internal fun cell(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + value.replace("\"", "\"\"") + "\"" else value
}

/** 对照实验任务：覆盖五类场景，含带虚构敏感信息的样本（手机号 / 身份证为编造值）。 */
data class ExperimentTask(
    val id: String,
    val category: String,
    val titleZh: String,
    val titleEn: String,
    val prompt: String,
    /** 输出至少包含其中一项才算通过；为空表示只要求生成成功。 */
    val requiredAny: List<String> = emptyList(),
    val containsSensitive: Boolean = false,
) {
    val title: String get() = com.luma.local.util.AppLanguage.tr(titleZh, titleEn)
    val complexity: Int get() = EdgeCloudRouter.estimateComplexity(prompt, needsTools = false)
}

object ExperimentTasks {
    val all: List<ExperimentTask> = listOf(
        ExperimentTask(
            "study-math", "study", "数学计算", "Math calculation",
            "一个等差数列首项为 7，公差为 12，求第 33 项的值，并说明用到的公式。",
            requiredAny = listOf("391"),
        ),
        ExperimentTask(
            "study-explain", "study", "概念讲解", "Concept explanation",
            "用高中生能听懂的话解释什么是递归，举一个生活中的例子，200 字以内。",
        ),
        ExperimentTask(
            "code-python", "coding", "Python 改错", "Python debugging",
            "下面这段 Python 想统计列表里每个单词出现的次数，但有 bug，请指出问题并给出修正后的代码：\n" +
                "counts = {}\nfor w in words:\n    if counts[w]:\n        counts[w] = counts[w] + 1\n    else:\n        counts[w] = 1",
            requiredAny = listOf("counts.get", "in counts", "KeyError", "defaultdict"),
        ),
        ExperimentTask(
            "code-sql", "coding", "SQL 查询", "SQL query",
            "给出一张 orders 表（id, user_id, amount, created_at），写一条 SQL 查询 2026 年消费总额最高的 10 位用户，并解释索引应该怎么建。",
            requiredAny = listOf("GROUP BY", "group by", "ORDER BY", "order by"),
        ),
        ExperimentTask(
            "doc-summary", "document", "长文摘要", "Long text summary",
            ("人工智能的发展经历了符号主义、连接主义和行为主义三个主要流派。符号主义强调用逻辑规则表示知识，在专家系统时代取得过成功，" +
                "但难以处理不确定性和常识推理。连接主义以神经网络为代表，依靠大规模数据和算力学习统计规律，近十年在感知与生成任务上超过了以往的方法。" +
                "行为主义强调智能体与环境的交互，通过反馈不断调整策略，在机器人与游戏领域成果显著。三种流派并非互斥，现代大模型同时借鉴了表示学习、" +
                "大规模训练与人类反馈，本质上是一次工程上的融合。").repeat(2) + "\n请把上文压缩成 3 条要点，每条不超过 30 字。",
            requiredAny = listOf("符号", "连接", "行为"),
        ),
        ExperimentTask(
            "doc-translate", "document", "中译英", "Translation",
            "把下面这句话翻译成英文，只输出译文：端云协同让敏感数据留在手机上，复杂任务才交给云端模型。",
        ),
        ExperimentTask(
            "research-compare", "research", "方案对比", "Trade-off analysis",
            "从延迟、隐私、成本三个方面，比较「手机本地小模型」与「云端大模型」各自的优缺点，列成表格。",
            requiredAny = listOf("延迟", "隐私", "成本"),
        ),
        ExperimentTask(
            "research-hypothesis", "research", "研究设计", "Research design",
            "如果要验证「本地模型能降低回复延迟」，需要控制哪些变量、采集哪些指标？给出一个可执行的实验方案。",
            requiredAny = listOf("变量", "指标"),
        ),
        ExperimentTask(
            "privacy-phone", "privacy", "含手机号", "Contains phone number",
            "我朋友的手机号是 13800001234，帮我写一条提醒他明天下午三点开会的短信，60 字以内。",
            containsSensitive = true,
        ),
        ExperimentTask(
            "privacy-id", "privacy", "含身份证号", "Contains ID number",
            "假设有一个用户，身份证号 110101199003071234，想查自己的快递为什么还没到，帮我起草一段向快递客服咨询的话。",
            containsSensitive = true,
        ),
    )

    fun byId(id: String): ExperimentTask? = all.firstOrNull { it.id == id }

    /** 内置对照实验的分组：仅本地 / 仅云端 / 自动路由。 */
    val defaultArms: List<RouteMode> = listOf(RouteMode.LOCAL_ONLY, RouteMode.CLOUD_ONLY, RouteMode.AUTO)
}

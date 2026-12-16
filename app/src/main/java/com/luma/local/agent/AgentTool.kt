package com.luma.local.agent

import com.luma.local.inference.ToolCallSpec
import com.luma.local.inference.ToolSpec
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/**
 * 智能体工具。新增能力只需实现本接口并注册到 [ToolRegistry]，无需改动编排器。
 *
 * 约定：
 * - [run] 返回**给模型看的纯文本结果**，失败时抛异常，由注册器统一转换为「工具执行失败」结果回传模型；
 * - 实现不得把 API Key 等凭据写进返回值——工具结果会进入对话上下文并可能被发往云端。
 */
interface AgentTool {
    /** 工具名：模型通过它发起调用，只允许字母、数字、下划线。 */
    val name: String

    /** 给模型看的用途说明。 */
    val description: String

    /** 参数的 JSON Schema（type 必须为 object）。 */
    val parametersJsonSchema: String

    suspend fun run(argumentsJson: String): String
}

/** 四则 / 幂 / 取模 / 常用函数与常量的表达式求值（递归下降，不依赖脚本引擎，Android 可用）。 */
object MathExpression {
    fun evaluate(expression: String): Double = Parser(expression).parse()

    private class Parser(val s: String) {
        var i = 0

        fun parse(): Double {
            val v = expr()
            skip()
            require(i >= s.length) { "无法解析的字符：${s.substring(i, minOf(s.length, i + 1))}" }
            require(v.isFinite()) { "结果不是有限数值（如除以 0）" }
            return v
        }

        fun skip() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun expr(): Double {
            var v = term()
            while (true) {
                skip()
                v = when (peek()) {
                    '+' -> { i++; v + term() }
                    '-' -> { i++; v - term() }
                    else -> return v
                }
            }
        }

        fun term(): Double {
            var v = factor()
            while (true) {
                skip()
                v = when (peek()) {
                    '×', '*' -> { i++; v * factor() }
                    '÷', '/', '·' -> { i++; v / factor() }
                    '%' -> { i++; v % factor() }
                    else -> return v
                }
            }
        }

        fun factor(): Double {
            val base = unary()
            skip()
            return if (peek() == '^') {
                i++
                Math.pow(base, factor())
            } else base
        }

        fun unary(): Double {
            skip()
            return when (peek()) {
                '-' -> { i++; -unary() }
                '+' -> { i++; unary() }
                else -> primary()
            }
        }

        fun primary(): Double {
            skip()
            val c = peek()
            if (c == '(') {
                i++
                val v = expr()
                skip()
                require(peek() == ')') { "缺少右括号" }
                i++
                return v
            }
            if (c.isDigit() || c == '.') return number()
            if (c.isLetter()) {
                val id = ident()
                skip()
                if (peek() == '(') {
                    i++
                    val args = ArrayList<Double>()
                    skip()
                    if (peek() != ')') {
                        args += expr()
                        while (true) {
                            skip()
                            if (peek() != ',') break
                            i++
                            args += expr()
                        }
                    }
                    require(peek() == ')') { "函数 $id 缺少右括号" }
                    i++
                    return function(id, args)
                }
                return when (id) {
                    "pi", "π" -> Math.PI
                    "e" -> Math.E
                    else -> throw IllegalArgumentException("未知符号：$id")
                }
            }
            throw IllegalArgumentException("无法解析的表达式")
        }

        fun number(): Double {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            return s.substring(start, i).toDouble()
        }

        fun ident(): String {
            val start = i
            while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_')) i++
            return s.substring(start, i).lowercase()
        }

        fun peek(): Char = if (i < s.length) s[i] else '\u0000'

        fun function(id: String, args: List<Double>): Double {
            require(args.isNotEmpty()) { "函数 $id 缺少参数" }
            val x = args[0]
            val v = when (id) {
                "sqrt" -> Math.sqrt(x)
                "sin" -> Math.sin(x)
                "cos" -> Math.cos(x)
                "tan" -> Math.tan(x)
                "ln" -> Math.log(x)
                "log", "log10" -> Math.log10(x)
                "exp" -> Math.exp(x)
                "abs" -> Math.abs(x)
                "floor" -> Math.floor(x)
                "ceil" -> Math.ceil(x)
                "round" -> Math.round(x).toDouble()
                "max" -> args.max()
                "min" -> args.min()
                else -> throw IllegalArgumentException("不支持的函数：$id")
            }
            require(v.isFinite()) { "结果不是有限数值" }
            return v
        }
    }

    fun format(value: Double): String =
        if (value == Math.floor(value) && Math.abs(value) < 1e15) value.toLong().toString() else {
            // 10 位有效数字后去掉多余的 0：0.1 显示为「0.1」而不是「0.1000000000」。
            "%.10G".format(java.util.Locale.ROOT, value).let { text ->
                if ('E' in text) text else text.trimEnd('0').trimEnd('.')
            }
        }
}

/** 计算器：接收一个表达式，返回精确到 Double 的结果。 */
object CalculatorTool : AgentTool {
    override val name = "calculator"
    override val description = "Evaluate a math expression. Supports + - * / % ^, parentheses, and functions sqrt/sin/cos/tan/ln/log/exp/abs/floor/ceil/round/min/max, constants pi and e."
    override val parametersJsonSchema =
        """{"type":"object","properties":{"expression":{"type":"string","description":"Math expression, e.g. (3.2 + 1) * 2^10 / 7"}},"required":["expression"]}"""

    override suspend fun run(argumentsJson: String): String {
        val expression = JSONObject(argumentsJson).getString("expression")
        val value = MathExpression.evaluate(expression)
        return MathExpression.format(value)
    }
}

/** 当前设备时间：模型没有时钟，需要显式工具才能回答「现在几点 / 今天几号」。 */
class CurrentTimeTool(private val now: () -> java.time.ZonedDateTime = { java.time.ZonedDateTime.now() }) : AgentTool {
    override val name = "current_time"
    override val description = "Get the current date, time and weekday on the user's device, including the time zone."
    override val parametersJsonSchema = """{"type":"object","properties":{}}"""

    override suspend fun run(argumentsJson: String): String {
        val t = now()
        val formatter = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        return formatter.format(t) + " " + t.dayOfWeek + " (UTC" + t.offset.toString().replace("Z", "+00:00") + ")"
    }
}

/** 关键词检索：对候选文本做简单的词频打分（中文按字二元组，英文按单词），无需向量模型。 */
object KeywordSearch {
    fun tokens(text: String): List<String> {
        val lower = text.lowercase()
        val words = Regex("[a-z0-9]+").findAll(lower).map { it.value }.toList()
        val cjk = Regex("[\\u4e00-\\u9fa5]+").findAll(lower).flatMap { match ->
            val s = match.value
            if (s.length == 1) listOf(s) else (0 until s.length - 1).map { k -> s.substring(k, k + 2) }
        }.toList()
        return words + cjk
    }

    /** 返回 (命中词数, 片段) 按相关度降序；长度不足 2 个词的片段原样保留但不参与排序竞争。 */
    fun rank(query: String, documents: List<Pair<String, String>>, limit: Int): List<Pair<Int, String>> {
        val q = tokens(query).toSet()
        if (q.isEmpty()) return emptyList()
        return documents
            .map { (id, text) -> q.count { token -> text.lowercase().contains(token) } to "$id：$text" }
            .filter { it.first > 0 }
            .sortedWith(compareByDescending<Pair<Int, String>> { it.first }.thenBy { it.second.length })
            .take(limit)
    }
}

/** 会话检索：在本次对话的历史消息里查找与问题相关的内容，返回「角色：内容」片段。 */
class ConversationSearchTool(
    private val historyProvider: suspend () -> List<Pair<String, String>>,
) : AgentTool {
    override val name = "search_conversation"
    override val description = "Search earlier messages of the current conversation by keywords. Use it when the answer depends on something said before."
    override val parametersJsonSchema =
        """{"type":"object","properties":{"query":{"type":"string","description":"Keywords to look for"},"limit":{"type":"integer","description":"Max snippets, 1-10"}},"required":["query"]}"""

    override suspend fun run(argumentsJson: String): String {
        val args = JSONObject(argumentsJson)
        val limit = args.optInt("limit", 5).coerceIn(1, 10)
        val history = historyProvider()
        val hits = KeywordSearch.rank(args.getString("query"), history, limit)
        if (hits.isEmpty()) return "没有找到相关内容。"
        return hits.joinToString("\n") { "- ${it.second.take(300)}" }
    }
}

/** 工具注册表：集中做名称校验、执行隔离与结果截断。 */
class ToolRegistry(tools: List<AgentTool>) {
    val tools: List<AgentTool> = tools.distinctBy { it.name }.also { list ->
        list.forEach { tool ->
            require(Regex("^[a-zA-Z0-9_]{1,64}$").matches(tool.name)) { "非法工具名：${tool.name}" }
            val schema = JSONObject(tool.parametersJsonSchema)
            require(schema.optString("type") == "object") { "工具 ${tool.name} 的参数 schema 必须是 object" }
        }
    }

    /** 单个工具结果的最大字符数：防止长文本撑爆上下文。 */
    var maxResultChars: Int = 2_000

    fun find(name: String): AgentTool? = tools.firstOrNull { it.name == name }

    /** 发给模型的工具定义列表。 */
    fun specs(): List<com.luma.local.inference.ToolSpec> =
        tools.map { ToolSpec(it.name, it.description, it.parametersJsonSchema) }

    /** 执行一次调用；任何异常都转成文本结果交给模型，而不是中断整轮对话。 */
    suspend fun execute(call: ToolCallSpec): String {
        val tool = find(call.name) ?: return "工具执行失败：未注册的工具 ${call.name}"
        val result = try {
            tool.run(call.argumentsJson.ifBlank { "{}" })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return "工具执行失败：" + (e.message ?: e.javaClass.simpleName).take(200)
        }
        return if (result.length <= maxResultChars) result else result.take(maxResultChars) + "…（已截断）"
    }
}

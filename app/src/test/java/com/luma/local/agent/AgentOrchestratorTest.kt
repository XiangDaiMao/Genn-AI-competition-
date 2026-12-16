package com.luma.local.agent

import com.luma.local.inference.SeedMessage
import com.luma.local.inference.ToolCallSpec
import com.luma.local.inference.ToolTranscript
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** 按脚本依次返回结果的假模型，并记录每次收到的输入，用来断言编排器传了什么。 */
private class ScriptedLlm(vararg results: AgentRoundResult) : AgentLlm {
    private val queue = ArrayDeque(results.toList())
    val inputs = ArrayList<AgentRound>()
    override suspend fun round(input: AgentRound, onText: suspend (String) -> Unit): AgentRoundResult {
        inputs += input
        val result = queue.removeFirst()
        result.text.chunked(3).forEach { onText(it) }
        return result
    }
}

class AgentOrchestratorTest {

    private val round = AgentRound("sys", listOf(SeedMessage(fromUser = true, text = "之前聊过什么")), "17*23 等于多少？", emptyList(), emptyList())

    private fun registry(vararg tools: AgentTool) = ToolRegistry(tools.toList())

    @Test
    fun `tool call is executed and its result is fed back`() = runBlocking {
        val llm = ScriptedLlm(
            AgentRoundResult("", listOf(ToolCallSpec("c1", "calculator", """{"expression":"17*23"}"""))),
            AgentRoundResult("391", emptyList()),
        )
        val events = ArrayList<AgentEvent>()
        val out = StringBuilder()
        val run = AgentOrchestrator(llm, registry(CalculatorTool), onEvent = { events += it }).run(round) { out.append(it) }
        assertEquals("391", out.toString())
        assertEquals(AgentStopReason.ANSWER, run.stopReason)
        assertEquals(2, run.rounds)
        assertEquals(1, run.steps.size)
        assertEquals("calculator", run.steps[0].tool)
        assertTrue(run.steps[0].ok)
        // 第二轮收到：工具定义 + 第一轮的调用记录与结果
        assertEquals(listOf("calculator"), llm.inputs[0].tools.map { it.name })
        val transcript = llm.inputs[1].transcript
        assertEquals(ToolTranscript.AssistantCalls(listOf(ToolCallSpec("c1", "calculator", """{"expression":"17*23"}"""))), transcript[0])
        assertEquals("391", (transcript[1] as ToolTranscript.ToolResult).content)
        assertEquals("c1", (transcript[1] as ToolTranscript.ToolResult).callId)
        assertTrue(events.any { it is AgentEvent.ToolStarted })
        assertTrue(events.any { it is AgentEvent.ToolFinished && it.ok })
    }

    @Test
    fun `direct answer takes one round and no tools run`() = runBlocking {
        val llm = ScriptedLlm(AgentRoundResult("直接回答", emptyList()))
        val run = AgentOrchestrator(llm, registry(CalculatorTool)).run(round) {}
        assertEquals(1, run.rounds)
        assertEquals(AgentStopReason.ANSWER, run.stopReason)
        assertTrue(run.steps.isEmpty())
    }

    @Test
    fun `unknown or failing tools become error results instead of crashing`() = runBlocking {
        val boom = object : AgentTool {
            override val name = "boom"
            override val description = "always fails"
            override val parametersJsonSchema = """{"type":"object","properties":{}}"""
            override suspend fun run(argumentsJson: String): String = throw IllegalStateException("disk on fire")
        }
        val llm = ScriptedLlm(
            AgentRoundResult("", listOf(ToolCallSpec("a", "ghost", "{}"), ToolCallSpec("b", "boom", "{}"), ToolCallSpec("c", "calculator", "not json"))),
            AgentRoundResult("出错了", emptyList()),
        )
        val run = AgentOrchestrator(llm, registry(boom, CalculatorTool), clock = { 0L }).run(round) {}
        assertEquals(3, run.steps.size)
        assertTrue(run.steps.none { it.ok })
        val results = llm.inputs[1].transcript.filterIsInstance<ToolTranscript.ToolResult>().map { it.content }
        assertTrue(results[0].startsWith(AgentOrchestrator.FAILURE_PREFIX))
        assertTrue(results[1].contains("disk on fire"))
        assertTrue(results[2].startsWith(AgentOrchestrator.FAILURE_PREFIX))
    }

    @Test
    fun `rounds are bounded and end with a forced answer without tools`() = runBlocking {
        val call = AgentRoundResult("", listOf(ToolCallSpec("c", "calculator", """{"expression":"1+1"}""")))
        val llm = ScriptedLlm(call, call, call, AgentRoundResult("收尾回答", emptyList()))
        val run = AgentOrchestrator(llm, registry(CalculatorTool), maxRounds = 3).run(round) {}
        assertEquals(4, run.rounds)
        assertEquals(3, run.toolCalls)
        assertEquals(AgentStopReason.FORCED_ANSWER, run.stopReason)
        assertTrue("收尾一轮不得再带工具", llm.inputs.last().tools.isEmpty())
        assertEquals("收尾回答", run.text)
    }

    @Test
    fun `cancellation is not swallowed`() {
        val cancelling = object : AgentTool {
            override val name = "slow"
            override val description = ""
            override val parametersJsonSchema = """{"type":"object","properties":{}}"""
            override suspend fun run(argumentsJson: String): String = throw CancellationException("user stopped")
        }
        val llm = ScriptedLlm(AgentRoundResult("", listOf(ToolCallSpec("c", "slow", "{}"))), AgentRoundResult("x", emptyList()))
        try {
            runBlocking { AgentOrchestrator(llm, registry(cancelling)).run(round) {} }
            fail("应当向上抛出取消异常")
        } catch (e: Throwable) {
            assertTrue("应当原样抛出取消异常，实际为 ${e.javaClass.simpleName}", e is CancellationException)
        }
    }

    @Test
    fun `registry validates tools and truncates long results`() = runBlocking {
        val chatty = object : AgentTool {
            override val name = "chatty"
            override val description = "long output"
            override val parametersJsonSchema = """{"type":"object","properties":{}}"""
            override suspend fun run(argumentsJson: String): String = "x".repeat(5_000)
        }
        val registry = registry(chatty)
        assertEquals("chatty", registry.specs().single().name)
        assertEquals(2_000 + "…（已截断）".length, registry.execute(ToolCallSpec("c", "chatty", "{}")).length)
        val badName = object : AgentTool {
            override val name = "not allowed!"
            override val description = ""
            override val parametersJsonSchema = """{"type":"object","properties":{}}"""
            override suspend fun run(argumentsJson: String): String = ""
        }
        try {
            ToolRegistry(listOf(badName)); fail("非法工具名应被拒绝")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("非法工具名"))
        }
    }

    @Test
    fun `conversation search tool returns matching snippets`() = runBlocking {
        val tool = ConversationSearchTool { listOf("u" to "我下周要去上海出差", "a" to "上海最近多雨，记得带伞", "u" to "顺便推荐一下餐厅") }
        val out = tool.run("""{"query":"上海 天气","limit":2}""")
        assertTrue(out.contains("上海最近多雨"))
        assertFalse(out.contains("餐厅"))
        assertEquals("没有找到相关内容。", tool.run("""{"query":"量子力学"}"""))
    }
}

class MathExpressionTest {
    private fun eval(s: String) = MathExpression.evaluate(s)

    @Test
    fun `arithmetic precedence and functions`() {
        assertEquals(391.0, eval("17*23"), 1e-9)
        assertEquals(1024.0, eval("2^10"), 1e-9)
        assertEquals(14.0, eval("2+3*4"), 1e-9)
        assertEquals(-8.0, eval("-(2^3)"), 1e-9)
        assertEquals(3.0, eval("3.2 + 1") * 0 + 17 % 14, 1e-9)
        assertEquals(5.0, eval("sqrt(25)"), 1e-9)
        assertEquals(Math.PI, eval("pi"), 1e-12)
        assertEquals(4.0, eval("round(4.4)"), 1e-9)
        assertEquals(5.0, eval("round(4.6)"), 1e-9)
        assertEquals(2.0, eval("max(1,2,3) - min(1,2)"), 1e-9)
        assertEquals(2.0, eval("log10(100)"), 1e-9)
    }

    @Test
    fun `calculator formats results without float noise`() {
        assertEquals("391", MathExpression.format(eval("17*23")))
        assertEquals("0.1", MathExpression.format(eval("1/10")))
        assertEquals("1024", MathExpression.format(eval("2^10")))
    }

    @Test
    fun `malformed or unsafe input is rejected`() {
        listOf("", "1+", "(1+2", "foo(1)", "2/0", "abc", "1 2", "import os").forEach { bad ->
            try {
                MathExpression.evaluate(bad); fail("应拒绝：$bad")
            } catch (e: Exception) {
                // expected: IllegalArgumentException / NumberFormatException
            }
        }
    }
}

class CrewAndLocalAgentTest {

    @Test
    fun `classifier routes tasks by domain`() {
        assertEquals(AgentDomain.CODING, TaskClassifier.classify("帮我写一个 Python 函数实现快速排序"))
        assertEquals(AgentDomain.STUDY, TaskClassifier.classify("高数里的极限概念怎么理解？有没有练习题"))
        assertEquals(AgentDomain.DOCUMENT, TaskClassifier.classify("帮我概括这份合同的关键条款"))
        assertEquals(AgentDomain.RESEARCH, TaskClassifier.classify("这个研究假设该如何设计实验验证？需要哪些文献"))
        assertEquals(AgentDomain.GENERAL, TaskClassifier.classify("今天心情不错"))
        assertEquals(AgentDomain.STUDY, TaskClassifier.classify("解释一下概念"))
    }

    @Test
    fun `review verdict parsing`() {
        assertTrue(ReviewVerdict.parse("PASS").passed)
        assertTrue(ReviewVerdict.parse("  \nPASS\n").passed)
        val revise = ReviewVerdict.parse("REVISE: 缺少结论；第二段没有依据")
        assertFalse(revise.passed)
        assertEquals("缺少结论；第二段没有依据", revise.issues)
        assertTrue("无法识别的输出按通过处理", ReviewVerdict.parse("看起来没问题").passed)
    }

    @Test
    fun `crew revises the draft when the reviewer objects`() = runBlocking {
        var calls = 0
        val seen = ArrayList<AgentRound>()
        val llm = AgentLlm { input, _ -> calls++; seen += input; AgentRoundResult(when (calls) { 1 -> "草案"; 2 -> "REVISE: 缺少结论"; else -> "终稿" }, emptyList()) }
        val stages = ArrayList<AgentEvent>()
        val run = CrewOrchestrator(llm, ToolRegistry(emptyList()), onEvent = { stages += it }).run("帮我写一段排序代码")
        assertEquals(AgentDomain.CODING, run.domain)
        assertEquals("终稿", run.finalText)
        assertEquals("草案", run.draft)
        assertEquals(3, run.modelCalls)
        assertTrue(seen[1].userMessage.contains("草案"))
        assertTrue(seen[2].userMessage.contains("缺少结论"))
        assertTrue(stages.filterIsInstance<AgentEvent.StageChanged>().map { it.label }.containsAll(listOf("专业智能体起草中", "审核智能体检查中", "按审核意见修订中")))
    }

    @Test
    fun `crew stops after review when the draft passes`() = runBlocking {
        val counter = AtomicInteger()
        val llm = AgentLlm { _, _ -> AgentRoundResult(if (counter.incrementAndGet() == 1) "草案" else "PASS", emptyList()) }
        val run = CrewOrchestrator(llm, ToolRegistry(emptyList())).run("帮我订个明早七点的闹钟")
        assertEquals(2, run.modelCalls)
        assertEquals("草案", run.finalText)
        assertEquals(AgentDomain.GENERAL, run.domain)
    }

    @Test
    fun `text protocol parser splits visible text and tool calls`() {
        val (text, calls) = TextProtocolToolParser.parse("""我先算一下。<tool_call>{"name":"calculator","arguments":{"expression":"6*7"}}</tool_call>""")
        assertEquals("我先算一下。", text)
        assertEquals(1, calls.size)
        assertEquals("calculator", calls[0].name)
        assertEquals("""{"expression":"6*7"}""", calls[0].argumentsJson)
        // 未闭合、JSON 不合法的块不当作工具调用
        val broken = TextProtocolToolParser.parse("""<tool_call>{"name":calculator}</tool_call> 以及 <tool_call>{"name":"x"}""")
        assertTrue(broken.second.isEmpty())
        val plain = TextProtocolToolParser.parse("直接回答")
        assertEquals("直接回答", plain.first)
        assertTrue(plain.second.isEmpty())
    }

    @Test
    fun `local agent runs the tool and answers from its result`() = runBlocking {
        val counter = AtomicInteger()
        val prompts = ArrayList<String>()
        val generate: suspend (String) -> kotlinx.coroutines.flow.Flow<String> = { prompt ->
            prompts += prompt
            if (counter.incrementAndGet() == 1) {
                flow { emit("""<tool_call>{"name":"calculator","arguments":{"expression":"6*7"}}</tool_call>""") }
            } else {
                flow { emit("答案是 42") }
            }
        }
        val events = ArrayList<AgentEvent>()
        val out = LocalAgentRunner(ToolRegistry(listOf(CalculatorTool)), onEvent = { events += it }).run("6 乘 7", generate).toList()
        assertEquals(listOf("答案是 42"), out)
        assertEquals(2, prompts.size)
        assertTrue("第二轮提示必须带上工具结果", prompts[1].contains("calculator → 42"))
        assertTrue(events.any { it is AgentEvent.ToolStarted })
    }

    @Test
    fun `local agent gives up after its round budget`() = runBlocking {
        val generate: suspend (String) -> kotlinx.coroutines.flow.Flow<String> = {
            flow { emit("""<tool_call>{"name":"calculator","arguments":{"expression":"1+1"}}</tool_call>""") }
        }
        val out = LocalAgentRunner(ToolRegistry(listOf(CalculatorTool)), maxRounds = 2).run("算一下", generate).toList()
        assertTrue("超限时不应输出半截的工具调用文本", out.isEmpty())
    }
}

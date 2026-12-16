package com.luma.local.experiment

import com.luma.local.domain.PrivacyGuard
import com.luma.local.domain.RouteMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationMetricsTest {

    private fun record(target: String = "LOCAL", success: Boolean = true, first: Long? = 100, tps: Double? = 5.0, arm: String? = null, passed: Boolean = success) =
        GenerationRecord(
            id = "r-$target-$success", startedAtEpochMs = 1L, target = target, reasons = listOf("TASK_SIMPLE"), mode = "AUTO",
            privacyPolicy = "REDACT", model = "m", provider = "p", complexity = 10, firstTokenMs = first, totalMs = 1000,
            inputChars = 20, outputChars = 50, estimatedInputTokens = 10, estimatedOutputTokens = 20, tokensPerSecond = tps,
            peakPssKb = 2048, cloudCharsSent = 0, sensitiveFound = 0, sensitiveRedacted = 0, toolCalls = 0, toolFailures = 0,
            fallbackUsed = false, success = success, passed = passed, error = null, estimatedCostCny = null, agent = "none",
            taskId = null, arm = arm,
        )

    @Test
    fun `trace measures first token latency speed and passes checks`() {
        var now = 1_000L
        val trace = GenerationTrace(
            GenerationMeta("CLOUD", listOf("TASK_COMPLEX"), "AUTO", "REDACT", "glm-5.3", "ZHIPU", 70, inputChars = 100, sensitiveFound = 2),
            clock = { now },
            pssKb = { 1024 },
        )
        trace.cloudCharsSent = 80
        trace.sensitiveRedacted = 2
        now = 1_250L
        trace.onText("第一段")
        now = 1_750L
        trace.onText("第二段")
        now = 1_900L
        val record = trace.finish(success = true, output = "答案是 391", input = "问题", requiredAny = listOf("391"))
        assertEquals(250L, record.firstTokenMs)
        assertEquals(900L, record.totalMs)
        assertEquals(1024L, record.peakPssKb)
        assertEquals(80, record.cloudCharsSent)
        assertEquals(2, record.sensitiveRedacted)
        assertTrue(record.passed)
        assertNull("未配置单价时不估算费用", record.estimatedCostCny)
    }

    @Test
    fun `failed or unchecked output is not passed and no text is stored`() {
        val trace = GenerationTrace(GenerationMeta("LOCAL", emptyList(), "AUTO", "REDACT", "m", "local", 10, inputChars = 5, sensitiveFound = 0))
        val wrong = trace.finish(success = true, output = "结果是 390", requiredAny = listOf("391"))
        assertFalse(wrong.passed)
        assertTrue(wrong.success)
        val failed = trace.finish(success = false, error = "网络超时", output = "")
        assertFalse(failed.success)
        assertEquals("网络超时", failed.error)
        assertNull(failed.firstTokenMs)
        assertFalse(trace.toString().contains("390"))
    }

    @Test
    fun `jsonl round trip keeps every field`() {
        val original = record("CLOUD", success = false, first = null, tps = null, arm = "LOCAL_ONLY", passed = false)
            .copy(reasons = listOf("A", "B"), error = "e,r\"r", taskId = "study-math", fallbackUsed = true, toolCalls = 2, toolFailures = 1, estimatedCostCny = 0.0123)
        assertEquals(original, GenerationRecord.decode(original.encode()))
        assertNull(GenerationRecord.decode("{broken"))
    }

    @Test
    fun `csv has bom stable header and rfc4180 escaping`() {
        val csv = MetricsCsv.encode(listOf(record("CLOUD").copy(reasons = listOf("A,B", "Q\"x"), error = "多行\n第二行", arm = null)))
        assertTrue(csv.startsWith("\uFEFF"))
        val lines = csv.removePrefix("\uFEFF").trimEnd('\r', '\n').split("\r\n")
        assertEquals(2, lines.size)
        assertEquals(MetricsCsv.HEADERS.joinToString(","), lines[0])
        assertTrue(lines[1].contains("\"A,B|Q\"\"x\""))
        assertTrue(lines[1].contains("\"多行\n第二行\""))
        assertEquals(MetricsCsv.HEADERS.size, MetricsCsvTest.countCells(lines[1]))
    }

    @Test
    fun `summary groups by target and computes pass rate per arm`() {
        val stats = MetricsStats.summarize(listOf(record("LOCAL"), record("LOCAL", success = false), record("CLOUD", first = null, tps = 10.0)))
        assertEquals(listOf("CLOUD", "LOCAL"), stats.map { it.target })
        val local = stats.first { it.target == "LOCAL" }
        assertEquals(2, local.count)
        assertEquals(1, local.successCount)
        assertEquals(100.0, local.avgFirstTokenMs!!, 0.0)
        assertEquals(2.0, local.avgPeakPssMb!!, 0.0)
        val rates = MetricsStats.passRateByArm(listOf(record(arm = "AUTO"), record(arm = "AUTO", success = false), record(arm = "LOCAL_ONLY")))
        assertEquals(0.5, rates.getValue("AUTO")!!, 0.0)
        assertEquals(1.0, rates.getValue("LOCAL_ONLY")!!, 0.0)
    }

    @Test
    fun `built-in tasks cover five categories and privacy tasks really trigger the guard`() {
        val tasks = ExperimentTasks.all
        assertEquals(setOf("study", "coding", "document", "research", "privacy"), tasks.map { it.category }.toSet())
        assertEquals(tasks.size, tasks.map { it.id }.toSet().size)
        tasks.filter { it.containsSensitive }.forEach { assertTrue(it.id, PrivacyGuard.scan(it.prompt).hasSensitive) }
        tasks.filterNot { it.containsSensitive }.forEach { assertFalse(it.id, PrivacyGuard.scan(it.prompt).hasSensitive) }
        assertEquals(listOf(RouteMode.LOCAL_ONLY, RouteMode.CLOUD_ONLY, RouteMode.AUTO), ExperimentTasks.defaultArms)
        assertEquals(listOf("391"), ExperimentTasks.byId("study-math")!!.requiredAny)
    }

    private object MetricsCsvTest {
        fun countCells(line: String): Int {
            var count = 0
            var quoted = false
            var i = 0
            while (i < line.length) {
                val c = line[i]
                when {
                    c == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> i++
                    c == '"' -> quoted = !quoted
                    c == ',' && !quoted -> count++
                    else -> Unit
                }
                i++
            }
            return count + 1
        }
    }
}

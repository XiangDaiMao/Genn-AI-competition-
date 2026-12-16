package com.luma.local

import com.luma.local.data.repo.MemoryRepository
import com.luma.local.data.repo.VirtualPhoneRepository
import com.luma.local.domain.SparkPolicy
import com.luma.local.domain.VirtualAgentRecord
import com.luma.local.domain.VirtualAgentTool
import com.luma.local.domain.VirtualMemo
import com.luma.local.domain.VirtualPhoneAIExchange
import com.luma.local.domain.VirtualPhoneBox
import com.luma.local.domain.VirtualPhonePolicy
import com.luma.local.domain.VirtualPhonePrompts
import com.luma.local.domain.VirtualSmsMessage
import com.luma.local.domain.VirtualSmsThread
import com.luma.local.domain.VirtualWishItem
import com.luma.local.util.formatRelativeTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 压力与健壮性测试（不新增功能，只验证既有行为在极端输入下不崩、不丢、不串）。
 *
 * 覆盖四个方向：
 * 1. 批量写入：id 唯一性（历史实现「毫秒 + 随机」在批量下会撞号）、容量上限、落盘后重新加载完整性；
 * 2. 数据损坏：box 文件 / 全局设置被写坏后能回落到默认值并自愈；
 * 3. 并发：多协程同时 load/save 同一份 box，文件始终可解析；
 * 4. 极端输入：超长文本（含引号/换行/控制字符/emoji）往返、模型输出垃圾解析、时间与去重边界。
 */
class StressRobustnessTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun repo(folder: File = tmp.root) = VirtualPhoneRepository(folder)

    // ---------- 1. 批量写入 ----------

    @Test
    fun bulkWishInsertKeepsIdsUnique() = runBlocking {
        // 应用内只有一个 VirtualPhoneRepository 实例（AppContainer 持有），因此 id 唯一性按实例验证。
        val r = repo()
        var box = VirtualPhoneBox(identityId = 7L, roleId = 8L)
        repeat(400) { i ->
            box = r.addWish(box, VirtualWishItem(title = "心愿 $i"))
        }
        assertEquals(400, box.wishes.size)
        // 撞号会让删除/编辑命中错误条目，并让备份出现重复 id。
        assertEquals(400, box.wishes.map { it.id }.toSet().size)
    }

    @Test
    fun bulkInsertSurvivesReloadFromDisk() = runBlocking {
        val writer = repo()
        var box = VirtualPhoneBox(identityId = 3L, roleId = 4L)
        repeat(150) { i -> box = writer.addMemo(box, VirtualMemo(title = "备忘 $i", body = "内容 $i")) }
        // 换一个实例强制从磁盘重新解析，验证 JSON 编解码无损。
        val reloaded = repo().load(3L, 4L)
        assertEquals(150, reloaded.memos.size)
        assertEquals("备忘 149", reloaded.memos.first().title)
        assertEquals(150, reloaded.memos.map { it.id }.toSet().size)
    }

    @Test
    fun aiExchangeMassInsertKeepsOnlyRecentSixty() = runBlocking {
        var box = VirtualPhoneBox(identityId = 1L, roleId = 2L)
        val r = repo()
        repeat(200) { i -> box = r.addAiExchange(box, VirtualPhoneAIExchange(question = "问$i", answer = "答$i")) }
        assertEquals(VirtualPhonePolicy.MAX_AI_EXCHANGES, box.aiExchanges.size)
        assertEquals("问199", box.aiExchanges.last().question)
    }

    @Test
    fun bulkIdsAreUniqueAndDescending() = runBlocking {
        val r = repo()
        var box = VirtualPhoneBox(identityId = 9L, roleId = 10L)
        repeat(200) { i -> box = r.addAgentRecord(box, VirtualAgentRecord(tool = VirtualAgentTool.MOOD, text = "记录$i")) }
        val ids = box.agentRecords.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        // 记录按「新→旧」前置排列，id 单调递增 ⇒ 列表内 id 应严格递减。
        assertTrue(ids.zipWithNext().all { (newer, older) -> newer > older })
    }

    // ---------- 2. 数据损坏 ----------

    @Test
    fun corruptBoxFileFallsBackAndSelfHeals() = runBlocking {
        val r = repo()
        File(tmp.root, "virtual_phones").mkdirs()
        File(tmp.root, "virtual_phones/5_6.json").writeText("{ 这不是 JSON ((( ", Charsets.UTF_8)
        val loaded = r.load(5L, 6L)
        assertEquals(5L, loaded.identityId)
        assertEquals(6L, loaded.roleId)
        assertTrue(loaded.memos.isEmpty())
        // 坏文件之后仍可正常写入并重新读回。
        val updated = r.addMemo(loaded, VirtualMemo(title = "自愈", body = "b"))
        assertEquals(1, repo().load(5L, 6L).memos.size)
        assertEquals("自愈", updated.memos.first().title)
    }

    @Test
    fun corruptSettingsFileFallsBackToDefaults() = runBlocking {
        val r = repo()
        File(tmp.root, "virtual_phones").mkdirs()
        File(tmp.root, "virtual_phones/settings.json").writeText("\u0000乱码", Charsets.UTF_8)
        val settings = r.loadSettings()
        assertFalse(settings.allowAutoSmsUpdate)
        assertEquals(VirtualPhonePolicy.AUTO_SMS_COOLDOWN_MINUTES, settings.autoSmsCooldownMinutes)
    }

    @Test
    fun emptyBoxFileLoadsWithoutError() = runBlocking {
        val r = repo()
        File(tmp.root, "virtual_phones").mkdirs()
        File(tmp.root, "virtual_phones/11_12.json").writeText("", Charsets.UTF_8)
        val loaded = r.load(11L, 12L)
        assertTrue(loaded.smsThreads.isEmpty() && loaded.wishes.isEmpty())
    }

    // ---------- 3. 并发 ----------

    @Test
    fun concurrentLoadSaveNeverCorruptsFile() = runBlocking {
        val r = repo()
        val jobs = (0 until 16).map { worker ->
            async(Dispatchers.IO) {
                repeat(25) { n ->
                    val box = r.load(21L, 22L)
                    r.save(box.copy(memos = box.memos + VirtualMemo(title = "w$worker-$n", body = "b")))
                }
            }
        }
        jobs.awaitAll()
        // 换实例从磁盘读：文件必须仍是合法 JSON，且结构完整。
        val final = repo().load(21L, 22L)
        assertEquals(21L, final.identityId)
        assertEquals(22L, final.roleId)
        assertTrue(final.memos.isNotEmpty())
        // 并发写是「后写覆盖」，不保证条数；但每条落盘记录的字段必须完整。
        assertTrue(final.memos.all { it.title.isNotBlank() && it.body == "b" })
    }

    // ---------- 4. 极端输入 ----------

    @Test
    fun oversizedTextRoundTripsExactly() = runBlocking {
        val hostile = buildString {
            append("引号\"反斜杠\\换行\n制表\t控制\u0001字符🎭emoji")
            repeat(400) { append("内容片段$it；") }
        }
        val r = repo()
        var box = VirtualPhoneBox(identityId = 13L, roleId = 14L)
        box = r.addSmsThread(box, VirtualSmsThread(partnerRoleId = 15L, partnerName = "对方"))
        val threadId = box.smsThreads.first().id
        box = r.addSmsMessage(
            box,
            threadId,
            VirtualSmsMessage(senderRoleId = 15L, senderName = "对方", text = hostile, isIncoming = true),
        )
        val reloaded = repo().load(13L, 14L)
        val text = reloaded.smsThreads.first().messages.first().text
        assertEquals(hostile, text)
    }

    @Test
    fun generatedSmsWithManyMessagesStaysConsistent() = runBlocking {
        val r = repo()
        var box = VirtualPhoneBox(identityId = 31L, roleId = 32L)
        val batch = (0 until 40).map { i ->
            VirtualSmsMessage(senderRoleId = 33L, senderName = "对方", text = "第 $i 条", isIncoming = i % 2 == 0)
        }
        box = r.addSmsGenerated(box, partnerRoleId = 33L, partnerName = "对方", worldId = 34L, messages = batch)
        // 同一「伙伴 × 世界观」再生成一批：追加而不是新建会话。
        box = r.addSmsGenerated(box, partnerRoleId = 33L, partnerName = "对方", worldId = 34L, messages = batch)
        assertEquals(1, box.smsThreads.size)
        assertEquals(80, box.smsThreads.first().messages.size)
        assertEquals(80, box.smsThreads.first().messages.map { it.id }.toSet().size)
    }

    @Test
    fun parseSmsNeverThrowsOnGarbage() {
        val inputs = listOf(
            "",
            "```",
            "[IN]",
            "[OUT]   ",
            "\r\n\r\n[in] 带空格 \r\n[OUT] 回复\r\n",
            "完全没有标签的一大段话".repeat(200),
        )
        for (raw in inputs) {
            val messages = VirtualPhonePrompts.parseSms(raw, 1L, "甲", 2L, "乙")
            // 垃圾输入允许解析出 0 条，但不允许抛异常，也不允许产出空文本消息。
            assertTrue(messages.all { it.text.isNotBlank() })
        }
    }

    @Test
    fun parseListingsNeverThrowsOnGarbage() {
        val inputs = listOf("", "```json\n```", "[", "{}", "标题：只有标题", "价格：¥ 条件： 故事：")
        for (raw in inputs) {
            VirtualPhonePrompts.parseListings(raw) // 允许为空列表，禁止抛异常
        }
    }

    @Test
    fun parseMemoNeverThrowsOnGarbage() {
        val inputs = listOf("", "```", "{}", "标题：", "正文：", "分类：未知分类\n标题：x")
        for (raw in inputs) {
            VirtualPhonePrompts.parseMemo(raw) // 允许 null，禁止抛异常
        }
    }

    @Test
    fun wishDuplicateDetectionUnderBulk() {
        val existing = (0 until 500).map { VirtualWishItem(title = "心愿 $it") }
        assertTrue(VirtualPhonePolicy.isDuplicateWishTitle(existing, " 心愿 5 "))
        assertTrue(VirtualPhonePolicy.isDuplicateWishTitle(existing, "心愿 499"))
        assertFalse(VirtualPhonePolicy.isDuplicateWishTitle(existing, "心愿 500"))
    }

    @Test
    fun relativeTimeHandlesExtremeTimestamps() {
        val now = System.currentTimeMillis()
        assertEquals("", formatRelativeTime(0L, now))
        assertEquals("", formatRelativeTime(-5L, now))
        assertEquals("刚刚", formatRelativeTime(now - 30_000L, now))
        assertTrue(formatRelativeTime(now - 3_600_000L * 2, now).isNotEmpty())
        assertTrue(formatRelativeTime(now - 86_400_000L * 2, now).isNotEmpty())
        // 未来时间（时钟回拨）不得抛出异常。
        assertTrue(formatRelativeTime(Long.MAX_VALUE / 2, now).isNotEmpty())
    }

    @Test
    fun dedupeKeyNormalizesWhitespaceAtScale() {
        val a = MemoryRepository.dedupeKey(1L, 2L, "a\t b\n\nc")
        val b = MemoryRepository.dedupeKey(1L, 2L, "  a b c  ")
        assertEquals(a, b)
        val huge = "片段 ".repeat(2_000)
        val key = MemoryRepository.dedupeKey(null, null, huge)
        assertTrue(key.startsWith("0|0|"))
        assertTrue(key.length > 1_000)
    }

    @Test
    fun dayKeyIsStableUnderRepeatedCalls() {
        val fixed = 1_795_400_000_000L
        val keys = (0 until 5_000).map { SparkPolicy.dayKey(fixed) }.toSet()
        assertEquals(1, keys.size)
        assertTrue(SparkPolicy.dayKey(fixed) != SparkPolicy.dayKey(fixed + 86_400_000L))
    }
}

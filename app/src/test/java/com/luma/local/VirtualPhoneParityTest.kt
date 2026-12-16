package com.luma.local

import com.luma.local.data.repo.VirtualPhoneRepository
import com.luma.local.domain.VirtualAgentRecord
import com.luma.local.domain.VirtualAgentTool
import com.luma.local.domain.VirtualDiaryEntry
import com.luma.local.domain.VirtualHeartSample
import com.luma.local.domain.VirtualListing
import com.luma.local.domain.VirtualMemo
import com.luma.local.domain.VirtualMemoCategory
import com.luma.local.domain.VirtualPhoneAIExchange
import com.luma.local.domain.VirtualPhoneBox
import com.luma.local.domain.VirtualPhonePolicy
import com.luma.local.domain.VirtualPhonePrompts
import com.luma.local.domain.VirtualPhoneSettings
import com.luma.local.domain.VirtualPhoneSmsEligibility
import com.luma.local.domain.VirtualSmsMessage
import com.luma.local.domain.VirtualSmsThread
import com.luma.local.domain.VirtualWishItem
import com.luma.local.domain.WorldRelationship
import com.luma.local.domain.WorldRelationshipKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Android「TA 的手机」与 iOS VirtualPhonePolicy / ChatStore 虚拟手机契约的对齐测试。
 * 覆盖：提示词关键契约行、三个新解析器、心愿去重、语境校验、关系制短信资格、
 * 仓储 JSON 往返（含旧格式兼容）、容量上限与插入顺序、全局设置持久化。
 */
class VirtualPhoneParityTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // ---- 提示词契约 ----

    @Test
    fun smsPromptCarriesWorldRelationsAndStrictOutputFormat() {
        val prompt = VirtualPhonePrompts.sms(
            ownerName = "安清", partnerName = "海蓝",
            worldTitle = "海蓝中学", worldSummary = "近未来的滨海城市，故事围绕校园与旧案展开。",
            relations = listOf("- 与「海蓝」：朋友（双向）"),
            ownerPersonality = "冷静克制", partnerPersonality = "开朗直率",
            memorySnippet = "一起修好了机车",
        )
        assertTrue(prompt.contains("请你虚构角色「安清」与同世界观关系角色「海蓝」之间的日常手机短信往来"))
        assertTrue(prompt.contains("所属世界观：海蓝中学"))
        assertTrue(prompt.contains("世界观关系：- 与「海蓝」：朋友（双向）"))
        assertTrue(prompt.contains("最近记忆线索：一起修好了机车"))
        assertTrue(prompt.contains("[OUT] 安清 发送给对方的短信正文"))
        assertTrue(prompt.contains("[IN] 海蓝 回复给安清 的短信正文"))
    }

    @Test
    fun listingsPromptKeepsPipeFormatAndEmptyContextLines() {
        val prompt = VirtualPhonePrompts.listings(
            ownerName = "安清", ownerPersonality = "冷静",
            worldTitle = null, worldSummary = null, chatLines = "", memorySnippet = "",
        )
        assertTrue(prompt.contains("上架 2 件符合最近经历与设定的虚构闲置物品"))
        assertTrue(prompt.contains("物品名称 | 虚构标价"))
        // 无世界观 / 无记忆 / 无聊天时不出现对应语境行
        assertFalse(prompt.contains("所在世界观："))
        assertFalse(prompt.contains("相关记忆："))
        assertFalse(prompt.contains("最近聊天："))
    }

    @Test
    fun memoPromptRequiresThreeFieldOutput() {
        val prompt = VirtualPhonePrompts.memo(
            ownerName = "安清", ownerPersonality = "冷静",
            worldTitle = "海蓝中学", chatLines = "用户: 今天去哪", memorySnippet = "",
        )
        assertTrue(prompt.contains("CATEGORY: checklist 或 inspiration 或 plan 或 misc"))
        assertTrue(prompt.contains("TITLE: 一句简短标题"))
        assertTrue(prompt.contains("BODY: 备忘录具体正文或分点清单"))
        assertTrue(prompt.contains("世界观：海蓝中学"))
    }

    @Test
    fun phoneAIPromptIsAssistantNotRoleplayAndCarriesHistory() {
        val history = listOf(VirtualPhoneAIExchange(question = "旧问题", answer = "旧回答"))
        val prompt = VirtualPhonePrompts.phoneAI(
            ownerName = "安清", ownerBackground = "刑侦支队新人",
            worldTitle = null, memorySnippet = "记得机车的型号",
            history = history, question = "明天适合出门吗？",
        )
        assertTrue(prompt.contains("你是虚构人物「安清」手机里的 AI 助手，正在与 TA 对话，而不是扮演 TA"))
        assertTrue(prompt.contains("所属世界观：未指定"))
        assertTrue(prompt.contains("此前与你的问答："))
        assertTrue(prompt.contains("角色：旧问题"))
        assertTrue(prompt.contains("手机 AI：旧回答"))
        assertTrue(prompt.contains("TA 的最新问题：明天适合出门吗？"))
    }

    // ---- 解析器 ----

    @Test
    fun parseSmsHandlesTagsNamePrefixesCapsAndMaxFour() {
        val longText = "长".repeat(200)
        val raw = """
            [OUT] 今天下班一起走？
            [in] 好呀，老地方见
            海蓝: 我带伞了
            安清：收到
            [OUT] 这条应该被丢弃
        """.trimIndent()
        val messages = VirtualPhonePrompts.parseSms(raw, ownerRoleId = 1L, ownerName = "安清", partnerRoleId = 2L, partnerName = "海蓝")
        assertEquals(4, messages.size)
        assertEquals("今天下班一起走？", messages[0].text)
        assertFalse(messages[0].isIncoming)
        assertEquals(1L, messages[0].senderRoleId)
        assertTrue(messages[1].isIncoming)
        assertEquals(2L, messages[1].senderRoleId)
        assertEquals("我带伞了", messages[2].text)
        assertEquals("收到", messages[3].text)
        assertEquals(false, messages[0].isManual)

        val capped = VirtualPhonePrompts.parseSms("[OUT] $longText", 1L, "安清", 2L, "海蓝")
        assertEquals(160, capped.single().text.length)
    }

    @Test
    fun parseListingsAppliesDefaultsSkipsHeaderAndCapsAtThree() {
        val raw = """
            - 旧机车手套 | ¥45 | 九成新 | 陪我跑过整条海岸线，现在换了新的。
            物品名称 | 虚构标价 | 成色 | 故事
            便携咖啡壶 |  |  | 出掉它是因为学会了手冲。
            蓝牙音箱 | 换一杯热拿铁 | 八成新 | 音质还在，只是换了更大的。
            第四件 | ¥1 | 全新 | 不应出现
        """.trimIndent()
        val items = VirtualPhonePrompts.parseListings(raw)
        assertEquals(3, items.size)
        assertEquals("旧机车手套", items[0].title)
        assertEquals("面议 / 虚构交换", items[1].priceText)
        assertEquals("九成新", items[1].condition)
        assertEquals(false, items[0].isManual)
    }

    @Test
    fun parseMemoReadsCategoryTitleBodyAndContinuationLines() {
        val raw = """
            CATEGORY: plan
            TITLE: 周末检修机车
            BODY: 先换机油
            再检查刹车片
            最后试骑一圈
        """.trimIndent()
        val memo = VirtualPhonePrompts.parseMemo(raw)!!
        assertEquals(VirtualMemoCategory.PLAN, memo.category)
        assertEquals("周末检修机车", memo.title)
        assertEquals("先换机油\n再检查刹车片\n最后试骑一圈", memo.body)
        assertEquals(false, memo.isManual)

        val untitled = VirtualPhonePrompts.parseMemo("BODY: 只有一行正文")!!
        assertEquals("随手备忘", untitled.title)
        assertNull(VirtualPhonePrompts.parseMemo("TITLE: 没有正文"))
    }

    // ---- 策略 ----

    @Test
    fun wishDedupeIgnoresCaseAndWhitespace() {
        val existing = listOf(VirtualWishItem(title = "去看海"))
        assertTrue(VirtualPhonePolicy.isDuplicateWishTitle(existing, " 去看海 "))
        assertFalse(VirtualPhonePolicy.isDuplicateWishTitle(existing, "去看山"))
        val english = listOf(VirtualWishItem(title = "Road Trip"))
        assertTrue(VirtualPhonePolicy.isDuplicateWishTitle(english, "road trip"))
    }

    @Test
    fun listingContextNeedsDialogueOrMemoryOrWorldSummary() {
        assertFalse(VirtualPhonePolicy.hasListingContext(false, false, null))
        assertFalse(VirtualPhonePolicy.hasListingContext(false, false, "  "))
        assertTrue(VirtualPhonePolicy.hasListingContext(true, false, null))
        assertTrue(VirtualPhonePolicy.hasListingContext(false, true, null))
        assertTrue(VirtualPhonePolicy.hasListingContext(false, false, "海蓝中学"))
    }

    @Test
    fun smsEligibilityUsesVisibleRelationshipsNotAllMembers() {
        val members = setOf(1L, 2L, 3L)
        val relations = listOf(
            WorldRelationship(sourceRoleId = 1L, targetRoleId = 2L, kind = WorldRelationshipKind.FRIEND),
            WorldRelationship(sourceRoleId = 2L, targetRoleId = 3L, kind = WorldRelationshipKind.COMRADE, isBidirectional = false),
        )
        // 角色 1 与 2 是双向朋友 → 伙伴只有 2，不会把全体成员当伙伴
        val ready = VirtualPhonePolicy.smsEligibility("海蓝中学", members, relations, ownerRoleId = 1L)
        assertTrue(ready is VirtualPhoneSmsEligibility.Ready)
        assertEquals(listOf(2L), (ready as VirtualPhoneSmsEligibility.Ready).partnerRoleIds)
        // 角色 3 只是单向关系的终点 → 看不到该关系 → 阻塞
        val blocked = VirtualPhonePolicy.smsEligibility("海蓝中学", members, relations, ownerRoleId = 3L)
        assertTrue(blocked is VirtualPhoneSmsEligibility.BlockedMissingRelations)
        // 无世界观 / 无关系
        assertTrue(VirtualPhonePolicy.smsEligibility(null, members, relations, 1L) is VirtualPhoneSmsEligibility.BlockedMissingWorld)
        assertTrue(VirtualPhonePolicy.smsEligibility("海蓝中学", members, emptyList(), 1L) is VirtualPhoneSmsEligibility.BlockedMissingRelations)
    }

    // ---- 仓储 ----

    private fun fullBox(): VirtualPhoneBox = VirtualPhoneBox(
        identityId = 7L, roleId = 9L,
        smsThreads = listOf(
            VirtualSmsThread(
                id = 11L, partnerRoleId = 2L, partnerName = "海蓝", worldId = 5L,
                messages = listOf(
                    VirtualSmsMessage(id = 12L, senderRoleId = 2L, senderName = "海蓝", text = "在吗", isIncoming = true, isManual = false, writtenToMemory = true),
                ),
            ),
        ),
        listings = listOf(VirtualListing(id = 13L, title = "手套", priceText = "¥45", condition = "九成新", story = "海岸线", isManual = false)),
        memos = listOf(VirtualMemo(id = 14L, title = "检修", body = "换机油", category = VirtualMemoCategory.PLAN, isPinned = true, isManual = false)),
        diary = listOf(VirtualDiaryEntry(id = 15L, title = "今日心事", body = "今天很安静", mood = "平静", isManual = false)),
        heartSamples = listOf(VirtualHeartSample(id = 16L, bpm = 76, mood = "平静", note = "剧情模拟")),
        agentRecords = listOf(VirtualAgentRecord(id = 17L, tool = VirtualAgentTool.MOOD, text = "心情观察")),
        aiExchanges = listOf(VirtualPhoneAIExchange(id = 18L, question = "明天适合出门吗", answer = "适合")),
        wishes = listOf(VirtualWishItem(id = 19L, title = "去看海", note = "一直想看", isFulfilled = true, fulfilledAt = 123L, isGenerated = true)),
        lastSmsGeneratedAt = 999L,
    )

    @Test
    fun repositoryRoundTripPreservesEveryVirtualPhoneApp() = runBlocking {
        val filesDir = tmp.newFolder("files")
        val repo = VirtualPhoneRepository(filesDir)
        val original = fullBox()
        repo.save(original)
        // 用新实例强制走磁盘解码路径
        val decoded = VirtualPhoneRepository(filesDir).load(7L, 9L)
        assertEquals(original, decoded)
    }

    @Test
    fun repositoryDecodesLegacyJsonWithoutNewFields() = runBlocking {
        val filesDir = tmp.newFolder("legacy")
        val phonesDir = java.io.File(filesDir, "virtual_phones").apply { mkdirs() }
        java.io.File(phonesDir, "1_2.json").writeText(
            """
            {"identityId":1,"roleId":2,
             "smsThreads":[{"id":3,"partnerRoleId":4,"partnerName":"旧伙伴","worldId":0,"updatedAt":5,
               "messages":[{"id":6,"senderRoleId":4,"senderName":"旧伙伴","text":"旧短信","createdAt":7,"isIncoming":true}]}],
             "listings":[{"id":8,"title":"旧物","priceText":"¥1","condition":"八成新","story":"旧故事","createdAt":9}],
             "memos":[{"id":10,"title":"旧备忘","body":"旧正文","category":"misc","updatedAt":11,"isPinned":false}]}
            """.trimIndent(),
            Charsets.UTF_8,
        )
        val box = VirtualPhoneRepository(filesDir).load(1L, 2L)
        assertEquals(1, box.smsThreads.size)
        assertNull(box.smsThreads[0].messages[0].isManual)
        assertTrue(box.diary.isEmpty())
        assertTrue(box.aiExchanges.isEmpty())
        assertTrue(box.wishes.isEmpty())
        assertNull(box.lastSmsGeneratedAt)
    }

    @Test
    fun agentRecordsKeepLatest90AndAiExchangesKeepLatest60() = runBlocking {
        val repo = VirtualPhoneRepository(tmp.newFolder("caps"))
        var box = repo.load(1L, 1L)
        repeat(95) { i ->
            box = repo.addAgentRecord(box, VirtualAgentRecord(tool = VirtualAgentTool.SCHEDULE, text = "记录$i"))
        }
        assertEquals(90, box.agentRecords.size)
        assertEquals("记录94", box.agentRecords.first().text)
        repeat(65) { i ->
            box = repo.addAiExchange(box, VirtualPhoneAIExchange(question = "问$i", answer = "答$i"))
        }
        assertEquals(60, box.aiExchanges.size)
        assertEquals("问64", box.aiExchanges.last().question)
        assertEquals("问5", box.aiExchanges.first().question)
    }

    @Test
    fun generatedSmsUpsertsThreadByPartnerAndWorld() = runBlocking {
        val repo = VirtualPhoneRepository(tmp.newFolder("sms"))
        var box = repo.load(1L, 1L)
        val msgs = listOf(VirtualSmsMessage(senderRoleId = 1L, senderName = "安清", text = "第一条", isIncoming = false, isManual = false))
        box = repo.addSmsGenerated(box, partnerRoleId = 2L, partnerName = "海蓝", worldId = 5L, messages = msgs)
        assertEquals(1, box.smsThreads.size)
        val firstAt = box.lastSmsGeneratedAt
        assertTrue(firstAt != null && firstAt > 0L)
        box = repo.addSmsGenerated(box, 2L, "海蓝", 5L, listOf(VirtualSmsMessage(senderRoleId = 2L, senderName = "海蓝", text = "第二条", isIncoming = true, isManual = false)))
        assertEquals(1, box.smsThreads.size)
        assertEquals(2, box.smsThreads[0].messages.size)
        // 不同世界观 → 新会话插到列表头部
        box = repo.addSmsGenerated(box, 2L, "海蓝", 6L, msgs)
        assertEquals(2, box.smsThreads.size)
        assertEquals(6L, box.smsThreads[0].worldId)
    }

    @Test
    fun deletingLastSmsMessageRemovesEmptyThread() = runBlocking {
        val repo = VirtualPhoneRepository(tmp.newFolder("del"))
        var box = fullBox()
        repo.save(box)
        box = repo.deleteSmsMessage(box, threadId = 11L, messageId = 12L)
        assertTrue(box.smsThreads.isEmpty())
    }

    @Test
    fun listingsAndMemosArePrependedLikeIOS() = runBlocking {
        val repo = VirtualPhoneRepository(tmp.newFolder("prepend"))
        var box = repo.load(1L, 1L)
        box = repo.addListing(box, VirtualListing(title = "第一件", priceText = "", condition = "", story = "s"))
        box = repo.addListing(box, VirtualListing(title = "第二件", priceText = "", condition = "", story = "s"))
        assertEquals("第二件", box.listings.first().title)
        box = repo.addMemo(box, VirtualMemo(title = "第一条", body = "b"))
        box = repo.addMemo(box, VirtualMemo(title = "第二条", body = "b"))
        assertEquals("第二条", box.memos.first().title)
        // AI 批量上架：整组插头部且保持解析顺序（对齐 iOS insert(contentsOf:at:0)）
        box = repo.addListingsGenerated(
            box,
            listOf(
                VirtualListing(title = "批量A", priceText = "", condition = "", story = "s"),
                VirtualListing(title = "批量B", priceText = "", condition = "", story = "s"),
            ),
        )
        assertEquals(listOf("批量A", "批量B", "第二件", "第一件"), box.listings.map { it.title })
    }

    @Test
    fun heartAndAgentPromptsKeepContextLinesEvenWhenEmpty() {
        val role = com.luma.local.domain.Role(id = 1L, name = "安清", personality = "冷静", background = "刑侦新人")
        val heart = VirtualPhonePrompts.heart(role, worldTitle = null, dialogue = "")
        assertTrue(heart.contains("近期对话：\n"))
        val agent = VirtualPhonePrompts.agent(
            role = role, tool = VirtualAgentTool.MOOD, worldTitle = null,
            dialogue = "", memories = "", relatedPeople = "",
        )
        assertTrue(agent.contains("角色记忆：\n"))
        assertTrue(agent.contains("最近对话：\n"))
        assertTrue(agent.contains("已知相关人物：无"))
        val wish = VirtualPhonePrompts.wish(role, worldTitle = null, dialogue = "", memories = "", existingTitles = emptyList())
        assertTrue(wish.contains("记忆：\n"))
        assertTrue(wish.contains("最近对话：\n"))
        assertTrue(wish.contains("已有心愿（不要重复）：\n"))
    }

    @Test
    fun virtualPhoneSettingsPersistAcrossInstances() = runBlocking {
        val filesDir = tmp.newFolder("settings")
        val repo = VirtualPhoneRepository(filesDir)
        assertEquals(VirtualPhoneSettings(), repo.loadSettings())
        repo.saveSettings(VirtualPhoneSettings(allowAutoSmsUpdate = true, autoSmsCooldownMinutes = 30))
        val reopened = VirtualPhoneRepository(filesDir).loadSettings()
        assertTrue(reopened.allowAutoSmsUpdate)
        assertEquals(30, reopened.autoSmsCooldownMinutes)
    }
}
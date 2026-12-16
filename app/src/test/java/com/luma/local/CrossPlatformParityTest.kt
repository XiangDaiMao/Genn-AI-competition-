package com.luma.local

import com.luma.local.data.db.MemoryEntryEntity
import com.luma.local.data.repo.MemoryRepository
import com.luma.local.domain.AccentTint
import com.luma.local.domain.ChatWallpaperStyle
import com.luma.local.domain.WallpaperPalette
import com.luma.local.domain.GroupChatMessageData
import com.luma.local.domain.GroupChatPolicy
import com.luma.local.domain.GroupMember
import com.luma.local.domain.GroupReplyMode
import com.luma.local.domain.GroupSenderKind
import com.luma.local.domain.VirtualPhonePolicy
import com.luma.local.domain.VirtualPhoneSmsEligibility
import com.luma.local.domain.ConversationSparkState
import com.luma.local.domain.LocalTokenEstimator
import com.luma.local.domain.LocationCardPolicy
import com.luma.local.domain.LumaSettings
import com.luma.local.domain.SparkPolicy
import com.luma.local.domain.ThoughtLinkPolicy
import com.luma.local.inference.AnswerTextFilter
import com.luma.local.inference.splitThinkingAndAnswer
import com.luma.local.ui.chat.ChatViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class CrossPlatformParityTest {

    @Test
    fun answerTextFilterSeparatesThinkingAndVisibleAnswerAcrossSplitChunks() {
        val filter = AnswerTextFilter()
        val out = StringBuilder()
        val thinking = StringBuilder()
        val chunks = listOf("<thi", "nk>先分析一下", "情绪</th", "ink>你好呀！")
        for (chunk in chunks) {
            out.append(filter.accept(chunk))
            thinking.append(filter.takeThinking())
        }
        out.append(filter.finish())
        thinking.append(filter.takeThinking())
        assertEquals("先分析一下情绪", thinking.toString())
        assertEquals("你好呀！", out.toString())
    }

    @Test
    fun splitThinkingAndAnswerCapturesUnclosedThinkingWithoutLeakingToAnswer() {
        val (thinking, answer) = splitThinkingAndAnswer("<think>思考未结束内容")
        assertEquals("思考未结束内容", thinking)
        assertEquals("", answer)
    }

    @Test
    fun memoryScopeMatchesCurrentRoleAndWorldWithoutLeakingArchivedWorlds() {
        val global = MemoryEntryEntity(id = 1, identityId = 1, roleId = null, worldId = null, content = "全局偏好")
        val roleGlobal = MemoryEntryEntity(id = 2, identityId = 1, roleId = 10, worldId = null, content = "角色通用记忆")
        val worldA = MemoryEntryEntity(id = 3, identityId = 1, roleId = 10, worldId = 100, content = "世界A剧情")
        val worldB = MemoryEntryEntity(id = 4, identityId = 1, roleId = 10, worldId = 200, content = "世界B剧情")
        val otherRole = MemoryEntryEntity(id = 5, identityId = 1, roleId = 20, worldId = 100, content = "另一角色记忆")

        val matchedInA = MemoryRepository.matchingMemories(
            listOf(global, roleGlobal, worldA, worldB, otherRole),
            roleId = 10L,
            currentWorldId = 100L,
        ).map { it.id }

        assertEquals(listOf(1L, 2L, 3L), matchedInA)
        assertFalse(4L in matchedInA)
        assertFalse(5L in matchedInA)

        // When the role leaves World A (currentWorldId = null), World A's memory must NOT leak into global scope.
        val matchedNoWorld = MemoryRepository.matchingMemories(
            listOf(global, roleGlobal, worldA),
            roleId = 10L,
            currentWorldId = null,
        ).map { it.id }
        assertEquals(listOf(1L, 2L), matchedNoWorld)
    }

    @Test
    fun memoryDedupeKeyNormalizesWhitespaceAndCase() {
        val k1 = MemoryRepository.dedupeKey(10L, 100L, "  喜欢   Oolong Tea ")
        val k2 = MemoryRepository.dedupeKey(10L, 100L, "喜欢 oolong tea")
        assertEquals(k1, k2)
    }

    @Test
    fun settingsDefaultsAlignWithIosSwitches() {
        val defaults = LumaSettings()
        assertTrue(defaults.showProviderThinking)
        assertTrue(defaults.showHomeDivination)
        assertTrue(defaults.replyAssistEnabled)
        assertTrue(defaults.sparkEnabled)
        assertTrue(defaults.autoRoleLikesEnabled)
        assertEquals(AccentTint.BLUE, defaults.accentTint)
        assertEquals(ChatWallpaperStyle.LUMA, defaults.chatWallpaper)
        assertEquals(3, defaults.defaultThoughtLinkTurns)
        assertEquals(3, defaults.autoRoleLikesMax)
    }

    @Test
    fun quickReplySuggestionCountAlignsWithIosReplyAssist() {
        // iOS ReplyAssistPolicy: maxSuggestions=4、每条 28 字、parse 上限 50。
        assertEquals(4, ChatViewModel.QUICK_REPLY_MAX_SUGGESTIONS)
        assertEquals(28, ChatViewModel.QUICK_REPLY_MAX_CHARS)
        assertEquals(50, ChatViewModel.QUICK_REPLY_PARSE_MAX_CHARS)
    }

    @Test
    fun wallpaperPaletteMatchesIosBaseColorsAndThreeGlows() {
        // 与 iOS ChatWallpaperViews.swift / LumaBackdrop.swift 逐项对齐的色板。
        val duskLight = ChatWallpaperStyle.DUSK.palette(dark = false)
        assertEquals(0xFFFBF6FD, duskLight.baseTop)
        assertEquals(0xFFF1E8F8, duskLight.baseBottom)
        assertEquals(listOf(0xFFF6A5D8L, 0xFFB9A3FFL, 0xFFD59BFFL), duskLight.glows)
        assertEquals(3, duskLight.glowOpacity.size)

        val oceanDark = ChatWallpaperStyle.OCEAN.palette(dark = true)
        assertEquals(0xFF02080F, oceanDark.baseTop)
        assertEquals(0xFF041220, oceanDark.baseBottom)
        assertEquals(listOf(0xFF0077B6L, 0xFF00B4D8L, 0xFF0353A4L), oceanDark.glows)

        val meadowLight = ChatWallpaperStyle.MEADOW.palette(dark = false)
        assertEquals(listOf(0xFF95D5B2L, 0xFF8FE3D6L, 0xFFB7E4C7L), meadowLight.glows)

        val graphiteDark = ChatWallpaperStyle.GRAPHITE.palette(dark = true)
        assertEquals(listOf(0xFF3A3A40L, 0xFF2C2C30L, 0xFF505058L), graphiteDark.glows)

        // Luma 默认色板与 iOS LumaBackdrop.Palette.luma 一致。
        assertEquals(listOf(0xFF6A47FFL, 0xFF12A0C8L, 0xFF2C63FFL), WallpaperPalette.luma(true).glows)
    }

    @Test
    fun wallpaperPaletteVariesByAppearanceAndAllStylesHaveGlows() {
        ChatWallpaperStyle.entries.forEach { style ->
            val light = style.palette(dark = false)
            val dark = style.palette(dark = true)
            assertEquals(3, light.glows.size)
            assertEquals(3, light.glowOpacity.size)
            assertEquals(3, dark.glows.size)
            assertEquals(3, dark.glowOpacity.size)
            assertTrue(light.glows.zip(light.glowOpacity).all { it.first != 0L && it.second > 0.0 })
            // 深浅色必须不同，保证两种外观下壁纸有区分。
            assertTrue("$style 深浅色板不应完全相同", light != dark)
        }
    }

    @Test
    fun locationCardSanitizesAndNeverFabricatesCoordinates() {
        assertNull(LocationCardPolicy.sanitized("   ", "note", null))
        val card = LocationCardPolicy.sanitized("  海边灯塔  ", "  风很大 ", "  港城 ")
        assertNotNull(card)
        assertEquals("[位置] 海边灯塔（世界观：港城）：风很大", LocationCardPolicy.messageText(card!!))
        assertTrue(LocationCardPolicy.promptGuidance(card).contains("绝对不要编造真实经纬度"))
    }

    @Test
    fun thoughtLinkClampsDecrementsAndExpiresCleanly() {
        val state = ThoughtLinkPolicy.create("有点嘴硬但很关心", 99)!!
        assertEquals(ThoughtLinkPolicy.MAX_TURNS, state.remainingTurns)
        val oneTurn = ThoughtLinkPolicy.create("只生效一轮", 0)!!
        assertEquals(ThoughtLinkPolicy.MIN_TURNS, oneTurn.remainingTurns)
        assertNull(ThoughtLinkPolicy.decrementAfterCompletedTurn(oneTurn))

        val encoded = ThoughtLinkPolicy.encodeMap(mapOf(42L to state))
        val decoded = ThoughtLinkPolicy.decodeMap(encoded)
        assertEquals(state.idea, decoded[42L]?.idea)
        assertEquals(state.remainingTurns, decoded[42L]?.remainingTurns)
    }

    @Test
    fun sparkStreakHandlesSameDayConsecutiveBreakAndClockRollback() {
        fun date(y: Int, m: Int, d: Int): Long = Calendar.getInstance().apply {
            set(y, m - 1, d, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val day1 = date(2026, 11, 20)
        val day2 = date(2026, 11, 21)
        val day4 = date(2026, 11, 23)
        val past = date(2026, 11, 19)

        val s1 = SparkPolicy.recordCompletedSpark(null, day1)
        assertEquals(1, s1.streakDays)
        assertTrue(SparkPolicy.hasSparkedToday(s1, day1))

        // Same day does not double-increment streak
        val s1Again = SparkPolicy.recordCompletedSpark(s1, day1)
        assertEquals(1, s1Again.streakDays)
        assertEquals(2, s1Again.totalSparks)

        // Consecutive day increments streak
        val s2 = SparkPolicy.recordCompletedSpark(s1Again, day2)
        assertEquals(2, s2.streakDays)

        // Clock rollback does not reset or spike streak
        assertEquals(2, SparkPolicy.previewNextStreak(s2, past))

        // Missed a day resets streak to 1
        assertEquals(1, SparkPolicy.previewNextStreak(s2, day4))
    }

    @Test
    fun localTokenEstimatorCountsCjkAndEnglishDeterministically() {
        assertEquals(0, LocalTokenEstimator.estimateTokens("   "))
        assertTrue(LocalTokenEstimator.estimateTokens("你好世界") >= 4)
        assertTrue(LocalTokenEstimator.estimateTokens("hello world") >= 3)
    }

    @Test
    fun groupChatNormalizesMembersAndSanitizesTitle() {
        val members = listOf(GroupMember(1, "小明"), GroupMember(2, "小红"), GroupMember(3, "小刚"))
        // 去重、过滤无效、保序、上限 8
        assertEquals(listOf(2L, 1L, 3L), GroupChatPolicy.normalizedMemberIds(listOf(2, 99, 1, 2, 3), members))
        assertEquals("小明、小红、小刚的群聊", GroupChatPolicy.sanitizedTitle("", members))
        assertEquals("自定义", GroupChatPolicy.sanitizedTitle("  自定义  ", members))
    }

    @Test
    fun groupChatResolvesSpeakersByModeAndMention() {
        val members = listOf(GroupMember(1, "小明"), GroupMember(2, "明明"), GroupMember(3, "小红"))
        // 名字长度降序匹配，避免 "明" 前缀碰撞；按文本出现顺序返回
        val mentioned = GroupChatPolicy.mentionedMembers("@明明 和 @小红 来说", members)
        assertEquals(listOf(2L, 3L), mentioned.map { it.id })

        assertEquals(members, GroupChatPolicy.resolvedSpeakers("大家好", GroupReplyMode.SEQUENTIAL, null, members))
        assertEquals(listOf(1L), GroupChatPolicy.resolvedSpeakers("大家好", GroupReplyMode.TARGETED, 1L, members).map { it.id })
        assertEquals(listOf(2L, 3L), GroupChatPolicy.resolvedSpeakers("@明明 @小红", GroupReplyMode.TARGETED, null, members).map { it.id })
        assertEquals(listOf(1L), GroupChatPolicy.resolvedSpeakers("没人被点名", GroupReplyMode.TARGETED, null, members).map { it.id })
    }

    @Test
    fun groupChatIsolatesHistoryPerSpeakerAndNeverStartsWithAssistant() {
        val members = listOf(GroupMember(1, "小明"), GroupMember(2, "小红"))
        val history = listOf(
            GroupChatMessageData(GroupSenderKind.PERSONA, personaId = 2, speakerName = "小红", text = "   小红先说  "),
            GroupChatMessageData(GroupSenderKind.USER, text = "用户提问"),
            GroupChatMessageData(GroupSenderKind.PERSONA, personaId = 1, speakerName = "小明", text = "小明回应"),
            GroupChatMessageData(GroupSenderKind.PERSONA, personaId = 2, speakerName = "小红", text = " ", isError = true),
        )
        // 对小明而言：自己的消息是 assistant，小红与用户是带标签的 user；错误/空白被过滤
        val converted = GroupChatPolicy.requestHistory(
            history, speakerId = 1, members = members, cloud = false,
            continuePrompt = "继续",
        )
        // 发言角色自己的消息作为 assistant(false)，且不带标签
        assertTrue(converted.any { !it.first && it.second == "小明回应" })
        // 其它角色与用户都作为带标签的 user(true)
        assertTrue(converted.any { it.first && it.second == "【小红】小红先说" })
        assertTrue(converted.any { it.first && it.second == "【用户】用户提问" })
        // 错误/空白消息被过滤
        assertTrue(converted.none { it.second.contains("错误") || it.second.isBlank() })
        // 结尾必须以 user 收口（assistant 后补一条 user）
        assertEquals(true, converted.last().first)
    }

    @Test
    fun groupChatCloudFiltersLocalOnlyAndPreviewsLastVisible() {
        val members = listOf(GroupMember(1, "小明"))
        val history = listOf(
            GroupChatMessageData(GroupSenderKind.PERSONA, personaId = 1, text = "本地专属", localOnly = true),
            GroupChatMessageData(GroupSenderKind.PERSONA, personaId = 1, text = "云端可见"),
        )
        val cloud = GroupChatPolicy.requestHistory(history, 1, members, cloud = true, continuePrompt = "继续")
        assertTrue(cloud.none { it.second.contains("本地专属") })

        val preview = GroupChatPolicy.previewText(listOf(
            GroupChatMessageData(GroupSenderKind.USER, text = "你好"),
            GroupChatMessageData(GroupSenderKind.PERSONA, personaId = 1, speakerName = "小红", text = "在呢"),
        ))
        assertEquals("小红: 在呢", preview)
    }

    @Test
    fun virtualPhoneSmsEligibilityRequiresWorldAndRelation() {
        assertTrue(VirtualPhonePolicy.smsEligibility(null, listOf(2L), 1L) is VirtualPhoneSmsEligibility.BlockedMissingWorld)
        assertTrue(VirtualPhonePolicy.smsEligibility("  ", listOf(2L), 1L) is VirtualPhoneSmsEligibility.BlockedMissingWorld)
        assertTrue(VirtualPhonePolicy.smsEligibility("港城", listOf(1L), 1L) is VirtualPhoneSmsEligibility.BlockedMissingRelations)
        val ready = VirtualPhonePolicy.smsEligibility("港城", listOf(1L, 2L, 3L, 2L), 1L)
        assertTrue(ready is VirtualPhoneSmsEligibility.Ready)
        assertEquals(listOf(2L, 3L), (ready as VirtualPhoneSmsEligibility.Ready).partnerRoleIds)

        // 自动短信冷却：无记录立即可生成；冷却期内不生成；过期可生成
        assertTrue(VirtualPhonePolicy.shouldAutoUpdate(null, 10_000L, 60))
        assertFalse(VirtualPhonePolicy.shouldAutoUpdate(10_000L, 10_000L + 30 * 60_000L, 60))
        assertTrue(VirtualPhonePolicy.shouldAutoUpdate(10_000L, 10_000L + 61 * 60_000L, 60))
    }

    @Test
    fun virtualPhoneMemoSanitizesAndRejectsEmpty() {
        assertNull(VirtualPhonePolicy.sanitizedMemo("  ", "  ", com.luma.local.domain.VirtualMemoCategory.MISC))
        val memo = VirtualPhonePolicy.sanitizedMemo("  购物  ", "  买牛奶  ", com.luma.local.domain.VirtualMemoCategory.CHECKLIST)
        assertNotNull(memo)
        assertEquals("购物", memo!!.title)
        assertEquals("买牛奶", memo.body)
        assertEquals(com.luma.local.domain.VirtualMemoCategory.CHECKLIST, memo.category)
        assertTrue(VirtualPhonePolicy.sanitizedMemo("", "内容", com.luma.local.domain.VirtualMemoCategory.PLAN)!!.title == "无标题")
    }

    @Test
    fun incomingCallValidatorEnforcesQuietWindowCapsAndSpacing() {
        val tz = java.util.TimeZone.getTimeZone("Asia/Shanghai")
        fun at(hour: Int, minute: Int, day: Int = 22): Long = Calendar.getInstance(tz).apply {
            set(2026, Calendar.NOVEMBER, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val baseSettings = com.luma.local.domain.IncomingCallSettings(
            enabled = true,
            pausedAll = false,
            mode = com.luma.local.domain.IncomingCallMode.FIXED,
            allowedRoleIds = setOf(10L),
            allowedStartMinute = 18 * 60,
            allowedEndMinute = 23 * 60,
            quietStartMinute = 23 * 60,
            quietEndMinute = 7 * 60,
            maxPerDay = 2,
            maxPerWeek = 5,
        )
        val now = at(19, 0)
        val validTarget = at(20, 30)
        val okCtx = com.luma.local.domain.IncomingCallPlanValidator.Context(
            settings = baseSettings,
            nowMillis = now,
            timeZone = tz,
            roleExists = true,
            firedToday = 1,
            firedThisWeek = 3,
            pendingScheduledTimes = listOf(at(22, 0)),
        )
        assertTrue(com.luma.local.domain.IncomingCallPlanValidator.validate("p1", 10L, validTarget, okCtx).isOk)

        // 跨午夜免打扰 23:00..07:00
        assertTrue(com.luma.local.domain.IncomingCallPlanValidator.inWindow(23 * 60 + 30, 23 * 60, 7 * 60))
        assertTrue(com.luma.local.domain.IncomingCallPlanValidator.inWindow(2 * 60, 23 * 60, 7 * 60))
        assertFalse(com.luma.local.domain.IncomingCallPlanValidator.inWindow(20 * 60, 23 * 60, 7 * 60))

        // 未授权角色 / 超每日上限 / 30 分钟间距冲突
        assertFalse(com.luma.local.domain.IncomingCallPlanValidator.validate("p2", 99L, validTarget, okCtx).isOk)
        assertFalse(com.luma.local.domain.IncomingCallPlanValidator.validate("p3", 10L, validTarget, okCtx.copy(firedToday = 2)).isOk)
        assertTrue(com.luma.local.domain.IncomingCallPlanValidator.validate("p3", 10L, validTarget, okCtx.copy(firedToday = 2), enforceFrequencyLimits = false).isOk)
        assertFalse(com.luma.local.domain.IncomingCallPlanValidator.validate("p4", 10L, at(21, 45), okCtx).isOk)
    }

    @Test
    fun incomingCallSettingsRoundTripAndStateMachine() {
        val original = com.luma.local.domain.IncomingCallSettings(
            enabled = true,
            mode = com.luma.local.domain.IncomingCallMode.AI_SMART,
            allowedRoleIds = setOf(1L, 3L),
            userNote = "晚安问候",
            fixedHour = 21,
            fixedMinute = 15,
            maxPerDay = 3,
            maxPerWeek = 9,
        )
        val decoded = com.luma.local.domain.IncomingCallSettings.decode(
            com.luma.local.domain.IncomingCallSettings.encode(original),
        )
        assertEquals(original, decoded)

        var state = com.luma.local.domain.IncomingCallUiState()
        state = com.luma.local.domain.IncomingCallStateMachine.reduce(
            state,
            com.luma.local.domain.IncomingCallEvent.Arrive(
                planId = "p1", roleId = 1L, roleName = "林岚", avatarUri = "",
                reason = "测试", source = com.luma.local.domain.IncomingCallSource.LOCAL_TEST,
                isPreview = true, nowMillis = 1_000L,
            ),
        )
        assertTrue(state.isRinging)
        // 响铃中不接受第二次来电抢占
        val duplicate = com.luma.local.domain.IncomingCallStateMachine.reduce(
            state,
            com.luma.local.domain.IncomingCallEvent.Arrive(
                planId = "p2", roleId = 2L, roleName = "别人", avatarUri = "",
                reason = "", source = com.luma.local.domain.IncomingCallSource.LOCAL_TEST,
                isPreview = true, nowMillis = 2_000L,
            ),
        )
        assertEquals("p1", duplicate.planId)
        val answered = com.luma.local.domain.IncomingCallStateMachine.reduce(state, com.luma.local.domain.IncomingCallEvent.Answer)
        assertEquals(com.luma.local.domain.IncomingCallPhase.ANSWERING, answered.phase)
    }

    @Test
    fun memorySummaryPolicyMatchesIosThresholdsCooldownAndParser() {
        val disabled = com.luma.local.domain.MemorySummarySettings(enabled = false)
        val longText = "今天我和林岚在港城海边灯塔约好周五一起吃晚饭，她说她最喜欢海盐焦糖拿铁，而且最近搬到了老码头附近的新工作室，平时晚上九点后才下班。".repeat(3)
        assertFalse(com.luma.local.domain.MemorySummaryPolicy.shouldSummarize(longText, disabled, cloud = false, nowMillis = 100_000L, lastSummaryMillis = null))

        val localOnly = com.luma.local.domain.MemorySummarySettings(
            enabled = true,
            threshold = com.luma.local.domain.MemorySummaryThreshold.SHORT,
            allowCloud = false,
        )
        assertFalse(com.luma.local.domain.MemorySummaryPolicy.shouldSummarize("太短", localOnly, cloud = false, nowMillis = 100_000L, lastSummaryMillis = null))
        assertTrue(com.luma.local.domain.MemorySummaryPolicy.shouldSummarize(longText, localOnly, cloud = false, nowMillis = 100_000L, lastSummaryMillis = null))
        // 云端未授权拦截
        assertFalse(com.luma.local.domain.MemorySummaryPolicy.shouldSummarize(longText, localOnly, cloud = true, nowMillis = 100_000L, lastSummaryMillis = null))
        // 60 秒冷却期内拦截，过期后放行
        assertFalse(com.luma.local.domain.MemorySummaryPolicy.shouldSummarize(longText, localOnly, cloud = false, nowMillis = 130_000L, lastSummaryMillis = 100_000L))
        assertTrue(com.luma.local.domain.MemorySummaryPolicy.shouldSummarize(longText, localOnly, cloud = false, nowMillis = 161_000L, lastSummaryMillis = 100_000L))

        assertNull(com.luma.local.domain.MemorySummaryPolicy.parse("NONE"))
        assertNull(com.luma.local.domain.MemorySummaryPolicy.parse("NONE。无可提炼事实"))
        val parsed = com.luma.local.domain.MemorySummaryPolicy.parse("[标题] 林岚的偏好与近况\n[记忆] 林岚搬到老码头附近，喜欢海盐焦糖拿铁，约定周五海边灯塔吃晚饭。")
        assertNotNull(parsed)
        assertEquals("林岚的偏好与近况", parsed!!.first)
        assertTrue(parsed.second.contains("海盐焦糖拿铁"))

        val decoded = com.luma.local.domain.MemorySummarySettings.decode(
            com.luma.local.domain.MemorySummarySettings.encode(localOnly.copy(allowCloud = true)),
        )
        assertEquals(localOnly.copy(allowCloud = true), decoded)
    }

    @Test
    fun storyWorldPolicyValidatesRelationsGroupsAndGeneratesPrompts() {
        val members = setOf(1L, 2L, 3L)
        val roleNames = mapOf(1L to "林岚", 2L to "沈砚", 3L to "陆野")

        // 自反关系拦截
        val selfRel = com.luma.local.domain.WorldRelationship(
            sourceRoleId = 1L, targetRoleId = 1L, kind = com.luma.local.domain.WorldRelationshipKind.FRIEND,
        )
        assertNotNull(com.luma.local.domain.StoryWorldPolicy.validateRelationship(selfRel, members, emptyList()))

        // 上下级双视角文案与双向冲突拦截
        val supRel = com.luma.local.domain.WorldRelationship(
            sourceRoleId = 1L, targetRoleId = 2L,
            kind = com.luma.local.domain.WorldRelationshipKind.SUPERIOR_SUBORDINATE,
            isBidirectional = true, note = "共同调查港口事件",
        )
        assertNull(com.luma.local.domain.StoryWorldPolicy.validateRelationship(supRel, members, emptyList()))
        assertEquals("上级（相对对方）", supRel.perspectiveLabel(1L))
        assertEquals("下级（对方为上级）", supRel.perspectiveLabel(2L))

        val reverseConflict = com.luma.local.domain.WorldRelationship(
            sourceRoleId = 2L, targetRoleId = 1L, kind = com.luma.local.domain.WorldRelationshipKind.RIVAL,
        )
        assertNotNull(com.luma.local.domain.StoryWorldPolicy.validateRelationship(reverseConflict, members, listOf(supRel)))

        val group = com.luma.local.domain.WorldGroup(
            name = "港城守夜人",
            summary = "夜间巡逻小队",
            members = listOf(
                com.luma.local.domain.WorldGroupMember(1L, "队长"),
                com.luma.local.domain.WorldGroupMember(2L, "技术支援"),
            ),
            internalDynamics = "默契但偶有分歧",
        )
        assertNull(com.luma.local.domain.StoryWorldPolicy.validateGroup(group, members, emptyList()))

        val sections = com.luma.local.domain.StoryWorldPolicy.promptSections(members, listOf(supRel), listOf(group), 2L, roleNames)
        assertTrue(sections.any { it.contains("## 角色关系") })
        assertTrue(sections.any { it.contains("与「林岚」：下级（对方为上级）（双向）：共同调查港口事件") })
        assertTrue(sections.any { it.contains("## 所属群组") })
        assertTrue(sections.any { it.contains("港城守夜人") && it.contains("林岚（队长）") })

        // 移出成员 2 后自动清理悬空关系与群组成员
        val (prunedRels, prunedGroups) = com.luma.local.domain.StoryWorldPolicy.sanitizeForMembers(setOf(1L, 3L), listOf(supRel), listOf(group))
        assertTrue(prunedRels.isEmpty())
        assertEquals(listOf(1L), prunedGroups.single().members.map { it.roleId })

        // JSON 往返
        val relDecoded = com.luma.local.domain.StoryWorldPolicy.decodeRelationships(
            com.luma.local.domain.StoryWorldPolicy.encodeRelationships(listOf(supRel)),
        )
        assertEquals(1, relDecoded.size)
        assertEquals(supRel.kind, relDecoded.single().kind)
        assertEquals(supRel.note, relDecoded.single().note)

        val grpDecoded = com.luma.local.domain.StoryWorldPolicy.decodeGroups(
            com.luma.local.domain.StoryWorldPolicy.encodeGroups(listOf(group)),
        )
        assertEquals(1, grpDecoded.size)
        assertEquals("港城守夜人", grpDecoded.single().name)
        assertEquals(2, grpDecoded.single().members.size)
    }

    @Test
    fun worldQrTransferRoundTripSingleAndMultipartMatchesIosCodec() {
        val roles = listOf(
            com.luma.local.domain.WorldQrTransfer.RoleSnapshot(
                id = "00000000-0000-4000-8000-000000000001",
                name = "林汐",
                background = "港城灯塔守望者",
                personality = "冷静温柔",
            ),
        )
        val single = com.luma.local.domain.WorldQrTransfer.encodeToQrStrings(
            title = "港城夜航",
            summary = "雾气缭绕的近海工业港城，灯塔与电台是夜航船只的唯一坐标。",
            roles = roles,
        )
        assertEquals(1, single.size)
        assertTrue(single[0].startsWith(com.luma.local.domain.WorldQrTransfer.SINGLE_PREFIX))
        val decoded = com.luma.local.domain.WorldQrTransfer.decodeScannedText(single[0])
        assertTrue(decoded is com.luma.local.domain.WorldQrTransfer.DecodedQr.SingleWorld)
        val bundle = (decoded as com.luma.local.domain.WorldQrTransfer.DecodedQr.SingleWorld).bundle
        assertEquals("港城夜航", bundle.title)
        assertEquals(1, bundle.personas.size)
        assertEquals("林汐", bundle.personas[0].name)

        // 超长设定自动切分多码且支持乱序重组
        val longSummary = (1..240).joinToString("\n") { "第${it}号区域记录：雾港钟楼在潮汐时刻发出低频回响，编号H${(it * 37) % 997}。" }
        val multi = com.luma.local.domain.WorldQrTransfer.encodeToQrStrings(
            title = "雾港长卷",
            summary = longSummary,
            roles = roles,
        )
        assertTrue(multi.size >= 2)
        val collector = com.luma.local.domain.WorldQrTransfer.ChunkCollector()
        var assembled: com.luma.local.domain.WorldQrTransfer.WorldBundle? = null
        for (raw in multi.reversed()) {
            val part = com.luma.local.domain.WorldQrTransfer.decodeScannedText(raw)
            assertTrue(part is com.luma.local.domain.WorldQrTransfer.DecodedQr.ChunkPart)
            assembled = collector.insert((part as com.luma.local.domain.WorldQrTransfer.DecodedQr.ChunkPart).part)
        }
        assertNotNull(assembled)
        assertEquals("雾港长卷", assembled!!.title)
        assertEquals(longSummary, assembled.summary)

        // 局域网迁移二维码链接解析
        val link = com.luma.local.domain.WorldQrTransfer.parseChatMigrationLink(
            "genn://chat-migrate?host=192.168.1.88&port=54321&token=ABCD1234&count=5&bytes=102400",
        )
        assertNotNull(link)
        assertEquals("192.168.1.88", link!!.host)
        assertEquals(54321, link.port)
        assertEquals("http://192.168.1.88:54321/migrate?token=ABCD1234", link.downloadUrl)
    }
}

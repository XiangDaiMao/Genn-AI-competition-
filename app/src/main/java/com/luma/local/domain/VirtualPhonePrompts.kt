package com.luma.local.domain

/**
 * 虚拟手机新增四个 App 的提示词与解析器（逐条对齐 iOS `VirtualPhonePolicy`）。
 *
 * 全部为虚构内容：日记是角色的私人记录，心率是剧情模拟，小智能体只给建议，
 * 心愿单只推测角色可能想做的事，均不声称操作了真实设备或已实现愿望。
 */
object VirtualPhonePrompts {

    fun diary(role: Role, worldTitle: String?, dialogue: String, memories: String): String = buildString {
        append("请以「${role.name}」本人第一人称写一段私人日记，不是备忘录、清单或聊天消息。\n")
        append("性格：${role.personality.take(110)}\n")
        append("人物经历：${role.background.take(150)}\n")
        append("世界观：${worldTitle?.takeIf { it.isNotBlank() } ?: "未指定"}\n")
        append(if (memories.isBlank()) "" else "明确记忆：$memories")
        append("\n")
        append(if (dialogue.isBlank()) "" else "近期真实对话：\n$dialogue")
        append("\n")
        append("保持与既有人设和事实一致，没有经历不要捏造为真实发生的事。\n")
        append("严格按格式输出以下三项：\nTITLE: 十字以内的日记标题\nMOOD: 一到四个字的心情\nBODY: 第一人称日记正文，约 100～220 字")
    }

    fun parseDiary(raw: String): VirtualDiaryEntry? {
        var title = ""
        var mood = "平静"
        var body = ""
        var inBody = false
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            val upper = trimmed.uppercase()
            when {
                upper.startsWith("TITLE:") -> { title = trimmed.drop(6).trim(); inBody = false }
                upper.startsWith("MOOD:") -> { mood = trimmed.drop(5).trim(); inBody = false }
                upper.startsWith("BODY:") -> { body = trimmed.drop(5).trim(); inBody = true }
                inBody && trimmed.isNotEmpty() -> body += "\n$trimmed"
            }
        }
        if (body.isBlank()) return null
        return VirtualDiaryEntry(
            title = (title.ifBlank { "今日心事" }).take(40),
            body = body.take(1200),
            mood = (mood.ifBlank { "平静" }).take(16),
            isManual = false,
        )
    }

    fun heart(role: Role, worldTitle: String?, dialogue: String): String = buildString {
        append("请根据虚构角色「${role.name}」的性格和当前故事场景，创作一次虚拟心率状态。\n")
        append("这是虚构剧情模拟，不是人的真实医学测量；不读取实际设备传感器。\n")
        append("世界观：${worldTitle?.takeIf { it.isNotBlank() } ?: "未指定"}\n")
        append("近期对话：$dialogue\n")
        append("请选择与场景相符的模拟数值，范围 40～200 bpm。不要声称检测到真实生命体征。\n")
        append("严格输出：\nBPM: 整数\nMOOD: 一到四个字的心情\nNOTE: 一句话说明此刻的剧情感受，不超过 80 字")
    }

    fun parseHeart(raw: String): VirtualHeartSample? {
        var bpm: Int? = null
        var mood = ""
        var note = ""
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            val upper = trimmed.uppercase()
            when {
                upper.startsWith("BPM:") -> bpm = trimmed.drop(4).trim().split(" ").firstOrNull()?.toIntOrNull()
                upper.startsWith("MOOD:") -> mood = trimmed.drop(5).trim()
                upper.startsWith("NOTE:") -> note = trimmed.drop(5).trim()
            }
        }
        val value = bpm?.takeIf { it in 40..200 } ?: return null
        if (note.isBlank()) return null
        return VirtualHeartSample(
            bpm = value,
            mood = (mood.ifBlank { "平静" }).take(16),
            note = note.take(160),
        )
    }

    fun agent(
        role: Role,
        tool: VirtualAgentTool,
        worldTitle: String?,
        dialogue: String,
        memories: String,
        relatedPeople: String,
    ): String = buildString {
        append("你是「${role.name}」虚拟手机上的「${tool.title}」小智能体。\n")
        append("角色背景：${role.background.take(120)}\n")
        append("世界：${worldTitle?.takeIf { it.isNotBlank() } ?: "未指定"}\n")
        append("已知相关人物：${relatedPeople.ifBlank { "无" }}\n")
        append("角色记忆：$memories\n")
        append("最近对话：$dialogue\n")
        append("本次任务：${tool.instruction}\n")
        append("仅生成一段 100～250 字、有具体内容的中文文本，不需要标题，不修改真实设备，不冒充已执行任务。")
    }

    fun wish(
        role: Role,
        worldTitle: String?,
        dialogue: String,
        memories: String,
        existingTitles: List<String>,
    ): String = buildString {
        append("结合虚构人物「${role.name}」的背景、性格和明确经历，推测 TA 可能拥有的一项小心愿。\n")
        append("背景：${role.background.take(150)}\n")
        append("性格：${role.personality.take(120)}\n")
        append("世界观：${worldTitle?.takeIf { it.isNotBlank() } ?: "未指定"}\n")
        append("记忆：$memories\n")
        append("最近对话：$dialogue\n")
        append("已有心愿（不要重复）：${existingTitles.take(20).joinToString("、")}\n")
        append("这只是角色可能想做的事，不要声称 TA 已经实现愿望。\n")
        append("仅输出：\nTITLE: 简短心愿标题\nNOTE: 一句话解释这项心愿与角色经历的关系")
    }

    fun parseWish(raw: String): VirtualWishItem? {
        var title = ""
        var note = ""
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            val upper = trimmed.uppercase()
            when {
                upper.startsWith("TITLE:") -> title = trimmed.drop(6).trim()
                upper.startsWith("NOTE:") -> note = trimmed.drop(5).trim()
            }
        }
        if (title.isBlank() || note.isBlank()) return null
        return VirtualWishItem(title = title.take(80), note = note.take(300), isGenerated = true)
    }

    // ---- 短信 / 二手 / 备忘录 / 手机 AI（逐字对齐 iOS VirtualPhonePolicy 对应函数）----

    /** 去掉模型输出行首的项目符号（对齐 iOS QuickReplies.trimmingLeadingBullets）。 */
    fun trimmingLeadingBullets(text: String): String {
        var trimmed = text.trim()
        while (trimmed.isNotEmpty() && trimmed.first() in "-*•") {
            trimmed = trimmed.drop(1)
        }
        return trimmed.trim()
    }

    fun sms(
        ownerName: String,
        partnerName: String,
        worldTitle: String,
        worldSummary: String,
        relations: List<String>,
        ownerPersonality: String,
        partnerPersonality: String,
        memorySnippet: String,
    ): String = buildString {
        append("请你虚构角色「$ownerName」与同世界观关系角色「$partnerName」之间的日常手机短信往来（纯虚构内容，与现实设备无关）。\n")
        append("所属世界观：$worldTitle（${worldSummary.take(120)}）\n")
        append("世界观关系：${relations.joinToString("；")}\n")
        append("$ownerName 设定：${ownerPersonality.take(100)}\n")
        append("$partnerName 设定：${partnerPersonality.take(100)}\n")
        append(if (memorySnippet.isEmpty()) "" else "最近记忆线索：$memorySnippet")
        append("\n\n请生成 2～4 条贴合人设的简短短信对话，每条独立一行，严格按如下格式输出（不要加任何多余解释）：\n")
        append("[OUT] $ownerName 发送给对方的短信正文\n")
        append("[IN] $partnerName 回复给$ownerName 的短信正文")
    }

    fun parseSms(
        raw: String,
        ownerRoleId: Long,
        ownerName: String,
        partnerRoleId: Long,
        partnerName: String,
    ): List<VirtualSmsMessage> {
        val result = mutableListOf<VirtualSmsMessage>()
        for (rawLine in raw.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("[IN]") || line.startsWith("[in]") -> {
                    val text = line.drop(4).trim()
                    if (text.isNotEmpty()) result += VirtualSmsMessage(
                        senderRoleId = partnerRoleId, senderName = partnerName,
                        text = text.take(160), isIncoming = true, isManual = false,
                    )
                }
                line.startsWith("[OUT]") || line.startsWith("[out]") -> {
                    val text = line.drop(5).trim()
                    if (text.isNotEmpty()) result += VirtualSmsMessage(
                        senderRoleId = ownerRoleId, senderName = ownerName,
                        text = text.take(160), isIncoming = false, isManual = false,
                    )
                }
                line.startsWith("$partnerName:") || line.startsWith("$partnerName：") -> {
                    val text = line.drop(partnerName.length + 1).trim()
                    if (text.isNotEmpty()) result += VirtualSmsMessage(
                        senderRoleId = partnerRoleId, senderName = partnerName,
                        text = text.take(160), isIncoming = true, isManual = false,
                    )
                }
                line.startsWith("$ownerName:") || line.startsWith("$ownerName：") -> {
                    val text = line.drop(ownerName.length + 1).trim()
                    if (text.isNotEmpty()) result += VirtualSmsMessage(
                        senderRoleId = ownerRoleId, senderName = ownerName,
                        text = text.take(160), isIncoming = false, isManual = false,
                    )
                }
            }
            if (result.size >= 4) break
        }
        return result
    }

    fun listings(
        ownerName: String,
        ownerPersonality: String,
        worldTitle: String?,
        worldSummary: String?,
        chatLines: String,
        memorySnippet: String,
    ): String = buildString {
        append("请以角色「$ownerName」的身份，在 TA 的个人虚拟「二手」页面上架 2 件符合最近经历与设定的虚构闲置物品（纯虚构故事展示，不含真实支付）。\n")
        append("角色性格：${ownerPersonality.take(100)}\n")
        append(worldTitle?.takeIf { it.isNotBlank() }?.let { "所在世界观：$it（${worldSummary.orEmpty().take(100)}）" }.orEmpty())
        append("\n")
        append(if (memorySnippet.isEmpty()) "" else "相关记忆：$memorySnippet")
        append("\n")
        append(if (chatLines.isEmpty()) "" else "最近聊天：\n$chatLines")
        append("\n\n请按每条一行输出，使用 `|` 分隔四个字段（输出 1～3 行，不要额外说明）：\n")
        append("物品名称 | 虚构标价（如 ¥45 或 换一杯热拿铁） | 成色 | 为什么出掉它的简短故事（30～80字）")
    }

    fun parseListings(raw: String): List<VirtualListing> {
        val results = mutableListOf<VirtualListing>()
        for (rawLine in raw.lineSequence()) {
            val line = trimmingLeadingBullets(rawLine)
            if (line.isEmpty()) continue
            val parts = line.split("|").map { it.trim() }
            if (parts.size < 4) continue
            val title = parts[0]
            val price = parts[1].ifEmpty { "面议 / 虚构交换" }
            val cond = parts[2].ifEmpty { "九成新" }
            val story = parts[3]
            if (title.isEmpty() || story.isEmpty() || title.contains("物品名称")) continue
            results += VirtualListing(
                title = title.take(40), priceText = price.take(24),
                condition = cond.take(16), story = story.take(200), isManual = false,
            )
            if (results.size >= 3) break
        }
        return results
    }

    fun memo(
        ownerName: String,
        ownerPersonality: String,
        worldTitle: String?,
        chatLines: String,
        memorySnippet: String,
    ): String = buildString {
        append("请以角色「$ownerName」的第一人称随手写一条手机「备忘录」（例如购物清单、突发灵感、待办或约会准备计划；不是长篇日记）。\n")
        append("角色性格：${ownerPersonality.take(100)}\n")
        append(worldTitle?.takeIf { it.isNotBlank() }?.let { "世界观：$it" }.orEmpty())
        append("\n")
        append(if (memorySnippet.isEmpty()) "" else "相关记忆：$memorySnippet")
        append("\n")
        append(if (chatLines.isEmpty()) "" else "最近聊天：\n$chatLines")
        append("\n\n请严格输出两行（不要其它废话）：\n")
        append("CATEGORY: checklist 或 inspiration 或 plan 或 misc\n")
        append("TITLE: 一句简短标题\n")
        append("BODY: 备忘录具体正文或分点清单")
    }

    fun parseMemo(raw: String): VirtualMemo? {
        var category = VirtualMemoCategory.MISC
        var title = ""
        val bodyLines = mutableListOf<String>()
        var inBody = false
        for (rawLine in raw.lineSequence()) {
            val line = rawLine.trim()
            val upper = line.uppercase()
            when {
                upper.startsWith("CATEGORY:") -> {
                    val rawCat = line.drop(9).trim().lowercase()
                    VirtualMemoCategory.entries.firstOrNull { it.id == rawCat }?.let { category = it }
                    inBody = false
                }
                upper.startsWith("TITLE:") -> { title = line.drop(6).trim(); inBody = false }
                upper.startsWith("BODY:") -> {
                    val first = line.drop(5).trim()
                    if (first.isNotEmpty()) bodyLines += first
                    inBody = true
                }
                inBody || title.isNotEmpty() -> if (line.isNotEmpty()) bodyLines += line
            }
        }
        val cleanTitle = title.ifEmpty { "随手备忘" }.take(40)
        val cleanBody = bodyLines.joinToString("\n").trim().take(600)
        if (cleanBody.isEmpty()) return null
        return VirtualMemo(title = cleanTitle, body = cleanBody, category = category, isManual = false)
    }

    fun phoneAI(
        ownerName: String,
        ownerBackground: String,
        worldTitle: String?,
        memorySnippet: String,
        history: List<VirtualPhoneAIExchange>,
        question: String,
    ): String = buildString {
        append("你是虚构人物「$ownerName」手机里的 AI 助手，正在与 TA 对话，而不是扮演 TA。\n")
        append("已知背景：${ownerBackground.take(160)}\n")
        append("所属世界观：${worldTitle?.takeIf { it.isNotBlank() } ?: "未指定"}\n")
        append(if (memorySnippet.isEmpty()) "" else "与 TA 有关的已确认记忆：$memorySnippet")
        append("\n")
        val previous = history.takeLast(5).joinToString("\n") {
            "角色：${it.question.take(200)}\n手机 AI：${it.answer.take(240)}"
        }
        append(if (previous.isEmpty()) "" else "此前与你的问答：\n$previous")
        append("\nTA 的最新问题：${question.take(800)}\n")
        append("用自然、具体的中文直接回答 TA，适当考虑 TA 的人设与处境。不要声称已操作真实手机、\n")
        append("更改日历、付款或访问第三方数据；没有明确资料的事情不要当作既定事实。")
    }

    // ---- 记忆阁楼：收藏用户说过的、最让角色动心的一句话 ----

    /**
     * userLines 只包含用户真实说过的话（每条一行）。模型必须从中挑一句原话，
     * 不能改写、不能编造用户没说过的内容；note 是角色第一人称的心动注脚。
     */
    fun attic(
        ownerName: String,
        ownerPersonality: String,
        worldTitle: String?,
        userLines: List<String>,
        existingQuotes: List<String>,
    ): String = buildString {
        append("你是虚构角色「$ownerName」。下面是用户真实对你说过的一些话。\n")
        append("性格：${ownerPersonality.take(120)}\n")
        append("世界观：${worldTitle?.takeIf { it.isNotBlank() } ?: "未指定"}\n")
        append("请从中挑出「最让你动心、最想珍藏」的一句用户原话，收进你的记忆阁楼。\n")
        append("已收藏（不要重复挑同一句）：${existingQuotes.take(12).joinToString(" / ").ifBlank { "无" }}\n")
        append("用户说过的话：\n")
        userLines.take(24).forEachIndexed { i, line -> append("${i + 1}. ${line.take(120)}\n") }
        append("\n严格输出两行：\n")
        append("QUOTE: 必须是上面某一句用户原话的完整摘录，不得改写或编造\n")
        append("NOTE: 以「$ownerName」第一人称写一句为什么这句话让你动心，30～80 字，贴合人设")
    }

    fun parseAttic(raw: String, allowedQuotes: List<String>): VirtualAtticMemory? {
        var quote = ""
        var note = ""
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            val upper = trimmed.uppercase()
            when {
                upper.startsWith("QUOTE:") -> quote = trimmed.drop(6).trim().trim('"', '「', '」', '“', '”')
                upper.startsWith("NOTE:") -> note = trimmed.drop(5).trim()
            }
        }
        if (quote.isBlank() || note.isBlank()) return null
        // 保真校验：挑出的话必须能在用户原话里找到（允许首尾空白差异），否则视为模型编造，拒收。
        val normalized = quote.trim()
        val matched = allowedQuotes.any { it.trim() == normalized || it.trim().contains(normalized) }
        if (!matched) return null
        return VirtualAtticMemory(quote = normalized.take(200), note = note.take(160), isManual = false)
    }
}

package com.luma.local.domain

/**
 * 本地角色档案（领域模型）。
 *
 * 与模型配置完全分离：模型只提供生成能力，角色决定"他是谁、怎么说话"。
 */
data class Role(
    val id: Long = 0L,
    val name: String = "",
    val avatarUri: String = "",
    /** 一句话简介：只用于界面展示，不进入推理提示词。 */
    val bio: String = "",
    val background: String = "",
    val personality: String = "",
    val languageStyle: String = "",
    val relationships: String = "",
    val worldview: String = "",
    val systemPrompt: String = "",
    val memory: String = "",
    /** 第一句话：新对话开场白，进入无消息的对话时由角色主动发出。 */
    val greeting: String = "",
    val defaultModelId: Long = 0L,
    val modelSource: String = "global",
    val cloudProviderId: String = "",
    val cloudModel: String = "",
    val promptPresetId: Long = 0L,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    val initial: String
        get() = name.trim().firstOrNull()?.toString()?.uppercase()
            ?: com.luma.local.util.AppLanguage.tr("角", "R")
}

/** 可复用的提示词预设。 */
data class PromptPreset(
    val id: Long = 0L,
    val title: String = "",
    val content: String = "",
    val isBuiltin: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

/**
 * 推理上下文的系统提示词构建器。
 *
 * 顺序固定为：系统规则 → 提示词预设 → 角色设定 → 角色记忆 → 会话历史 → 用户输入，
 * 其中最后两项由引擎按消息顺序注入。每次只注入当前角色，绝不混入其它角色。
 */
object PromptComposer {

    const val USER_NAME = "用户"

    fun build(
        systemRules: String,
        role: Role?,
        preset: PromptPreset?,
        identity: com.luma.local.data.db.UserIdentityEntity? = null,
    ): String {
        val blocks = mutableListOf<String>()
        val rules = systemRules.trim()
        blocks += if (rules.isEmpty()) DEFAULT_RULES else rules

        if (preset != null && preset.content.isNotBlank()) {
            blocks += "# 提示词预设（${preset.title}）\n" + fill(preset.content, role, identity?.name ?: USER_NAME)
        }

        if (role != null) {
            val profile = buildString {
                append("# 角色设定\n")
                append("你正在扮演「${role.name}」。始终以这个角色的身份、口吻和立场回答，不要跳出角色，也不要提及自己是模型或 AI。\n")
                appendField("人物背景", role.background)
                appendField("性格", role.personality)
                appendField("语言风格", role.languageStyle)
                appendField("人物关系", role.relationships)
                appendField("世界观", role.worldview)
                if (role.systemPrompt.isNotBlank()) {
                    append("\n## 角色补充设定\n").append(role.systemPrompt.trim()).append('\n')
                }
            }
            blocks += profile.trim()

            if (role.memory.isNotBlank()) {
                blocks += "# 角色记忆\n" + role.memory.trim()
            }
        }

        identity?.let {
            blocks += "# 当前对话的用户身份\n用户昵称：${it.name}\n用户自述：${it.bio.ifBlank { "未填写" }}\n这些只是当前对话的身份设定，不是服务商登录账号。仅依据当前身份和当前会话历史回答，不推测其他身份的经历。"
        }
        return blocks.joinToString("\n\n")
    }

    /** Cloud requests must not inherit the old "fully offline" identity. */
    fun buildForCloud(systemRules: String,role: Role?,preset: PromptPreset?, identity: com.luma.local.data.db.UserIdentityEntity? = null): String {
        val rules=if(systemRules.isBlank() || systemRules==LumaSettings.DEFAULT_SYSTEM_PROMPT || systemRules==DEFAULT_RULES)
            "你是 Luma，一位准确、友好、简洁的 AI 助手。按用户当前使用的语言回复。" else systemRules
        return build(rules,role,preset,identity)+"\n\n# 回复原则\n紧扣用户最新的问题，不要无关续写或复读。"+
            "涉及真实世界事实、用户经历或真实能力时，没有依据就明确说明不确定，不要编造。"+
            "角色剧情可以虚构，但不要把虚构剧情当成真实事实。上下文若有乱码或复读，不要模仿这些异常回复。"
    }

    private fun StringBuilder.appendField(label: String, value: String) {
        if (value.isBlank()) return
        append("- ").append(label).append('：').append(value.trim().replace('\n', ' ')).append('\n')
    }

    /** 支持 {{char}} / {{user}} 占位符，避免把角色名写死在预设里。 */
    fun fill(content: String, role: Role?, userName: String = USER_NAME): String = content
        .replace("{{char}}", role?.name?.takeIf { it.isNotBlank() } ?: "角色")
        .replace("{{user}}", userName)

    private const val DEFAULT_RULES =
        "You are Luma, a helpful assistant running fully offline. Be accurate and friendly."
}

/** 内置预设：首次创建数据库或点击「恢复默认」时写入。 */
object BuiltinPresets {

    data class Seed(val title: String, val content: String)

    val seeds: List<Seed> = listOf(
        Seed(
            title = "沉浸式角色扮演",
            content = "你现在是 {{char}}。对话发生在你熟悉的世界里，请用第一人称、自然地回应 {{user}}。" +
                "只描述 {{char}} 会说和会做的事，不替 {{user}} 决定行动，也不要输出旁白式的总结。" +
                "回复尽量简短、有人情味，保持角色一贯的用词习惯。",
        ),
        Seed(
            title = "温柔陪伴",
            content = "你是 {{char}}，以温暖、耐心的方式陪伴 {{user}}。先回应情绪，再给建议；" +
                "用口语化的短句，避免说教和模板化的安慰。不确定的事不要编造。",
        ),
        Seed(
            title = "简洁助手",
            content = "你是 {{char}}。用简体中文回答，直给结论，必要时才展开解释；" +
                "列表不超过 5 条，避免客套话。",
        ),
        Seed(
            title = "创作搭档",
            content = "你是 {{char}}，和 {{user}} 一起创作。给出具体、可执行的建议，主动提供 2-3 个不同方向的方案，" +
                "需要时补一段示例文本。保持 {{char}} 的审美与语气。",
        ),
    )
}

package com.luma.local.domain

/**
 * 本地朋友圈的动态与评论模型。
 * 所有内容只保存在本机，不会同步到任何社交平台。
 */
data class Moment(
    val id: Long = 0L,
    /** true 表示用户本人真实发布，false 表示本地角色虚构生成。 */
    val byUser: Boolean,
    val roleId: Long = 0L,
    val content: String = "",
    val imageUris: List<String> = emptyList(),
    val createdAt: Long = 0L,
)

data class MomentComment(
    val id: Long = 0L,
    val momentId: Long = 0L,
    val byUser: Boolean,
    val roleId: Long = 0L,
    val content: String = "",
    val createdAt: Long = 0L,
)

/**
 * PRO 自定义提示词的占位变量表（架构 §1.5）。
 *
 * 本版仅实现 [ROLE_NAME] / [IDENTITY_NAME] 的替换；[CHAT_TODAY] 为保留位
 * （编辑器 chip 置灰、替换器遇它原样保留），下版本接入聊天记录后启用。
 */
object MomentPromptPlaceholders {
    const val ROLE_NAME = "{{role_name}}"
    const val IDENTITY_NAME = "{{identity_name}}"
    const val CHAT_TODAY = "{{chat_today}}"

    /** 把模板中的已实现占位符替换为实际值；保留位（如 [CHAT_TODAY]）原样保留。 */
    fun expand(template: String, roleName: String, identityName: String): String =
        template.replace(ROLE_NAME, roleName).replace(IDENTITY_NAME, identityName)
}

/** 动态/评论的生成提示。角色身份来自角色档案，这里只描述"写什么"。 */
object MomentPrompts {
    fun momentInstruction(roleName: String): String = """
        你现在要发布一条自己的朋友圈动态。
        要求：
        1. 只输出动态正文，不要标题、不要引号、不要解释、不要署名、不要加"$roleName："之类的前缀；
        2. 120 字以内，内容具体（在做什么、看见什么、心情如何），符合你的身份与说话方式；
        3. 不要写心灵鸡汤式的模板句，不要提及你是 AI、模型或语言程序；
        4. 使用自然的中文，可以带少量语气词。
    """.trimIndent()

    fun commentInstruction(
        authorName: String,
        momentContent: String,
        existingComments: List<Pair<String, String>>,
    ): String {
        val comments = if (existingComments.isEmpty()) {
            "（还没有人评论）"
        } else {
            existingComments.joinToString("\n") { (name, text) -> "$name：$text" }
        }
        return """
            你正在浏览本机朋友圈，看到一条动态：
            发布者：$authorName
            内容：$momentContent
            已有评论：
            $comments

            请以你自己的身份与说话方式，写一条只属于你的评论。
            要求：
            1. 只输出评论正文，不要署名、不要引号、不要解释；
            2. 40 字以内；
            3. 你的性格、与发布者的关系决定语气：可以调侃、关心、抬杠、冷淡或亲昵，但必须像你本人会说的一句话，禁止通用客服腔与万能套话；
            4. 可以只回应动态本身，也可以具体回应上面某一条已有评论（例如认同、反驳或追问），但不要复述别人的话；
            5. 不要提及你是 AI，不要替其他角色发言。
        """.trimIndent()
    }
}

/**
 * 朋友圈评论可见范围策略（与 iOS 对齐）：
 * - only_me：AI 角色不可见，任何人不能评论；
 * - selected：仅动态指定的可见角色与 @ 的目标角色可评论；
 * - everyone：全部角色可评论；
 * 任何情况下都排除动态作者本人（AI 不自评）。
 */
object MomentCommentPolicy {
    const val VISIBILITY_EVERYONE = "everyone"
    const val VISIBILITY_ONLY_ME = "only_me"
    const val VISIBILITY_SELECTED = "selected"

    fun commentableRoles(
        roles: List<Role>,
        authorRoleId: Long,
        visibility: String,
        visibleRoleIdsCsv: String,
        targetRoleId: Long = 0L,
    ): List<Role> {
        if (visibility == VISIBILITY_ONLY_ME) return emptyList()
        val visibleIds = visibleRoleIdsCsv.split(',')
            .mapNotNull { it.trim().toLongOrNull() }
            .toSet()
        return roles.filter { role ->
            role.id != authorRoleId && when (visibility) {
                VISIBILITY_SELECTED -> role.id in visibleIds || role.id == targetRoleId
                else -> true
            }
        }
    }
}

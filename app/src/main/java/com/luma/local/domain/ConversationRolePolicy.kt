package com.luma.local.domain

/** 会话与角色的绑定状态；用于区分「普通无角色会话」和「角色已被删除」。 */
enum class ConversationRoleState {
    /** roleId <= 0：普通对话，没有角色身份。 */
    NO_ROLE,

    /** 角色仍存在，可以正常发送。 */
    ACTIVE,

    /** 会话保留了原角色 id，但角色已被删除：只读，禁止用其他身份继续。 */
    DELETED,
}

object ConversationRolePolicy {
    fun stateOf(roleId: Long, roleExists: Boolean): ConversationRoleState = when {
        roleId <= 0L -> ConversationRoleState.NO_ROLE
        roleExists -> ConversationRoleState.ACTIVE
        else -> ConversationRoleState.DELETED
    }

    fun canSend(state: ConversationRoleState): Boolean = state != ConversationRoleState.DELETED


}

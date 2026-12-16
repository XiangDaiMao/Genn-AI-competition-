package com.luma.local.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationRolePolicyTest {
    @Test fun `普通会话不算已删除角色`() {
        assertEquals(ConversationRoleState.NO_ROLE, ConversationRolePolicy.stateOf(0L, roleExists = false))
        assertTrue(ConversationRolePolicy.canSend(ConversationRoleState.NO_ROLE))
    }

    @Test fun `绑定角色仍存在时保持可发送`() {
        assertEquals(ConversationRoleState.ACTIVE, ConversationRolePolicy.stateOf(42L, roleExists = true))
        assertTrue(ConversationRolePolicy.canSend(ConversationRoleState.ACTIVE))
    }

    @Test fun `角色被删除后进入只读且禁止发送`() {
        assertEquals(ConversationRoleState.DELETED, ConversationRolePolicy.stateOf(42L, roleExists = false))
        assertFalse(ConversationRolePolicy.canSend(ConversationRoleState.DELETED))
    }

    @Test fun `同 id 角色恢复后自动回到可发送`() {
        val deleted = ConversationRolePolicy.stateOf(42L, roleExists = false)
        val restored = ConversationRolePolicy.stateOf(42L, roleExists = true)
        assertEquals(ConversationRoleState.DELETED, deleted)
        assertEquals(ConversationRoleState.ACTIVE, restored)
        assertTrue(ConversationRolePolicy.canSend(restored))
    }

    @Test fun `负数或零 roleId 不会被误判为删除`() {
        assertEquals(ConversationRoleState.NO_ROLE, ConversationRolePolicy.stateOf(-1L, roleExists = false))
        assertEquals(ConversationRoleState.NO_ROLE, ConversationRolePolicy.stateOf(0L, roleExists = true))
    }
}

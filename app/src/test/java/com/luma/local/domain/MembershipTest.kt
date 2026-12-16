package com.luma.local.domain

import org.junit.Assert.*
import org.junit.Test

/** v0.10.0：会员判定收口（MembershipController）+ 兑换码表 + 角色模型解析。 */
class MembershipTest {
    private val a=CloudConnection("a","First",CloudSettings(provider=CloudProviderKind.CUSTOM,baseUrl="https://one.example/v1",apiKey="test-key-one",model="one"))
    private val b=CloudConnection("b","Second",CloudSettings(provider=CloudProviderKind.CUSTOM,baseUrl="https://two.example/v1",apiKey="test-key-two",model="two"))
    private fun snapshot(level: MembershipLevel)=LumaSettings(membership=MembershipState(level=level),cloudConnections=listOf(a,b),cloud=a.config,activeCloudConnectionId="a")

    // ---- MembershipController：API 多开 ----
    @Test fun freeCanCreateOnlyTheFirstConnection() {
        assertTrue(MembershipController.canAddApi(MembershipLevel.FREE,0))
        assertFalse(MembershipController.canAddApi(MembershipLevel.FREE,1))
        assertFalse(MembershipController.canAddApi(MembershipLevel.FREE,3))
        assertEquals(1,MembershipController.maxApiConfigs(MembershipLevel.FREE))
    }
    @Test fun onlyProCanCreateAndSelectAdditionalConnections() {
        assertFalse(MembershipController.canAddApi(MembershipLevel.MEMBER,5))
        assertTrue(MembershipController.canAddApi(MembershipLevel.PRO,5))
        assertTrue(MembershipController.canUseApi(MembershipLevel.PRO,listOf(a,b),"b"))
        assertFalse(MembershipController.canUseApi(MembershipLevel.MEMBER,listOf(a,b),"b"))
    }
    @Test fun freeCannotUseSecondConnectionOrUnknownIds() {
        assertTrue(MembershipController.canUseApi(MembershipLevel.FREE,listOf(a,b),"a"))
        assertFalse(MembershipController.canUseApi(MembershipLevel.FREE,listOf(a,b),"b"))
        assertFalse(MembershipController.canUseApi(MembershipLevel.PRO,listOf(a,b),"missing"))
    }
    @Test fun lockedConnectionIsVisibleButUnusableAfterDowngrade() {
        assertTrue(MembershipController.isConnectionLocked(MembershipLevel.FREE,listOf(a,b),"b"))
        assertFalse(MembershipController.isConnectionLocked(MembershipLevel.FREE,listOf(a,b),"a"))
        assertFalse(MembershipController.isConnectionLocked(MembershipLevel.PRO,listOf(a,b),"b"))
    }
    @Test fun momentTiersFollowTheLevel() {
        assertFalse(MembershipController.canAutoMoment(MembershipLevel.FREE))
        assertTrue(MembershipController.canAutoMoment(MembershipLevel.MEMBER))
        assertTrue(MembershipController.canAutoMoment(MembershipLevel.PRO))
        assertFalse(MembershipController.canMomentPrompt(MembershipLevel.MEMBER))
        assertTrue(MembershipController.canMomentPrompt(MembershipLevel.PRO))
    }

    // ---- forRole：connection: 前缀解析 ----
    @Test fun roleResolvesTheExactConnectionInsteadOfItsProvider() {
        val settings=snapshot(MembershipLevel.PRO).forRole(Role(modelSource="cloud",cloudProviderId="connection:b",cloudModel="stale"))
        assertEquals("https://two.example/v1",settings.cloud.effectiveBaseUrl)
        assertEquals("test-key-two",settings.cloud.apiKey);assertEquals("two",settings.cloud.effectiveModel)
        assertTrue(settings.cloud.enabled)
    }
    @Test fun downgradedRoleGetsAnExplicitUpgradeError() {
        val resolved=snapshot(MembershipLevel.FREE).forRole(Role(modelSource="cloud",cloudProviderId="connection:b"))
        assertFalse(resolved.cloud.isConfigured);assertTrue(resolved.cloud.configurationIssue!!.contains("会员"))
    }
    @Test fun deletedConnectionNeverFallsBackToAnotherKey() {
        val resolved=snapshot(MembershipLevel.PRO).forRole(Role(modelSource="cloud",cloudProviderId="connection:deleted"))
        assertFalse(resolved.cloud.isConfigured);assertEquals("",resolved.cloud.apiKey)
    }
    @Test fun localAndGlobalRolesKeepTheirExistingRouting() {
        assertFalse(snapshot(MembershipLevel.PRO).forRole(Role(modelSource="local",defaultModelId=4)).cloud.enabled)
        assertEquals(4L,snapshot(MembershipLevel.PRO).forRole(Role(modelSource="local",defaultModelId=4)).selectedModelId)
        assertEquals("one",snapshot(MembershipLevel.PRO).forRole(Role()).cloud.effectiveModel)
    }

    // ---- RedeemCodeCatalog ----
    @Test fun rejectsMalformedOrUnknownCodes() {
        assertEquals(RedeemResult.Invalid,RedeemCodeCatalog.validate("hello",emptySet()))
        assertEquals(RedeemResult.Invalid,RedeemCodeCatalog.validate("LUMA-0000-0000-0000",emptySet()))
        assertEquals(RedeemResult.Invalid,RedeemCodeCatalog.validate("LUMA-A2C3-D5F6-H7J9",emptySet()))
    }
    @Test fun normalizesCaseAndWhitespaceBeforeValidation() {
        val result=RedeemCodeCatalog.validate("  luma-a2c3-d5f6-h7j8 ",emptySet())
        assertTrue(result is RedeemResult.Success)
        assertEquals(MembershipLevel.MEMBER,(result as RedeemResult.Success).level)
    }
    @Test fun proPrefixGrantsProAndReplayIsRejected() {
        val result=RedeemCodeCatalog.validate("LUMAP-K4M6-P7Q9-R2S5",emptySet())
        assertEquals(MembershipLevel.PRO,(result as RedeemResult.Success).level)
        assertEquals(RedeemResult.AlreadyUsed,RedeemCodeCatalog.validate("LUMAP-K4M6-P7Q9-R2S5",setOf("LUMAP-K4M6-P7Q9-R2S5")))
    }

    // ---- MomentPromptPlaceholders ----
    @Test fun expandsImplementedPlaceholdersAndKeepsReservedOnes() {
        val out=MomentPromptPlaceholders.expand("{{role_name}} 以 {{identity_name}} 的口吻 {{chat_today}}","小夏","阿岚")
        assertEquals("小夏 以 阿岚 的口吻 {{chat_today}}",out)
    }
}

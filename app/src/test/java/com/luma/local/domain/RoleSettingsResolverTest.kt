package com.luma.local.domain

import org.junit.Assert.*
import org.junit.Test

class RoleSettingsResolverTest {
    private val active = CloudSettings(
        enabled = true, provider = CloudProviderKind.OPENAI,
        baseUrl = "https://active.example.test/v1", apiKey = "synthetic-active-key", model = "global-model",
    )
    private val other = CloudSettings(
        provider = CloudProviderKind.DEEPSEEK, baseUrl = "https://other.example.test/v1",
        apiKey = "synthetic-other-key", model = "profile-model",
    )
    private val settings = LumaSettings(
        selectedModelId = 42L, temperature = 0.4f, selectedIdentityId = 7L,
        cloud = active, cloudProfiles = mapOf(CloudProviderKind.OPENAI to active, CloudProviderKind.DEEPSEEK to other),
    )

    @Test fun absentAndGlobalRolesInheritTheExactSnapshot() {
        assertSame(settings, settings.forRole(null))
        assertSame(settings, settings.forRole(Role(defaultModelId = 99L)))
        assertSame(settings, settings.forRole(Role(modelSource = "unknown")))
    }

    @Test fun localBindingSelectsItsModelAndDisablesCloudOnlyInTheResolvedCopy() {
        val result = settings.forRole(Role(modelSource = "local", defaultModelId = 91L))
        assertEquals(91L, result.selectedModelId)
        assertFalse(result.cloud.enabled)
        assertEquals(7L, result.selectedIdentityId)
        assertEquals(settings.temperature, result.temperature)
        assertSame(settings.cloudProfiles, result.cloudProfiles)
        assertTrue(settings.cloud.enabled)
        assertEquals(42L, settings.selectedModelId)
    }

    @Test fun cloudBindingUsesOnlyItsOwnProfileAndRoleModel() {
        val result = settings.forRole(Role(modelSource = "cloud", cloudProviderId = "deepseek", cloudModel = "role-model"))
        assertTrue(result.cloud.enabled)
        assertEquals(CloudProviderKind.DEEPSEEK, result.cloud.provider)
        assertEquals(other.apiKey, result.cloud.apiKey)
        assertEquals(other.baseUrl, result.cloud.baseUrl)
        assertEquals("role-model", result.cloud.model)
        assertEquals(-1L, result.selectedModelId)
        assertEquals("global-model", settings.cloud.model)
        assertEquals("profile-model", settings.cloudProfiles[CloudProviderKind.DEEPSEEK]?.model)
    }

    @Test fun missingProviderNeverBorrowsTheActiveKeyOrLocalModel() {
        val result = settings.forRole(Role(modelSource = "cloud", cloudProviderId = "doubao", cloudModel = "model-id"))
        assertTrue(result.cloud.enabled)
        assertEquals(CloudProviderKind.DOUBAO, result.cloud.provider)
        assertEquals("", result.cloud.apiKey)
        assertFalse(result.cloud.isConfigured)
        assertEquals(-1L, result.selectedModelId)
    }

    @Test fun cloudBindingDoesNotFallBackToTheActiveProfileWhenProfilesAreEmpty() {
        val result = settings.copy(cloudProfiles = emptyMap()).forRole(
            Role(modelSource = "cloud", cloudProviderId = "openai", cloudModel = "role-model"),
        )
        assertEquals("", result.cloud.apiKey)
        assertEquals("", result.cloud.baseUrl)
        assertFalse(result.cloud.isConfigured)
    }

    @Test fun unknownProviderCannotInheritTheFromIdFallbackKey() {
        val result = settings.forRole(Role(modelSource = "cloud", cloudProviderId = "foreign-provider", cloudModel = "model"))
        assertEquals("", result.cloud.apiKey)
        assertFalse(result.cloud.isConfigured)
    }

    @Test fun mismatchedProfileIsRejected() {
        val result = settings.copy(cloudProfiles = mapOf(CloudProviderKind.DEEPSEEK to active)).forRole(
            Role(modelSource = "cloud", cloudProviderId = "deepseek", cloudModel = "role-model"),
        )
        assertEquals("", result.cloud.apiKey)
        assertFalse(result.cloud.isConfigured)
    }

    @Test fun unconfiguredCustomProfileStaysUnconfigured() {
        val result = settings.forRole(Role(modelSource = "cloud", cloudProviderId = "custom", cloudModel = "local-server-model"))
        assertEquals(CloudProviderKind.CUSTOM, result.cloud.provider)
        assertEquals("", result.cloud.baseUrl)
        assertEquals("", result.cloud.apiKey)
        assertFalse(result.cloud.isConfigured)
    }

    @Test fun configuredCustomProfileMayUseAnUnauthenticatedLocalServer() {
        val custom = CloudSettings(provider = CloudProviderKind.CUSTOM, baseUrl = "http://localhost:11434/v1")
        val result = settings.copy(cloudProfiles = mapOf(CloudProviderKind.CUSTOM to custom)).forRole(
            Role(modelSource = "cloud", cloudProviderId = "custom", cloudModel = "local-server-model"),
        )
        assertTrue(result.cloud.enabled)
        assertTrue(result.cloud.isConfigured)
        assertEquals("", result.cloud.apiKey)
    }

    @Test fun planRolesResolveOnlyTheirMatchingProfileUrlKeyAndModel() {
        val plans = listOf(CloudProviderKind.ARK_AGENT_PLAN, CloudProviderKind.ARK_CODING_PLAN)
        val profiles = settings.cloudProfiles + plans.associateWith { provider ->
            CloudSettings(provider = provider, baseUrl = provider.defaultBaseUrl,
                apiKey = "synthetic-${provider.id}-key", model = provider.defaultModel)
        } + (CloudProviderKind.DOUBAO to CloudSettings(provider = CloudProviderKind.DOUBAO, apiKey = "synthetic-ordinary-key"))
        val snapshot = settings.copy(cloudProfiles = profiles)
        plans.forEach { provider ->
            provider.quickModels.forEach { model ->
                val result = snapshot.forRole(Role(modelSource = "cloud", cloudProviderId = provider.id, cloudModel = model))
                assertTrue(result.cloud.enabled)
                assertEquals(provider, result.cloud.provider)
                assertEquals(profiles[provider]?.apiKey, result.cloud.apiKey)
                assertEquals(provider.defaultBaseUrl, result.cloud.effectiveBaseUrl)
                assertEquals(model, result.cloud.effectiveModel)
                assertTrue(result.cloud.isConfigured)
                assertNotNull(result.cloud.appUsageIssue)
                assertEquals(-1L, result.selectedModelId)
                assertSame(profiles, result.cloudProfiles)
            }
            val missing = snapshot.copy(cloudProfiles = profiles - provider).forRole(
                Role(modelSource = "cloud", cloudProviderId = provider.id, cloudModel = provider.defaultModel),
            )
            assertEquals("", missing.cloud.apiKey)
            assertFalse(missing.cloud.isConfigured)
            val wrongProvider = plans.first { it != provider }
            val mismatched = snapshot.copy(cloudProfiles = profiles + (provider to profiles.getValue(wrongProvider))).forRole(
                Role(modelSource = "cloud", cloudProviderId = provider.id, cloudModel = provider.defaultModel),
            )
            assertEquals("", mismatched.cloud.apiKey)
            assertFalse(mismatched.cloud.isConfigured)
        }
        assertSame(active, snapshot.cloud)
        assertEquals("synthetic-ordinary-key", snapshot.cloudProfiles[CloudProviderKind.DOUBAO]?.apiKey)
    }
}

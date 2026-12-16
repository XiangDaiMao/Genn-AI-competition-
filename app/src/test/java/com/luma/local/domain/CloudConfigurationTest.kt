package com.luma.local.domain

import androidx.datastore.preferences.core.*
import com.luma.local.data.prefs.SettingsRepository
import org.junit.Assert.*
import org.junit.Test

class CloudConfigurationTest {
    private val provider=stringPreferencesKey("cloud_provider")
    private val url=stringPreferencesKey("cloud_base_url")
    private val key=stringPreferencesKey("cloud_api_key")
    private val model=stringPreferencesKey("cloud_model")

    @Test fun selectingProviderReplacesOldMockEndpointAndKeepsOldProfile() {
        val p=mutablePreferencesOf(provider to "custom",url to "http://10.0.2.2:8099/v1",key to "test-key",model to "mock-model")
        SettingsRepository.switchCloudProvider(p,CloudProviderKind.DEEPSEEK)
        assertEquals(CloudProviderKind.DEEPSEEK.defaultBaseUrl,p[url])
        assertEquals("deepseek-flash",p[model]);assertEquals("",p[key])
        SettingsRepository.switchCloudProvider(p,CloudProviderKind.CUSTOM)
        assertEquals("http://10.0.2.2:8099/v1",p[url]);assertEquals("test-key",p[key]);assertEquals("mock-model",p[model])
    }
    @Test fun eachProviderRestoresItsOwnCustomModelAndKey() {
        val p=mutablePreferencesOf(provider to "deepseek",url to "https://example.test/v1",key to "provider-a-key",model to "custom-chat")
        SettingsRepository.switchCloudProvider(p,CloudProviderKind.OPENAI)
        assertEquals(CloudProviderKind.OPENAI.defaultBaseUrl,p[url]);assertEquals("",p[key])
        p[key]="provider-b-key"
        SettingsRepository.switchCloudProvider(p,CloudProviderKind.DEEPSEEK)
        assertEquals("https://example.test/v1",p[url]);assertEquals("provider-a-key",p[key]);assertEquals("custom-chat",p[model])
        SettingsRepository.switchCloudProvider(p,CloudProviderKind.OPENAI)
        assertEquals("provider-b-key",p[key])
    }
    @Test fun tappingCurrentProviderDoesNotEraseUserEdits() {
        val p=mutablePreferencesOf(provider to "deepseek",url to "https://gateway.test/v1",key to "user-key",model to "special-model")
        SettingsRepository.switchCloudProvider(p,CloudProviderKind.DEEPSEEK)
        assertEquals("https://gateway.test/v1",p[url]);assertEquals("special-model",p[model]);assertEquals("user-key",p[key])
    }
    @Test fun onlyKnownQaServiceIsMarkedAsTest() {
        val c=CloudSettings(enabled=true,provider=CloudProviderKind.CUSTOM,baseUrl="http://10.0.2.2:8099/v1",model="mock-model")
        assertTrue(c.isTestService);assertFalse(c.statusLabel.startsWith("云端 ·"))
        assertFalse(c.copy(baseUrl="http://127.0.0.1:11434/v1",model="llama3").isTestService)
        assertFalse(c.copy(baseUrl="https://api.example.test/v1").isTestService)
    }
    @Test fun realProvidersNeedKeysWhileLocalCompatibleServicesCanBeUnauthenticated() {
        assertFalse(CloudSettings(provider=CloudProviderKind.DEEPSEEK).isConfigured)
        assertTrue(CloudSettings(provider=CloudProviderKind.DEEPSEEK,apiKey="real-key").isConfigured)
        assertTrue(CloudSettings(provider=CloudProviderKind.CUSTOM,baseUrl="http://localhost:11434/v1",model="local-model").isConfigured)
        assertFalse(CloudSettings(provider=CloudProviderKind.CUSTOM,baseUrl="file:///tmp",model="model").isConfigured)
    }
    @Test fun cloudPromptDoesNotClaimOfflineAndKeepsRoleAndLatestQuestionGrounding() {
        val prompt=PromptComposer.buildForCloud(LumaSettings.DEFAULT_SYSTEM_PROMPT,Role(name="Alice",personality="温柔"),null)
        assertFalse(prompt.contains("fully offline"));assertTrue(prompt.contains("Alice"));assertTrue(prompt.contains("最新的问题"));assertTrue(prompt.contains("不要编造"))
    }
    @Test fun cloudPromptPreservesUserRules() {
        val prompt=PromptComposer.buildForCloud("用简短的中文回答",null,null)
        assertTrue(prompt.startsWith("用简短的中文回答"));assertTrue(prompt.contains("不确定"))
    }
    @Test fun planProvidersSupportCompatibleConfigurationAndVerifiedModels() {
        assertEquals(CloudProviderKind.ARK_AGENT_PLAN, CloudProviderKind.fromId("ark_agent_plan"))
        assertEquals(CloudProviderKind.ARK_CODING_PLAN, CloudProviderKind.fromId("ark_coding_plan"))
        assertEquals("https://ark.cn-beijing.volces.com/api/plan/v3", CloudProviderKind.ARK_AGENT_PLAN.defaultBaseUrl)
        assertEquals("https://ark.cn-beijing.volces.com/api/coding/v3", CloudProviderKind.ARK_CODING_PLAN.defaultBaseUrl)
        assertEquals("doubao-seed-2.1-pro", CloudProviderKind.ARK_AGENT_PLAN.defaultModel)
        assertEquals("ark-code-latest", CloudProviderKind.ARK_CODING_PLAN.defaultModel)
        val models = listOf("doubao-seed-2.1-pro", "doubao-seed-2.1-lite", "doubao-seed-2.0-mini",
            "doubao-seed-evolving", "deepseek-v4.1-flash", "deepseek-v4-pro", "glm-5.3", "kimi-k3.1-pro", "ark-code-latest")
        listOf(CloudProviderKind.ARK_AGENT_PLAN, CloudProviderKind.ARK_CODING_PLAN).forEach { kind ->
            assertTrue(kind.appUsageAllowed)
            assertEquals(models, kind.quickModels)
            assertFalse(CloudSettings(provider = kind).isConfigured)
            val config = CloudSettings(provider = kind, apiKey = "test-only-key")
            assertTrue(config.isConfigured)
            assertNotNull(config.appUsageIssue)
            assertNull(config.configurationIssue)
            models.forEach { model ->
                assertTrue(config.copy(model = model).isConfigured)
                assertEquals(model.startsWith("doubao-seed") || model.startsWith("deepseek-"),
                    config.copy(model = model).supportsThinkingSwitch)
            }
            assertTrue(config.copy(baseUrl = "http://localhost:11434/v1", model = "local-model").isConfigured)
        }
    }

    @Test fun customPlanEndpointsRemainCompatibleWithUsageGuidance() {
        val blocked = listOf(
            "https://ark.cn-beijing.volces.com/api/plan/v3",
            "https://ark.cn-beijing.volces.com/api/coding/v3",
            "https://ark.cn-beijing.volces.com/api/coding",
            "https://ARK.CN-BEIJING.VOLCES.COM./api/PLAN/v3/",
            "https://ark.ap-southeast-1.volces.com/api/coding/messages",
            "https://ark.cn-beijing.volces.com/api/%70lan/v3",
            "https://ark.cn-beijing.volces.com/api%2Fcoding/v3",
            "https://ark.cn-beijing.volces.com//api//plan/v3",
            "https://ark.cn-beijing.volces.com/other/../api/plan/v3",
        )
        blocked.forEach { endpoint ->
            listOf(CloudProviderKind.CUSTOM, CloudProviderKind.DOUBAO, CloudProviderKind.ANTHROPIC).forEach { kind ->
                val config = CloudSettings(provider = kind, baseUrl = endpoint, apiKey = "test-only-key", model = "arbitrary")
                assertNotNull(endpoint, config.appUsageIssue)
                assertTrue(endpoint, config.isConfigured)
            }
        }
        assertTrue(CloudSettings(provider = CloudProviderKind.DOUBAO, apiKey = "test-only-key").isConfigured)
        assertTrue(CloudSettings(provider = CloudProviderKind.CUSTOM, baseUrl = "https://gateway.example.test/api/plan/v3", model = "anything").isConfigured)
        assertTrue(CloudSettings(provider = CloudProviderKind.CUSTOM, baseUrl = "https://ark.cn-beijing.volces.com/api/v3", model = "anything").isConfigured)
    }

    @Test fun verifiedQuickModelsAndDefaultsAreOrdinaryApiIds() {
        assertEquals("deepseek-flash", CloudProviderKind.DEEPSEEK.defaultModel)
        assertEquals(listOf("deepseek-flash", "deepseek-v4-pro"), CloudProviderKind.DEEPSEEK.quickModels)
        assertEquals("gpt-6-luna", CloudProviderKind.OPENAI.defaultModel)
        assertEquals(listOf("claude-haiku-5-5", "claude-sonnet-5-5", "claude-opus-5-5"), CloudProviderKind.ANTHROPIC.quickModels)
        assertEquals("doubao-seed-2-1-pro-260915", CloudProviderKind.DOUBAO.defaultModel)
        assertEquals(listOf("doubao-seed-2-1-pro-260915"), CloudProviderKind.DOUBAO.quickModels)
        assertTrue(CloudProviderKind.CUSTOM.quickModels.isEmpty())
        CloudProviderKind.entries.filter { it.appUsageAllowed && it != CloudProviderKind.CUSTOM }.forEach {
            assertTrue(it.defaultModel in it.quickModels)
        }
    }

    @Test fun deepSeekThinkingSwitchAppliesToBothCurrentModelsOnly() {
        listOf("deepseek-flash", "deepseek-v4-pro").forEach { model ->
            assertTrue(CloudSettings(provider = CloudProviderKind.DEEPSEEK, model = model).supportsThinkingSwitch)
        }
        assertFalse(CloudSettings(provider = CloudProviderKind.DEEPSEEK, model = "deepseek-chat").supportsThinkingSwitch)
        assertFalse(CloudSettings(provider = CloudProviderKind.ANTHROPIC).supportsThinkingSwitch)
    }

    @Test fun urlCannotContainCredentialsQueryOrFragment() {
        listOf("https://user:password@example.test/v1", "https://example.test/v1?key=test", "https://example.test/v1#fragment").forEach {
            assertFalse(CloudSettings(provider = CloudProviderKind.CUSTOM, baseUrl = it, model = "arbitrary").isConfigured)
        }
    }

    @Test fun switchingAwayFromLegacyPlanNeverCopiesItsKeyToAnOrdinaryProvider() {
        val p = mutablePreferencesOf(provider to "ark_agent_plan", url to CloudProviderKind.DOUBAO.defaultBaseUrl,
            key to "plan-test-key", model to "doubao-seed-2.1-pro")
        SettingsRepository.switchCloudProvider(p, CloudProviderKind.DOUBAO)
        assertEquals("", p[key])
        assertEquals("doubao-seed-2-1-pro-260915", p[model])
        p[key] = "ordinary-test-key"
        SettingsRepository.switchCloudProvider(p, CloudProviderKind.ARK_AGENT_PLAN)
        assertEquals("plan-test-key", p[key])
        assertTrue(CloudSettings(provider = CloudProviderKind.ARK_AGENT_PLAN, baseUrl = p[url].orEmpty(),
            apiKey = p[key].orEmpty(), model = p[model].orEmpty()).isConfigured)
        SettingsRepository.switchCloudProvider(p, CloudProviderKind.DOUBAO)
        assertEquals("ordinary-test-key", p[key])
    }

    @Test fun anthropicProfileRestoresItsOwnModelUrlAndKey() {
        val p = mutablePreferencesOf(provider to "custom", url to "http://localhost:11434/v1", key to "", model to "local")
        SettingsRepository.switchCloudProvider(p, CloudProviderKind.ANTHROPIC)
        assertEquals(CloudProviderKind.ANTHROPIC.defaultBaseUrl, p[url])
        assertEquals("claude-haiku-5-5", p[model])
        assertEquals("", p[key])
        p[model] = "claude-sonnet-5-5"
        p[key] = "anthropic-test-key"
        SettingsRepository.switchCloudProvider(p, CloudProviderKind.DEEPSEEK)
        assertEquals("", p[key])
        SettingsRepository.switchCloudProvider(p, CloudProviderKind.ANTHROPIC)
        assertEquals("claude-sonnet-5-5", p[model])
        assertEquals("anthropic-test-key", p[key])
    }
}

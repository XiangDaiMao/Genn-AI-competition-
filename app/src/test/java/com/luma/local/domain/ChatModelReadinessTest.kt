package com.luma.local.domain

import com.luma.local.inference.BackendKind
import com.luma.local.inference.ModelRuntimeState
import com.luma.local.ui.chat.isLocalModelReady
import com.luma.local.ui.chat.forLocalCall
import com.luma.local.ui.chat.modelHistory
import com.luma.local.data.db.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatModelReadinessTest {
    private fun ready(modelId: Long) = ModelRuntimeState.Ready(
        modelId = modelId,
        modelName = "fixture-model",
        backend = BackendKind.CPU,
        maxContextTokens = 2048,
        isDynamicContext = false,
        fallbackFromGpu = false,
        loadMillis = 1,
        contextTokens = 2048,
    )

    @Test fun readyFromPreviousRoleCannotBeUsedDuringModelSwitch() {
        val global = LumaSettings(selectedModelId = 10L)
        val current = global.forRole(Role(id = 2L, modelSource = "local", defaultModelId = 20L))
        assertFalse(current.isLocalModelReady(ready(10L)))
        assertTrue(current.isLocalModelReady(ready(20L)))
    }

    @Test fun localRoleOverridesEnabledGlobalCloudForReadiness() {
        val global = LumaSettings(selectedModelId = 10L, cloud = CloudSettings(enabled = true))
        val current = global.forRole(Role(modelSource = "local", defaultModelId = 20L))
        assertTrue(current.isLocalModelReady(ready(20L)))
        assertFalse(global.isLocalModelReady(ready(10L)))
        assertTrue(global.cloud.enabled)
    }

    @Test fun cloudRoleNeverReusesAnyLocalReadyState() {
        val current = LumaSettings(selectedModelId = 10L).forRole(
            Role(modelSource = "cloud", cloudProviderId = "deepseek", cloudModel = "fixture-model"),
        )
        assertFalse(current.isLocalModelReady(ready(10L)))
        assertFalse(current.isLocalModelReady(ready(-1L)))
    }

    @Test fun missingBindingAndNonReadyStatesAreRejected() {
        listOf(-1L, 0L).forEach { id ->
            assertFalse(LumaSettings(selectedModelId = id).isLocalModelReady(ready(id)))
        }
        val selected = LumaSettings(selectedModelId = 10L)
        assertFalse(selected.isLocalModelReady(ModelRuntimeState.NoModel))
        assertFalse(selected.isLocalModelReady(ModelRuntimeState.Loading("fixture", BackendKind.CPU, "loading")))
        assertFalse(selected.isLocalModelReady(ModelRuntimeState.Error("fixture", "failed")))
    }

    @Test fun rapidBindingsRequireTheFinalModelWithoutChangingTheGlobalDefault() {
        val global = LumaSettings(selectedModelId = 10L)
        val binding = Role(id = 7L, modelSource = "local", defaultModelId = 20L)
        val first = global.forRole(binding)
        val cloud = global.forRole(binding.copy(modelSource = "cloud", cloudProviderId = "deepseek", cloudModel = "fixture"))
        val final = global.forRole(binding.copy(defaultModelId = 30L))
        assertTrue(first.isLocalModelReady(ready(20L)))
        assertFalse(cloud.isLocalModelReady(ready(20L)))
        assertFalse(final.isLocalModelReady(ready(20L)))
        assertTrue(final.isLocalModelReady(ready(30L)))
        assertTrue(global.isLocalModelReady(ready(10L)))
    }

    @org.junit.Test fun cloudChatUsesAnInstalledLocalModelForVoice() {
        val global = LumaSettings(selectedModelId = 12L, cloud = CloudSettings(enabled = true, apiKey = "fixture"))
        val cloudRole = Role(name = "Cloud role", modelSource = "cloud")
        val local = global.forLocalCall(cloudRole)
        assertEquals(12L, local.selectedModelId)
        assertFalse(local.cloud.enabled)
        assertEquals("", local.cloud.apiKey)
        assertEquals(30L, global.forLocalCall(Role(name = "Local role", modelSource = "local", defaultModelId = 30L)).selectedModelId)
        assertTrue(global.cloud.enabled)
    }

    @org.junit.Test fun cloudRoleWithOwnLocalModelKeepsItsVoiceIdentity() {
        val global = LumaSettings(selectedModelId = 12L, cloud = CloudSettings(enabled = true, apiKey = "fixture"))
        val role = Role(name = "Cloud role", modelSource = "cloud", defaultModelId = 40L)
        val call = global.forLocalCall(role)
        // 通话仍只用本机模型，但必须优先用角色自己绑定的那一个。
        assertEquals(40L, call.selectedModelId)
        assertFalse(call.cloud.enabled)
        assertFalse(call.cloud.apiKey.isNotEmpty())
        // 不能污染全局设置或把云端凭据带进通话。
        assertEquals(12L, global.selectedModelId)
        assertTrue(global.cloud.enabled)
    }

    @org.junit.Test fun cloudRequestsExcludeLocalCallTranscripts() {
        val call = MessageEntity(conversationId = 1, role = "user", content = "local call", createdAt = 1, localOnly = true)
        val text = call.copy(content = "cloud text", localOnly = false)
        val history = listOf(call, text)
        assertEquals(listOf(text), history.modelHistory(cloud = true))
        assertEquals(history, history.modelHistory(cloud = false))
    }
}

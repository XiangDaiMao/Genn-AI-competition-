package com.luma.local.data.repo

import com.luma.local.data.prefs.SettingsRepository
import com.luma.local.domain.CloudEgressPolicy
import com.luma.local.domain.LumaSettings
import com.luma.local.domain.PromptComposer
import com.luma.local.domain.SamplerSettings
import com.luma.local.inference.ConversationSeed
import com.luma.local.inference.LocalEngineRouter
import com.luma.local.inference.ModelRuntimeState
import com.luma.local.inference.CloudChatClient
import com.luma.local.inference.splitThinkingAndAnswer
import com.luma.local.util.AppLanguage
import kotlinx.coroutines.flow.first
import java.io.IOException

/**
 * 单轮文本生成器：给「虚拟手机」这类不经过聊天会话的功能使用。
 *
 * 与聊天完全隔离（独立负 conversationId、空历史），支持云端与本地两种模式，
 * 逻辑对齐 [MomentRepository] 的单轮生成路径。
 */
class OneShotTextGenerator(
    private val identityRepository: IdentityRepository,
    private val roleRepository: RoleRepository,
    private val promptPresetRepository: PromptPresetRepository,
    private val settingsRepository: SettingsRepository,
    private val engine: LocalEngineRouter,
) {
    suspend fun complete(
        identityId: Long,
        roleId: Long,
        instruction: String,
        maxTokens: Int = 700,
        worldPrompt: String = "",
        feature: CloudEgressPolicy.Feature = CloudEgressPolicy.Feature.OTHER,
    ): String {
        val role = roleRepository.get(roleId)
        val global: LumaSettings = settingsRepository.settings.first()
        val cloud = global.cloud
        val preset = promptPresetRepository.get(role?.promptPresetId ?: 0L)
        val identity = identityRepository.get(identityId)

        if (cloud.enabled && !CloudEgressPolicy.cloudAllowed(feature, global.privacy)) {
            // 本地专属语境（如虚拟手机）默认不出网：没有本地模型就明确告知，而不是偷偷发给云端。
            val ready = engine.state.value
            if (ready !is ModelRuntimeState.Ready) throw IOException(CloudEgressPolicy.denialMessage(feature))
        }
        if (cloud.enabled && CloudEgressPolicy.cloudAllowed(feature, global.privacy) && cloud.isTestService) {
            throw IOException(
                AppLanguage.tr(
                    "模拟测试服务不能生成内容，请先配置模型。",
                    "Test stub service cannot generate content. Please configure a model first.",
                ),
            )
        }
        if (cloud.enabled && CloudEgressPolicy.cloudAllowed(feature, global.privacy) && !cloud.isConfigured) {
            throw IOException(
                AppLanguage.tr(
                    "云端请求失败：${cloud.configurationIssue}",
                    "Cloud request failed: ${cloud.configurationIssue}",
                ),
            )
        }
        if (cloud.enabled && CloudEgressPolicy.cloudAllowed(feature, global.privacy)) {
            val systemPrompt = PromptComposer.buildForCloud(global.systemPrompt, role, preset, identity) + worldPrompt
            val builder = StringBuilder()
            CloudChatClient().stream(
                CloudChatClient.Request(
                    baseUrl = cloud.effectiveBaseUrl,
                    provider = cloud.provider,
                    apiKey = cloud.apiKey,
                    model = cloud.effectiveModel,
                    systemPrompt = systemPrompt,
                    history = emptyList(),
                    userMessage = instruction,
                    temperature = 0.85f,
                    topP = 0.95f,
                    maxTokens = maxTokens,
                    thinking = if (cloud.supportsThinkingSwitch) false else null,
                ),
            ).collect { chunk -> builder.append(chunk) }
            if (builder.isBlank()) {
                throw IOException(
                    AppLanguage.tr("模型没有返回内容，请稍后重试。", "The model returned no content. Please try again."),
                )
            }
            return splitThinkingAndAnswer(builder.toString()).second.trim()
        }

        return engine.withSession {
            val ready = engine.state.value as? ModelRuntimeState.Ready
                ?: throw IllegalStateException(
                    AppLanguage.tr(
                        "请先加载一个本地模型，或在设置中启用云端模型",
                        "Please load a local model first, or enable a cloud model in Settings",
                    ),
                )
            val systemPrompt = PromptComposer.build(global.systemPrompt, role, preset, identity) + worldPrompt
            engine.invalidateConversation()
            engine.ensureConversation(
                seed = ConversationSeed(
                    conversationId = -(3_000_000L + roleId + identityId * 10_000L),
                    messages = emptyList(),
                    systemPrompt = systemPrompt,
                    sampler = SamplerSettings(global.temperature, global.topP, global.topK),
                    enableThinking = false,
                ),
                maxContextTokens = ready.contextTokens.takeIf { it > 0 } ?: 4_096,
            )
            val builder = StringBuilder()
            engine.generate(instruction, maxTokens).collect { chunk -> builder.append(chunk) }
            splitThinkingAndAnswer(builder.toString()).second.trim()
        }
    }
}

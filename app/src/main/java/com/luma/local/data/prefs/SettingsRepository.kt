package com.luma.local.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.luma.local.domain.AccentTint
import com.luma.local.domain.BackendPreference
import com.luma.local.domain.ChatWallpaperStyle
import com.luma.local.domain.CloudPrivacySettings
import com.luma.local.domain.EdgeCloudSettings
import com.luma.local.domain.CloudProviderKind
import com.luma.local.domain.CloudSettings
import com.luma.local.domain.ColorStyle
import com.luma.local.domain.ConversationSparkState
import com.luma.local.domain.IncomingCallSettings
import com.luma.local.domain.LocalTokenEstimator
import com.luma.local.domain.LocalTokenUsageStats
import com.luma.local.domain.LumaSettings
import com.luma.local.domain.MemorySummarySettings
import com.luma.local.domain.SparkPolicy
import com.luma.local.domain.ThoughtLinkPolicy
import com.luma.local.domain.ThoughtLinkState
import com.luma.local.domain.MembershipController
import com.luma.local.domain.MembershipLevel
import com.luma.local.domain.MembershipState
import com.luma.local.domain.RedeemCodeCatalog
import com.luma.local.domain.RedeemResult
import com.luma.local.domain.ThemePreference
import com.luma.local.domain.CloudConnection
import org.json.JSONArray
import org.json.JSONObject
import androidx.datastore.preferences.core.MutablePreferences
import com.luma.local.domain.Role
import com.luma.local.domain.forRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "luma_settings",
)

/**
 * 轻量配置层：只存放偏好与少量标量状态，会话与消息使用 Room。
 *
 * v0.10.0：新增会员体系（等级 / 已兑换码 / 朋友圈自动生成 / PRO 提示词模板）。
 * 存储层兜底 check 直接读 `membership_level_v1` 键调 [MembershipController]，与 UI 共用同一判定。
 */
class SettingsRepository internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val keyCipher: ApiKeyCipher,
) {

    /** 测试 / 隔离 DataStore 使用明文实现；生产必须走 [android.content.Context] 构造器。 */
    constructor(dataStore: DataStore<Preferences>) : this(dataStore, PlaintextApiKeyCipher)

    constructor(context: Context) : this(context.applicationContext.settingsDataStore, AndroidKeystoreApiKeyCipher())

    private val migrationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        // 旧键一次性迁移（架构 §1.2）：应用启动时执行一次；测试可显式调用 [migrateLegacyPro]。
        migrationScope.launch {
            runCatching {
                migrateLegacyPro()
                migratePlaintextApiKeys()
            }.onFailure {
                // 不打印凭据、preference 内容或异常消息，只记录类型。
                android.util.Log.e("SettingsRepository", "Credential migration failed: ${it.javaClass.simpleName}")
            }
        }
    }

    /**
     * 把旧版本明文保存的凭据就地加密（幂等，原子）。
     *
     * - 已带 `genn-keystore-v1:` 前缀的值原样保留，不会二次加密；
     * - 任何一步抛错都会回滚整个 edit，旧明文与连接列表保持不变，下次启动重试；
     * - 不删除旧键，连接 JSON 只替换 `key` 字段。
     */
    internal suspend fun migratePlaintextApiKeys() {
        dataStore.edit { prefs ->
            prefs[KEY_CLOUD_API_KEY]?.let { prefs[KEY_CLOUD_API_KEY] = keyCipher.protectStored(it) }
            CloudProviderKind.entries.forEach { kind ->
                val key = profileKey(kind, "key")
                prefs[key]?.let { prefs[key] = keyCipher.protectStored(it) }
            }
            prefs[KEY_CONNECTIONS]?.let { raw ->
                val array = JSONArray(raw)
                var changed = false
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    val original = item.optString("key")
                    val encrypted = keyCipher.protectStored(original)
                    if (original != encrypted) {
                        item.put("key", encrypted)
                        changed = true
                    }
                }
                if (changed) prefs[KEY_CONNECTIONS] = array.toString()
            }
        }
    }


    /**
     * 旧「测试 PRO」键一次性迁移（幂等）：
     * `test_pro_active=true` 且新键未设置 → 写入 `membership_level_v1=PRO`，随后清除旧键。
     */
    internal suspend fun migrateLegacyPro() {
        dataStore.edit { prefs ->
            if (prefs.contains(KEY_TEST_PRO)) {
                if (prefs[KEY_TEST_PRO] == true && prefs[KEY_MEMBERSHIP_LEVEL] == null) {
                    prefs[KEY_MEMBERSHIP_LEVEL] = MembershipLevel.PRO.name
                }
                prefs.remove(KEY_TEST_PRO)
            }
        }
    }

    private fun levelOf(raw: String?): MembershipLevel =
        MembershipLevel.entries.firstOrNull { it.name == raw } ?: MembershipLevel.FREE

    val settings: Flow<LumaSettings> = dataStore.data.map { prefs ->
        val provider = CloudProviderKind.fromId(prefs[KEY_CLOUD_PROVIDER])
        val legacyRawKey = prefs[KEY_CLOUD_API_KEY].orEmpty()
        val legacyKey = if (legacyRawKey.isEmpty()) "" else runCatching { keyCipher.reveal(legacyRawKey) }.getOrNull()
        val legacy = CloudSettings(
            accessIssue = if (legacyKey == null) credentialUnreadable() else null,
            enabled = prefs[KEY_CLOUD_ENABLED] ?: false,
            provider = provider,
            baseUrl = prefs[KEY_CLOUD_BASE_URL].orEmpty(),
            apiKey = legacyKey.orEmpty(),
            model = prefs[KEY_CLOUD_MODEL].orEmpty(),
        )
        val connections = readConnections(prefs, keyCipher)
        val level = levelOf(prefs[KEY_MEMBERSHIP_LEVEL])
        val requestedId = prefs[KEY_ACTIVE_CONNECTION] ?: connections.firstOrNull()?.id.orEmpty()
        val selectedId = requestedId.takeIf { MembershipController.canUseApi(level, connections, it) }
            ?: connections.firstOrNull()?.id.orEmpty()
        val active = connections.firstOrNull { it.id == selectedId }?.config?.copy(enabled=legacy.enabled) ?: legacy
        LumaSettings(
            membership = MembershipState(
                level = level,
                redeemedCodes = prefs[KEY_REDEEMED_CODES] ?: emptySet(),
            ),
            cloudConnections = connections,
            activeCloudConnectionId = selectedId,
            selectedIdentityId = prefs[KEY_SELECTED_IDENTITY] ?: 1L,
            selectedModelId = prefs[KEY_SELECTED_MODEL] ?: -1L,
            temperature = prefs[KEY_TEMPERATURE] ?: 0.8f,
            topP = prefs[KEY_TOP_P] ?: 0.95f,
            topK = prefs[KEY_TOP_K] ?: 40,
            maxTokens = prefs[KEY_MAX_TOKENS] ?: 1024,
            contextTokens = prefs[KEY_CONTEXT_TOKENS] ?: 4096,
            backend = prefs[KEY_BACKEND]?.let { runCatching { BackendPreference.valueOf(it) }.getOrNull() }
                ?: BackendPreference.AUTO,
            theme = if (prefs[KEY_THEME_MIGRATED] == true) {
                prefs[KEY_THEME]?.let { runCatching { ThemePreference.valueOf(it) }.getOrNull() }
                    ?: ThemePreference.LIGHT
            } else {
                // 首页改用白色主色调：旧版本（未记录过选择）默认切换到浅色。
                ThemePreference.LIGHT
            },
            systemPrompt = prefs[KEY_SYSTEM_PROMPT] ?: LumaSettings.DEFAULT_SYSTEM_PROMPT,
            colorStyle = prefs[KEY_COLOR_STYLE]?.let { runCatching { ColorStyle.valueOf(it) }.getOrNull() }
                ?: ColorStyle.LUMA,
            downloadSourceId = prefs[KEY_DOWNLOAD_SOURCE] ?: "hf-mirror",
            cloud = active,
            cloudProfiles = CloudProviderKind.entries.associateWith { kind ->
                if (kind == active.provider) active else {
                    val profileKeyPlain = decryptCredential(keyCipher, prefs[profileKey(kind, "key")].orEmpty())
                    CloudSettings(
                        accessIssue = if (profileKeyPlain == null) credentialUnreadable() else null,
                        provider = kind,
                        baseUrl = prefs[profileKey(kind, "url")] ?: kind.defaultBaseUrl,
                        apiKey = profileKeyPlain.orEmpty(),
                        model = prefs[profileKey(kind, "model")] ?: kind.defaultModel,
                    )
                }
            },
            momentAutoGenerate = prefs[KEY_MOMENT_AUTO_GENERATE] ?: false,
            momentPromptOneshot = prefs[KEY_MOMENT_PROMPT_ONESHOT].orEmpty(),
            momentPromptDefault = prefs[KEY_MOMENT_PROMPT_DEFAULT].orEmpty(),
            showProviderThinking = prefs[KEY_SHOW_PROVIDER_THINKING] ?: true,
            showHomeDivination = prefs[KEY_SHOW_HOME_DIVINATION] ?: true,
            replyAssistEnabled = prefs[KEY_REPLY_ASSIST_ENABLED] ?: true,
            accentTint = AccentTint.fromId(prefs[KEY_ACCENT_TINT]),
            chatWallpaper = ChatWallpaperStyle.fromId(prefs[KEY_CHAT_WALLPAPER]),
            sparkEnabled = prefs[KEY_SPARK_ENABLED] ?: true,
            defaultThoughtLinkTurns = ThoughtLinkPolicy.clampedTurns(
                prefs[KEY_THOUGHT_LINK_TURNS] ?: ThoughtLinkPolicy.DEFAULT_TURNS,
            ),
            autoRoleLikesEnabled = prefs[KEY_AUTO_ROLE_LIKES_ENABLED] ?: true,
            autoRoleLikesMax = (prefs[KEY_AUTO_ROLE_LIKES_MAX] ?: 3).coerceIn(1, 6),
            localTokenStats = LocalTokenEstimator.decode(prefs[KEY_LOCAL_TOKEN_STATS]),
            incomingCall = IncomingCallSettings.decode(prefs[KEY_INCOMING_CALL_SETTINGS]),
            memorySummary = MemorySummarySettings.decode(prefs[KEY_MEMORY_SUMMARY_SETTINGS]),
            privacy = CloudPrivacySettings(
                allowVirtualPhoneCloud = prefs[KEY_VIRTUAL_PHONE_CLOUD] ?: false,
            ),
            edgeCloud = EdgeCloudSettings.decode(prefs[KEY_EDGE_CLOUD_SETTINGS]),
        )
    }

    val thoughtLinks: Flow<Map<Long, ThoughtLinkState>> = dataStore.data.map { prefs ->
        ThoughtLinkPolicy.decodeMap(prefs[KEY_THOUGHT_LINKS_JSON])
    }

    val sparkStates: Flow<Map<Long, ConversationSparkState>> = dataStore.data.map { prefs ->
        SparkPolicy.decodeMap(prefs[KEY_SPARK_STATES_JSON])
    }

    suspend fun setShowProviderThinking(value: Boolean) {
        dataStore.edit { it[KEY_SHOW_PROVIDER_THINKING] = value }
    }

    suspend fun setShowHomeDivination(value: Boolean) {
        dataStore.edit { it[KEY_SHOW_HOME_DIVINATION] = value }
    }

    suspend fun setReplyAssistEnabled(value: Boolean) {
        dataStore.edit { it[KEY_REPLY_ASSIST_ENABLED] = value }
    }

    suspend fun setAccentTint(value: AccentTint) {
        dataStore.edit { it[KEY_ACCENT_TINT] = value.id }
    }

    suspend fun setChatWallpaper(value: ChatWallpaperStyle) {
        dataStore.edit { it[KEY_CHAT_WALLPAPER] = value.id }
    }

    suspend fun setSparkEnabled(value: Boolean) {
        dataStore.edit { it[KEY_SPARK_ENABLED] = value }
    }

    suspend fun setDefaultThoughtLinkTurns(turns: Int) {
        dataStore.edit { it[KEY_THOUGHT_LINK_TURNS] = ThoughtLinkPolicy.clampedTurns(turns) }
    }

    suspend fun setAutoRoleLikesEnabled(value: Boolean) {
        dataStore.edit { it[KEY_AUTO_ROLE_LIKES_ENABLED] = value }
    }

    suspend fun setAutoRoleLikesMax(max: Int) {
        dataStore.edit { it[KEY_AUTO_ROLE_LIKES_MAX] = max.coerceIn(1, 6) }
    }

    suspend fun setThoughtLink(conversationId: Long, state: ThoughtLinkState?) {
        dataStore.edit { prefs ->
            val current = ThoughtLinkPolicy.decodeMap(prefs[KEY_THOUGHT_LINKS_JSON]).toMutableMap()
            if (state != null && state.isActive) current[conversationId] = state else current.remove(conversationId)
            prefs[KEY_THOUGHT_LINKS_JSON] = ThoughtLinkPolicy.encodeMap(current)
        }
    }

    suspend fun recordSpark(conversationId: Long, nowMillis: Long = System.currentTimeMillis()): ConversationSparkState {
        var result = ConversationSparkState()
        dataStore.edit { prefs ->
            val current = SparkPolicy.decodeMap(prefs[KEY_SPARK_STATES_JSON]).toMutableMap()
            result = SparkPolicy.recordCompletedSpark(current[conversationId], nowMillis)
            current[conversationId] = result
            prefs[KEY_SPARK_STATES_JSON] = SparkPolicy.encodeMap(current)
        }
        return result
    }

    suspend fun recordLocalTokenUsage(inputTokens: Int, outputTokens: Int) {
        if (inputTokens <= 0 && outputTokens <= 0) return
        dataStore.edit { prefs ->
            val prev = LocalTokenEstimator.decode(prefs[KEY_LOCAL_TOKEN_STATS])
            val next = LocalTokenUsageStats(
                inputTokens = prev.inputTokens + inputTokens.coerceAtLeast(0),
                outputTokens = prev.outputTokens + outputTokens.coerceAtLeast(0),
                turns = prev.turns + 1,
                lastTurnInput = inputTokens.coerceAtLeast(0),
                lastTurnOutput = outputTokens.coerceAtLeast(0),
                updatedAt = System.currentTimeMillis(),
            )
            prefs[KEY_LOCAL_TOKEN_STATS] = LocalTokenEstimator.encode(next)
        }
    }

    suspend fun resetLocalTokenUsage() {
        dataStore.edit { it.remove(KEY_LOCAL_TOKEN_STATS) }
    }

    suspend fun saveConnection(connection: CloudConnection) {
        require(connection.name.trim().isNotEmpty()) { com.luma.local.util.AppLanguage.tr("请填写配置名称", "Please enter a profile name") }
        require(connection.config.isConfigured) { connection.config.configurationIssue.orEmpty() }
        dataStore.edit { prefs ->
            val level = levelOf(prefs[KEY_MEMBERSHIP_LEVEL])
            val list=readConnections(prefs, keyCipher).toMutableList()
            val index=list.indexOfFirst{it.id==connection.id}
            check(index>=0 || MembershipController.canAddApi(level,list.size)) {
                com.luma.local.util.AppLanguage.tr(
                    "当前等级仅支持 1 个 API 配置，开通 PRO 可保存多个配置",
                    "Current plan supports 1 API profile. Upgrade to PRO to save more.",
                )
            }
            check(index<0 || MembershipController.canUseApi(level,list,connection.id)) {
                com.luma.local.util.AppLanguage.tr(
                    "此 API 配置已被会员等级锁定，请先升级",
                    "This API profile is locked by your membership tier. Please upgrade first.",
                )
            }
            require(list.none{it.id!=connection.id && it.name.equals(connection.name.trim(),true)}) {
                com.luma.local.util.AppLanguage.tr("配置名称已存在", "Profile name already exists")
            }
            val saved=connection.copy(name=connection.name.trim().take(40),config=connection.config.copy(enabled=false,accessIssue=null))
            if(index<0)list.add(saved) else list[index]=saved
            writeConnections(prefs,list,keyCipher)
            val activeId=prefs[KEY_ACTIVE_CONNECTION] ?: list.firstOrNull()?.id.orEmpty()
            if(activeId==saved.id || list.size==1) activate(prefs,saved,keyCipher)
        }
    }

    suspend fun selectConnection(id: String) = dataStore.edit { prefs ->
        val level = levelOf(prefs[KEY_MEMBERSHIP_LEVEL])
        val list=readConnections(prefs, keyCipher)
        check(MembershipController.canUseApi(level,list,id)) {
            com.luma.local.util.AppLanguage.tr(
                "此 API 配置已被会员等级锁定，请先升级",
                "This API profile is locked by your membership tier. Please upgrade first.",
            )
        }
        activate(prefs,list.first{it.id==id},keyCipher)
    }

    suspend fun deleteConnection(id: String) = dataStore.edit { prefs ->
        val old=readConnections(prefs, keyCipher)
        val list=old.filterNot{it.id==id}
        writeConnections(prefs,list,keyCipher)
        val removed=old.firstOrNull{it.id==id}
        if((prefs[KEY_ACTIVE_CONNECTION] ?: old.firstOrNull()?.id)==id) {
            if(list.isNotEmpty()) activate(prefs,list.first(),keyCipher) else {
                prefs[KEY_ACTIVE_CONNECTION]=""
                prefs[KEY_CLOUD_ENABLED]=false
                prefs[KEY_CLOUD_BASE_URL]="";prefs[KEY_CLOUD_MODEL]="";prefs[KEY_CLOUD_API_KEY]=""
            }
        }
        removed?.let { deleted ->
            val provider=deleted.config.provider
            // 存储为密文，比较前必须解密，否则永远不相等会留下孤立凭据。
            val storedProfileKey = runCatching { keyCipher.reveal(prefs[profileKey(provider,"key")].orEmpty()) }.getOrNull()
            if(storedProfileKey==deleted.config.apiKey && list.none{it.config.provider==provider && it.config.apiKey==deleted.config.apiKey}) {
                prefs[profileKey(provider,"key")]="";prefs[profileKey(provider,"url")]="";prefs[profileKey(provider,"model")]=""
            }
        }
    }

    // ---- 会员体系（v0.10.0）----

    /**
     * 兑换码：校验与写入在同一 `edit{}` 内完成（防并发重复兑换）。
     * 成功则写入等级并把码加入作废集；失败不改任何状态。
     */
    suspend fun redeemCode(rawCode: String): RedeemResult {
        var result: RedeemResult = RedeemResult.Invalid
        dataStore.edit { prefs ->
            val code = rawCode.trim().uppercase()
            val used = prefs[KEY_REDEEMED_CODES] ?: emptySet()
            val validated = RedeemCodeCatalog.validate(code, used)
            if (validated is RedeemResult.Success) {
                applyMembershipLevel(prefs, validated.level, keyCipher)
                prefs[KEY_REDEEMED_CODES] = used + code
            }
            result = validated
        }
        return result
    }

    /** 模拟等级切换（调试入口）：切换即时生效；降低等级不删除任何 API 配置。 */
    suspend fun setMembershipLevel(level: MembershipLevel) = dataStore.edit { prefs ->
        applyMembershipLevel(prefs, level, keyCipher)
    }

    suspend fun setMomentAutoGenerate(enabled: Boolean) = edit { it[KEY_MOMENT_AUTO_GENERATE] = enabled }

    /** 保存 PRO 提示词模板：两个键一次写入（null 表示该键保持不变）。 */
    suspend fun saveMomentPrompt(oneshot: String?, default: String?) = edit { prefs ->
        if (oneshot != null) prefs[KEY_MOMENT_PROMPT_ONESHOT] = oneshot
        if (default != null) prefs[KEY_MOMENT_PROMPT_DEFAULT] = default
    }

    suspend fun effectiveSettings(role: Role?): LumaSettings = settings.first().forRole(role)

    /** Save one provider atomically without changing the global provider or enabled state. */
    suspend fun saveCloudProfile(config: CloudSettings) {
        dataStore.edit { prefs ->
            val kind = config.provider
            val url = config.baseUrl.trim()
            val key = config.apiKey.trim()
            val model = config.model.trim()
            val profileKeyName = profileKey(kind, "key")
            // 密钥无法解密时用户看到的为空串；此时保存其他字段不得顺手清掉原密文。
            val protectedKey = protectPreservingUnreadable(prefs, profileKeyName, key, keyCipher)
            prefs[profileKey(kind, "url")] = url
            prefs[profileKeyName] = protectedKey
            prefs[profileKey(kind, "model")] = model
            if (CloudProviderKind.fromId(prefs[KEY_CLOUD_PROVIDER]) == kind) {
                prefs[KEY_CLOUD_BASE_URL] = url
                prefs[KEY_CLOUD_API_KEY] = protectedKey
                prefs[KEY_CLOUD_MODEL] = model
                val list=readConnections(prefs, keyCipher)
                val activeId=prefs[KEY_ACTIVE_CONNECTION] ?: list.firstOrNull()?.id
                if(list.any{it.id==activeId})writeConnections(prefs,list.map {
                    if(it.id==activeId)it.copy(config=config.copy(enabled=false)) else it
                },keyCipher)
            }
        }
    }

    suspend fun setSelectedIdentity(id: Long) = edit { it[KEY_SELECTED_IDENTITY] = id }

    suspend fun setSelectedModel(id: Long) = edit { it[KEY_SELECTED_MODEL] = id }

    suspend fun setTemperature(value: Float) = edit { it[KEY_TEMPERATURE] = value.coerceIn(0f, 2f) }

    suspend fun setTopP(value: Float) = edit { it[KEY_TOP_P] = value.coerceIn(0.05f, 1f) }

    suspend fun setTopK(value: Int) = edit { it[KEY_TOP_K] = value.coerceIn(1, 100) }

    suspend fun setMaxTokens(value: Int) = edit { it[KEY_MAX_TOKENS] = value.coerceIn(64, 8192) }

    suspend fun setContextTokens(value: Int) =
        edit { it[KEY_CONTEXT_TOKENS] = value.coerceIn(1024, 32768) }

    suspend fun setBackend(value: BackendPreference) = edit { it[KEY_BACKEND] = value.name }

    suspend fun setTheme(value: ThemePreference) = edit {
        it[KEY_THEME] = value.name
        it[KEY_THEME_MIGRATED] = true
    }

    suspend fun setSystemPrompt(value: String) = edit {
        it[KEY_SYSTEM_PROMPT] = value.ifBlank { LumaSettings.DEFAULT_SYSTEM_PROMPT }
    }

    suspend fun setColorStyle(value: ColorStyle) = edit { it[KEY_COLOR_STYLE] = value.name }

    suspend fun setDownloadSource(id: String) = edit { it[KEY_DOWNLOAD_SOURCE] = id }

    // ---- 云端大模型 API ----

    suspend fun setCloudEnabled(value: Boolean) = edit { it[KEY_CLOUD_ENABLED] = value }

    suspend fun setCloudProvider(value: CloudProviderKind) = edit { switchCloudProvider(it,value) }

    suspend fun setCloudBaseUrl(value: String) = edit { it[KEY_CLOUD_BASE_URL] = value.trim() }

    suspend fun setCloudApiKey(value: String) = edit { it[KEY_CLOUD_API_KEY] = keyCipher.protect(value.trim()) }

    suspend fun setCloudModel(value: String) = edit { it[KEY_CLOUD_MODEL] = value.trim() }

    suspend fun setIncomingCallSettings(value: IncomingCallSettings) =
        edit { it[KEY_INCOMING_CALL_SETTINGS] = IncomingCallSettings.encode(value) }

    suspend fun setMemorySummarySettings(value: MemorySummarySettings) =
        edit { it[KEY_MEMORY_SUMMARY_SETTINGS] = MemorySummarySettings.encode(value) }

    /** 是否允许虚拟手机语境进入云端请求（默认关闭，用户显式开启才生效）。 */
    suspend fun setVirtualPhoneCloudAllowed(value: Boolean) =
        edit { it[KEY_VIRTUAL_PHONE_CLOUD] = value }

    /** 竞赛版端云协同 / 隐私 / 智能体 / 实验指标的整组设置。 */
    suspend fun setEdgeCloudSettings(value: EdgeCloudSettings) =
        edit { it[KEY_EDGE_CLOUD_SETTINGS] = value.encode() }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        dataStore.edit { block(it) }
    }

    companion object {
        private val KEY_CONNECTIONS=stringPreferencesKey("cloud_connections_v1")
        private val KEY_ACTIVE_CONNECTION=stringPreferencesKey("active_cloud_connection_id")

        /** 旧「测试 PRO」键：仅用于一次性迁移，读取路径已全部改走 [KEY_MEMBERSHIP_LEVEL]。 */
        private val KEY_TEST_PRO=booleanPreferencesKey("test_pro_active")

        // ---- 会员体系（v0.10.0，一律 *_v1 后缀）----
        private val KEY_MEMBERSHIP_LEVEL=stringPreferencesKey("membership_level_v1")
        private val KEY_REDEEMED_CODES=stringSetPreferencesKey("redeemed_codes_v1")
        private val KEY_MOMENT_AUTO_GENERATE=booleanPreferencesKey("moment_auto_generate_v1")
        private val KEY_MOMENT_PROMPT_ONESHOT=stringPreferencesKey("moment_prompt_oneshot_v1")
        private val KEY_MOMENT_PROMPT_DEFAULT=stringPreferencesKey("moment_prompt_default_v1")

        internal fun readConnections(prefs: Preferences, cipher: ApiKeyCipher): List<CloudConnection> {
            val raw=prefs[KEY_CONNECTIONS]
            if(raw!=null) return runCatching {
                val arr=JSONArray(raw)
                (0 until arr.length()).map { index ->
                    val o=arr.getJSONObject(index)
                    val decrypted = decryptCredential(cipher, o.optString("key"))
                    CloudConnection(o.getString("id"),o.getString("name"),CloudSettings(
                        accessIssue = if (decrypted == null) credentialUnreadable() else null,
                        provider=CloudProviderKind.fromId(o.getString("provider")),baseUrl=o.optString("url"),
                        apiKey=decrypted.orEmpty(),model=o.optString("model")))
                }
            }.getOrElse {
                throw IllegalStateException(
                    com.luma.local.util.AppLanguage.tr(
                        "API 配置数据无法读取，请保留数据并联系开发者",
                        "Unable to read API profile data. Please keep your data and contact support.",
                    ),
                    it,
                )
            }
            val url=prefs[KEY_CLOUD_BASE_URL].orEmpty()
            val key=decryptCredential(cipher, prefs[KEY_CLOUD_API_KEY].orEmpty())
            val model=prefs[KEY_CLOUD_MODEL].orEmpty()
            return if(url.isBlank() && key.isNullOrBlank() && model.isBlank()) emptyList() else listOf(
                CloudConnection(
                    "legacy",
                    com.luma.local.util.AppLanguage.tr("API 配置 1", "API Profile 1"),
                    CloudSettings(
                        accessIssue = if (key == null) credentialUnreadable() else null,
                        provider=CloudProviderKind.fromId(prefs[KEY_CLOUD_PROVIDER]),
                        baseUrl=url,
                        apiKey=key.orEmpty(),
                        model=model,
                    ),
                ),
            )
        }

        /**
         * 解密一条已存凭据。空串返回空串；密文损坏/Keystore 失效返回 null，
         * 调用方保留密文并给出重新输入提示，绝不删除用户数据。
         */
        private fun decryptCredential(cipher: ApiKeyCipher, raw: String): String? {
            if (raw.isEmpty()) return ""
            return runCatching { cipher.reveal(raw) }.getOrNull()
        }

        private fun credentialUnreadable(): String = com.luma.local.util.AppLanguage.tr(
            "已保存的 API 密钥无法解密，请重新填写密钥；原有配置不会被删除",
            "The saved API key can't be decrypted. Re-enter it; your profile is kept",
        )

        private fun writeConnections(prefs: MutablePreferences,list: List<CloudConnection>, cipher: ApiKeyCipher) {
            val previousKeys = previousConnectionKeys(prefs)
            prefs[KEY_CONNECTIONS]=JSONArray().apply { list.forEach{ c ->put(JSONObject().apply {
                put("id",c.id);put("name",c.name);put("provider",c.config.provider.id);put("url",c.config.baseUrl)
                // 解密失败的条目 apiKey 为空，必须沿用原密文而不是写成空串。
                put("key", if (c.config.apiKey.isEmpty() && c.config.accessIssue != null) {
                    previousKeys[c.id]?.takeIf { decryptCredential(cipher, it) == null }.orEmpty()
                } else {
                    cipher.protect(c.config.apiKey)
                })
                put("model",c.config.model)
            })} }.toString()
        }

        private fun previousConnectionKeys(prefs: Preferences): Map<String, String> =
            prefs[KEY_CONNECTIONS]?.let { raw ->
                runCatching {
                    val arr = JSONArray(raw)
                    (0 until arr.length()).associate { index ->
                        val o = arr.getJSONObject(index)
                        o.optString("id") to o.optString("key")
                    }
                }.getOrNull()
            }.orEmpty()

        /** 空明文且旧值存在但不可解密时保留旧密文；其余情况正常加密。 */
        private fun protectPreservingUnreadable(
            prefs: Preferences,
            keyName: Preferences.Key<String>,
            plain: String,
            cipher: ApiKeyCipher,
        ): String {
            if (plain.isEmpty()) {
                val raw = prefs[keyName].orEmpty()
                if (raw.isNotEmpty() && decryptCredential(cipher, raw) == null) return raw
            }
            return cipher.protect(plain)
        }
        private fun activate(prefs: MutablePreferences,connection: CloudConnection, cipher: ApiKeyCipher) {
            val c=connection.config
            prefs[KEY_ACTIVE_CONNECTION]=connection.id
            prefs[KEY_CLOUD_PROVIDER]=c.provider.id;prefs[KEY_CLOUD_BASE_URL]=c.baseUrl
            prefs[KEY_CLOUD_API_KEY]=protectPreservingUnreadable(prefs,KEY_CLOUD_API_KEY,c.apiKey,cipher)
            prefs[KEY_CLOUD_MODEL]=c.model
            val profileKeyName=profileKey(c.provider,"key")
            prefs[profileKey(c.provider,"url")]=c.baseUrl
            prefs[profileKeyName]=protectPreservingUnreadable(prefs,profileKeyName,c.apiKey,cipher)
            prefs[profileKey(c.provider,"model")]=c.model
        }

        /** All level changes normalize the active connection in the same transaction. */
        private fun applyMembershipLevel(prefs: MutablePreferences, level: MembershipLevel, cipher: ApiKeyCipher) {
            prefs[KEY_MEMBERSHIP_LEVEL] = level.name
            val connections = readConnections(prefs, cipher)
            val activeId = prefs[KEY_ACTIVE_CONNECTION] ?: connections.firstOrNull()?.id.orEmpty()
            if (connections.isNotEmpty() && !MembershipController.canUseApi(level, connections, activeId)) {
                activate(prefs, connections.first(), cipher)
            }
        }

        private fun profileKey(kind: CloudProviderKind, field: String) =
            stringPreferencesKey("cloud_profile_${kind.id}_$field")

        /** Switch the whole profile atomically; never send another provider's key or stale URL. */
        internal fun switchCloudProvider(prefs: androidx.datastore.preferences.core.MutablePreferences, target: CloudProviderKind) {
            val current=CloudProviderKind.fromId(prefs[KEY_CLOUD_PROVIDER])
            if(current==target)return
            fun profile(kind: CloudProviderKind,field: String)=stringPreferencesKey("cloud_profile_${kind.id}_$field")
            prefs[profile(current,"url")]=prefs[KEY_CLOUD_BASE_URL].orEmpty()
            prefs[profile(current,"model")]=prefs[KEY_CLOUD_MODEL].orEmpty()
            prefs[profile(current,"key")]=prefs[KEY_CLOUD_API_KEY].orEmpty()
            prefs[KEY_CLOUD_PROVIDER]=target.id
            prefs[KEY_CLOUD_BASE_URL]=prefs[profile(target,"url")] ?: target.defaultBaseUrl
            prefs[KEY_CLOUD_MODEL]=prefs[profile(target,"model")] ?: target.defaultModel
            prefs[KEY_CLOUD_API_KEY]=prefs[profile(target,"key")].orEmpty()
        }

        private val KEY_SELECTED_IDENTITY = longPreferencesKey("selected_identity_id")
        private val KEY_SELECTED_MODEL = longPreferencesKey("selected_model_id")
        private val KEY_TEMPERATURE = floatPreferencesKey("temperature")
        private val KEY_TOP_P = floatPreferencesKey("top_p")
        private val KEY_TOP_K = intPreferencesKey("top_k")
        private val KEY_MAX_TOKENS = intPreferencesKey("max_tokens")
        private val KEY_CONTEXT_TOKENS = intPreferencesKey("context_tokens")
        private val KEY_BACKEND = stringPreferencesKey("backend")
        private val KEY_THEME = stringPreferencesKey("theme")
        private val KEY_THEME_MIGRATED = booleanPreferencesKey("theme_migrated_light")
        private val KEY_SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
        private val KEY_COLOR_STYLE = stringPreferencesKey("color_style")
        private val KEY_DOWNLOAD_SOURCE = stringPreferencesKey("download_source_id")
        private val KEY_CLOUD_ENABLED = booleanPreferencesKey("cloud_enabled")
        private val KEY_CLOUD_PROVIDER = stringPreferencesKey("cloud_provider")
        private val KEY_CLOUD_BASE_URL = stringPreferencesKey("cloud_base_url")
        private val KEY_CLOUD_API_KEY = stringPreferencesKey("cloud_api_key")
        private val KEY_CLOUD_MODEL = stringPreferencesKey("cloud_model")
        private val KEY_SHOW_PROVIDER_THINKING = booleanPreferencesKey("show_provider_thinking_v1")
        private val KEY_SHOW_HOME_DIVINATION = booleanPreferencesKey("show_home_divination_v1")
        private val KEY_REPLY_ASSIST_ENABLED = booleanPreferencesKey("reply_assist_enabled_v1")
        private val KEY_ACCENT_TINT = stringPreferencesKey("accent_tint_v1")
        private val KEY_CHAT_WALLPAPER = stringPreferencesKey("chat_wallpaper_v1")
        private val KEY_SPARK_ENABLED = booleanPreferencesKey("spark_enabled_v1")
        private val KEY_THOUGHT_LINK_TURNS = intPreferencesKey("thought_link_turns_v1")
        private val KEY_AUTO_ROLE_LIKES_ENABLED = booleanPreferencesKey("auto_role_likes_enabled_v1")
        private val KEY_AUTO_ROLE_LIKES_MAX = intPreferencesKey("auto_role_likes_max_v1")
        private val KEY_THOUGHT_LINKS_JSON = stringPreferencesKey("thought_links_json_v1")
        private val KEY_SPARK_STATES_JSON = stringPreferencesKey("spark_states_json_v1")
        private val KEY_LOCAL_TOKEN_STATS = stringPreferencesKey("local_token_stats_v1")
        private val KEY_INCOMING_CALL_SETTINGS = stringPreferencesKey("incoming_call_settings_v1")
        private val KEY_MEMORY_SUMMARY_SETTINGS = stringPreferencesKey("memory_summary_settings_v1")
        private val KEY_VIRTUAL_PHONE_CLOUD = booleanPreferencesKey("virtual_phone_cloud_v1")
        private val KEY_EDGE_CLOUD_SETTINGS = stringPreferencesKey("edge_cloud_settings_v1")
    }
}

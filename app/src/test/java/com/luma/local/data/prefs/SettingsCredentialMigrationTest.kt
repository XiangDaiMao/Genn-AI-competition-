package com.luma.local.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.luma.local.domain.CloudConnection
import com.luma.local.domain.CloudProviderKind
import com.luma.local.domain.CloudSettings
import com.luma.local.domain.MembershipLevel
import java.io.File
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 迁移与失败恢复的 JVM 证据：真实 Keystore 只能在设备上验证，这里用同语义的
 * 前缀信封实现校验仓库的迁移顺序、幂等性与“绝不静默清空”行为。
 */
class SettingsCredentialMigrationTest {

    private object TestCipher : ApiKeyCipher {
        const val PREFIX = "test-v1:"
        override fun protect(value: String): String =
            if (value.isEmpty()) value else PREFIX + Base64.getEncoder().encodeToString(value.toByteArray())

        override fun protectStored(value: String): String =
            if (value.startsWith(PREFIX)) value else protect(value)

        override fun reveal(value: String): String {
            if (!value.startsWith(PREFIX)) return value
            return try {
                String(Base64.getDecoder().decode(value.removePrefix(PREFIX)))
            } catch (error: Exception) {
                throw IllegalStateException("damaged", error)
            }
        }
    }

    private object FailingCipher : ApiKeyCipher {
        override fun protect(value: String): String = throw IllegalStateException("keystore unavailable")
        override fun reveal(value: String): String = throw IllegalStateException("keystore unavailable")
    }

    private lateinit var job: Job
    private lateinit var store: DataStore<Preferences>
    private lateinit var file: File
    private lateinit var repo: SettingsRepository

    @Before
    fun setup() {
        file = File.createTempFile("settings-${UUID.randomUUID()}", ".preferences_pb")
        open(TestCipher)
    }

    private fun open(cipher: ApiKeyCipher, withRepository: Boolean = true) {
        job = Job()
        store = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(job + Dispatchers.IO),
            produceFile = { file },
        )
        if (withRepository) repo = SettingsRepository(store, cipher)
    }

    @After
    fun cleanup() {
        runBlocking { job.cancelAndJoin() }
        file.delete()
    }

    private fun legacyJson(vararg entries: Pair<String, String>): String = JSONArray().apply {
        entries.forEachIndexed { index, (id, key) ->
            put(JSONObject().apply {
                put("id", id)
                put("name", "Config $index")
                put("provider", CloudProviderKind.CUSTOM.id)
                put("url", "https://$id.example/v1")
                put("key", key)
                put("model", "model-$id")
            })
        }
    }.toString()

    private fun raw(key: String) = runBlocking { store.data.first()[stringPreferencesKey(key)] }

    @Test
    fun `plaintext credentials are protected without changing their values`() = runBlocking {
        val connections = legacyJson("a" to "sk-a", "b" to "sk-b")
        store.edit { prefs ->
            prefs[stringPreferencesKey("cloud_api_key")] = "sk-global"
            prefs[stringPreferencesKey("cloud_profile_openai_key")] = "sk-profile"
            prefs[stringPreferencesKey("cloud_connections_v1")] = connections
            prefs[booleanPreferencesKey("cloud_enabled")] = true
        }

        repo.migratePlaintextApiKeys()

        assertTrue(raw("cloud_api_key")!!.startsWith(TestCipher.PREFIX))
        assertTrue(raw("cloud_profile_openai_key")!!.startsWith(TestCipher.PREFIX))
        assertTrue(raw("cloud_connections_v1")!!.contains(TestCipher.PREFIX))

        val restored = repo.settings.first()
        // 有连接列表时 active 来自连接 a；全局旧键仍已加密，值可在仅旧键场景验证。
        assertEquals("sk-a", restored.cloud.apiKey)
        assertEquals(listOf("sk-a", "sk-b"), restored.cloudConnections.map { it.config.apiKey })
        assertEquals("sk-profile", restored.cloudProfiles.getValue(CloudProviderKind.OPENAI).apiKey)
    }

    @Test
    fun `migration is idempotent and never double encrypts`() = runBlocking {
        store.edit { prefs ->
            prefs[stringPreferencesKey("cloud_api_key")] = "sk-global"
            prefs[stringPreferencesKey("cloud_connections_v1")] = legacyJson("a" to "sk-a")
        }
        repo.migratePlaintextApiKeys()
        val afterFirst = raw("cloud_api_key")
        val connectionsAfterFirst = raw("cloud_connections_v1")
        repo.migratePlaintextApiKeys()
        assertEquals(afterFirst, raw("cloud_api_key"))
        assertEquals(connectionsAfterFirst, raw("cloud_connections_v1"))
        assertEquals(1, raw("cloud_api_key")!!.split(TestCipher.PREFIX).size - 1)
    }

    @Test
    fun `failed migration keeps every plaintext value intact`() = runBlocking {
        // 从干净存储开始且不先构造仓库，避免 @Before 的启动迁移与写入竞争。
        job.cancelAndJoin()
        file.delete()
        open(TestCipher, withRepository = false)
        val connections = legacyJson("a" to "sk-a")
        store.edit { prefs ->
            prefs[stringPreferencesKey("cloud_api_key")] = "sk-global"
            prefs[stringPreferencesKey("cloud_connections_v1")] = connections
        }
        repo = SettingsRepository(store, FailingCipher)
        val failure = runCatching { repo.migratePlaintextApiKeys() }.exceptionOrNull()
        assertNotNull(failure)
        assertEquals("sk-global", raw("cloud_api_key"))
        assertEquals(connections, raw("cloud_connections_v1"))
        // Keystore 失效时 UI 仍可加载，只提示密钥不可读，绝不崩溃或清空配置。
        val settings = repo.settings.first()
        assertEquals("", settings.cloud.apiKey)
        assertNotNull(settings.cloud.accessIssue)
    }

    @Test
    fun `damaged ciphertext surfaces an issue and keeps the stored value`() = runBlocking {
        store.edit { prefs ->
            prefs[stringPreferencesKey("cloud_api_key")] = TestCipher.PREFIX + "not-base64"
            prefs[stringPreferencesKey("cloud_connections_v1")] = JSONArray().apply {
                put(JSONObject().apply {
                    put("id", "broken")
                    put("name", "Broken")
                    put("provider", CloudProviderKind.CUSTOM.id)
                    put("url", "https://broken.example/v1")
                    put("key", TestCipher.PREFIX + "not-base64")
                    put("model", "m")
                })
            }.toString()
        }
        val settings = repo.settings.first() // must not throw
        assertEquals("", settings.cloud.apiKey)
        assertNotNull("user must see a recoverable hint", settings.cloud.accessIssue)
        assertEquals(TestCipher.PREFIX + "not-base64", raw("cloud_api_key"))
        assertTrue(raw("cloud_connections_v1")!!.contains(TestCipher.PREFIX + "not-base64"))
    }

    @Test
    fun `new writes are encrypted and existing profile comparison still works`() = runBlocking {
        repo.setCloudApiKey("sk-new")
        assertTrue(raw("cloud_api_key")!!.startsWith(TestCipher.PREFIX))
        assertEquals("sk-new", repo.settings.first().cloud.apiKey)

        store.edit { prefs ->
            prefs[stringPreferencesKey("cloud_connections_v1")] = legacyJson("a" to "sk-a", "b" to "sk-b")
            prefs[stringPreferencesKey("active_cloud_connection_id")] = "b"
            prefs[stringPreferencesKey("cloud_api_key")] = TestCipher.protect("sk-b")
            prefs[stringPreferencesKey("cloud_profile_custom_key")] = TestCipher.protect("sk-b")
            prefs[stringPreferencesKey("membership_level_v1")] = MembershipLevel.PRO.name
        }
        repo.migratePlaintextApiKeys()
        repo.deleteConnection("b")
        assertEquals("sk-a", repo.settings.first().cloud.apiKey)
        // b 的 profile 被清空；a 的密钥仍在连接 JSON 中，未被误删。
        assertNotEquals(TestCipher.protect("sk-b"), raw("cloud_profile_custom_key"))
        assertEquals(listOf("sk-a"), repo.settings.first().cloudConnections.map { it.config.apiKey })
    }

    @Test
    fun `unreadable ciphertext survives unrelated saves`() = runBlocking {
        val broken = TestCipher.PREFIX + "!!!broken"
        store.edit { prefs ->
            prefs[stringPreferencesKey("cloud_connections_v1")] = legacyJson("a" to broken)
            prefs[stringPreferencesKey("membership_level_v1")] = MembershipLevel.PRO.name
        }
        job.cancelAndJoin()
        open(TestCipher)
        val first = repo.settings.first()
        assertNotNull(first.cloudProfiles.getValue(CloudProviderKind.CUSTOM).accessIssue)
        repo.saveConnection(
            CloudConnection(
                "c",
                "Extra",
                CloudSettings(
                    provider = CloudProviderKind.OPENAI,
                    baseUrl = "https://api.openai.com/v1",
                    apiKey = "sk-new",
                ),
            ),
        )
        val raw = raw("cloud_connections_v1").orEmpty()
        assertTrue("broken ciphertext must be preserved: $raw", raw.contains(broken))
        assertTrue(raw.contains("test-v1:"))
    }

    @Test
    fun `startup migration racing saves never loses or double encrypts a key`() = runBlocking {
        // 先在没有仓库的情况下写入旧明文，再让 init 迁移与并发保存真正重叠。
        job.cancelAndJoin()
        file.delete()
        open(TestCipher, withRepository = false)
        store.edit { prefs ->
            prefs[stringPreferencesKey("cloud_api_key")] = "sk-legacy"
        }
        repo = SettingsRepository(store, TestCipher)
        val writes = (0 until 20).map { index ->
            launch(Dispatchers.IO) { repo.setCloudApiKey("sk-race-$index") }
        }
        writes.joinAll()
        repo.migratePlaintextApiKeys()

        val stored = raw("cloud_api_key").orEmpty()
        assertEquals("exactly one envelope must remain: $stored", 1, stored.split(TestCipher.PREFIX).size - 1)
        val value = TestCipher.reveal(stored)
        assertTrue("last concurrent write must be a real key: $value", value.startsWith("sk-race-"))
        assertEquals(value, repo.settings.first().cloud.apiKey)
    }

    @Test
    fun `saving profile fields preserves unreadable key ciphertext`() = runBlocking {
        val broken = TestCipher.PREFIX + "%%%broken"
        store.edit { prefs ->
            prefs[stringPreferencesKey("cloud_profile_openai_key")] = broken
            prefs[stringPreferencesKey("cloud_profile_openai_url")] = "https://old.example/v1"
            // 活动配置设为 CUSTOM，才能读到 OPENAI 的 profile 错误提示。
            prefs[stringPreferencesKey("cloud_provider")] = CloudProviderKind.CUSTOM.id
        }
        val before = repo.settings.first().cloudProfiles.getValue(CloudProviderKind.OPENAI)
        assertNotNull(before.accessIssue)
        repo.saveCloudProfile(
            CloudSettings(
                provider = CloudProviderKind.OPENAI,
                baseUrl = "https://new.example/v1",
                apiKey = "", // 用户看到空密钥时保存其他字段
                model = "new-model",
            ),
        )
        assertEquals(broken, raw("cloud_profile_openai_key"))
        assertEquals("https://new.example/v1", raw("cloud_profile_openai_url"))
        assertEquals("new-model", raw("cloud_profile_openai_model"))
    }
}

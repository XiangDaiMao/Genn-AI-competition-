package com.luma.local.data.backup

import com.luma.local.domain.LumaJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 备份导入的纯逻辑测试：格式/版本校验、有界解压、合并模式 id 映射与引用改写、跳过计数。
 * 不触达 Room / Context，全部可在纯 JVM 运行。
 */
class BackupImportPlannerTest {

    // ------------------------------------------------------------ 构造备份

    private fun backupJson(
        version: Int = 1,
        identities: List<Map<String, Any?>> = listOf(mapOf("id" to 1, "name" to "我")),
        roles: List<Map<String, Any?>> = emptyList(),
        conversations: List<Map<String, Any?>> = emptyList(),
        messages: List<Map<String, Any?>> = emptyList(),
        worlds: List<Map<String, Any?>> = emptyList(),
        worldMembers: List<Map<String, Any?>> = emptyList(),
        whispers: List<Map<String, Any?>> = emptyList(),
        memories: List<Map<String, Any?>> = emptyList(),
        presets: List<Map<String, Any?>> = emptyList(),
        groupConversations: List<Map<String, Any?>> = emptyList(),
        groupMessages: List<Map<String, Any?>> = emptyList(),
        phones: List<Map<String, Any?>> = emptyList(),
        settings: String? = null,
    ): String = LumaJson.encodeObject(
        buildMap {
            put("schema", BackupFormat.SCHEMA)
            put("version", version)
            put("exportedAt", 1_700_000_000_000L)
            put("identities", identities)
            put("roles", roles)
            put("conversations", conversations)
            put("messages", messages)
            put("worlds", worlds)
            put("worldMembers", worldMembers)
            put("whispers", whispers)
            put("memories", memories)
            put("presets", presets)
            put("groupConversations", groupConversations)
            put("groupMessages", groupMessages)
            put("virtualPhones", phones)
            settings?.let { put("virtualPhoneSettings", it) }
        },
    )

    private fun role(id: Long, name: String) = mapOf("id" to id, "name" to name)
    private fun conversation(id: Long, roleId: Long, title: String = "c$id") =
        mapOf("id" to id, "title" to title, "roleId" to roleId, "identityId" to 1)
    private fun message(id: Long, conversationId: Long, content: String = "m$id") =
        mapOf("id" to id, "conversationId" to conversationId, "role" to "user", "content" to content)
    private fun phone(identityId: Long, roleId: Long, wishes: Int = 0) = mapOf(
        "identityId" to identityId,
        "roleId" to roleId,
        "wishes" to (0 until wishes).map { mapOf("id" to it + 1, "title" to "w$it") },
    )

    private fun parse(json: String) = BackupImportPlanner.parse(LumaJson.decodeObject(json))

    // ------------------------------------------------------------ 格式与版本

    @Test
    fun rejectsWrongSchema() {
        val json = backupJson().replace("\"${BackupFormat.SCHEMA}\"", "\"other.app\"")
        try {
            parse(json)
            fail("应拒绝非本应用备份")
        } catch (err: BackupFormatException) {
            assertNotNull(err.message)
        }
    }

    @Test
    fun rejectsMissingVersion() {
        val json = backupJson().replace("\"version\":1", "\"version\":0")
        try {
            parse(json)
            fail("应拒绝缺少版本号的备份")
        } catch (err: BackupFormatException) {
            assertTrue(err.message!!.contains("版本"))
        }
    }

    @Test
    fun rejectsNewerVersion() {
        try {
            parse(backupJson(version = BackupFormat.VERSION + 1))
            fail("应拒绝更高版本的备份")
        } catch (err: BackupFormatException) {
            assertTrue(err.message!!.contains("版本"))
        }
    }

    @Test
    fun rejectsEmptyIdentities() {
        try {
            parse(backupJson(identities = emptyList()))
            fail("应拒绝没有身份的备份")
        } catch (err: BackupFormatException) {
            assertNotNull(err.message)
        }
    }

    @Test
    fun toleratesGarbageCollections() {
        // 各集字段被写成字符串或垃圾值时不得崩溃，只是当作空集处理。
        val json = backupJson().replace("\"roles\":[]", "\"roles\":\"not-json\"")
        val payload = parse(json)
        assertTrue(payload.roles.isEmpty())
    }

    // ------------------------------------------------------------ 有界解压

    private fun zip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zipper ->
            entries.forEach { (name, bytes) ->
                zipper.putNextEntry(ZipEntry(name))
                zipper.write(bytes)
                zipper.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun readsOnlyTargetEntry() {
        val bytes = zip(
            listOf(
                "junk.bin" to ByteArray(1024) { 1 },
                BackupFormat.ENTRY to "{\"a\":1}".toByteArray(),
                "junk2.bin" to ByteArray(1024) { 2 },
            ),
        )
        val text = BoundedZipReader.readEntry(ByteArrayInputStream(bytes))
        assertEquals("{\"a\":1}", text)
    }

    @Test
    fun rejectsOversizedEntry() {
        val bytes = zip(listOf(BackupFormat.ENTRY to ByteArray(4096) { 'x'.code.toByte() }))
        try {
            BoundedZipReader.readEntry(ByteArrayInputStream(bytes), maxBytes = 1024)
            fail("应拒绝超过解压上限的条目")
        } catch (err: BackupFormatException) {
            assertTrue(err.message!!.contains("上限") || err.message!!.contains("阈值") || err.message!!.contains("limit"))
        }
    }

    @Test
    fun rejectsTooManyEntries() {
        val bytes = zip(List(5) { "e$it" to ByteArray(16) })
        try {
            BoundedZipReader.readEntry(ByteArrayInputStream(bytes), maxEntries = 3)
            fail("应拒绝条目过多的压缩包")
        } catch (err: BackupFormatException) {
            assertNotNull(err.message)
        }
    }

    @Test
    fun missingEntryIsHardFailure() {
        val bytes = zip(listOf("other.json" to "{}".toByteArray()))
        try {
            BoundedZipReader.readEntry(ByteArrayInputStream(bytes))
            fail("缺少目标条目应报错")
        } catch (err: BackupFormatException) {
            assertNotNull(err.message)
        }
    }

    // ------------------------------------------------------------ 合并语义

    @Test
    fun mergeRemapsCollidingIdsAndRewritesReferences() {
        val payload = parse(
            backupJson(
                roles = listOf(role(5, "备份角色")),
                conversations = listOf(conversation(7, roleId = 5)),
                messages = listOf(message(9, conversationId = 7)),
            ),
        )
        // 本地已有角色 5、会话 7，id 全部冲突。
        val existing = BackupImportPlanner.Existing(
            identityIds = setOf(1), roleIds = setOf(5), conversationIds = setOf(7), maxId = 10,
        )
        val plan = BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.MERGE, existing)

        assertEquals(1, plan.roles.size)
        val newRoleId = plan.roles.single().id
        assertTrue("冲突的角色应换新 id", newRoleId > 10 || newRoleId !in existing.roleIds)
        assertEquals("备份角色", plan.roles.single().name)

        val newConversation = plan.conversations.single()
        assertEquals("会话必须指向改写后的角色", newRoleId, newConversation.roleId)
        assertTrue(newConversation.id !in existing.conversationIds)

        val newMessage = plan.messages.single()
        assertEquals("消息必须指向改写后的会话", newConversation.id, newMessage.conversationId)
        assertTrue(plan.remapped >= 3)
        assertEquals(0, plan.skipped)
    }

    @Test
    fun mergeKeepsNonConflictingIds() {
        val payload = parse(
            backupJson(
                roles = listOf(role(42, "新角色")),
                conversations = listOf(conversation(43, roleId = 42)),
            ),
        )
        val existing = BackupImportPlanner.Existing(identityIds = setOf(1), roleIds = setOf(5), maxId = 100)
        val plan = BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.MERGE, existing)
        assertEquals(42L, plan.roles.single().id)
        assertEquals(43L, plan.conversations.single().id)
        assertEquals(42L, plan.conversations.single().roleId)
    }

    @Test
    fun mergeNeverProducesDuplicateIdsInsideBackup() {
        // 备份内部同一 id 出现在两条消息上（历史版本的撞号缺陷）。
        val payload = parse(
            backupJson(
                identities = listOf(mapOf("id" to 1, "name" to "我")),
                roles = listOf(role(5, "角色")),
                conversations = listOf(conversation(7, roleId = 5)),
                messages = listOf(message(9, 7, "第一条"), message(9, 7, "第二条")),
            ),
        )
        val plan = BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.MERGE)
        assertEquals(2, plan.messages.size)
        assertEquals("重复 id 必须各自分配新 id", 2, plan.messages.map { it.id }.distinct().size)
        assertEquals(listOf("第一条", "第二条"), plan.messages.map { it.content })
        assertTrue(plan.warnings.isNotEmpty())
    }

    @Test
    fun orphanMessagesAreSkippedAndReported() {
        val payload = parse(
            backupJson(
                roles = listOf(role(5, "角色")),
                conversations = listOf(conversation(7, roleId = 5)),
                messages = listOf(message(9, 7), message(10, 99)),
            ),
        )
        val plan = BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.MERGE)
        assertEquals(1, plan.messages.size)
        assertEquals(1, plan.skipped)
        assertTrue(plan.warnings.any { it.contains("消息") })
    }

    @Test
    fun conversationWithoutRoleIsSkipped() {
        val payload = parse(
            backupJson(conversations = listOf(conversation(7, roleId = 5))),
        )
        val plan = BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.MERGE)
        assertTrue(plan.conversations.isEmpty())
        assertEquals(1, plan.skipped)
        assertTrue(plan.warnings.isNotEmpty())
    }

    @Test
    fun conversationMayPointToLocallyExistingRole() {
        val payload = parse(backupJson(conversations = listOf(conversation(7, roleId = 5))))
        val existing = BackupImportPlanner.Existing(roleIds = setOf(5), identityIds = setOf(1))
        val plan = BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.MERGE, existing)
        assertEquals(1, plan.conversations.size)
        assertEquals(5L, plan.conversations.single().roleId)
        assertTrue("角色不在备份中时不应分配新 id", plan.roles.isEmpty())
    }

    @Test
    fun groupMemberAndMentionIdsAreRemapped() {
        val payload = parse(
            backupJson(
                roles = listOf(role(5, "A"), role(6, "B")),
                groupConversations = listOf(
                    mapOf("id" to 20, "title" to "群", "memberIds" to "5,6", "identityId" to 1),
                ),
                groupMessages = listOf(
                    mapOf(
                        "id" to 21, "conversationId" to 20, "senderKind" to "role",
                        "personaId" to 5, "text" to "hi", "mentionedPersonaIds" to "6",
                    ),
                ),
            ),
        )
        val existing = BackupImportPlanner.Existing(roleIds = setOf(5, 6), identityIds = setOf(1), maxId = 20)
        val plan = BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.MERGE, existing)
        val group = plan.groupConversations.single()
        val memberIds = group.memberIds.split(',').map { it.toLong() }
        assertEquals(2, memberIds.size)
        assertTrue("群成员 id 必须改成新角色的 id", memberIds.none { it == 5L || it == 6L })
        val msg = plan.groupMessages.single()
        assertTrue(msg.personaId!! in memberIds)
        assertTrue(msg.mentionedPersonaIds.split(',').map { it.toLong() }.all { it in memberIds })
    }

    @Test
    fun phoneBoxesFollowRemappedRoleIds() {
        val payload = parse(
            backupJson(
                roles = listOf(role(5, "角色")),
                phones = listOf(phone(1, 5, wishes = 2)),
            ),
        )
        val existing = BackupImportPlanner.Existing(roleIds = setOf(5), identityIds = setOf(1), maxId = 9)
        val plan = BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.MERGE, existing)
        val newRoleId = plan.roles.single().id
        val box = plan.phones.single()
        assertEquals(newRoleId, box.roleId)
        assertTrue("手机匣子必须落在新角色上，不能覆盖本地匣子", box.roleId != 5L)
        assertEquals(2, box.wishes.size)
    }

    @Test
    fun duplicatePhoneBundlesKeepTheLargest() {
        val payload = parse(
            backupJson(
                roles = listOf(role(5, "角色")),
                phones = listOf(phone(1, 5, wishes = 1), phone(1, 5, wishes = 3)),
            ),
        )
        val plan = BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.MERGE)
        assertEquals(1, plan.phones.size)
        assertEquals(3, plan.phones.single().wishes.size)
        assertTrue(plan.warnings.any { it.contains("虚拟手机") })
    }

    @Test
    fun danglingMemoryLinkIsClearedButContentKept() {
        val payload = parse(
            backupJson(
                memories = listOf(
                    mapOf("id" to 3, "identityId" to 1, "worldId" to 99, "title" to "标题", "content" to "内容"),
                ),
            ),
        )
        val plan = BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.MERGE)
        val memory = plan.memories.single()
        assertNull("丢失的世界观关联应清空", memory.worldId)
        assertEquals("内容不得丢失", "内容", memory.content)
        assertTrue(plan.warnings.any { it.contains("记忆") })
    }

    @Test
    fun mergeDoesNotApplyGlobalPhoneSettings() {
        val payload = parse(
            backupJson(
                settings = LumaJson.encodeObject(
                    "allowAutoSmsUpdate" to true,
                    "autoSmsCooldownMinutes" to 5,
                ),
            ),
        )
        val mergePlan = BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.MERGE)
        assertNull("合并模式不得覆盖本地手机全局开关", mergePlan.settings)
        val replacePlan = BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.REPLACE)
        assertNotNull("替换模式应恢复备份里的手机设置", replacePlan.settings)
        assertEquals(5, replacePlan.settings!!.autoSmsCooldownMinutes)
    }

    // ------------------------------------------------------------ 替换语义

    @Test
    fun replaceKeepsOriginalIdsAndFlagsNothingRemapped() {
        val payload = parse(
            backupJson(
                roles = listOf(role(5, "角色")),
                conversations = listOf(conversation(7, roleId = 5)),
                messages = listOf(message(9, 7)),
            ),
        )
        val existing = BackupImportPlanner.Existing(roleIds = setOf(5), conversationIds = setOf(7), maxId = 30)
        val plan = BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.REPLACE, existing)
        assertEquals(5L, plan.roles.single().id)
        assertEquals(7L, plan.conversations.single().id)
        assertEquals(9L, plan.messages.single().id)
        assertEquals(0, plan.remapped)
    }

    @Test
    fun replaceStillSkipsBrokenReferences() {
        val payload = parse(
            backupJson(
                roles = listOf(role(5, "角色")),
                messages = listOf(message(9, 999)),
            ),
        )
        val plan = BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.REPLACE)
        assertTrue(plan.messages.isEmpty())
        assertEquals(1, plan.skipped)
    }

    @Test
    fun replaceDeduplicatesDuplicateIds() {
        val payload = parse(
            backupJson(
                roles = listOf(role(5, "角色")),
                phones = emptyList(),
            ),
        )
        // 同名 id 的两条角色：替换时必须各自落到不同 id，避免互相覆盖。
        val duplicated = BackupImportPlanner.Payload(
            version = payload.version, exportedAt = payload.exportedAt,
            identities = payload.identities,
            roles = payload.roles + payload.roles,
            conversations = emptyList(), messages = emptyList(), worlds = emptyList(),
            worldMembers = emptyList(), whispers = emptyList(), memories = emptyList(),
            presets = emptyList(), groupConversations = emptyList(), groupMessages = emptyList(),
            phones = emptyList(), settings = null,
        )
        val plan = BackupImportPlanner.plan(duplicated, BackupImportPlanner.Mode.REPLACE)
        assertEquals(2, plan.roles.size)
        assertEquals(2, plan.roles.map { it.id }.distinct().size)
    }

    // ------------------------------------------------------------ 完整性

    @Test
    fun planIsEmptyForEmptyBackupButIdentitiesValid() {
        val payload = parse(backupJson())
        val plan = BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.MERGE)
        assertFalse(plan.identities.isEmpty())
        assertEquals(0, plan.conversations.size)
        assertEquals(0, plan.skipped)
    }

    @Test
    fun exportedAtIsPreserved() {
        val payload = parse(backupJson())
        assertEquals(1_700_000_000_000L, payload.exportedAt)
    }
}

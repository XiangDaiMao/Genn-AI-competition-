package com.luma.local.data.db

import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v17 → v18 迁移的 JVM 侧真实执行测试（sqlite-jdbc，不需要模拟器）。
 *
 * 做法：
 * 1. 从导出的 `schemas/…/17.json` 里取出建表/建索引 SQL，建出一个**真 v17 库**；
 * 2. 灌入三类受影响表的数据（记忆 / 朋友圈 / 定时消息）；
 * 3. 执行生产代码里的同一批语句 [AppDatabase.MIGRATION_17_18_STATEMENTS]；
 * 4. 断言：旧单列索引已删除、新复合索引就位且列序与 `18.json` 完全一致、数据一条不少。
 *
 * 边界：这里验证的是**迁移 SQL 本身**（真 SQLite 引擎、真 DDL、真数据保留）。
 * 设备侧的 `MigrationTestHelper.runMigrationsAndValidate`（校验 Room identityHash 与完整 schema）
 * 仍需在模拟器可用后执行，本测试不能替代它。
 */
class Migration17To18Test {
    private fun schemaFile(version: Int): File {
        val candidates = listOf(
            File("schemas/com.luma.local.data.db.AppDatabase/$version.json"),
            File("app/schemas/com.luma.local.data.db.AppDatabase/$version.json"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("找不到 schemas/$version.json，请先运行 KSP 生成 Room schema")
    }

    private fun createFromSchema(conn: Connection, version: Int) {
        val root = JSONObject(schemaFile(version).readText())
        val database = root.getJSONObject("database")
        assertEquals("schema 文件版本应与传入版本一致", version, database.getInt("version"))
        val entities = database.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            // Room 导出的 createSql 用 ${'$'}{TABLE_NAME} 占位，必须替换成真实表名后再执行。
            fun sqlOf(raw: String) = raw.replace("\${TABLE_NAME}", table)
            conn.createStatement().use { it.execute(sqlOf(entity.getString("createSql"))) }
            val indices = entity.optJSONArray("indices") ?: JSONArray()
            for (j in 0 until indices.length()) {
                val index = indices.getJSONObject(j)
                conn.createStatement().use { it.execute(sqlOf(index.getString("createSql"))) }
            }
        }
    }

    private fun indexColumns(conn: Connection, table: String): Map<String, List<String>> {
        val result = LinkedHashMap<String, List<String>>()
        conn.createStatement().use { st ->
            st.executeQuery("SELECT name FROM sqlite_master WHERE type='index' AND tbl_name='$table' AND name NOT LIKE 'sqlite_%'").use { rs ->
                while (rs.next()) {
                    val name = rs.getString(1)
                    val cols = mutableListOf<String>()
                    conn.createStatement().use { st2 ->
                        st2.executeQuery("PRAGMA index_info(`$name`)").use { info ->
                            while (info.next()) cols.add(info.getString(3))
                        }
                    }
                    result[name] = cols
                }
            }
        }
        return result
    }

    /** 18.json 里三张表应有的索引集合（唯一可信来源：Room 导出的期望结构）。 */
    private fun expectedIndices(version: Int): Map<String, Map<String, List<String>>> {
        val root = JSONObject(schemaFile(version).readText())
        val entities = root.getJSONObject("database").getJSONArray("entities")
        val out = mutableMapOf<String, Map<String, List<String>>>()
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            if (table !in setOf("memory_entries", "moments", "scheduled_messages")) continue
            val indices = entity.optJSONArray("indices") ?: JSONArray()
            val map = LinkedHashMap<String, List<String>>()
            for (j in 0 until indices.length()) {
                val index = indices.getJSONObject(j)
                val cols = index.getJSONArray("columnNames").let { arr ->
                    (0 until arr.length()).map { arr.getString(it) }
                }
                map[index.getString("name")] = cols
            }
            out[table] = map
        }
        return out
    }

    @Test
    fun `v17 库执行 17到18 迁移后索引与 18 号 schema 完全一致且数据保留`() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            createFromSchema(conn, 17)

            // 灌入三类受影响表的真实数据，迁移后必须一条不少。
            conn.createStatement().use { st ->
                st.execute(
                    "INSERT INTO memory_entries (identityId, worldId, roleId, title, content, source, createdAt, updatedAt) " +
                        "VALUES (1, NULL, NULL, 't1', '旧记忆 A', 'manual', 100, 100), " +
                        "(1, 3, 7, 't2', '旧记忆 B', 'auto', 200, 200), (2, NULL, NULL, '', '旧记忆 C', 'manual', 300, 300)",
                )
                st.execute(
                    "INSERT INTO moments (identityId, authorType, roleId, content, imageUris, createdAt, targetRoleId, " +
                        "locationName, visibility, visibleRoleIds, mentionedRoleIds) " +
                        "VALUES (1, 'user', 0, '朋友圈 A', '', 1000, 0, '', 'public', '', ''), " +
                        "(2, 'ai', 9, '朋友圈 B', '', 2000, 9, '', 'public', '', '')",
                )
                st.execute(
                    "INSERT INTO scheduled_messages (identityId, roleId, text, scheduledAtMillis, createdAtMillis, status, " +
                        "sentConversationId, errorMessage, lastAttemptAtMillis, nextAttemptAtMillis, retryCount) " +
                        "VALUES (1, 5, '待发 A', 5000, 4000, 'pending', NULL, '', 0, 0, 0), " +
                        "(1, 5, '已发 B', 6000, 4000, 'sent', NULL, '', 0, 0, 0)",
                )
            }

            // 迁移前确认旧索引存在（否则后面的删除断言没有意义）。
            val before = indexColumns(conn, "memory_entries")
            assertTrue("v17 应存在 index_memory_entries_identityId", before.containsKey("index_memory_entries_identityId"))
            assertTrue(indexColumns(conn, "moments").containsKey("index_moments_createdAt"))

            for (sql in AppDatabase.MIGRATION_17_18_STATEMENTS) {
                conn.createStatement().use { it.execute(sql) }
            }

            // 1) 索引集合与 18.json 完全一致（名称 + 列序）。
            val expected = expectedIndices(18)
            for ((table, indices) in expected) {
                assertEquals("$table 的索引集合应与 18.json 一致", indices, indexColumns(conn, table))
            }

            // 2) 被替代的旧索引确实已删除。
            assertFalse(indexColumns(conn, "memory_entries").containsKey("index_memory_entries_identityId"))
            assertFalse(indexColumns(conn, "moments").containsKey("index_moments_createdAt"))

            // 3) 数据一条不少、内容不变。
            conn.createStatement().use { st ->
                st.executeQuery("SELECT COUNT(*), SUM(updatedAt) FROM memory_entries").use { rs ->
                    rs.next()
                    assertEquals("记忆行数应保持不变", 3, rs.getInt(1))
                    assertEquals("记忆内容未被改写", 600, rs.getInt(2))
                }
                st.executeQuery("SELECT COUNT(*) FROM moments").use { rs ->
                    rs.next()
                    assertEquals("朋友圈行数应保持不变", 2, rs.getInt(1))
                }
                st.executeQuery("SELECT COUNT(*) FROM scheduled_messages WHERE status = 'pending'").use { rs ->
                    rs.next()
                    assertEquals("定时消息状态不应被改动", 1, rs.getInt(1))
                }
            }

            // 4) 新索引可用：查询计划必须走复合索引而不是全表扫描。
            conn.createStatement().use { st ->
                st.executeQuery(
                    "EXPLAIN QUERY PLAN SELECT * FROM memory_entries WHERE identityId = 1 ORDER BY updatedAt DESC, id DESC",
                ).use { rs ->
                    val plan = buildString {
                        while (rs.next()) append(rs.getString("detail")).append('\n')
                    }
                    assertTrue("记忆列表查询应走复合索引，实际计划：$plan",
                        plan.contains("index_memory_entries_identityId_updatedAt_id"))
                    assertFalse("不应出现全表扫描，实际计划：$plan", plan.contains("SCAN memory_entries"))
                }
            }
        }
    }

    @Test
    fun `迁移语句可重复执行（幂等，不因已存在的索引报错）`() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            createFromSchema(conn, 17)
            for (run in 1..2) {
                for (sql in AppDatabase.MIGRATION_17_18_STATEMENTS) {
                    conn.createStatement().use { it.execute(sql) }
                }
                assertEquals("第 $run 次执行后索引集合应稳定", expectedIndices(18)["memory_entries"],
                    indexColumns(conn, "memory_entries"))
            }
        }
    }
}

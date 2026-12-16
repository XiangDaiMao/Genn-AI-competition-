package com.luma.local.data.db

import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v18 → v19 的 JVM 真 SQLite 迁移测试；设备侧 identityHash 校验仍需 androidTest。 */
class Migration18To19Test {
    private fun schemaFile(version: Int): File = listOf(
        File("schemas/com.luma.local.data.db.AppDatabase/$version.json"),
        File("app/schemas/com.luma.local.data.db.AppDatabase/$version.json"),
    ).firstOrNull { it.exists() } ?: error("找不到 schemas/$version.json")

    private fun createFromSchema(conn: Connection, version: Int) {
        val entities = JSONObject(schemaFile(version).readText()).getJSONObject("database").getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            fun sqlOf(raw: String) = raw.replace("\${TABLE_NAME}", table)
            conn.createStatement().use { it.execute(sqlOf(entity.getString("createSql"))) }
            val indices = entity.optJSONArray("indices") ?: JSONArray()
            for (j in 0 until indices.length()) {
                val index = indices.getJSONObject(j)
                conn.createStatement().use { it.execute(sqlOf(index.getString("createSql"))) }
            }
        }
    }

    @Test fun `v18 消息升级到 v19 后新增多图列且旧单图不丢失`() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            createFromSchema(conn, 18)
            conn.createStatement().use { st ->
                st.execute(
                    "INSERT INTO messages (conversationId, role, content, createdAt, isComplete, isError, attachmentUri, " +
                        "localOnly, thinking, thinkingProvider, reaction, scheduledMessageId) " +
                        "VALUES (1, 'user', '旧单图', 100, 1, 0, '/tmp/one.jpg', 0, '', '', '', 0)",
                )
            }
            assertEquals(18, JSONObject(schemaFile(18).readText()).getJSONObject("database").getInt("version"))
            AppDatabase.MIGRATION_18_19_STATEMENTS.forEach { sql -> conn.createStatement().use { it.execute(sql) } }

            val columns = mutableMapOf<String, String?>()
            conn.createStatement().use { st ->
                st.executeQuery("PRAGMA table_info(`messages`)").use { rs ->
                    while (rs.next()) columns[rs.getString("name")] = rs.getString("dflt_value")
                }
            }
            assertTrue("v19 必须新增 attachmentUris", columns.containsKey("attachmentUris"))
            assertEquals("''", columns["attachmentUris"])

            conn.createStatement().use { st ->
                st.executeQuery("SELECT content, attachmentUri, attachmentUris FROM messages").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("旧单图", rs.getString(1))
                    assertEquals("/tmp/one.jpg", rs.getString(2))
                    assertEquals("旧行回填默认空串", "", rs.getString(3))
                }
            }
            conn.createStatement().use { st ->
                st.executeQuery("SELECT COUNT(*) FROM messages").use { rs -> assertTrue(rs.next()); assertEquals(1, rs.getInt(1)) }
            }
        }
    }
}

package com.luma.local.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 设备侧 Room 迁移验收（需要模拟器/真机，本机当前无可用设备，尚未执行）。
 *
 * 已验证部分：JVM 侧 Migration17To18Test 用 sqlite-jdbc 对着 schemas/17.json 真跑同一批语句，
 * 校验索引集合、数据保留与查询计划 —— 但那不校验 Room 的 identityHash。
 * 这里用 MigrationTestHelper 走完整链路：按 schema 建 v17 库 → 执行 MIGRATION_17_18 →
 * `validateMigration`（比对 v18 的 identityHash 与完整表结构）。
 *
 * 运行方式（模拟器可用后）：
 *   gradle :app:connectedDebugAndroidTest
 *   （或仅跑该类：-Pandroid.testInstrumentationRunnerArguments.class=…Migration17To18AndroidTest）
 */
@RunWith(AndroidJUnit4::class)
class Migration17To18AndroidTest {
    private val dbName = "migration-17-18-test.db"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migrate17To18_preservesDataAndValidatesSchema() {
        helper.createDatabase(dbName, 17).use { db ->
            db.execSQL(
                "INSERT INTO memory_entries (identityId, worldId, roleId, title, content, source, localOnly, createdAt, updatedAt) " +
                    "VALUES (1, NULL, NULL, 't1', '旧记忆 A', 'manual', 0, 100, 100)",
            )
            db.execSQL(
                "INSERT INTO moments (identityId, authorType, roleId, content, imageUris, createdAt, targetRoleId, " +
                    "locationName, visibility, visibleRoleIds, mentionedRoleIds) " +
                    "VALUES (1, 'user', 0, '朋友圈 A', '', 1000, 0, '', 'public', '', '')",
            )
            db.execSQL(
                "INSERT INTO scheduled_messages (identityId, roleId, text, scheduledAtMillis, createdAtMillis, status, " +
                    "sentConversationId, errorMessage, lastAttemptAtMillis, nextAttemptAtMillis, retryCount) " +
                    "VALUES (1, 5, '待发 A', 5000, 4000, 'pending', NULL, '', 0, 0, 0)",
            )
        }

        // 执行迁移并校验：identityHash + 表结构 + 索引必须与 v18 schema 完全一致。
        helper.runMigrationsAndValidate(dbName, 18, true, AppDatabase.MIGRATION_17_18).use { db ->
            db.query("SELECT COUNT(*) FROM memory_entries").use { c ->
                c.moveToFirst()
                assertEquals("迁移后记忆不得丢失", 1, c.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM moments").use { c ->
                c.moveToFirst()
                assertEquals("迁移后朋友圈不得丢失", 1, c.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM scheduled_messages WHERE status = 'pending'").use { c ->
                c.moveToFirst()
                assertEquals("迁移后待发状态不得改变", 1, c.getInt(0))
            }
            db.query("SELECT name FROM sqlite_master WHERE type='index' AND tbl_name='memory_entries'").use { c ->
                val names = buildList { while (c.moveToNext()) add(c.getString(0)) }
                assertEquals(
                    "记忆表索引应为复合索引 + roleId/worldId",
                    listOf(
                        "index_memory_entries_identityId_updatedAt_id",
                        "index_memory_entries_roleId",
                        "index_memory_entries_worldId",
                    ).sorted(),
                    names.sorted(),
                )
            }
        }
    }
}

package com.luma.local.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 设备侧 v18→v19 迁移验收：本机无模拟器时只参与编译，不宣称已运行。 */
@RunWith(AndroidJUnit4::class)
class Migration18To19AndroidTest {
    private val dbName = "migration-18-19-test.db"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migrate18To19_preservesMessagesAndValidatesSchema() {
        helper.createDatabase(dbName, 18).use { db ->
            db.execSQL(
                "INSERT INTO messages (conversationId, role, content, createdAt, isComplete, isError, attachmentUri, " +
                    "localOnly, thinking, thinkingProvider, reaction, scheduledMessageId) " +
                    "VALUES (1, 'user', '旧单图', 100, 1, 0, '/tmp/one.jpg', 0, '', '', '', 0)",
            )
        }
        helper.runMigrationsAndValidate(dbName, 19, true, AppDatabase.MIGRATION_18_19).use { db ->
            db.query("SELECT content, attachmentUri, attachmentUris FROM messages").use { c ->
                c.moveToFirst()
                assertEquals("旧单图", c.getString(0))
                assertEquals("/tmp/one.jpg", c.getString(1))
                assertEquals("", c.getString(2))
            }
        }
    }
}

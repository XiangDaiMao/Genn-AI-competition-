package com.luma.local.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.luma.local.data.db.AppDatabase
import com.luma.local.data.db.ConversationEntity
import com.luma.local.data.db.MessageEntity
import com.luma.local.data.db.RoleEntity
import com.luma.local.data.repo.RoleRepository
import com.luma.local.domain.Role
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoleModelMigrationTest {
    @Test fun version8MigratesBindingsAndPreservesRoleAndChatData() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "role-model-migration-${UUID.randomUUID()}.db"
        var db: AppDatabase? = null
        try {
            val fresh = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
            db = fresh
            val local = fresh.roleDao().insert(RoleEntity(name = "Legacy local", defaultModelId = 27L, memory = "keep memory", greeting = "hello"))
            val global = fresh.roleDao().insert(RoleEntity(name = "Legacy global", defaultModelId = 0L))
            val negative = fresh.roleDao().insert(RoleEntity(name = "Legacy unset", defaultModelId = -1L))
            val chat = fresh.chatDao().insertConversation(ConversationEntity(title = "keep chat", roleId = local, createdAt = 1L, updatedAt = 2L))
            fresh.chatDao().insertMessage(MessageEntity(conversationId = chat, role = "user", content = "keep message", createdAt = 3L))
            fresh.close()
            db = null

            // Rebuild only the roles table as a v8 fixture; no DROP COLUMN support is required.
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { legacy ->
                legacy.beginTransaction()
                try {
                    legacy.execSQL("ALTER TABLE messages DROP COLUMN localOnly")
                    legacy.execSQL("DROP TABLE private_whispers")
                    legacy.execSQL("DROP TABLE story_world_members")
                    legacy.execSQL("DROP TABLE story_worlds")
                    legacy.execSQL("""
                        CREATE TABLE roles_v8 (
                            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            name TEXT NOT NULL, avatarUri TEXT NOT NULL, background TEXT NOT NULL,
                            personality TEXT NOT NULL, languageStyle TEXT NOT NULL, relationships TEXT NOT NULL,
                            worldview TEXT NOT NULL, systemPrompt TEXT NOT NULL, memory TEXT NOT NULL,
                            greeting TEXT NOT NULL, defaultModelId INTEGER NOT NULL,
                            promptPresetId INTEGER NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL
                        )
                    """.trimIndent())
                    legacy.execSQL("INSERT INTO roles_v8 SELECT id, name, avatarUri, background, personality, languageStyle, relationships, worldview, systemPrompt, memory, greeting, defaultModelId, promptPresetId, createdAt, updatedAt FROM roles")
                    legacy.execSQL("DROP TABLE roles")
                    legacy.execSQL("ALTER TABLE roles_v8 RENAME TO roles")
                    legacy.execSQL("DROP TABLE room_master_table")
                    legacy.version = 8
                    legacy.setTransactionSuccessful()
                } finally {
                    legacy.endTransaction()
                }
            }

            val migrated = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10).build()
            db = migrated
            val localRole = migrated.roleDao().getById(local)!!
            assertEquals("local", localRole.modelSource)
            assertEquals(27L, localRole.defaultModelId)
            assertEquals("", localRole.cloudProviderId)
            assertEquals("", localRole.cloudModel)
            assertEquals("keep memory", localRole.memory)
            assertEquals("hello", localRole.greeting)
            assertEquals("global", migrated.roleDao().getById(global)?.modelSource)
            assertEquals("global", migrated.roleDao().getById(negative)?.modelSource)
            assertEquals("keep chat", migrated.chatDao().getConversation(chat)?.title)
            assertEquals("keep message", migrated.chatDao().getMessages(chat).single().content)
            assertEquals(10, migrated.openHelper.readableDatabase.version)
            migrated.openHelper.readableDatabase.query("PRAGMA table_info(roles)").use { columns ->
                val defaults = mutableMapOf<String, String?>()
                while (columns.moveToNext()) {
                    defaults[columns.getString(columns.getColumnIndexOrThrow("name"))] =
                        columns.getString(columns.getColumnIndexOrThrow("dflt_value"))
                }
                assertEquals("'global'", defaults["modelSource"])
                assertEquals("''", defaults["cloudProviderId"])
                assertEquals("''", defaults["cloudModel"])
            }
        } finally {
            db?.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun repositoryRoundTripsBindingsAndDraftSavesCannotOverwriteThem() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val repo = RoleRepository(db.roleDao())
            val id = repo.save(Role(name = "Original", modelSource = "local", defaultModelId = 5L))
            val draft = repo.get(id)!!.copy(name = "Edited", personality = "Draft personality")
            repo.saveModelBinding(id, "cloud", 0L, "deepseek", "role-model")
            assertEquals("Original", repo.get(id)?.name)
            assertEquals("", repo.get(id)?.personality)
            repo.saveDetails(draft)
            val saved = repo.get(id)!!
            assertEquals("Edited", saved.name)
            assertEquals("Draft personality", saved.personality)
            assertEquals("cloud", saved.modelSource)
            assertEquals(0L, saved.defaultModelId)
            assertEquals("deepseek", saved.cloudProviderId)
            assertEquals("role-model", saved.cloudModel)
        } finally {
            db.close()
        }
    }

    @Test fun foreignImportsResetBindingsAndExportsHaveNoCredentialFields() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val repo = RoleRepository(db.roleDao())
            val id = repo.save(Role(name = "Exported", modelSource = "cloud", cloudProviderId = "deepseek", cloudModel = "role-model"))
            val exported = JSONObject(repo.exportJson(listOf(id))).getJSONArray("roles").getJSONObject(0)
            assertFalse(exported.has("apiKey"))
            assertFalse(exported.has("cloudProfiles"))
            assertFalse(exported.has("cloud"))
            assertEquals(1, repo.importJson("""{"name":"Foreign","modelSource":"cloud","defaultModelId":123,"cloudProviderId":"openai","cloudModel":"foreign-model","apiKey":"synthetic-foreign-key"}"""))
            val imported = repo.getAll().single { it.name == "Foreign" }
            assertEquals("global", imported.modelSource)
            assertEquals(0L, imported.defaultModelId)
            assertEquals("", imported.cloudProviderId)
            assertEquals("", imported.cloudModel)
        } finally {
            db.close()
        }
    }
}

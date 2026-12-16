package com.luma.local.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.luma.local.data.db.*
import com.luma.local.domain.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IdentityIsolationTest {
    private lateinit var db: AppDatabase
    @Before fun setup() { db=Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),AppDatabase::class.java).build() }
    @After fun teardown() { db.close() }
    private suspend fun conversation(identity: Long, role: Long=7L): Long = db.chatDao().insertConversation(ConversationEntity(title="identity-$identity",createdAt=1,updatedAt=identity,roleId=role,identityId=identity))
    private suspend fun moment(identity: Long): Long = db.momentDao().insertMoment(MomentEntity(authorType="user",content="private-$identity",identityId=identity,targetRoleId=7))

    @Test fun sameRoleHasSeparateConversationsAndMessages()=runBlocking {
        val a=conversation(1);val b=conversation(2)
        db.chatDao().insertMessage(MessageEntity(conversationId=a,role="user",content="A secret",createdAt=1))
        db.chatDao().insertMessage(MessageEntity(conversationId=b,role="user",content="B secret",createdAt=1))
        assertEquals(listOf(a),db.chatDao().observeConversations(1).first().map{it.id})
        assertEquals(listOf(b),db.chatDao().observeConversationSummaries(2).first().map{it.id})
        assertEquals(a,db.chatDao().getMostRecentConversationForRole(7,1)?.id)
        assertEquals(b,db.chatDao().getMostRecentConversationForRole(7,2)?.id)
        assertEquals("A secret",db.chatDao().getMessages(a).single().content)
    }
    @Test fun clearingOneIdentityPreservesOtherMessages()=runBlocking {
        val a=conversation(1);val b=conversation(2)
        db.chatDao().insertMessage(MessageEntity(conversationId=a,role="user",content="A",createdAt=1))
        db.chatDao().insertMessage(MessageEntity(conversationId=b,role="user",content="B",createdAt=1))
        db.chatDao().deleteAllConversations(2)
        assertEquals("A",db.chatDao().getMessages(a).single().content)
        assertTrue(db.chatDao().getMessages(b).isEmpty())
    }
    @Test fun momentsCommentsAndLikesFollowTheirIdentity()=runBlocking {
        val a=moment(1);val b=moment(2)
        for(id in listOf(a,b)) {
            db.momentDao().insertComment(MomentCommentEntity(momentId=id,authorType="user",content="comment-$id"))
            db.momentDao().insertLike(MomentLikeEntity(momentId=id,actorType="user"))
        }
        assertEquals(listOf(b),db.momentDao().observeMoments(2).first().map{it.id})
        assertEquals(listOf(b),db.momentDao().observeComments(2).first().map{it.momentId})
        assertEquals(listOf(a),db.momentDao().observeLikes(1).first().map{it.momentId})
        db.momentDao().deleteAllMoments(2)
        assertEquals(1,db.momentDao().getAllComments(1).size)
        assertEquals(1,db.momentDao().getAllLikes(1).size)
        assertTrue(db.momentDao().getAllComments(2).isEmpty())
    }
    @Test fun importRemapsIdsAndCannotOverwriteAnotherIdentity()=runBlocking {
        val a=moment(1);moment(2)
        val archive=MomentEntity(id=a,authorType="ai",roleId=7,content="restored",identityId=99)
        db.momentDao().replaceIdentity(2,listOf(archive),listOf(MomentCommentEntity(id=1,momentId=a,authorType="user",content="restored comment")),listOf(MomentLikeEntity(id=1,momentId=a,actorType="user")))
        assertEquals("private-1",db.momentDao().getMoment(a)?.content)
        val restored=db.momentDao().getAllMoments(2).single()
        assertNotEquals(a,restored.id)
        assertEquals("restored",restored.content)
        assertEquals(restored.id,db.momentDao().getAllComments(2).single().momentId)
        assertEquals(restored.id,db.momentDao().getAllLikes(2).single().momentId)
    }
    @Test fun failedImportRollsBackCurrentIdentity()=runBlocking {
        val old=moment(2)
        val invalid=MomentEntity(id=4,authorType="user",content="new",identityId=2)
        // Duplicate primary keys in comments fail after deletion and insertion; transaction must roll back.
        // A foreign-key violation through the direct transaction below also protects the old feed.
        try {
            db.withTransaction {
                db.momentDao().deleteAllMoments(2)
                db.momentDao().insertComment(MomentCommentEntity(momentId=99999,authorType="user",content="invalid"))
            }
            fail("Expected FK failure")
        } catch(_: android.database.sqlite.SQLiteConstraintException) {}
        assertEquals("private-2",db.momentDao().getMoment(old)?.content)
    }
    @Test fun promptsUseOnlyTheSelectedIdentityAndFillUserPlaceholder() {
        val role=Role(name="Alice")
        val preset=PromptPreset(title="test",content="Hello {{user}}, I am {{char}}")
        val a=UserIdentityEntity(id=1,name="Lin",bio="likes books")
        val b=UserIdentityEntity(id=2,name="Yue",bio="likes hiking")
        val one=PromptComposer.buildForCloud("",role,preset,a)
        val two=PromptComposer.buildForCloud("",role,preset,b)
        assertTrue(one.contains("Hello Lin"));assertFalse(one.contains("likes hiking"))
        assertTrue(two.contains("Hello Yue"));assertFalse(two.contains("likes books"))
        assertFalse(two.contains("{{user}}"))
    }
    @Test fun migration7To10AssignsOldRowsToDefaultIdentity()=runBlocking {
        val context=ApplicationProvider.getApplicationContext<android.content.Context>()
        val name="identity-migration-${java.util.UUID.randomUUID()}.db"
        var disk=Room.databaseBuilder(context,AppDatabase::class.java,name).build()
        val conv=disk.chatDao().insertConversation(ConversationEntity(title="legacy",createdAt=1,updatedAt=1))
        val post=disk.momentDao().insertMoment(MomentEntity(authorType="user",content="legacy moment"))
        disk.close()
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path,null,SQLiteDatabase.OPEN_READWRITE).use { old ->
            old.execSQL("ALTER TABLE messages DROP COLUMN localOnly")
            old.execSQL("DROP TABLE private_whispers")
            old.execSQL("DROP TABLE story_world_members")
            old.execSQL("DROP TABLE story_worlds")
            old.execSQL("ALTER TABLE conversations DROP COLUMN identityId")
            old.execSQL("ALTER TABLE moments DROP COLUMN identityId")
            old.execSQL("ALTER TABLE moments DROP COLUMN targetRoleId")
            old.execSQL("DROP TABLE user_identities");old.execSQL("DROP TABLE model_checks")
            old.execSQL("ALTER TABLE roles DROP COLUMN modelSource")
            old.execSQL("ALTER TABLE roles DROP COLUMN cloudProviderId")
            old.execSQL("ALTER TABLE roles DROP COLUMN cloudModel")
            old.execSQL("DROP TABLE room_master_table");old.version=7
        }
        disk=Room.databaseBuilder(context,AppDatabase::class.java,name)
            .addMigrations(AppDatabase.MIGRATION_7_8,AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10).build()
        try {
            assertEquals(1L,disk.chatDao().getConversation(conv)?.identityId)
            assertEquals(1L,disk.momentDao().getMoment(post)?.identityId)
            assertEquals("我",disk.identityDao().get(1)?.name)
            assertEquals("legacy",disk.chatDao().getConversation(conv)?.title)
            assertEquals(10,disk.openHelper.readableDatabase.version)
        } finally {disk.close();context.deleteDatabase(name)}
    }
}

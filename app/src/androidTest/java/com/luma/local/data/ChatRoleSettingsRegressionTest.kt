package com.luma.local.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.luma.local.data.db.AppDatabase
import com.luma.local.data.db.ConversationEntity
import com.luma.local.data.repo.RoleRepository
import com.luma.local.domain.CloudProviderKind
import com.luma.local.domain.CloudSettings
import com.luma.local.domain.LumaSettings
import com.luma.local.domain.Role
import com.luma.local.domain.forRole
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Only in-memory fixtures: no AppContainer singleton, user DB, DataStore, or network. */
@RunWith(AndroidJUnit4::class)
class ChatRoleSettingsRegressionTest {
    private lateinit var database: AppDatabase
    private lateinit var roles: RoleRepository
    private val global = LumaSettings(
        selectedModelId = 99L,
        cloud = CloudSettings(enabled = true, provider = CloudProviderKind.OPENAI),
        cloudProfiles = mapOf(
            CloudProviderKind.DEEPSEEK to CloudSettings(
                provider = CloudProviderKind.DEEPSEEK,
                baseUrl = "https://fixture.example.test/v1",
                apiKey = "synthetic-fixture-key",
                model = "profile-default",
            ),
        ),
    )

    @Before fun setup() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), AppDatabase::class.java,
        ).build()
        roles = RoleRepository(database.roleDao())
    }

    @After fun teardown() { database.close() }

    @Test fun persistedBindingUpdatesTheEffectiveStateWithoutChangingGlobalSettings() = runBlocking {
        val roleId = roles.save(Role(name = "fixture", modelSource = "local", defaultModelId = 10L))
        val settings = MutableStateFlow(global)
        val selectedRole = MutableStateFlow(roleId)
        val effective = combine(settings, roles.observeRoles(), selectedRole) { snapshot, list, id ->
            snapshot.forRole(list.firstOrNull { it.id == id })
        }
        assertEquals(10L, effective.first().selectedModelId)
        assertFalse(effective.first().cloud.enabled)
        roles.saveModelBinding(roleId, "cloud", 10L, "deepseek", "role-cloud-model")
        val cloud = effective.first()
        assertEquals(-1L, cloud.selectedModelId)
        assertEquals(CloudProviderKind.DEEPSEEK, cloud.cloud.provider)
        assertEquals("role-cloud-model", cloud.cloud.model)
        assertEquals("synthetic-fixture-key", cloud.cloud.apiKey)
        roles.saveModelBinding(roleId, "local", 20L, "deepseek", "role-cloud-model")
        val local = effective.first()
        assertEquals(20L, local.selectedModelId)
        assertFalse(local.cloud.enabled)
        assertEquals(99L, settings.value.selectedModelId)
        assertTrue(settings.value.cloud.enabled)
        assertEquals(CloudProviderKind.OPENAI, settings.value.cloud.provider)
    }

    @Test fun requestSnapshotUsesThePersistedConversationRoleNotAnotherVisibleRole() = runBlocking {
        val conversationRole = roles.save(Role(name = "local", modelSource = "local", defaultModelId = 10L))
        val visibleRole = roles.save(Role(name = "cloud", modelSource = "cloud", cloudProviderId = "deepseek", cloudModel = "other-model"))
        val conversationId = database.chatDao().insertConversation(
            ConversationEntity(title = "fixture", createdAt = 1, updatedAt = 1, roleId = conversationRole),
        )
        val conversation = database.chatDao().getConversation(conversationId)!!
        val request = global.forRole(roles.get(conversation.roleId))
        val ui = global.forRole(roles.get(visibleRole))
        assertEquals(10L, request.selectedModelId)
        assertFalse(request.cloud.enabled)
        assertTrue(ui.cloud.enabled)
        assertEquals("other-model", ui.cloud.model)
        assertEquals(conversationRole, database.chatDao().getConversation(conversationId)?.roleId)
    }

    @Test fun emptyIdentityAndRoleHistoryRemainEmptyAfterSelectionQueries() = runBlocking {
        val roleId = roles.save(Role(name = "empty role", modelSource = "local", defaultModelId = 10L))
        assertNull(database.chatDao().getMostRecentConversation(1L))
        assertNull(database.chatDao().getMostRecentConversationForRole(roleId, 1L))
        assertTrue(database.chatDao().observeConversations(1L).first().isEmpty())
        assertTrue(database.chatDao().observeConversations(2L).first().isEmpty())
    }

    @Test fun deletedFinalFixtureConversationLeavesNoReplacementRow() = runBlocking {
        val id = database.chatDao().insertConversation(
            ConversationEntity(title = "fixture", createdAt = 1, updatedAt = 1),
        )
        database.chatDao().deleteConversation(id)
        assertNull(database.chatDao().getMostRecentConversation(1L))
        assertTrue(database.chatDao().observeConversations(1L).first().isEmpty())
    }
}

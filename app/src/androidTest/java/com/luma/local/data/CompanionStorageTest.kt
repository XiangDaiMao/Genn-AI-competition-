package com.luma.local.data

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.luma.local.data.db.AppDatabase
import com.luma.local.data.prefs.SettingsRepository
import com.luma.local.data.repo.IdentityRepository
import com.luma.local.data.repo.ModelRepository
import com.luma.local.data.repo.ModelSettingsRepository
import com.luma.local.data.repo.MomentRepository
import com.luma.local.data.repo.PromptPresetRepository
import com.luma.local.data.repo.RoleRepository
import com.luma.local.data.repo.WorldRepository
import com.luma.local.domain.CloudConnection
import com.luma.local.domain.CloudProviderKind
import com.luma.local.domain.CloudSettings
import com.luma.local.domain.Role
import com.luma.local.inference.CloudProtocolTest.Server
import com.luma.local.inference.LocalEngineRouter
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CompanionStorageTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsRepository
    private lateinit var identities: IdentityRepository
    private lateinit var worlds: WorldRepository
    private lateinit var roles: RoleRepository
    private lateinit var storeJob: Job
    private lateinit var storeFile: File

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        storeJob = SupervisorJob()
        storeFile = File(context.cacheDir, "companion-${UUID.randomUUID()}.preferences_pb")
        settings = SettingsRepository(PreferenceDataStoreFactory.create(
            scope = CoroutineScope(storeJob + Dispatchers.IO),
            produceFile = { storeFile },
        ))
        identities = IdentityRepository(context, db.identityDao(), settings)
        worlds = WorldRepository(db, identities)
        roles = RoleRepository(db.roleDao())
    }

    @After fun teardown() = runBlocking {
        storeJob.cancelAndJoin()
        storeFile.delete()
        db.close()
    }

    @Test fun movingARolePreservesOtherIdentityAndTheRoleItself() = runBlocking {
        val first = identities.currentId()
        val second = identities.save(null, "Second identity", "", null)
        val role = roles.save(Role(name = "Fixture"))
        worlds.save(first, 0, "First world", "Initial background", setOf(role))
        identities.switch(second)
        worlds.save(second, 0, "Other identity world", "Separate background", setOf(role))
        identities.switch(first)
        worlds.save(first, 0, "Moved world", "New background", setOf(role))
        val list = worlds.observe(first).first()
        assertTrue(list.first { it.setting.title == "First world" }.roleIds.isEmpty())
        assertEquals(setOf(role), list.first { it.setting.title == "Moved world" }.roleIds)
        assertTrue(worlds.promptFor(first, role).contains("New background"))
        assertTrue(worlds.promptFor(second, role).contains("Separate background"))
        worlds.delete(first, list.first { it.setting.title == "Moved world" }.setting.id)
        assertNotNull(roles.get(role))
        assertEquals("", worlds.promptFor(first, role))
    }

    @Test fun generatedWhisperStaysInItsPrivateInboxAndOutOfPublicRequests() = runBlocking {
        val identity = identities.currentId()
        val otherIdentity = identities.save(null, "Other identity", "", null)
        val role = roles.save(Role(name = "Fixture"))
        val otherRole = roles.save(Role(name = "Other role"))
        worlds.save(identity, 0, "Lantern world", "A shared fictional setting", setOf(role))
        val repository = MomentRepository(
            context, identities, db.momentDao(), db.companionDao(), worlds, roles,
            PromptPresetRepository(db.promptPresetDao()), ModelRepository(context, db.modelDao()),
            ModelSettingsRepository(db.modelSettingsDao()), settings, LocalEngineRouter(context),
        )
        suspend fun configure(endpoint: String) {
            settings.saveConnection(CloudConnection(
                "fixture", "Fixture", CloudSettings(provider = CloudProviderKind.CUSTOM, baseUrl = endpoint, model = "fixture"),
            ))
            settings.setCloudEnabled(true)
        }
        fun answer(text: String) = "data: {\"choices\":[{\"delta\":{\"content\":\"$text\"}}]}\n\ndata: [DONE]\n\n"
        Server(200, answer("private note")).use { server ->
            configure(server.base)
            repository.generateWhisper(identity, role)
            assertTrue(server.request.get().contains("Lantern world"))
        }
        assertEquals("private note", repository.observeWhispers(identity, role).first().single().content)
        assertTrue(repository.observeWhispers(otherIdentity, role).first().isEmpty())
        assertTrue(repository.observeWhispers(identity, otherRole).first().isEmpty())
        assertTrue(repository.observeMoments().first().isEmpty())
        Server(200, answer("public post")).use { server ->
            configure(server.base)
            repository.generateMoment(role)
            assertFalse(server.request.get().contains("private note"))
        }
        assertEquals("public post", repository.observeMoments().first().single().content)
    }
}

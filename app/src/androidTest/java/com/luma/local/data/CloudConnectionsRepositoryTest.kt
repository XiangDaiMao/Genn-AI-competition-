package com.luma.local.data

import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.luma.local.data.prefs.SettingsRepository
import com.luma.local.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CloudConnectionsRepositoryTest {
    private lateinit var job: Job
    private lateinit var store: androidx.datastore.core.DataStore<Preferences>
    private lateinit var repo: SettingsRepository
    private lateinit var file: File
    @Before fun setup() {
        file=File(ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir,"test-${UUID.randomUUID()}.preferences_pb")
        open()
    }
    private fun open() {job=SupervisorJob();store=PreferenceDataStoreFactory.create(scope=CoroutineScope(job+Dispatchers.IO),produceFile={file});repo=SettingsRepository(store)}
    @After fun cleanup()=runBlocking {job.cancelAndJoin();file.delete();Unit}
    private fun connection(id: String)=CloudConnection(id,"Config $id",CloudSettings(provider=CloudProviderKind.CUSTOM,baseUrl="https://$id.example/v1",apiKey="test-only-$id",model="model-$id"))
    @Test fun savesExplicitlyAndEnforcesFreeLimit()=runBlocking {
        assertTrue(repo.settings.first().cloudConnections.isEmpty())
        repo.saveConnection(connection("a"))
        assertEquals(1,repo.settings.first().cloudConnections.size)
        assertTrue(runCatching{repo.saveConnection(connection("b"))}.isFailure)
        assertEquals("test-only-a",repo.settings.first().cloud.apiKey)
    }
    @Test fun sameProviderEndpointsStayIndependentAcrossEditsAndRestart()=runBlocking {
        repo.setCloudEnabled(true);repo.saveConnection(connection("a"));repo.setMembershipLevel(MembershipLevel.PRO);repo.saveConnection(connection("b"))
        assertEquals("a",repo.settings.first().activeCloudConnectionId)
        assertEquals("test-only-a",repo.settings.first().cloud.apiKey)
        repo.selectConnection("b")
        assertEquals("test-only-b",repo.settings.first().cloud.apiKey)
        repo.saveConnection(connection("a").copy(name="Renamed"))
        assertEquals("b",repo.settings.first().activeCloudConnectionId)
        job.cancelAndJoin();open()
        val restored=repo.settings.first()
        assertEquals(MembershipLevel.PRO,restored.membership.level);assertEquals(2,restored.cloudConnections.size)
        assertEquals("Renamed",restored.cloudConnections.first().name)
        assertEquals("test-only-b",restored.cloud.apiKey)
    }
    @Test fun downgradeRetainsDataButLocksAdditionalConfigs()=runBlocking {
        repo.saveConnection(connection("a"));repo.setMembershipLevel(MembershipLevel.PRO);repo.saveConnection(connection("b"));repo.selectConnection("b")
        repo.setMembershipLevel(MembershipLevel.FREE)
        val free=repo.settings.first();assertEquals(MembershipLevel.FREE,free.membership.level);assertEquals(2,free.cloudConnections.size);assertEquals("a",free.activeCloudConnectionId)
        assertTrue(runCatching{repo.selectConnection("b")}.isFailure)
        assertTrue(runCatching{repo.saveConnection(connection("b"))}.isFailure)
        repo.setMembershipLevel(MembershipLevel.PRO);repo.selectConnection("b");assertEquals("test-only-b",repo.settings.first().cloud.apiKey)
    }
    @Test fun oldGlobalApiBecomesFirstConfigWithoutLosingCredentials()=runBlocking {
        store.edit {it[stringPreferencesKey("cloud_provider")]="custom";it[stringPreferencesKey("cloud_api_key")]="legacy-test-key";it[stringPreferencesKey("cloud_base_url")]="https://old.example/v1";it[stringPreferencesKey("cloud_model")]="legacy-model";it[booleanPreferencesKey("cloud_enabled")]=true}
        val initial=repo.settings.first();assertEquals("legacy",initial.cloudConnections.single().id);assertEquals("legacy-test-key",initial.cloud.apiKey)
        repo.setMembershipLevel(MembershipLevel.PRO);repo.saveConnection(connection("b"));repo.selectConnection("b");repo.setMembershipLevel(MembershipLevel.FREE)
        assertEquals("legacy-test-key",repo.settings.first().cloud.apiKey)
    }
    @Test fun deletionAndNameValidationDoNotDamageOtherConfigs()=runBlocking {
        repo.saveConnection(connection("a"));repo.setMembershipLevel(MembershipLevel.PRO);repo.saveConnection(connection("b"));repo.selectConnection("b")
        assertTrue(runCatching{repo.saveConnection(connection("a").copy(name="Config b"))}.isFailure)
        repo.deleteConnection("b")
        val remaining=repo.settings.first();assertEquals("a",remaining.activeCloudConnectionId);assertEquals("test-only-a",remaining.cloud.apiKey)
        repo.deleteConnection("a")
        val empty=repo.settings.first();assertTrue(empty.cloudConnections.isEmpty());assertFalse(empty.cloud.enabled);assertEquals("",empty.cloud.apiKey)
        assertTrue(empty.cloudProfiles.values.none{it.apiKey=="test-only-a" || it.apiKey=="test-only-b"})
    }
    @Test fun legacyTestProKeyMigratesToProThenIsCleared()=runBlocking {
        store.edit {it[booleanPreferencesKey("test_pro_active")]=true}
        repo.migrateLegacyPro()
        val migrated=repo.settings.first()
        assertEquals(MembershipLevel.PRO,migrated.membership.level)
        assertEquals(null,store.data.first()[booleanPreferencesKey("test_pro_active")])
        // 幂等：再次迁移为空操作。
        repo.migrateLegacyPro()
        assertEquals(MembershipLevel.PRO,repo.settings.first().membership.level)
    }
    @Test fun redeemCodeUpgradesAndReplaysAreRejected()=runBlocking {
        assertEquals(MembershipLevel.FREE,repo.settings.first().membership.level)
        assertEquals(RedeemResult.Invalid,repo.redeemCode("LUMA-0000-0000-0000"))
        val success=repo.redeemCode("luma-a2c3-d5f6-h7j8")
        assertTrue(success is RedeemResult.Success)
        assertEquals(MembershipLevel.MEMBER,repo.settings.first().membership.level)
        assertEquals(setOf("LUMA-A2C3-D5F6-H7J8"),repo.settings.first().membership.redeemedCodes)
        assertEquals(RedeemResult.AlreadyUsed,repo.redeemCode("LUMA-A2C3-D5F6-H7J8"))
        val pro=repo.redeemCode("LUMAP-K4M6-P7Q9-R2S5")
        assertTrue(pro is RedeemResult.Success)
        assertEquals(MembershipLevel.PRO,repo.settings.first().membership.level)
    }
    @Test fun redeemingMemberAfterProCannotKeepALockedConnectionActive()=runBlocking {
        repo.saveConnection(connection("a"))
        repo.setMembershipLevel(MembershipLevel.PRO)
        repo.saveConnection(connection("b"));repo.selectConnection("b")
        assertTrue(repo.redeemCode("LUMA-A2C3-D5F6-H7J8") is RedeemResult.Success)
        val settings=repo.settings.first()
        assertEquals(MembershipLevel.MEMBER,settings.membership.level)
        assertEquals(2,settings.cloudConnections.size)
        assertEquals("a",settings.activeCloudConnectionId)
        assertEquals("test-only-a",settings.cloud.apiKey)
        assertTrue(runCatching{repo.selectConnection("b")}.isFailure)
        assertFalse(settings.forRole(Role(modelSource="cloud",cloudProviderId="connection:b")).cloud.isConfigured)
    }

}

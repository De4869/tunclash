package com.mihomo.tproxy

import android.content.Context
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.mihomo.tproxy.data.ProfileRepository
import com.mihomo.tproxy.data.SettingsRepository
import com.mihomo.tproxy.data.Store
import com.mihomo.tproxy.model.Profile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun migratesLegacySharedPreferencesIntoDataStore() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val legacy = Store(ctx)
        legacy.secret = "legacy-secret-99"
        legacy.settings = legacy.settings.copy(mode = "global", ipv6 = true, themeMode = "dark")
        legacy.paused = true
        legacy.saveTrafficTotals(1024L, 2048L)
        legacy.upsert(Profile(id = "p1", name = "Airport A", kind = "url", url = "https://example.com/sub", nodeCount = 12))
        legacy.activeId = "p1"

        val dsFile = File(tmp.newFolder(), "migrated.preferences_pb")
        val ds = PreferenceDataStoreFactory.create(
            migrations = listOf(SharedPreferencesMigration(ctx, "mihomo_store")),
            produceFile = { dsFile }
        )
        val repo = SettingsRepository(ds, CoroutineScope(SupervisorJob() + Dispatchers.IO))

        assertEquals("legacy-secret-99", repo.secret)
        assertEquals("global", repo.settings.value.mode)
        assertTrue(repo.settings.value.ipv6)
        assertEquals("dark", repo.settings.value.themeMode)
        assertTrue(repo.settings.value.dynamicColor)
        assertTrue(repo.paused.value)
        assertEquals(1024L to 2048L, repo.trafficTotals.value)
        assertEquals("p1", repo.activeId.value)
        assertEquals(1, repo.profiles.value.size)
        assertEquals("Airport A", repo.profiles.value.first().name)

        // Mutations persist through DataStore
        assertEquals("proxy", repo.settings.value.tetherMode)
        assertEquals(false, repo.settings.value.overlayNetworkSwitch)
        repo.updateSettings(
            repo.settings.value.copy(
                dynamicColor = false,
                mode = "rule",
                tetherMode = "bypass",
                overlayNetworkSwitch = true
            )
        )
        delay(150)
        assertEquals(false, repo.settings.value.dynamicColor)
        assertEquals("rule", repo.settings.value.mode)
        assertEquals("bypass", repo.settings.value.tetherMode)
        assertEquals(true, repo.settings.value.overlayNetworkSwitch)
    }

    @Test
    fun profileRepositoryMergesDeduplicatesAndManagesAdSources() {
        val dsFile = File(tmp.newFolder(), "profiles.preferences_pb")
        val ds = PreferenceDataStoreFactory.create(produceFile = { dsFile })
        val settingsRepo = SettingsRepository(ds, CoroutineScope(SupervisorJob() + Dispatchers.IO))
        val profileRepo = ProfileRepository(settingsRepo)

        val linkA = "trojan://pass@hk1.example.com:443?sni=hk1.example.com#HK1"
        val linkB = "trojan://pass@jp1.example.com:443?sni=jp1.example.com#JP1"
        assertTrue(profileRepo.addProfile(linkA).isSuccess)
        assertTrue(profileRepo.addProfile(linkB).isSuccess)
        assertEquals(2, settingsRepo.profiles.value.size)

        val merged = profileRepo.mergeAll()
        assertTrue(merged.isSuccess)
        assertEquals(2, merged.getOrThrow().first.nodeCount)
        assertEquals(2, merged.getOrThrow().second)

        val adRes = profileRepo.addAdSource("https://example.com/ad.list", "classical", "text", "AWAvenue")
        assertTrue(adRes.isSuccess)
        assertEquals(1, settingsRepo.settings.value.adSources.size)
        assertEquals("AWAvenue", settingsRepo.settings.value.adSources.first().name)
        profileRepo.removeAdSource(0)
        assertEquals(0, settingsRepo.settings.value.adSources.size)
    }
}

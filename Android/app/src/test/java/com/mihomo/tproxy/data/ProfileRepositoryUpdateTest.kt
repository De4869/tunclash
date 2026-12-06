package com.mihomo.tproxy.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.mihomo.tproxy.model.Profile
import com.mihomo.tproxy.model.ProxySettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ProfileRepositoryUpdateTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun repository(
        scope: CoroutineScope,
        fetcher: (String, Int, Boolean) -> SubResult
    ): Pair<SettingsRepository, ProfileRepository> {
        val store = PreferenceDataStoreFactory.create(scope = scope) {
            temp.newFile("settings-${System.nanoTime()}.preferences_pb")
        }
        val settings = SettingsRepository(store, scope)
        return settings to ProfileRepository(settings, fetcher)
    }

    @Test
    fun updateAllRunsAtMostThreeAndKeepsEverySuccess() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val active = AtomicInteger()
            val maximum = AtomicInteger()
            val started = CountDownLatch(3)
            val release = CountDownLatch(1)
            val (settings, repo) = repository(scope) { url, _, _ ->
                val running = active.incrementAndGet()
                maximum.accumulateAndGet(running, ::maxOf)
                started.countDown()
                if (url.endsWith("/0")) started.await(5, TimeUnit.SECONDS)
                release.await(5, TimeUnit.SECONDS)
                active.decrementAndGet()
                SubResult("proxies:\n  - {name: $url, type: ss, server: s, port: 1, cipher: aes-128-gcm, password: p}")
            }
            repeat(7) { i ->
                settings.upsertProfile(Profile("$i", "sub$i", "url", "https://test/$i", "old"))
            }
            val executor = Executors.newSingleThreadExecutor()
            val future = executor.submit<ProfileUpdateSummary> { repo.updateAllDetailed() }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertEquals(3, maximum.get())
            release.countDown()
            val result = future.get(10, TimeUnit.SECONDS)
            executor.shutdownNow()
            assertEquals(7, result.successCount)
            assertTrue(result.failures.isEmpty())
            assertEquals(7, settings.profiles.value.count { it.content.contains("proxies:") })
            assertTrue(maximum.get() <= 3)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun failedAndEmptyResponsesDoNotReplaceUsableContent() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val (settings, repo) = repository(scope) { url, _, _ ->
                when (url) {
                    "bad" -> throw java.io.IOException("HTTP 503")
                    "empty" -> SubResult("")
                    else -> SubResult("proxies:\n  - {name: fresh, type: ss, server: s, port: 1, cipher: aes-128-gcm, password: p}")
                }
            }
            listOf("bad", "empty", "good").forEach {
                settings.upsertProfile(Profile(it, it, "url", it, "usable-$it"))
            }
            val result = repo.updateAllDetailed()
            assertEquals(1, result.successCount)
            assertEquals(listOf("bad", "empty"), result.failures.map { it.id })
            assertEquals("HTTP 503", result.results[0].error)
            assertEquals("usable-bad", settings.profile("bad")?.content)
            assertEquals("usable-empty", settings.profile("empty")?.content)
            assertTrue(settings.profile("good")?.content?.contains("fresh") == true)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun htmlAndNonConfigResponsesDoNotReplaceUsableContent() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val (settings, repo) = repository(scope) { url, _, _ ->
                when (url) {
                    "html" -> SubResult("<html><body>airport login</body></html>")
                    "text" -> SubResult("not a proxy configuration")
                    else -> SubResult("proxies:\n  - {name: fresh, type: ss, server: s, port: 1, cipher: aes-128-gcm, password: p}")
                }
            }
            listOf("html", "text", "good").forEach {
                settings.upsertProfile(Profile(it, it, "url", it, "usable-$it"))
            }
            val result = repo.updateAllDetailed()
            assertEquals(1, result.successCount)
            assertEquals("usable-html", settings.profile("html")?.content)
            assertEquals("usable-text", settings.profile("text")?.content)
            assertTrue(settings.profile("good")?.content?.contains("fresh") == true)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun persistenceRoundTripAndLegacyDefaultsRemainCompatible() {
        val original = ProxySettings(
            themeMode = "dark", dynamicColor = false, customDns = "1.1.1.1",
            ipv6 = true, mtu = 1400, perAppEnabled = true,
            perAppPackages = setOf("a", "b"), skipTlsVerify = true,
            notifyNetworkSwitch = false, bootStart = true, secret = "secret"
        )
        val decoded = SettingsRepository.decodeSettings(
            SettingsRepository.encodeSettings(original), original.secret
        )
        assertEquals(original, decoded)
        val legacy = SettingsRepository.decodeSettings("""{"mode":"global"}""", "legacy-secret")
        assertEquals("global", legacy.mode)
        assertEquals(9000, legacy.mtu)
        assertEquals("legacy-secret", legacy.secret)

        val profiles = listOf(Profile("id", "name", "url", "u", "content", 12, 1, 2, 3, 4, 5))
        assertEquals(profiles, SettingsRepository.decodeProfiles(SettingsRepository.encodeProfiles(profiles)))
    }

    @Test
    fun concurrentUpsertsAreAllPersisted() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PreferenceDataStoreFactory.create(scope = scope) {
                temp.newFile("concurrent.preferences_pb")
            }
            val settings = SettingsRepository(store, scope)
            val errors = Collections.synchronizedList(mutableListOf<Throwable>())
            val pool = Executors.newFixedThreadPool(8)
            val tasks = (0 until 40).map { i ->
                pool.submit {
                    try {
                        settings.upsertProfile(Profile("$i", "$i", "url", "$i", "content-$i"))
                    } catch (t: Throwable) {
                        errors += t
                    }
                }
            }
            tasks.forEach { it.get(5, TimeUnit.SECONDS) }
            pool.shutdownNow()
            assertTrue(errors.isEmpty())
            val deadline = System.currentTimeMillis() + 5_000
            var restored: SettingsRepository
            do {
                Thread.sleep(50)
                restored = SettingsRepository(store, scope)
            } while (restored.profiles.value.size < 40 && System.currentTimeMillis() < deadline)
            assertEquals(40, restored.profiles.value.size)
            assertFalse(restored.profiles.value.any { it.content.isBlank() })
        } finally {
            scope.cancel()
        }
    }
}

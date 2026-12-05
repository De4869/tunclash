package com.mihomo.tproxy

import androidx.test.core.app.ApplicationProvider
import com.mihomo.tproxy.data.Store
import com.mihomo.tproxy.model.resolvePauseState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PauseStateTest {

    @Test
    fun globalDirectIsNotMisclassifiedAsPaused() {
        val (paused, mode) = resolvePauseState(
            running = true,
            coreMode = "direct",
            savedMode = "direct",
            savedPaused = false
        )
        assertFalse(paused)
        assertEquals("direct", mode)
    }

    @Test
    fun explicitPauseStaysPausedAndRemembersPreviousMode() {
        for (savedMode in listOf("rule", "global", "direct")) {
            val (paused, displayMode) = resolvePauseState(
                running = true,
                coreMode = "direct",
                savedMode = savedMode,
                savedPaused = true
            )
            assertTrue(paused)
            assertEquals(savedMode, displayMode)
        }
    }

    @Test
    fun externalModeSwitchOrStoppedCoreClearsPausedFlag() {
        val (pausedWhenSwitched, modeWhenSwitched) = resolvePauseState(
            running = true,
            coreMode = "global",
            savedMode = "rule",
            savedPaused = true
        )
        assertFalse(pausedWhenSwitched)
        assertEquals("global", modeWhenSwitched)

        val (pausedWhenStopped, modeWhenStopped) = resolvePauseState(
            running = false,
            coreMode = "direct",
            savedMode = "direct",
            savedPaused = true
        )
        assertFalse(pausedWhenStopped)
        assertEquals("direct", modeWhenStopped)
    }

    @Test
    fun storePersistsPausedIndependentlyOfSettingsMode() {
        val store = Store(ApplicationProvider.getApplicationContext())
        store.settings = store.settings.copy(mode = "direct")
        assertFalse(store.paused)

        store.paused = true
        assertTrue(store.paused)
        assertEquals("direct", store.settings.mode)

        store.paused = false
        assertFalse(store.paused)
        assertEquals("direct", store.settings.mode)
    }

    @Test
    fun storePersistsTrafficTotalsAndCachesSettings() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = Store(ctx)
        store.saveTrafficTotals(123456L, 789012L)
        assertEquals(123456L, store.upTotal)
        assertEquals(789012L, store.downTotal)

        // Fresh Store instance reads persisted totals
        val reloaded = Store(ctx)
        assertEquals(123456L, reloaded.upTotal)
        assertEquals(789012L, reloaded.downTotal)

        reloaded.resetTrafficTotals()
        assertEquals(0L, reloaded.upTotal)
        assertEquals(0L, reloaded.downTotal)
    }
}

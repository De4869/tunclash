package com.mihomo.tproxy

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.mihomo.tproxy.model.TrafficSample
import com.mihomo.tproxy.model.TrafficUiState
import com.mihomo.tproxy.ui.ExpressiveModeBar
import com.mihomo.tproxy.ui.ExpressivePowerButton
import com.mihomo.tproxy.ui.TrafficSparklineCard
import com.mihomo.tproxy.ui.TunClashTheme
import com.mihomo.tproxy.ui.regionCodeOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpressiveUiTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun expressiveHeroModeBarAndSparklineRenderAndHandleClicks() {
        var clickedPower = 0
        var selectedMode = "rule"
        var selectedTab = 0

        rule.setContent {
            TunClashTheme(darkTheme = true, dynamicColor = false) {
                Column {
                    ExpressivePowerButton(
                        connected = true,
                        paused = false,
                        busy = false,
                        onClick = { clickedPower++ }
                    )
                    ExpressiveModeBar(
                        selectedMode = selectedMode,
                        paused = false,
                        onSelect = { selectedMode = it }
                    )
                    TrafficSparklineCard(
                        traffic = TrafficUiState(
                            upSpeed = 51200,
                            downSpeed = 1048576,
                            upTotal = 2048000,
                            downTotal = 104857600,
                            history = List(12) { i -> TrafficSample(up = i * 4096L, down = i * 65536L) }
                        ),
                        coreRunning = true,
                        onResetTotals = {}
                    )
                    ExpressiveNavBar(tab = selectedTab, onSelect = { selectedTab = it })
                }
            }
        }

        rule.onNodeWithText("已连接").assertIsDisplayed().performClick()
        assertEquals(1, clickedPower)

        rule.onNodeWithText("直连").assertIsDisplayed().performClick()
        assertEquals("direct", selectedMode)

        rule.onNodeWithText("节点").assertIsDisplayed().performClick()
        assertEquals(1, selectedTab)
    }

    @Test
    fun lightThemePausedStateRendersCleanly() {
        rule.setContent {
            TunClashTheme(darkTheme = false, dynamicColor = false) {
                ExpressivePowerButton(
                    connected = false,
                    paused = true,
                    busy = false,
                    onClick = {}
                )
            }
        }
        rule.onNodeWithText("已暂停").assertIsDisplayed()
    }

    @Test
    fun regionCodeMapsCommonAirportNames() {
        assertEquals("HK", regionCodeOf("🇭🇰 香港 01"))
        assertEquals("JP", regionCodeOf("Tokyo JP 02"))
        assertEquals("SG", regionCodeOf("狮城高速"))
        assertEquals("US", regionCodeOf("洛杉矶 GIA"))
        assertEquals("AUTO", regionCodeOf("♻️ 自动选择"))
    }
}

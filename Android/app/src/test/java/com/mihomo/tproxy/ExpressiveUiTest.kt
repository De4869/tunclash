package com.mihomo.tproxy

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WifiProtectedSetup
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.mihomo.tproxy.model.CoreUiState
import com.mihomo.tproxy.model.TrafficSample
import com.mihomo.tproxy.model.TrafficUiState
import com.mihomo.tproxy.ui.DelayBadge
import com.mihomo.tproxy.ui.ExpressiveModeBar
import com.mihomo.tproxy.ui.ExpressivePowerButton
import com.mihomo.tproxy.ui.RegionAvatar
import com.mihomo.tproxy.ui.StatusPill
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
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpressiveUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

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
                        onResetTotals = {},
                        connectionsCount = 18,
                        memoryBytes = 25_165_824L,
                        onOpenConnections = {}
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

        rule.onNodeWithText("活跃连接 18").assertIsDisplayed()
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
        assertEquals("US", regionCodeOf("🇺🇸美·盐湖城|专线-DS1"))
        assertEquals("AUTO", regionCodeOf("♻️ 自动选择"))
    }

    @Test
    fun renderHomePreviewSnapshotsWhenEnabled() {
        val outDir = System.getenv("TUNCLASH_DUMP_PREVIEWS")?.takeIf { it.isNotBlank() } ?: return
        File(outDir).mkdirs()
        renderHomePreview(dark = true, outFile = File(outDir, "home_expressive_dark.png"))
    }

    @Test
    fun renderLightHomePreviewSnapshotWhenEnabled() {
        val outDir = System.getenv("TUNCLASH_DUMP_PREVIEWS")?.takeIf { it.isNotBlank() } ?: return
        File(outDir).mkdirs()
        renderHomePreview(dark = false, outFile = File(outDir, "home_expressive_light.png"))
    }

    private fun renderHomePreview(dark: Boolean, outFile: File) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            TunClashTheme(darkTheme = dark, dynamicColor = false) {
                HomePreviewCanvas(showFloatingBanner = !dark)
            }
        }
        rule.mainClock.advanceTimeBy(1200)
        rule.runOnUiThread {
            val view: View = rule.activity.window.decorView.rootView
            val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            view.draw(canvas)
            FileOutputStream(outFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Composable
    private fun HomePreviewCanvas(showFloatingBanner: Boolean = false) {
        val cs = MaterialTheme.colorScheme
        Surface(Modifier.fillMaxSize(), color = cs.surface) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp)
                    ) {
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("TunClash", style = MaterialTheme.typography.headlineMedium, color = cs.onSurface, modifier = Modifier.weight(1f))
                            StatusPill(CoreUiState(ready = true, rootOk = true, coreRunning = true, mode = "rule"))
                            Spacer(Modifier.width(8.dp))
                            FilledTonalIconButton(onClick = {}, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Rounded.Terminal, null, modifier = Modifier.size(19.dp))
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(30.dp), color = cs.surfaceContainerLow) {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                ExpressivePowerButton(connected = true, paused = false, busy = false, diameter = 124.dp, onClick = {})
                                Spacer(Modifier.height(10.dp))
                                Text("智能分流接管中", style = MaterialTheme.typography.titleLarge, color = cs.onSurface)
                                Spacer(Modifier.height(2.dp))
                                Text("运行时长 01:24:08 · mihomo v1.19.34", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                Spacer(Modifier.height(12.dp))
                                ExpressiveModeBar(selectedMode = "rule", paused = false, onSelect = {})
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = cs.surfaceContainer) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                                RegionAvatar(name = "JP 日本·软银 01", selected = true)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("当前节点", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                                    Text("日本·双栈|软银3", style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                                    Text("雪山 Link · 87 个节点", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                }
                                DelayBadge(46)
                                Spacer(Modifier.width(4.dp))
                                Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        val curve = listOf(120, 260, 410, 380, 620, 940, 810, 1240, 1680, 1420, 1950, 2340, 2100, 1760, 2480, 2920, 2650, 2180, 2540, 3120)
                        TrafficSparklineCard(
                            traffic = TrafficUiState(
                                upSpeed = 186 * 1024L,
                                downSpeed = 3120 * 1024L,
                                upTotal = 842L * 1024 * 1024,
                                downTotal = 6L * 1024 * 1024 * 1024,
                                history = curve.mapIndexed { idx, d -> TrafficSample(up = (d / 6L + idx * 8) * 1024L, down = d * 1024L) }
                            ),
                            coreRunning = true,
                            onResetTotals = {},
                            connectionsCount = 18,
                            memoryBytes = 25_165_824L,
                            onOpenConnections = {}
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {}, modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(18.dp)) {
                                Icon(Icons.Rounded.Speed, null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("一键测速")
                            }
                            FilledTonalButton(onClick = {}, modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(18.dp)) {
                                Icon(Icons.Rounded.Public, null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("平台检测")
                            }
                            FilledTonalIconButton(onClick = {}, modifier = Modifier.size(44.dp)) {
                                Icon(Icons.Rounded.ExpandMore, null)
                            }
                        }
                    }

                    // Show floating non-shifting handoff pill aligned cleanly over top header
                    if (showFloatingBanner) Surface(
                        shape = CircleShape,
                        color = cs.inverseSurface,
                        contentColor = cs.inverseOnSurface,
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(top = 10.dp, start = 20.dp, end = 20.dp)
                            .height(40.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Rounded.WifiProtectedSetup, null, tint = cs.inversePrimary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("已切换至蜂窝网络 · 1.2s 重连", style = MaterialTheme.typography.labelMedium, color = cs.inverseOnSurface)
                        }
                    }
                }
                ExpressiveNavBar(tab = 0, onSelect = {})
            }
        }
    }
}

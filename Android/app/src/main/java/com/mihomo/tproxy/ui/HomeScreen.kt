package com.mihomo.tproxy.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WifiProtectedSetup
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mihomo.tproxy.core.ConfigComposer
import com.mihomo.tproxy.model.CoreUiState
import com.mihomo.tproxy.vm.HomeViewModel
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun HomeScreen(
    vm: HomeViewModel,
    onOpenNodes: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenTest: () -> Unit = {}
) {
    val state by vm.coreState.collectAsStateWithLifecycle()
    val proxies by vm.proxiesState.collectAsStateWithLifecycle()
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val activeId by vm.activeId.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var showMore by remember { mutableStateOf(false) }

    val cs = MaterialTheme.colorScheme
    val status = LocalStatusColors.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(12.dp))

        // Top editorial header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "TunClash",
                style = MaterialTheme.typography.headlineMedium,
                color = cs.onSurface,
                modifier = Modifier.weight(1f)
            )
            StatusPill(state)
            Spacer(Modifier.width(8.dp))
            FilledTonalIconButton(onClick = onOpenSettings) {
                Icon(Icons.Rounded.Settings, contentDescription = "打开设置", modifier = Modifier.size(20.dp))
            }
        }

        // Root authorization prompt
        AnimatedVisibility(
            visible = !state.rootOk && state.ready,
            enter = expandVertically(ExpressiveMotion.defaultSpatial()) + fadeIn(),
            exit = shrinkVertically(ExpressiveMotion.defaultSpatial()) + fadeOut()
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                shape = RoundedCornerShape(24.dp),
                color = cs.errorContainer
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "需要 Root 权限",
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onErrorContainer
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "通过 KernelSU / Magisk 运行 mihomo 内核，不占用系统 VPN",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onErrorContainer.copy(alpha = 0.85f)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Button(
                        onClick = { vm.retryRoot() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = cs.error,
                            contentColor = cs.onError
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Text("重新授权", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        // Network handoff subtle status pill
        AnimatedVisibility(
            visible = state.lastNetworkEvent.isNotBlank() && state.coreRunning,
            enter = expandVertically(ExpressiveMotion.fastSpatial()) + fadeIn(),
            exit = shrinkVertically(ExpressiveMotion.fastSpatial()) + fadeOut()
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                shape = CircleShape,
                color = cs.secondaryContainer.copy(alpha = 0.72f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.WifiProtectedSetup,
                        contentDescription = null,
                        tint = cs.onSecondaryContainer,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = state.lastNetworkEvent,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // Hero Connection Surface: morphing shape button + status + integrated mode bar
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(32.dp),
            color = cs.surfaceContainerLow
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ExpressivePowerButton(
                    connected = state.connected,
                    paused = state.paused,
                    busy = state.busy || state.installing != null,
                    diameter = 152.dp,
                    onClick = { vm.toggleProxy() }
                )

                Spacer(Modifier.height(16.dp))
                HomeStatusReadout(state)
                Spacer(Modifier.height(18.dp))

                ExpressiveModeBar(
                    selectedMode = state.mode,
                    paused = state.paused,
                    onSelect = { vm.setMode(it) }
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // Active Node Expressive Card
        val group = proxies.groups.firstOrNull { it.name == ConfigComposer.TARGET }
            ?: proxies.groups.firstOrNull { it.type == "Selector" && it.name != "GLOBAL" }
            ?: proxies.groups.firstOrNull()
        var current = group?.now ?: ""
        var guard = 0
        while (guard < 3) {
            val nested = proxies.groups.firstOrNull { it.name == current }
            if (nested == null || nested.now.isBlank() || nested.now == current) break
            current = nested.now
            guard++
        }
        val curNode = proxies.nodes.firstOrNull { it.name == current }
        val profileName = profiles.firstOrNull { it.id == activeId }?.name ?: "未选择配置"

        val nodeInteraction = remember { MutableInteractionSource() }
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .expressivePressScale(nodeInteraction, pressedScale = 0.98f),
            shape = RoundedCornerShape(24.dp),
            color = cs.surfaceContainer
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = nodeInteraction,
                        indication = ripple(),
                        onClick = onOpenNodes
                    )
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RegionAvatar(name = current.ifBlank { "NET" }, selected = state.connected)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "当前节点",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = current.ifBlank { "未选择节点" },
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${prettyName(profileName)} · ${proxies.nodes.size} 个节点",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (curNode != null) {
                    DelayBadge(curNode.delay)
                    Spacer(Modifier.width(4.dp))
                }
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = "切换节点",
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // Independent traffic collector so per-second ticks only recompose this card
        HomeTrafficSection(vm = vm, coreRunning = state.coreRunning)

        Spacer(Modifier.height(12.dp))

        // Quick Actions Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { vm.speedTestAll() },
                enabled = state.coreRunning && !state.busy,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
                shape = RoundedCornerShape(20.dp),
                contentPadding = PaddingValues(horizontal = 12.dp)
            ) {
                if (state.busy) {
                    ExpressiveLoadingIndicator(
                        modifier = Modifier.size(18.dp),
                        color = cs.onPrimary
                    )
                } else {
                    Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text("一键测速", style = MaterialTheme.typography.labelLarge)
            }

            FilledTonalButton(
                onClick = onOpenTest,
                enabled = state.coreRunning,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
                shape = RoundedCornerShape(20.dp),
                contentPadding = PaddingValues(horizontal = 12.dp)
            ) {
                Icon(Icons.Rounded.Public, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("平台检测", style = MaterialTheme.typography.labelLarge)
            }

            FilledTonalIconButton(
                onClick = { showMore = !showMore },
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    if (showMore) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = "更多操作"
                )
            }
        }

        AnimatedVisibility(
            visible = showMore,
            enter = expandVertically(ExpressiveMotion.defaultSpatial()) + fadeIn(),
            exit = shrinkVertically(ExpressiveMotion.defaultSpatial()) + fadeOut()
        ) {
            Column {
                Spacer(Modifier.height(10.dp))
                ExpressiveListGroup {
                    ExpressiveListItem(
                        title = "热重载配置",
                        subtitle = "重新生成并热加载 mihomo 配置",
                        leadingIcon = Icons.Rounded.Refresh,
                        position = ExpressiveItemPosition.FIRST,
                        enabled = state.rootOk,
                        onClick = { vm.applySettings(settings) }
                    )
                    ExpressiveListItem(
                        title = "内核日志",
                        subtitle = "查看实时连接与规则匹配流",
                        leadingIcon = Icons.Rounded.Terminal,
                        position = ExpressiveItemPosition.MIDDLE,
                        onClick = onOpenLogs
                    )
                    ExpressiveListItem(
                        title = "停止内核",
                        subtitle = "彻底停止 mihomo 进程并清理路由",
                        leadingIcon = Icons.Rounded.PowerSettingsNew,
                        position = ExpressiveItemPosition.LAST,
                        enabled = state.coreRunning,
                        danger = true,
                        onClick = { vm.stopCore() }
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun HomeTrafficSection(vm: HomeViewModel, coreRunning: Boolean) {
    val traffic by vm.trafficState.collectAsStateWithLifecycle()
    TrafficSparklineCard(
        traffic = traffic,
        coreRunning = coreRunning,
        onResetTotals = { vm.resetTrafficTotals() }
    )
}

@Composable
private fun HomeStatusReadout(state: CoreUiState) {
    val cs = MaterialTheme.colorScheme
    var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.startedAt, state.coreRunning) {
        if (!state.coreRunning) return@LaunchedEffect
        while (true) {
            tick = System.currentTimeMillis()
            delay(1000)
        }
    }
    val title = when {
        !state.rootOk -> "等待 Root 授权"
        state.installing != null -> state.installing
        !state.coreRunning -> "内核未启动"
        state.paused -> "代理已暂停"
        state.mode == "direct" -> "全局直连运行中"
        state.mode == "global" -> "全局代理运行中"
        else -> "智能分流接管中"
    }
    val uptime = if (state.startedAt > 0L && state.coreRunning) {
        val secs = ((tick - state.startedAt) / 1000L).coerceAtLeast(0L)
        String.format(Locale.US, "%02d:%02d:%02d", secs / 3600, (secs % 3600) / 60, secs % 60)
    } else {
        "--:--:--"
    }
    val subtitle = when {
        !state.coreRunning -> "点击上方开关启动透明代理内核"
        state.paused -> "内核运行中 · 当前流量直连"
        else -> "运行时长 $uptime · mihomo ${state.version.ifBlank { "ready" }}"
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = cs.onSurface)
        Spacer(Modifier.height(4.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = cs.onSurfaceVariant
        )
    }
}

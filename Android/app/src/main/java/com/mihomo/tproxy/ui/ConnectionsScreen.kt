package com.mihomo.tproxy.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Rule
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mihomo.tproxy.model.ActiveConnection
import com.mihomo.tproxy.vm.ConnectionsViewModel
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun ConnectionsScreen(
    vm: ConnectionsViewModel,
    onBack: () -> Unit,
    onOpenRules: (() -> Unit)? = null
) {
    val state by vm.connectionsState.collectAsStateWithLifecycle()
    val core by vm.coreState.collectAsStateWithLifecycle()
    val filters by vm.filterState.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    var paused by remember { mutableStateOf(false) }
    var confirmCloseAll by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val view = LocalView.current

    LaunchedEffect(paused, core.coreRunning) {
        if (!core.coreRunning) return@LaunchedEffect
        vm.refresh()
        while (!paused && core.coreRunning) {
            delay(1500L)
            vm.refresh()
        }
    }

    val apps = remember(state.connections) {
        state.connections.map { it.appLabel to it.packageName }
            .filter { it.first != "未知应用" }.distinctBy { it.second.ifBlank { it.first } }
            .sortedBy { it.first.lowercase() }
    }
    val filtered = remember(state.connections, query, filter, filters.packageName) {
        state.connections.asSequence().filter { conn ->
            when (filter) {
                "proxy" -> !conn.isDirect
                "direct" -> conn.isDirect
                else -> true
            }
        }.filter { conn ->
            filters.packageName.isBlank() || conn.packageName == filters.packageName ||
                conn.appLabel == filters.packageName ||
                conn.process.substringBefore(':') == filters.packageName
        }.filter { conn ->
            if (query.isBlank()) true
            else conn.displayHost.contains(query, true) || conn.destinationIp.contains(query, true) ||
                conn.rule.contains(query, true) || conn.rulePayload.contains(query, true) ||
                conn.appName.contains(query, true) || conn.process.contains(query, true) ||
                conn.packageName.contains(query, true) ||
                conn.uid?.toString() == query || conn.chains.any { it.contains(query, true) }
        }.toList()
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回")
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("活跃连接", style = MaterialTheme.typography.titleLarge, color = cs.onSurface)
                val memStr = if (state.memoryBytes > 0L) " · 内存 ${fmtBytes(state.memoryBytes)}" else ""
                Text("${state.totalCount} 个连接 · TCP ${state.tcpCount} · UDP ${state.udpCount}$memStr",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (onOpenRules != null) {
                FilledTonalIconButton(onClick = onOpenRules) {
                    Icon(Icons.AutoMirrored.Rounded.Rule, "规则中心", Modifier.size(19.dp))
                }
                Spacer(Modifier.width(6.dp))
            }
            FilledTonalIconButton(onClick = { paused = !paused }) {
                Icon(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                    if (paused) "恢复刷新" else "暂停刷新", Modifier.size(19.dp))
            }
            Spacer(Modifier.width(6.dp))
            FilledTonalIconButton(onClick = { confirmCloseAll = true }, enabled = state.totalCount > 0) {
                Icon(Icons.Rounded.DeleteSweep, "断开全部连接", Modifier.size(19.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        TextField(
            value = query, onValueChange = { query = it },
            placeholder = { Text("搜索应用、域名、IP、UID 或规则", style = MaterialTheme.typography.bodyMedium) },
            leadingIcon = { Icon(Icons.Rounded.Search, null, Modifier.size(20.dp)) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                    Icon(Icons.Rounded.Close, "清除", Modifier.size(18.dp))
                }
            },
            singleLine = true, shape = CircleShape,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = cs.surfaceContainerHigh, unfocusedContainerColor = cs.surfaceContainerHigh,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent
            ), modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = filter == "all", onClick = { filter = "all" },
                label = { Text("全部 (${state.totalCount})") }, shape = CircleShape)
            FilterChip(selected = filter == "proxy", onClick = { filter = "proxy" },
                label = { Text("代理") }, shape = CircleShape)
            FilterChip(selected = filter == "direct", onClick = { filter = "direct" },
                label = { Text("直连") }, shape = CircleShape)
            if (paused) TonalBadge("已暂停刷新", LocalStatusColors.current.warnContainer,
                LocalStatusColors.current.onWarnContainer)
        }
        if (apps.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                FilterChip(selected = filters.packageName.isBlank(), onClick = { vm.filterByPackage("") },
                    label = { Text("全部应用") }, leadingIcon = { Icon(Icons.Rounded.Apps, null, Modifier.size(16.dp)) })
                apps.forEach { (label, pkg) ->
                    val key = pkg.ifBlank { label }
                    FilterChip(selected = filters.packageName == key, onClick = {
                        vm.filterByPackage(if (filters.packageName == key) "" else key)
                    }, label = { Text(label, maxLines = 1) })
                }
            }
        }
        if (filters.packageName.isNotBlank()) {
            val activeLabel = apps.firstOrNull { (label, pkg) -> pkg.ifBlank { label } == filters.packageName }?.first
                ?: filters.packageName
            Text("正在筛选：$activeLabel · ${filtered.size} 条", style = MaterialTheme.typography.labelSmall,
                color = cs.primary, modifier = Modifier.padding(vertical = 5.dp))
        } else Spacer(Modifier.height(6.dp))

        if (filtered.isEmpty()) {
            EmptyStateCard(Icons.Rounded.Hub, if (core.coreRunning) "暂无匹配的活跃连接" else "内核未运行",
                if (core.coreRunning) "可清除应用筛选或修改搜索词" else "请先回到首页开启代理")
        } else {
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 28.dp)) {
                items(filtered, key = { it.id.ifBlank { "${it.displayHost}:${it.destinationPort}:${it.startTime}" } }) { conn ->
                    ConnectionRow(conn, expanded = filters.expandedId == conn.id,
                        busy = filters.actionInFlight,
                        onToggle = { vm.toggleExpanded(conn.id) },
                        onClose = {
                            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            vm.close(conn.id)
                        }, onProxyApp = { vm.routeAppThroughProxy(conn) },
                        onProxyDomain = { vm.addDomainSuffix(conn) })
                }
            }
        }
    }
    if (confirmCloseAll) AlertDialog(
        onDismissRequest = { confirmCloseAll = false }, title = { Text("断开全部连接？") },
        text = { Text("将关闭当前全部 ${state.totalCount} 条活跃连接，各应用会自动重连到最新节点与路由。") },
        confirmButton = { Button(onClick = { confirmCloseAll = false; vm.closeAll() },
            colors = ButtonDefaults.buttonColors(containerColor = cs.error, contentColor = cs.onError)) { Text("断开全部") } },
        dismissButton = { TextButton(onClick = { confirmCloseAll = false }) { Text("取消") } }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConnectionRow(
    conn: ActiveConnection, expanded: Boolean, busy: Boolean,
    onToggle: () -> Unit, onClose: () -> Unit, onProxyApp: () -> Unit, onProxyDomain: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val ruleDesc = buildString {
        if (conn.rule.isNotBlank()) {
            append(conn.rule)
            if (conn.rulePayload.isNotBlank()) append('(').append(conn.rulePayload).append(')')
        }
        if (conn.outboundNode.isNotBlank()) {
            if (isNotEmpty()) append(" → ")
            append(conn.outboundNode)
        }
    }.ifBlank { "—" }
    val appDetails = buildList {
        add(conn.appLabel)
        if (conn.packageName.isNotBlank() && conn.packageName != conn.appLabel) add(conn.packageName)
        if (conn.process.isNotBlank() && conn.process != conn.packageName && conn.process != conn.appLabel) {
            add(conn.process)
        }
        conn.uid?.takeIf { it > 0 }?.let { add("UID $it") }
    }.joinToString(" · ")

    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = cs.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().combinedClickable(onClick = onToggle, onLongClick = onToggle)
            .padding(start = 14.dp, top = 11.dp, bottom = 11.dp, end = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.clip(RoundedCornerShape(6.dp))
                            .background(if (conn.isDirect) cs.surfaceContainerHighest else cs.primaryContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp)) {
                            Text(conn.network.uppercase(Locale.US),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (conn.isDirect) cs.onSurfaceVariant else cs.onPrimaryContainer)
                        }
                        Spacer(Modifier.width(7.dp))
                        Text(conn.appLabel, style = MaterialTheme.typography.labelMedium, color = cs.primary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(buildString {
                        append(conn.displayHost)
                        if (conn.destinationPort.isNotBlank()) append(':').append(conn.destinationPort)
                    }, style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(3.dp))
                    Text(ruleDesc, style = MaterialTheme.typography.bodySmall,
                        color = if (conn.isDirect) cs.onSurfaceVariant else status.ok,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(3.dp))
                    Text("↓ ${fmtBytes(conn.download)}   ↑ ${fmtBytes(conn.upload)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = cs.onSurfaceVariant)
                }
                Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, "展开连接详情",
                    Modifier.size(20.dp), tint = cs.onSurfaceVariant)
                if (conn.id.isNotBlank()) IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.Close, "断开此连接", Modifier.size(17.dp), tint = cs.onSurfaceVariant)
                }
            }
            if (expanded) {
                Spacer(Modifier.height(8.dp))
                Text(appDetails, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(end = 8.dp))
                if (conn.destinationIp.isNotBlank()) Text("目标 IP：${conn.destinationIp}",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                Text("点击或长按卡片展开；规则操作针对该应用或目标域名。",
                    style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = onProxyApp, enabled = !busy && conn.proxyPackage != null,
                        modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Icon(Icons.Rounded.VpnKey, null, Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp)); Text("应用走代理", maxLines = 1)
                    }
                    FilledTonalButton(onClick = onProxyDomain, enabled = !busy && conn.host.isNotBlank(),
                        modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Icon(Icons.Rounded.Add, null, Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp)); Text("域名加规则", maxLines = 1)
                    }
                }
            }
        }
    }
}

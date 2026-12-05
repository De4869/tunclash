package com.mihomo.tproxy.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
fun ConnectionsScreen(vm: ConnectionsViewModel, onBack: () -> Unit) {
    val state by vm.connectionsState.collectAsStateWithLifecycle()
    val core by vm.coreState.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") } // all | proxy | direct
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

    val filtered = remember(state.connections, query, filter) {
        state.connections.asSequence()
            .filter { conn ->
                when (filter) {
                    "proxy" -> !conn.isDirect
                    "direct" -> conn.isDirect
                    else -> true
                }
            }
            .filter { conn ->
                if (query.isBlank()) true
                else conn.displayHost.contains(query, ignoreCase = true) ||
                    conn.destinationIp.contains(query, ignoreCase = true) ||
                    conn.rule.contains(query, ignoreCase = true) ||
                    conn.rulePayload.contains(query, ignoreCase = true) ||
                    conn.chains.any { it.contains(query, ignoreCase = true) }
            }
            .toList()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("活跃连接", style = MaterialTheme.typography.titleLarge, color = cs.onSurface)
                val memStr = if (state.memoryBytes > 0L) " · 内存 ${fmtBytes(state.memoryBytes)}" else ""
                Text(
                    text = "${state.totalCount} 个连接 · TCP ${state.tcpCount} · UDP ${state.udpCount}$memStr",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FilledTonalIconButton(onClick = { paused = !paused }) {
                Icon(
                    if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                    contentDescription = if (paused) "恢复刷新" else "暂停刷新",
                    modifier = Modifier.size(19.dp)
                )
            }
            Spacer(Modifier.width(6.dp))
            FilledTonalIconButton(
                onClick = { confirmCloseAll = true },
                enabled = state.totalCount > 0
            ) {
                Icon(
                    Icons.Rounded.DeleteSweep,
                    contentDescription = "断开全部连接",
                    modifier = Modifier.size(19.dp)
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        TextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("搜索域名、IP、规则或出口节点", style = MaterialTheme.typography.bodyMedium) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Rounded.Close, contentDescription = "清除", modifier = Modifier.size(18.dp))
                    }
                }
            },
            singleLine = true,
            shape = CircleShape,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = cs.surfaceContainerHigh,
                unfocusedContainerColor = cs.surfaceContainerHigh,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent
            ),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = filter == "all",
                onClick = { filter = "all" },
                label = { Text("全部 (${state.totalCount})") },
                shape = CircleShape
            )
            FilterChip(
                selected = filter == "proxy",
                onClick = { filter = "proxy" },
                label = { Text("代理") },
                shape = CircleShape
            )
            FilterChip(
                selected = filter == "direct",
                onClick = { filter = "direct" },
                label = { Text("直连") },
                shape = CircleShape
            )
            if (paused) {
                Spacer(Modifier.weight(1f))
                TonalBadge(
                    text = "已暂停刷新",
                    containerColor = LocalStatusColors.current.warnContainer,
                    contentColor = LocalStatusColors.current.onWarnContainer
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        if (filtered.isEmpty()) {
            EmptyStateCard(
                icon = Icons.Rounded.Hub,
                title = if (core.coreRunning) "暂无匹配的活跃连接" else "内核未运行",
                subtitle = if (core.coreRunning) "网络请求经过透明代理时将实时显示在此" else "请先回到首页开启代理"
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 28.dp)
            ) {
                items(filtered, key = { it.id.ifBlank { "${it.displayHost}:${it.destinationPort}:${it.startTime}" } }) { conn ->
                    ConnectionRow(
                        conn = conn,
                        onClose = {
                            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            vm.close(conn.id)
                        }
                    )
                }
            }
        }
    }

    if (confirmCloseAll) {
        AlertDialog(
            onDismissRequest = { confirmCloseAll = false },
            title = { Text("断开全部连接？") },
            text = {
                Text(
                    "将关闭当前全部 ${state.totalCount} 条活跃连接，各应用会自动重连到最新节点与路由。",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmCloseAll = false
                        vm.closeAll()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.error,
                        contentColor = cs.onError
                    )
                ) { Text("断开全部") }
            },
            dismissButton = {
                TextButton(onClick = { confirmCloseAll = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun ConnectionRow(conn: ActiveConnection, onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val ruleDesc = buildString {
        if (conn.rule.isNotBlank()) {
            append(conn.rule)
            if (conn.rulePayload.isNotBlank()) {
                append('(').append(conn.rulePayload).append(')')
            }
        }
        val out = conn.outboundNode
        if (out.isNotBlank()) {
            if (isNotEmpty()) append(" → ")
            append(out)
        }
    }.ifBlank { "—" }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = cs.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 11.dp, bottom = 11.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (conn.isDirect) cs.surfaceContainerHighest else cs.primaryContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = conn.network.uppercase(Locale.US),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (conn.isDirect) cs.onSurfaceVariant else cs.onPrimaryContainer
                        )
                    }
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = buildString {
                            append(conn.displayHost)
                            if (conn.destinationPort.isNotBlank()) append(':').append(conn.destinationPort)
                        },
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = ruleDesc,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (conn.isDirect) cs.onSurfaceVariant else status.ok,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "↓ ${fmtBytes(conn.download)}   ↑ ${fmtBytes(conn.upload)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = cs.onSurfaceVariant
                )
            }
            if (conn.id.isNotBlank()) {
                IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "断开此连接",
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}

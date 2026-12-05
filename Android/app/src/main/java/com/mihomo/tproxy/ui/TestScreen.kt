package com.mihomo.tproxy.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mihomo.tproxy.model.OutboundIpState
import com.mihomo.tproxy.model.PlatformResult
import com.mihomo.tproxy.model.maskIpAddress
import com.mihomo.tproxy.vm.TestViewModel

@Composable
fun TestScreen(vm: TestViewModel, onBack: () -> Unit) {
    val results by vm.platformsState.collectAsStateWithLifecycle()
    val ipState by vm.outboundIpState.collectAsStateWithLifecycle()
    val state by vm.coreState.collectAsStateWithLifecycle()
    var maskIp by remember { mutableStateOf(false) }
    val okCount = results.count { it.state == "ok" }
    val ready = results.count { it.state == "ok" || it.state == "fail" }
    val testing = results.any { it.state == "testing" }
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val view = LocalView.current

    LaunchedEffect(state.coreRunning) {
        if (state.coreRunning && ipState.ip.isBlank() && !ipState.loading) {
            vm.checkOutboundIp()
        }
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
                Text("平台检测", style = MaterialTheme.typography.titleLarge, color = cs.onSurface)
                Text("当前出口 IP 与常用服务连通性", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }

        Spacer(Modifier.height(12.dp))

        // Outbound IP & geo/ISP card with Bettbox-inspired privacy masking
        OutboundIpCard(
            ipState = ipState,
            coreRunning = state.coreRunning,
            masked = maskIp,
            onToggleMask = { maskIp = !maskIp },
            onRefresh = {
                view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                vm.checkOutboundIp()
            },
            onCopyIp = { ip ->
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("Outbound IP", ip))
                view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                vm.emitMessage("已复制出口 IP：$ip")
            }
        )

        Spacer(Modifier.height(10.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = cs.primaryContainer
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = when {
                            !state.coreRunning -> "代理未运行"
                            testing -> "正在并行探测…"
                            ready == 0 -> "平台连通性探测"
                            else -> "$okCount / $ready 个平台可用"
                        },
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        color = cs.onPrimaryContainer
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (state.coreRunning) "经当前代理并行探测 10 个常用服务" else "请先回到首页开启代理",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onPrimaryContainer.copy(alpha = 0.8f)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Button(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        vm.testPlatforms()
                        vm.checkOutboundIp()
                    },
                    enabled = state.coreRunning && !testing,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)
                ) {
                    if (testing) {
                        ExpressiveLoadingIndicator(modifier = Modifier.size(16.dp), color = cs.onPrimary)
                    } else {
                        Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(5.dp))
                    Text("开始检测", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        if (results.isEmpty()) {
            EmptyStateCard(
                icon = Icons.Rounded.Public,
                title = "还没有检测结果",
                subtitle = "点击「开始检测」，并行验证 10 个常用平台连通性"
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 32.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(results, key = { it.name }) { r -> PlatformTile(r) }
            }
        }
    }
}

@Composable
private fun OutboundIpCard(
    ipState: OutboundIpState,
    coreRunning: Boolean,
    masked: Boolean,
    onToggleMask: () -> Unit,
    onRefresh: () -> Unit,
    onCopyIp: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val locText = listOf(ipState.country, ipState.city).filter { it.isNotBlank() }.joinToString(" · ")
    val ispText = listOf(ipState.asn, ipState.isp).filter { it.isNotBlank() }.joinToString(" ")

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (ipState.countryCode.isNotBlank()) cs.primary else cs.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                if (ipState.loading) {
                    ExpressiveLoadingIndicator(modifier = Modifier.size(18.dp), color = cs.primary)
                } else {
                    Text(
                        text = ipState.countryCode.ifBlank { "IP" },
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = if (ipState.countryCode.isNotBlank()) cs.onPrimary else cs.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .then(
                        if (ipState.ip.isNotBlank() && !masked) {
                            Modifier.clickable { onCopyIp(ipState.ip) }
                        } else {
                            Modifier
                        }
                    )
            ) {
                Text(
                    text = "当前出口 IP",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant
                )
                Text(
                    text = when {
                        !coreRunning -> "代理未运行"
                        ipState.loading && ipState.ip.isBlank() -> "正在探测出口 IP…"
                        ipState.error.isNotBlank() -> ipState.error
                        ipState.ip.isBlank() -> "点击右侧按钮探测"
                        masked -> maskIpAddress(ipState.ip)
                        else -> ipState.ip
                    },
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (locText.isNotBlank() || ispText.isNotBlank()) {
                    Text(
                        text = listOf(locText, ispText).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (ipState.ip.isNotBlank()) {
                IconButton(onClick = onToggleMask, modifier = Modifier.size(34.dp)) {
                    Icon(
                        if (masked) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                        contentDescription = if (masked) "显示 IP" else "隐藏 IP",
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            IconButton(
                onClick = onRefresh,
                enabled = coreRunning && !ipState.loading,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    Icons.Rounded.Refresh,
                    contentDescription = "刷新出口 IP",
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun PlatformTile(r: PlatformResult) {
    val cs = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val (label, dotColor) = when (r.state) {
        "ok" -> "可用 · ${r.ms} ms" to status.ok
        "fail" -> "不可用 / 超时" to status.danger
        "testing" -> "检测中…" to status.warn
        else -> "未检测" to cs.onSurfaceVariant
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = cs.surfaceContainerLow
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PlatformIconBadge(iconKey = r.iconKey)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = r.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                when (r.state) {
                    "testing" -> ExpressiveLoadingIndicator(modifier = Modifier.size(16.dp), color = status.warn)
                    "ok", "fail" -> Box(
                        Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = dotColor
            )
        }
    }
}

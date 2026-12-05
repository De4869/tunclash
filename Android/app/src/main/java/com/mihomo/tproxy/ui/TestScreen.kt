package com.mihomo.tproxy.ui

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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mihomo.tproxy.model.PlatformResult
import com.mihomo.tproxy.vm.TestViewModel

@Composable
fun TestScreen(vm: TestViewModel, onBack: () -> Unit) {
    val results by vm.platformsState.collectAsStateWithLifecycle()
    val state by vm.coreState.collectAsStateWithLifecycle()
    val okCount = results.count { it.state == "ok" }
    val ready = results.count { it.state == "ok" || it.state == "fail" }
    val testing = results.any { it.state == "testing" }
    val cs = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("平台检测", style = MaterialTheme.typography.titleLarge, color = cs.onSurface)
                Text("经当前代理探测常用服务连通性", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }

        Spacer(Modifier.height(14.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = cs.primaryContainer
        ) {
            Row(
                modifier = Modifier.padding(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = when {
                            !state.coreRunning -> "代理未运行"
                            testing -> "正在并行探测…"
                            ready == 0 -> "准备就绪"
                            else -> "$okCount / $ready 个平台可用"
                        },
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        color = cs.onPrimaryContainer
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = if (state.coreRunning) "通过 127.0.0.1:7890 并行探测 · 6s 超时" else "请先回到首页开启代理",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onPrimaryContainer.copy(alpha = 0.8f)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Button(
                    onClick = { vm.testPlatforms() },
                    enabled = state.coreRunning && !testing,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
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

        Spacer(Modifier.height(14.dp))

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

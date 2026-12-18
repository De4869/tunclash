package com.mihomo.tproxy.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mihomo.tproxy.vm.SettingsViewModel

/**
 * Read-only runtime diagnostics: the facts worth knowing when the proxy "looks running but
 * nothing works" (bound interface, leftover policy rules, foreign TUN devices, log size).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(vm: SettingsViewModel, onBack: () -> Unit) {
    val diag by vm.diagnosticsState.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current

    LaunchedEffect(Unit) {
        if (diag.rows.isEmpty()) vm.refreshDiagnostics()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
            }
            Column(Modifier.weight(1f)) {
                Text("诊断", style = MaterialTheme.typography.headlineSmall, color = cs.onSurface)
                Text(
                    "内核 / 网卡 / 规则 / 日志",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
            }
            IconButton(onClick = { vm.refreshDiagnostics() }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
            }
            IconButton(onClick = {
                vm.exportDiagnostics { report ->
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("TunClash 诊断", report))
                    vm.emitMessage("诊断报告已复制")
                }
            }) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = "复制报告")
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            if (diag.rows.isEmpty()) {
                Text(
                    text = if (diag.loading) "正在采集…" else "还没有数据，点右上角刷新",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
            }
            diag.rows.forEach { (label, value) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.width(140.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = value.ifBlank { "-" },
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = cs.surfaceContainerLow
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        "排查提示",
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "· 「内核出站路由」正常为「标记跟随系统默认路由（零延迟）」，极少数旧系统会自动回退显式绑定网卡\n" +
                            "· 「TUN 协议栈」推荐使用 Mixed（兼顾 TCP 速度与 UDP 稳定性）或 gVisor（兼容性最强）\n" +
                            "· 「热点 / USB 共享」会在开启热点或 USB 共享后约 1 秒内自动识别活动网卡并应用所选策略\n" +
                            "· 「策略规则数 / 路由数」在内核已停止时仍不为 0 说明有残留，重启内核或运行 ctl.sh cleanup\n" +
                            "· 与 ADBlocker 共存时，建议在 ADBlocker 中设为「仅自选应用」或排除微信、抖音与 TunClash，避免证书校验拦截导致图片加载失败\n" +
                            "· 点右上角复制可把这份报告（不含订阅与节点凭据）发给开发者",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { vm.refreshDiagnostics() }) {
                            Text(if (diag.loading) "采集中…" else "重新采集")
                        }
                        TextButton(onClick = {
                            vm.exportDiagnostics { report ->
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("TunClash 诊断", report))
                                vm.emitMessage("诊断报告已复制")
                            }
                        }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("复制")
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

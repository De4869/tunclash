package com.mihomo.tproxy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.mihomo.tproxy.model.ProxySettings
import com.mihomo.tproxy.vm.SettingsViewModel
import com.mihomo.tproxy.vm.SubsViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AddProfileDialog(vm: SubsViewModel, onDismiss: () -> Unit, initialText: String = "") {
    var text by remember(initialText) { mutableStateOf(initialText) }
    var loading by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme

    AlertDialog(
        onDismissRequest = { if (!loading) onDismiss() },
        title = { Text("添加订阅 / 节点") },
        text = {
            Column {
                Text(
                    "支持 Clash 订阅链接、vmess / vless / trojan / ss / hysteria2 分享链接（可多行粘贴）",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("https://... 或粘贴节点链接") },
                    minLines = 4,
                    maxLines = 8,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                if (loading) {
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ExpressiveLoadingIndicator(modifier = Modifier.size(18.dp), color = cs.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("正在下载并解析…", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !loading && text.isNotBlank(),
                onClick = {
                    loading = true
                    vm.addProfile(text) { ok, _ ->
                        loading = false
                        if (ok) onDismiss()
                    }
                }
            ) { Text(if (loading) "处理中" else "添加") }
        },
        dismissButton = {
            TextButton(enabled = !loading, onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
fun ChoiceDialog(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                options.forEach { (value, label) ->
                    val isSel = value == selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (isSel) cs.primaryContainer else cs.surfaceContainerLow)
                            .clickable { onSelect(value); onDismiss() }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isSel) cs.onPrimaryContainer else cs.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        if (isSel) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = null,
                                tint = cs.onPrimaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

private data class AdRulePreset(
    val label: String,
    val url: String,
    val behavior: String,
    val format: String
)

@Composable
fun AdSourcesDialog(settings: ProxySettings, vm: SettingsViewModel, onDismiss: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var presetName by remember { mutableStateOf("") }
    var behavior by remember { mutableStateOf("domain") }
    var format by remember { mutableStateOf("yaml") }
    val cs = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val uriHandler = LocalUriHandler.current

    val presets = listOf(
        AdRulePreset(
            "AWAvenue · 秋风广告规则",
            "https://gh-proxy.com/https://raw.githubusercontent.com/TG-Twilight/AWAvenue-Ads-Rule/main/Filters/AWAvenue-Ads-Rule-Clash.yaml",
            "domain",
            "yaml"
        ),
        AdRulePreset(
            "anti-AD · 去广告",
            "https://anti-ad.net/clash.yaml",
            "domain",
            "yaml"
        ),
        AdRulePreset(
            "ACL4SSR · BanAD",
            "https://gh-proxy.com/https://raw.githubusercontent.com/ACL4SSR/ACL4SSR/master/Clash/BanAD.list",
            "classical",
            "text"
        ),
        AdRulePreset(
            "ACL4SSR · 程序广告",
            "https://gh-proxy.com/https://raw.githubusercontent.com/ACL4SSR/ACL4SSR/master/Clash/BanProgramAD.list",
            "classical",
            "text"
        )
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("在线广告规则") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "mihomo 会定期拉取规则并 REJECT 命中域名；如需更深度的应用内去广告可配合 ADBlocker 模块共存",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { preset ->
                        AssistChip(
                            onClick = {
                                url = preset.url
                                presetName = preset.label
                                behavior = preset.behavior
                                format = preset.format
                            },
                            label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; presetName = "" },
                    placeholder = { Text("规则地址（http/https）") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("classical" to "规则文本", "domain" to "域名列表", "ipcidr" to "IP 段").forEach { (v, label) ->
                        FilterChip(
                            selected = behavior == v,
                            onClick = { behavior = v; format = if (v == "domain" || v == "ipcidr") "yaml" else "text" },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            shape = CircleShape
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { vm.updateAdRules() }) { Text("全部更新") }
                }
                if (settings.adSources.isEmpty()) {
                    Text("还没有添加规则源", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                } else {
                    settings.adSources.forEachIndexed { i, s ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(s.name, style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                                Text(s.url, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1)
                                val updated = if (s.updatedAt <= 0L) "未更新"
                                else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(s.updatedAt))
                                Text(
                                    (if (s.count >= 0) "${s.count} 条" else "规则数未知") + " · $updated",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = { vm.removeAdSource(i) }) {
                                Text("删除", color = status.danger)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = cs.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            runCatching { uriHandler.openUri("https://github.com/lihenggui/ADBlocker") }
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "深度应用去广告推荐 · ADBlocker",
                                style = MaterialTheme.typography.labelLarge,
                                color = cs.primary
                            )
                            Text(
                                "开源 Root 模块（by lihenggui），建议自选应用或排除微信/抖音/TunClash · GitHub",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = url.isNotBlank(),
                onClick = {
                    vm.addAdSource(url, behavior, format, presetName)
                    url = ""
                    presetName = ""
                }
            ) { Text("添加") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

@Composable
fun MergeFilterDialog(current: String, onDismiss: () -> Unit, onApply: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    val cs = MaterialTheme.colorScheme

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("聚合节点过滤") },
        text = {
            Column {
                Text(
                    "整合时排除名称包含以下关键词的节点，多个用逗号分隔",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "流量/套餐" to "剩余流量,套餐,到期,过期,重置",
                        "官网/客服" to "官网,客服,订阅,网址",
                        "试用/倍率" to "试用,0.1,0.2,0.5,倍率",
                        "公告/通知" to "公告,通知,更新时间,群组"
                    ).forEach { (label, words) ->
                        AssistChip(
                            onClick = {
                                val have = text.split(",", "，").map { it.trim() }.filter { it.isNotBlank() }
                                val add = words.split(",").map { it.trim() }
                                    .filter { it.isNotBlank() && !have.contains(it) }
                                text = (have + add).joinToString(",")
                            },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("例如：剩余流量,官网,试用") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onApply(text.trim()) }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

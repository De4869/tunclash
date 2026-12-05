package com.mihomo.tproxy.ui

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mihomo.tproxy.model.Profile
import com.mihomo.tproxy.vm.SubsViewModel

@Composable
fun SubsScreen(vm: SubsViewModel, onAddClick: () -> Unit) {
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val activeId by vm.activeId.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("订阅", style = MaterialTheme.typography.headlineMedium, color = cs.onSurface)
                Text(
                    "订阅链接 · 节点分享 · Clash 配置",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
            }
            FilledTonalIconButton(onClick = { vm.updateAll() }, enabled = !busy) {
                if (busy) {
                    ExpressiveLoadingIndicator(modifier = Modifier.size(18.dp), color = cs.onSecondaryContainer)
                } else {
                    Icon(Icons.Rounded.Refresh, contentDescription = "更新全部订阅", modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.width(8.dp))
            FilledIconButton(onClick = onAddClick) {
                Icon(Icons.Rounded.Add, contentDescription = "添加订阅", modifier = Modifier.size(22.dp))
            }
        }

        Spacer(Modifier.height(14.dp))

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            item {
                MergeBannerCard(profiles = profiles, onMerge = { vm.mergeAll() })
            }
            if (profiles.isEmpty()) {
                item {
                    EmptyStateCard(
                        icon = Icons.Rounded.CloudDownload,
                        title = "还没有订阅",
                        subtitle = "点击右上角 + 导入订阅链接或粘贴节点"
                    )
                }
            }
            items(profiles, key = { it.id }) { p ->
                ProfileCard(p = p, active = p.id == activeId, vm = vm)
            }
        }
    }
}

@Composable
private fun MergeBannerCard(profiles: List<Profile>, onMerge: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val enabled = profiles.count { !it.isMerge } > 0
    val interaction = remember { MutableInteractionSource() }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .expressivePressScale(interaction, 0.98f),
        shape = RoundedCornerShape(28.dp),
        color = cs.secondaryContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = interaction,
                    indication = ripple(),
                    enabled = enabled,
                    onClick = onMerge
                )
                .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(cs.primary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = cs.onPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "整合全部节点",
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSecondaryContainer
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "自动去重 · 按地区分组 · 自动择优",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSecondaryContainer.copy(alpha = 0.8f)
                )
            }
            Spacer(Modifier.width(8.dp))
            TonalBadge(
                text = "整合",
                containerColor = cs.primary,
                contentColor = cs.onPrimary
            )
        }
    }
}

@Composable
private fun ProfileCard(p: Profile, active: Boolean, vm: SubsViewModel) {
    var confirmDelete by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val status = LocalStatusColors.current

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = if (active) cs.primaryContainer.copy(alpha = 0.42f) else cs.surfaceContainerLow
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = prettyName(p.name),
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (active) {
                            Spacer(Modifier.width(8.dp))
                            TonalBadge(
                                text = "使用中",
                                containerColor = status.okContainer,
                                contentColor = status.onOkContainer
                            )
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = buildString {
                            append(kindLabel(p))
                            append(" · ")
                            append(p.nodeCount)
                            append(" 节点")
                            if (p.updatedAt > 0L) {
                                append(" · ")
                                append(fmtDate(p.updatedAt / 1000L))
                            }
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = cs.onSurfaceVariant
                    )
                }

                if (!active) {
                    FilledTonalButton(
                        onClick = { vm.activate(p.id) },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text("启用", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (p.kind == "url") {
                    IconButton(onClick = { vm.updateProfile(p.id) }) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = "更新订阅",
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
                IconButton(onClick = { confirmDelete = true }) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = "删除订阅",
                        tint = status.danger,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            if (p.total > 0L) {
                Spacer(Modifier.height(12.dp))
                val used = p.upload + p.download
                val ratio = (used.toFloat() / p.total.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { ratio },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(CircleShape),
                    color = if (ratio > 0.9f) status.danger else cs.primary,
                    trackColor = cs.surfaceContainerHighest,
                    strokeCap = StrokeCap.Round
                )
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        text = "${fmtBytes(used)} / ${fmtBytes(p.total)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    if (p.expire > 0L) {
                        Text(
                            text = "到期 ${fmtDate(p.expire)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = cs.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除配置") },
            text = { Text("确定删除「${p.name}」吗？") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDelete = false
                        vm.deleteProfile(p.id)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.error,
                        contentColor = cs.onError
                    )
                ) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("取消") }
            }
        )
    }
}

private fun kindLabel(p: Profile): String = when (p.kind) {
    "url" -> "订阅链接"
    "yaml" -> "Clash 配置"
    "links" -> "分享链接"
    "merge" -> "聚合节点"
    else -> p.kind
}

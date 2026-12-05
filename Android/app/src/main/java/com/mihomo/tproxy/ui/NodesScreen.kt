package com.mihomo.tproxy.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mihomo.tproxy.core.ConfigComposer
import com.mihomo.tproxy.model.NodeInfo
import com.mihomo.tproxy.vm.NodesViewModel

@Composable
fun NodesScreen(vm: NodesViewModel) {
    val proxies by vm.proxiesState.collectAsStateWithLifecycle()
    val core by vm.coreState.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refreshProxies() }

    var query by remember { mutableStateOf("") }
    var groupIndex by remember { mutableIntStateOf(0) }
    var sortByDelay by remember { mutableStateOf(false) }
    var onlyAlive by remember { mutableStateOf(false) }

    val groups = proxies.groups
    if (groupIndex >= groups.size) groupIndex = 0
    val group = groups.getOrNull(groupIndex)
    val nodeMap = remember(proxies.nodes) { proxies.nodes.associateBy { it.name } }
    val cs = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("节点", style = MaterialTheme.typography.headlineMedium, color = cs.onSurface)
                Text(
                    "${proxies.nodes.size} 个节点 · ${groups.size} 个策略组",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = cs.onSurfaceVariant
                )
            }
            Button(
                onClick = { vm.speedTestAll() },
                enabled = core.coreRunning && !core.busy,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
            ) {
                if (core.busy) {
                    ExpressiveLoadingIndicator(modifier = Modifier.size(16.dp), color = cs.onPrimary)
                } else {
                    Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text("全部测速", style = MaterialTheme.typography.labelLarge)
            }
        }

        Spacer(Modifier.height(14.dp))

        if (groups.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(groups) { idx, g ->
                    val selected = idx == groupIndex
                    val corner by animateDpAsState(
                        targetValue = if (selected) 24.dp else 14.dp,
                        animationSpec = ExpressiveMotion.fastSpatial(),
                        label = "grpCorner"
                    )
                    val bg by animateColorAsState(
                        targetValue = if (selected) cs.primaryContainer else cs.surfaceContainerHigh,
                        animationSpec = ExpressiveMotion.fastEffects(),
                        label = "grpBg"
                    )
                    val fg by animateColorAsState(
                        targetValue = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                        animationSpec = ExpressiveMotion.fastEffects(),
                        label = "grpFg"
                    )
                    val interaction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .expressivePressScale(interaction, 0.95f)
                            .clip(RoundedCornerShape(corner))
                            .background(bg)
                            .clickable(
                                interactionSource = interaction,
                                indication = ripple(color = fg),
                                onClick = { groupIndex = idx }
                            )
                            .padding(horizontal = 14.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = g.name,
                            style = MaterialTheme.typography.labelLarge,
                            color = fg,
                            maxLines = 1
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        // Pill search bar
        TextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("搜索节点、地区或协议", style = MaterialTheme.typography.bodyMedium) },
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

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = sortByDelay,
                onClick = { sortByDelay = !sortByDelay },
                label = { Text("按延迟排序") },
                shape = CircleShape
            )
            FilterChip(
                selected = onlyAlive,
                onClick = { onlyAlive = !onlyAlive },
                label = { Text("只看可用") },
                shape = CircleShape
            )
        }

        Spacer(Modifier.height(6.dp))

        val names = group?.nodes ?: emptyList()
        val filtered = remember(names, query, onlyAlive, sortByDelay, nodeMap) {
            val base = names.asSequence()
                .filter { !ConfigComposer.isJunkNode(it) }
                .filter { query.isBlank() || it.contains(query, true) || regionCodeOf(it).contains(query, true) }
                .filter { !onlyAlive || (nodeMap[it]?.delay ?: 0) > 0 }
                .toList()
            if (sortByDelay) {
                base.sortedBy { val d = nodeMap[it]?.delay ?: 0; if (d <= 0) Int.MAX_VALUE else d }
            } else {
                base.sortedBy { if (nodeMap.containsKey(it)) 0 else 1 }
            }
        }

        if (group == null) {
            EmptyStateCard(
                icon = Icons.Rounded.Dns,
                title = "还没有节点",
                subtitle = "去「订阅」添加订阅链接或粘贴节点分享链接"
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${group.name} · ${group.type}",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "当前：${group.now.ifBlank { "—" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                items(filtered, key = { "${group.name}:$it" }) { name ->
                    val info = nodeMap[name]
                    val selected = group.now == name
                    ExpressiveNodeRow(
                        name = name,
                        info = info,
                        selected = selected,
                        onClick = { vm.select(group.name, name) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ExpressiveNodeRow(
    name: String,
    info: NodeInfo?,
    selected: Boolean,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val corner by animateDpAsState(
        targetValue = if (selected) 24.dp else 16.dp,
        animationSpec = ExpressiveMotion.fastSpatial(),
        label = "nodeCorner"
    )
    val bg by animateColorAsState(
        targetValue = if (selected) cs.primaryContainer else cs.surfaceContainerLow,
        animationSpec = ExpressiveMotion.fastEffects(),
        label = "nodeBg"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) cs.onPrimaryContainer else cs.onSurface,
        animationSpec = ExpressiveMotion.fastEffects(),
        label = "nodeFg"
    )
    val subFg = if (selected) cs.onPrimaryContainer.copy(alpha = 0.78f) else cs.onSurfaceVariant
    val interaction = remember { MutableInteractionSource() }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .expressivePressScale(interaction, pressedScale = 0.98f),
        shape = RoundedCornerShape(corner),
        color = bg
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = interaction,
                    indication = ripple(color = fg),
                    onClick = onClick
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RegionAvatar(name = name, selected = selected)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleSmall,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = (info?.type ?: "GROUP") + (if (info != null && info.udp) " · UDP" else ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = subFg
                )
            }
            if (info != null) {
                DelayBadge(info.delay)
            }
            if (selected) {
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Rounded.CheckCircle,
                    contentDescription = "当前节点",
                    tint = cs.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

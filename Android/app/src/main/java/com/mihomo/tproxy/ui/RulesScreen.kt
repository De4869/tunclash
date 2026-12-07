package com.mihomo.tproxy.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Rule
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mihomo.tproxy.model.CustomRulePosition
import com.mihomo.tproxy.model.EffectiveRule
import com.mihomo.tproxy.model.RuleOrigin
import com.mihomo.tproxy.vm.RulesViewModel

/** Rule inspection screen. MainActivity only needs to construct RulesViewModel through the factory. */
@Composable
fun RulesScreen(vm: RulesViewModel, onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    var showAddDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.refresh() }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回") }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("规则中心", style = MaterialTheme.typography.titleLarge)
                Text("${state.rules.size} 条最终规则 · ${state.customCount} 条自定义",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            FilledTonalIconButton(onClick = { showAddDialog = true }) {
                Icon(Icons.Rounded.Add, "新增自定义规则", Modifier.size(20.dp))
            }
            Spacer(Modifier.width(6.dp))
            FilledTonalIconButton(onClick = vm::refresh) {
                Icon(Icons.Rounded.Refresh, "刷新最终规则", Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        TextField(state.query, vm::search, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("搜索规则、域名、策略或来源") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (state.query.isNotEmpty()) IconButton(onClick = { vm.search("") }) {
                    Icon(Icons.Rounded.Close, "清除搜索")
                }
            }, singleLine = true, shape = CircleShape,
            colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent, focusedContainerColor = cs.surfaceContainerHigh,
                unfocusedContainerColor = cs.surfaceContainerHigh))
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TonalBadge("内核规则 ${state.rules.count { it.origin == RuleOrigin.SUBSCRIPTION }}")
            TonalBadge("自定义 ${state.rules.count { it.origin == RuleOrigin.CUSTOM }}",
                cs.secondaryContainer, cs.onSecondaryContainer)
            if (state.persistenceAvailable) TonalBadge("已持久化 · 修改时先校验再热重载",
                status.okContainer, status.onOkContainer)
        }
        if (state.validationMessage.isNotBlank()) {
            Surface(Modifier.fillMaxWidth().padding(vertical = 8.dp), shape = RoundedCornerShape(16.dp),
                color = status.warnContainer) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.WarningAmber, null, Modifier.size(20.dp), tint = status.onWarnContainer)
                    Spacer(Modifier.width(8.dp))
                    Text(state.validationMessage, color = status.onWarnContainer,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        } else if (state.rules.isNotEmpty()) {
            Text("规则按内核匹配顺序排列，自定义规则可置顶或置底。",
                style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp))
        }
        if (state.loading && state.rules.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else if (state.filteredRules.isEmpty()) {
            EmptyStateCard(Icons.AutoMirrored.Rounded.Rule, if (state.query.isBlank()) "暂无可显示规则" else "没有匹配的规则",
                if (state.query.isBlank()) "启动内核后刷新，或从活跃连接添加域名规则" else "请更换搜索关键词")
        } else {
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(7.dp),
                contentPadding = PaddingValues(bottom = 28.dp)) {
                itemsIndexed(state.filteredRules, key = { index, rule -> "$index:${rule.origin}:${rule.text}" }) { _, rule ->
                    RuleRow(rule, onMove = { vm.moveCustomRule(rule, it) }, onDelete = { vm.deleteCustomRule(rule) })
                }
            }
        }
    }
    if (showAddDialog) {
        AddCustomRuleDialog(
            defaultProxy = vm.defaultProxyTarget(),
            onDismiss = { showAddDialog = false },
            onAdd = { type, payload, proxy, pos ->
                showAddDialog = false
                vm.addCustomRule(type, payload, proxy, pos)
            }
        )
    }
}

@Composable
private fun AddCustomRuleDialog(
    defaultProxy: String,
    onDismiss: () -> Unit,
    onAdd: (type: String, payload: String, proxy: String, position: CustomRulePosition) -> Unit
) {
    var ruleType by remember { mutableStateOf("DOMAIN-SUFFIX") }
    var payload by remember { mutableStateOf("") }
    var target by remember { mutableStateOf(defaultProxy) }
    var position by remember { mutableStateOf(CustomRulePosition.TOP) }
    val types = remember { listOf("DOMAIN-SUFFIX", "DOMAIN", "DOMAIN-KEYWORD", "IP-CIDR") }
    val targets = remember(defaultProxy) {
        listOf(defaultProxy to "走代理", "DIRECT" to "直连", "REJECT" to "拒绝")
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新增自定义规则") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    types.forEach { t ->
                        FilterChip(selected = ruleType == t, onClick = { ruleType = t }, label = { Text(t) })
                    }
                }
                OutlinedTextField(
                    value = payload,
                    onValueChange = { payload = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(if (ruleType == "IP-CIDR") "IP 段（如 1.2.3.0/24）" else "域名或关键词（如 example.com）") },
                    shape = RoundedCornerShape(14.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    targets.forEach { (value, label) ->
                        FilterChip(selected = target == value, onClick = { target = value }, label = { Text(label) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = position == CustomRulePosition.TOP,
                        onClick = { position = CustomRulePosition.TOP },
                        label = { Text("置顶（优先匹配）") }
                    )
                    FilterChip(
                        selected = position == CustomRulePosition.BOTTOM,
                        onClick = { position = CustomRulePosition.BOTTOM },
                        label = { Text("置底（兜底前）") }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onAdd(ruleType, payload, target, position) },
                enabled = payload.isNotBlank()
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun RuleRow(rule: EffectiveRule, onMove: (CustomRulePosition) -> Unit, onDelete: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val custom = rule.origin != RuleOrigin.SUBSCRIPTION
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = cs.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TonalBadge(when (rule.origin) {
                    RuleOrigin.SUBSCRIPTION -> "订阅 / 内核"
                    RuleOrigin.CUSTOM -> "自定义"
                    RuleOrigin.APPLICATION -> "应用"
                }, if (custom) cs.secondaryContainer else cs.surfaceContainerHighest,
                    if (custom) cs.onSecondaryContainer else cs.onSurfaceVariant)
                Spacer(Modifier.width(7.dp))
                if (rule.position != null) Text(if (rule.position == CustomRulePosition.TOP) "置顶" else "置底",
                    style = MaterialTheme.typography.labelSmall, color = cs.primary)
                Spacer(Modifier.weight(1f))
                Text(rule.sourceName.ifBlank { "当前配置" }, style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(9.dp))
            Text(rule.text, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium), color = cs.onSurface)
            if (!rule.valid || rule.validationMessage.isNotBlank()) {
                Text(rule.validationMessage.ifBlank { "规则格式未通过校验" }, color = cs.error,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 5.dp))
            }
            if (custom) {
                Spacer(Modifier.height(7.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onMove(CustomRulePosition.TOP) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Icon(Icons.Rounded.VerticalAlignTop, null, Modifier.size(16.dp)); Text("置顶")
                    }
                    TextButton(onClick = { onMove(CustomRulePosition.BOTTOM) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Icon(Icons.Rounded.VerticalAlignBottom, null, Modifier.size(16.dp)); Text("置底")
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onDelete) { Icon(Icons.Rounded.DeleteOutline, "删除自定义规则", tint = cs.error) }
                }
            }
        }
    }
}

package com.mihomo.tproxy.ui

import android.content.ClipData
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mihomo.tproxy.vm.LogsViewModel
import kotlinx.coroutines.launch

private enum class LogLevel(val label: String) { ALL("全部"), WARN("警告"), ERROR("错误") }

@Composable
fun LogsScreen(vm: LogsViewModel, onBack: () -> Unit) {
    val allLogs by vm.logsState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var level by remember { mutableStateOf(LogLevel.ALL) }
    val cs = MaterialTheme.colorScheme

    val lines = remember(allLogs, query, level) {
        allLogs.filter { line ->
            val byLevel = when (level) {
                LogLevel.ALL -> true
                LogLevel.WARN -> line.contains("warn", true)
                LogLevel.ERROR -> line.contains("error", true) || line.contains("fatal", true)
            }
            byLevel && (query.isBlank() || line.contains(query, true))
        }
    }

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) {
            val lastIndex = listState.layoutInfo.totalItemsCount - 1
            if (lastIndex < 0 || listState.firstVisibleItemIndex >= lastIndex - 3) {
                runCatching { listState.scrollToItem(lines.size - 1) }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalIconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("内核日志", style = MaterialTheme.typography.titleLarge, color = cs.onSurface)
                Text(
                    "${lines.size} / ${allLogs.size} 行 · 实时流",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = cs.onSurfaceVariant
                )
            }
            FilledTonalIconButton(onClick = {
                scope.launch {
                    val clip = ClipData.newPlainText("TunClash Logs", lines.joinToString("\n"))
                    clipboard.setClipEntry(ClipEntry(clip))
                }
            }) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = "复制日志", modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(6.dp))
            FilledTonalIconButton(onClick = { vm.clearLogs() }) {
                Icon(Icons.Rounded.DeleteSweep, contentDescription = "清空日志", modifier = Modifier.size(20.dp))
            }
        }

        TextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("搜索域名、规则或关键字", style = MaterialTheme.typography.bodyMedium) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(19.dp)) },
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
                unfocusedIndicatorColor = Color.Transparent
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        )

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LogLevel.entries.forEach { lv ->
                FilterChip(
                    selected = level == lv,
                    onClick = { level = lv },
                    label = { Text(lv.label) },
                    shape = CircleShape
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        val atBottom by remember {
            derivedStateOf {
                val last = listState.layoutInfo.totalItemsCount - 1
                last < 0 || listState.firstVisibleItemIndex >= last - 3
            }
        }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                state = listState,
                contentPadding = PaddingValues(bottom = 32.dp)
            ) {
                items(lines) { line -> LogLine(line) }
                if (lines.isEmpty()) {
                    item {
                        EmptyStateCard(
                            icon = Icons.Rounded.Terminal,
                            title = if (allLogs.isEmpty()) "暂无日志" else "没有匹配的日志",
                            subtitle = if (allLogs.isEmpty()) "启动内核后这里会实时输出" else "换个关键词或切回「全部」"
                        )
                    }
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = !atBottom && lines.isNotEmpty(),
                enter = scaleIn(ExpressiveMotion.fastSpatial()) + fadeIn(),
                exit = scaleOut(ExpressiveMotion.fastSpatial()) + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = 24.dp)
            ) {
                FloatingActionButton(
                    onClick = { scope.launch { runCatching { listState.animateScrollToItem(lines.size - 1) } } },
                    shape = RoundedCornerShape(18.dp),
                    containerColor = cs.primaryContainer,
                    contentColor = cs.onPrimaryContainer
                ) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "回到底部")
                }
            }
        }
    }
}

private data class ParsedLog(val time: String, val level: String, val message: String)

private fun parseLog(raw: String): ParsedLog {
    // 1. Live /logs stream format: "HH:mm:ss|level|payload"
    val firstSep = raw.indexOf('|')
    if (firstSep == 8) {
        val secondSep = raw.indexOf('|', firstSep + 1)
        if (secondSep > firstSep) {
            val time = raw.substring(0, firstSep)
            val level = raw.substring(firstSep + 1, secondSep).lowercase()
            val message = raw.substring(secondSep + 1)
            return ParsedLog(time, level, message.ifBlank { raw })
        }
    }
    // 2. Fallback for file logs: time="..." level=... msg="..."
    val time = raw.substringAfter("time=\"", "").substringBefore('"')
        .substringAfter('T').take(8)
    val level = Regex("level=([a-zA-Z]+)").find(raw)?.groupValues?.get(1)?.lowercase().orEmpty()
    var message = raw
    val idx = raw.indexOf("msg=\"")
    if (idx >= 0) {
        message = raw.substring(idx + 5)
        if (message.endsWith("\"")) message = message.removeSuffix("\"")
        message = message.replace("\\\"", "\"").replace("\\\\", "\\")
    }
    return ParsedLog(time, level, message.ifBlank { raw })
}

@Composable
private fun LogLine(raw: String) {
    val p = remember(raw) { parseLog(raw) }
    val cs = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val level = when {
        p.level == "warn" || p.level == "warning" -> "WARN"
        p.level == "error" || p.level == "fatal" -> p.level.uppercase()
        raw.contains("fatal", true) || raw.contains("error", true) -> "ERROR"
        raw.contains("warn", true) -> "WARN"
        else -> "INFO"
    }
    val (bg, fg) = when (level) {
        "WARN" -> status.warnContainer to status.onWarnContainer
        "ERROR", "FATAL" -> status.dangerContainer to status.onDangerContainer
        else -> cs.surfaceContainerHigh to cs.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.Top
    ) {
        if (p.time.isNotEmpty()) {
            Text(
                text = p.time,
                color = cs.onSurfaceVariant.copy(alpha = 0.75f),
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.width(8.dp))
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(bg)
                .padding(horizontal = 6.dp, vertical = 1.dp)
        ) {
            Text(
                text = level,
                color = fg,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = p.message,
            color = cs.onSurface.copy(alpha = 0.88f),
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(1f)
        )
    }
}

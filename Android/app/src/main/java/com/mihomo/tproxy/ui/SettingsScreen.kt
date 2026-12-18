package com.mihomo.tproxy.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Rule
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Troubleshoot
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mihomo.tproxy.BuildConfig
import com.mihomo.tproxy.HandoffNotifier
import com.mihomo.tproxy.HandoffOverlay
import com.mihomo.tproxy.core.BackgroundKeepAlive
import com.mihomo.tproxy.core.WifiPolicy
import com.mihomo.tproxy.core.AutomationGate
import com.mihomo.tproxy.vm.SettingsViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    vm: SettingsViewModel,
    onOpenGroup: (String) -> Unit
) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val core by vm.coreState.collectAsStateWithLifecycle()
    val update by vm.updateState.collectAsStateWithLifecycle()

    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val status = LocalStatusColors.current

    var allowExternalControl by remember { mutableStateOf(AutomationGate.isEnabled(ctx)) }
    var hasNotifPerm by remember { mutableStateOf(HandoffNotifier.hasPermission(ctx)) }
    var canPostPromoted by remember { mutableStateOf(HandoffNotifier.canPostPromoted(ctx)) }
    var hasOverlayPerm by remember { mutableStateOf(BackgroundKeepAlive.canDrawOverlays(ctx)) }
    var ignoringBattery by remember { mutableStateOf(BackgroundKeepAlive.isIgnoringBatteryOptimizations(ctx)) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                allowExternalControl = AutomationGate.isEnabled(ctx)
                hasNotifPerm = HandoffNotifier.hasPermission(ctx)
                canPostPromoted = HandoffNotifier.canPostPromoted(ctx)
                hasOverlayPerm = BackgroundKeepAlive.canDrawOverlays(ctx)
                ignoringBattery = BackgroundKeepAlive.isIgnoringBatteryOptimizations(ctx)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val handoffEnabled = s.notifyNetworkSwitch || s.overlayNetworkSwitch
    val handoffShort = when {
        !handoffEnabled -> "提醒关"
        canPostPromoted && hasNotifPerm -> "系统上岛"
        canPostPromoted -> "待授权"
        hasOverlayPerm -> "悬浮胶囊"
        hasNotifPerm -> "轻通知"
        else -> "待授权"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(Modifier.padding(top = 12.dp, bottom = 6.dp)) {
            Text("设置", style = MaterialTheme.typography.headlineMedium, color = cs.onSurface)
            Text("内核 · 分流 · 网络 · 外观", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }

        SettingsCategoryCard(
            title = "内核与运维",
            summary = if (core.coreRunning) {
                "${core.version} · ${if (ignoringBattery) "电池无限制" else "电池受限"}"
            } else {
                "未运行 · ${if (ignoringBattery) "电池无限制" else "建议电池无限制"}"
            },
            icon = Icons.Rounded.Memory,
            onClick = { onOpenGroup("core") },
            badge = {
                TonalBadge(
                    text = if (core.coreRunning) "运行中" else "未运行",
                    containerColor = if (core.coreRunning) status.okContainer else cs.surfaceContainerHighest,
                    contentColor = if (core.coreRunning) status.onOkContainer else cs.onSurfaceVariant
                )
            }
        )

        SettingsCategoryCard(
            title = "代理与分流",
            summary = "${modeLabel(s.mode)} · ${if (s.autoFailover) "节点自切开" else "节点自切关"} · " +
                if (s.subUpdateHours > 0) "订阅每${s.subUpdateHours}h更新" else "订阅手动更新",
            icon = Icons.Rounded.Route,
            onClick = { onOpenGroup("proxy") }
        )

        SettingsCategoryCard(
            title = "网络与提醒",
            summary = "$handoffShort · ${tetherShortLabel(s.tetherMode)} · ${dnsLabel(s.dnsPreset)} DNS",
            icon = Icons.Rounded.WifiTethering,
            onClick = { onOpenGroup("network") }
        )

        SettingsCategoryCard(
            title = "广告与场景",
            summary = "广告拦截${if (s.adBlock) "开" else "关"} · Wi-Fi 策略${if (s.wifiPolicyEnabled) "开" else "关"} · 外部控制${if (allowExternalControl) "开" else "关"}",
            icon = Icons.Rounded.AutoAwesome,
            onClick = { onOpenGroup("automation") }
        )

        SettingsCategoryCard(
            title = "外观与显示",
            summary = themeLabel(s.themeMode) +
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    " · 动态取色${if (s.dynamicColor) "开" else "关"}"
                } else "",
            icon = Icons.Rounded.Palette,
            onClick = { onOpenGroup("appearance") }
        )

        SettingsCategoryCard(
            title = "关于与更新",
            summary = if (update.appUpdateVersion.isNotBlank()) {
                "发现新版本 v${update.appUpdateVersion}"
            } else {
                "v${BuildConfig.VERSION_NAME} · 开源仓库与版本检查"
            },
            icon = Icons.Rounded.Info,
            onClick = { onOpenGroup("about") },
            badge = if (update.appUpdateVersion.isNotBlank()) {
                { TonalBadge("有新版本") }
            } else null
        )

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun SettingsCategoryScreen(
    group: String,
    vm: SettingsViewModel,
    onBack: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenConnections: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onOpenRules: () -> Unit = {}
) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val core by vm.coreState.collectAsStateWithLifecycle()
    val conns by vm.connectionsState.collectAsStateWithLifecycle()
    val update by vm.updateState.collectAsStateWithLifecycle()

    var dialog by remember { mutableStateOf<String?>(null) }
    var showAppUpdate by remember { mutableStateOf(false) }
    var showIpv6Warning by remember { mutableStateOf(false) }
    var showTlsWarning by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    var allowExternalControl by remember { mutableStateOf(AutomationGate.isEnabled(ctx)) }
    var currentSsid by remember { mutableStateOf<String?>(null) }
    var ssidReadAttempted by remember { mutableStateOf(false) }
    val wifiPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        ssidReadAttempted = false
        val direct = readCurrentSsid(ctx)
        if (direct != null) {
            currentSsid = direct
            ssidReadAttempted = true
        } else {
            vm.readRootWifiSsid { rootSsid ->
                currentSsid = rootSsid
                ssidReadAttempted = true
            }
        }
    }
    var hasNotifPerm by remember { mutableStateOf(HandoffNotifier.hasPermission(ctx)) }
    var canPostPromoted by remember { mutableStateOf(HandoffNotifier.canPostPromoted(ctx)) }
    var hasOverlayPerm by remember { mutableStateOf(BackgroundKeepAlive.canDrawOverlays(ctx)) }
    var ignoringBattery by remember { mutableStateOf(BackgroundKeepAlive.isIgnoringBatteryOptimizations(ctx)) }
    var pendingOverlayPreview by remember { mutableStateOf(false) }
    var pendingBatteryBoost by remember { mutableStateOf(false) }
    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPerm = granted || HandoffNotifier.hasPermission(ctx)
        canPostPromoted = HandoffNotifier.canPostPromoted(ctx)
        if (hasNotifPerm) HandoffNotifier.ensureChannel(ctx)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotifPerm = HandoffNotifier.hasPermission(ctx)
                canPostPromoted = HandoffNotifier.canPostPromoted(ctx)
                hasOverlayPerm = BackgroundKeepAlive.canDrawOverlays(ctx)
                ignoringBattery = BackgroundKeepAlive.isIgnoringBatteryOptimizations(ctx)
                if (pendingOverlayPreview && hasOverlayPerm) {
                    pendingOverlayPreview = false
                    HandoffOverlay.show(ctx, "已切换至 Wi-Fi · 悬浮胶囊已生效")
                }
                if (pendingBatteryBoost && ignoringBattery) {
                    pendingBatteryBoost = false
                    vm.boostBackgroundKeepAlive(includeDeviceIdle = false)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val uriHandler = LocalUriHandler.current
    val cs = MaterialTheme.colorScheme
    val status = LocalStatusColors.current

    LaunchedEffect(update.appUpdateVersion) {
        if (update.appUpdateVersion.isNotBlank()) showAppUpdate = true
    }

    LaunchedEffect(s.wifiPolicyEnabled) {
        if (s.wifiPolicyEnabled && !ssidReadAttempted) {
            val direct = readCurrentSsid(ctx)
            if (direct != null) {
                currentSsid = direct
                ssidReadAttempted = true
            } else {
                vm.readRootWifiSsid { rootSsid ->
                    currentSsid = rootSsid
                    ssidReadAttempted = true
                }
            }
        }
    }

    val (pageTitle, pageSub) = when (group) {
        "core" -> "内核与运维" to "内核状态 · 诊断 · 后台保活"
        "proxy" -> "代理与分流" to "模式 · 规则 · 自动更新 · 节点自切 · 分应用"
        "network" -> "网络与提醒" to "切网提醒 · 共享 · DNS · 隧道"
        "automation" -> "广告与场景" to "广告拦截 · Wi-Fi 策略 · 外部控制"
        "appearance" -> "外观与显示" to "深浅外观 · 动态取色"
        "about" -> "关于与更新" to "版本信息 · 开源仓库"
        else -> "设置" to ""
    }

    val handoffEnabled = s.notifyNetworkSwitch || s.overlayNetworkSwitch
    val handoffSubtitle = when {
        !handoffEnabled -> "后台切网自动提醒 · Android 16+ 原生上岛，旧版自动用悬浮胶囊"
        canPostPromoted && hasNotifPerm -> "已自动适配系统灵动岛 / 实时胶囊 · 切网后台自动上岛 4 秒（点此触发测试，回桌面可见）"
        canPostPromoted -> "未授予通知权限 · 点此授权以接入系统灵动岛"
        hasOverlayPerm -> "已自动适配跨应用悬浮胶囊（3 秒不可点击）· 点此预览"
        hasNotifPerm -> "无原生灵动岛 · 点此开启悬浮窗升级顶部胶囊，暂用轻通知"
        else -> "缺少通知 / 悬浮窗权限 · 点此前往授权"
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
                Text(pageTitle, style = MaterialTheme.typography.headlineSmall, color = cs.onSurface)
                if (pageSub.isNotBlank()) {
                    Text(pageSub, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(4.dp))
            when (group) {
                "core" -> ExpressiveListGroup {
                    ExpressiveListItem(
                        title = "内核状态",
                        subtitle = if (core.coreRunning) "运行中 · ${core.version}" else "未运行",
                        leadingIcon = Icons.Rounded.Memory,
                        position = ExpressiveItemPosition.FIRST,
                        trailing = {
                            TonalBadge(
                                text = if (core.coreRunning) "运行中" else "未运行",
                                containerColor = if (core.coreRunning) status.okContainer else cs.surfaceContainerHighest,
                                contentColor = if (core.coreRunning) status.onOkContainer else cs.onSurfaceVariant
                            )
                        }
                    )
                    ExpressiveListItem(
                        title = "检查内核更新",
                        subtitle = "当前版本 ${core.version.ifBlank { vm.bundledCoreVersion }}",
                        leadingIcon = Icons.Rounded.Update,
                        position = ExpressiveItemPosition.MIDDLE,
                        onClick = { vm.checkCoreUpdate() }
                    )
                    if (update.coreUpdateVersion.isNotBlank()) {
                        ExpressiveListItem(
                            title = "更新至 ${update.coreUpdateVersion}",
                            subtitle = if (update.updatingCore) "下载并安装中 ${update.coreUpdateProgress}%" else "点击立即更新（经当前代理下载）",
                            position = ExpressiveItemPosition.MIDDLE,
                            onClick = { if (!update.updatingCore) vm.updateCore() }
                        )
                    }
                    ExpressiveListItem(
                        title = "活跃连接",
                        subtitle = if (core.coreRunning) {
                            val mem = if (conns.memoryBytes > 0L) " · 内存 ${fmtBytes(conns.memoryBytes)}" else ""
                            "${conns.totalCount} 条活跃连接$mem"
                        } else {
                            "内核未运行"
                        },
                        leadingIcon = Icons.Rounded.Hub,
                        position = ExpressiveItemPosition.MIDDLE,
                        enabled = core.coreRunning,
                        onClick = onOpenConnections
                    )
                    ExpressiveListItem(
                        title = "实时内核日志",
                        subtitle = "查看连接与分流输出",
                        leadingIcon = Icons.Rounded.Terminal,
                        position = ExpressiveItemPosition.MIDDLE,
                        onClick = onOpenLogs
                    )
                    ExpressiveListItem(
                        title = "运行诊断",
                        subtitle = "网卡绑定 / 残留规则 / 冲突检测 / 权限状态",
                        leadingIcon = Icons.Rounded.Troubleshoot,
                        position = ExpressiveItemPosition.MIDDLE,
                        onClick = onOpenDiagnostics
                    )
                    ExpressiveListItem(
                        title = "日志等级",
                        subtitle = s.logLevel,
                        position = ExpressiveItemPosition.MIDDLE,
                        onClick = { dialog = "log" }
                    )
                    ExpressiveListItem(
                        title = "开机自启",
                        subtitle = "设备启动完成后自动拉起内核",
                        position = ExpressiveItemPosition.MIDDLE,
                        trailing = {
                            ExpressiveSwitch(
                                checked = s.bootStart,
                                onCheckedChange = { vm.setBootStart(it) }
                            )
                        }
                    )
                    ExpressiveListItem(
                        title = "后台电池无限制",
                        subtitle = if (ignoringBattery) {
                            "已设为无限制 · 点此进入应用详情核对厂商省电策略"
                        } else {
                            "建议设为无限制 · 降低系统冻结后台切网监听风险"
                        },
                        leadingIcon = Icons.Rounded.BatteryChargingFull,
                        position = ExpressiveItemPosition.MIDDLE,
                        onClick = {
                            if (!ignoringBattery) {
                                pendingBatteryBoost = true
                                val opened = BackgroundKeepAlive.requestIgnoreBatteryOptimizations(ctx)
                                if (!opened) {
                                    vm.boostBackgroundKeepAlive(includeDeviceIdle = true) { ok ->
                                        ignoringBattery = BackgroundKeepAlive.isIgnoringBatteryOptimizations(ctx)
                                        if (ok) pendingBatteryBoost = false
                                    }
                                }
                            } else {
                                vm.boostBackgroundKeepAlive(includeDeviceIdle = false)
                                BackgroundKeepAlive.openAppDetailsSettings(ctx)
                            }
                        },
                        trailing = {
                            TonalBadge(
                                text = if (ignoringBattery) "无限制" else "去开启",
                                containerColor = if (ignoringBattery) status.okContainer else cs.surfaceContainerHighest,
                                contentColor = if (ignoringBattery) status.onOkContainer else cs.onSurfaceVariant
                            )
                        }
                    )
                    ExpressiveListItem(
                        title = "重启内核",
                        subtitle = "重新生成配置并重启 mihomo",
                        leadingIcon = Icons.Rounded.RestartAlt,
                        position = ExpressiveItemPosition.MIDDLE,
                        onClick = { vm.restartCore() }
                    )
                    ExpressiveListItem(
                        title = "停止内核",
                        subtitle = "停止透明代理，恢复直连",
                        leadingIcon = Icons.Rounded.PowerSettingsNew,
                        position = ExpressiveItemPosition.LAST,
                        danger = true,
                        onClick = { vm.stopCore() }
                    )
                }

                "proxy" -> ExpressiveListGroup {
                    ExpressiveListItem(
                        title = "默认模式",
                        subtitle = modeLabel(s.mode),
                        leadingIcon = Icons.Rounded.Tune,
                        position = ExpressiveItemPosition.FIRST,
                        onClick = { dialog = "mode" },
                        trailing = { TonalBadge(modeLabel(s.mode)) }
                    )
                    ExpressiveListItem(
                        title = "分流规则",
                        subtitle = ruleLabel(s.rulePreset),
                        leadingIcon = Icons.Rounded.Route,
                        position = ExpressiveItemPosition.MIDDLE,
                        onClick = { dialog = "rule" }
                    )
                    ExpressiveListItem(
                        title = "规则中心",
                        subtitle = "查看当前生效规则，管理自定义置顶/置底规则",
                        leadingIcon = Icons.AutoMirrored.Rounded.Rule,
                        position = ExpressiveItemPosition.MIDDLE,
                        onClick = onOpenRules
                    )
                    ExpressiveListItem(
                        title = "节点异常自动切换",
                        subtitle = if (s.autoFailover) {
                            "已开启 · 节点连续异常时自动优选同地区节点，全失效自动更新订阅"
                        } else {
                            "已关闭 · 仅手动切换或依赖策略组自带测速"
                        },
                        leadingIcon = Icons.Rounded.AutoAwesome,
                        position = ExpressiveItemPosition.MIDDLE,
                        trailing = {
                            ExpressiveSwitch(
                                checked = s.autoFailover,
                                onCheckedChange = { vm.setAutoFailover(it) }
                            )
                        }
                    )
                    ExpressiveListItem(
                        title = "订阅定时自动更新",
                        subtitle = subUpdateLabel(s.subUpdateHours),
                        leadingIcon = Icons.Rounded.Update,
                        position = ExpressiveItemPosition.MIDDLE,
                        onClick = { dialog = "subint" }
                    )
                    ExpressiveListItem(
                        title = "聚合节点过滤",
                        subtitle = if (s.mergeFilter.isBlank()) "不过滤（整合全部节点）" else "排除：${s.mergeFilter}",
                        leadingIcon = Icons.Rounded.FilterAlt,
                        position = ExpressiveItemPosition.MIDDLE,
                        onClick = { dialog = "mergefilter" }
                    )
                    ExpressiveListItem(
                        title = "分应用代理",
                        subtitle = if (!s.perAppEnabled) "关闭"
                        else (if (s.perAppWhitelist) "白名单 " else "黑名单 ") + "${s.perAppPackages.size} 个应用",
                        leadingIcon = Icons.Rounded.Apps,
                        position = if (s.perAppEnabled) ExpressiveItemPosition.MIDDLE else ExpressiveItemPosition.LAST,
                        trailing = {
                            ExpressiveSwitch(
                                checked = s.perAppEnabled,
                                onCheckedChange = { vm.applySettings(s.copy(perAppEnabled = it)) }
                            )
                        }
                    )
                    if (s.perAppEnabled) {
                        ExpressiveListItem(
                            title = "管理应用",
                            subtitle = "选择需要" + (if (s.perAppWhitelist) "走代理" else "直连") + "的应用",
                            position = ExpressiveItemPosition.MIDDLE,
                            onClick = onOpenApps
                        )
                        ExpressiveListItem(
                            title = "白名单模式",
                            subtitle = if (s.perAppWhitelist) "仅选中应用进入隧道并按规则分流" else "黑名单：选中应用绕过代理",
                            position = ExpressiveItemPosition.LAST,
                            trailing = {
                                ExpressiveSwitch(
                                    checked = s.perAppWhitelist,
                                    onCheckedChange = { vm.applySettings(s.copy(perAppWhitelist = it)) }
                                )
                            }
                        )
                    }
                }

                "network" -> ExpressiveListGroup {
                    ExpressiveListItem(
                        title = "切网提醒",
                        subtitle = handoffSubtitle,
                        leadingIcon = Icons.Rounded.NotificationsActive,
                        position = ExpressiveItemPosition.FIRST,
                        onClick = if (handoffEnabled) {
                            {
                                when {
                                    canPostPromoted && hasNotifPerm -> {
                                        HandoffNotifier.show(ctx, "已切换至 Wi-Fi · 已秒速重连", timeoutMs = 6000L)
                                        vm.emitMessage("已发送上岛测试，回桌面即可查看 6 秒效果")
                                    }
                                    canPostPromoted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                                        notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    hasOverlayPerm ->
                                        HandoffOverlay.show(ctx, "已切换至 Wi-Fi · 已秒速重连")
                                    else -> {
                                        pendingOverlayPreview = true
                                        BackgroundKeepAlive.openOverlayPermissionSettings(ctx)
                                    }
                                }
                            }
                        } else null,
                        trailing = {
                            ExpressiveSwitch(
                                checked = handoffEnabled,
                                onCheckedChange = { on ->
                                    vm.setHandoffAlertEnabled(on)
                                    if (on) {
                                        when {
                                            canPostPromoted && !hasNotifPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                                                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                            !canPostPromoted && hasOverlayPerm ->
                                                HandoffOverlay.show(ctx, "已切换至 Wi-Fi · 已秒速重连")
                                            !canPostPromoted -> {
                                                pendingOverlayPreview = true
                                                BackgroundKeepAlive.openOverlayPermissionSettings(ctx)
                                            }
                                        }
                                    } else {
                                        pendingOverlayPreview = false
                                    }
                                }
                            )
                        }
                    )
                    ExpressiveListItem(
                        title = "热点 / USB 共享",
                        subtitle = tetherLabel(s.tetherMode),
                        leadingIcon = Icons.Rounded.WifiTethering,
                        position = ExpressiveItemPosition.MIDDLE,
                        onClick = { dialog = "tether" }
                    )
                    ExpressiveListItem(
                        title = "DNS 服务器",
                        subtitle = dnsLabel(s.dnsPreset),
                        leadingIcon = Icons.Rounded.Dns,
                        position = ExpressiveItemPosition.MIDDLE,
                        onClick = { dialog = "dns" }
                    )
                    ExpressiveListItem(
                        title = "IPv6 代理",
                        subtitle = if (s.ipv6) "已开启 · 需节点支持 IPv6" else "已关闭 · 防止谷歌商店卡顿，不影响通话",
                        position = ExpressiveItemPosition.MIDDLE,
                        trailing = {
                            ExpressiveSwitch(
                                checked = s.ipv6,
                                onCheckedChange = { on -> if (on) showIpv6Warning = true else vm.applySettings(s.copy(ipv6 = false)) }
                            )
                        }
                    )
                    ExpressiveListItem(
                        title = "TUN 协议栈",
                        subtitle = s.tunStack,
                        leadingIcon = Icons.Rounded.Layers,
                        position = ExpressiveItemPosition.MIDDLE,
                        onClick = { dialog = "stack" }
                    )
                    ExpressiveListItem(
                        title = "MTU",
                        subtitle = s.mtu.toString(),
                        position = ExpressiveItemPosition.MIDDLE,
                        onClick = { dialog = "mtu" }
                    )
                    ExpressiveListItem(
                        title = "跳过订阅证书校验",
                        subtitle = if (s.skipTlsVerify) "已开启 · 仅影响订阅下载" else "校验证书（推荐）",
                        leadingIcon = Icons.Rounded.Security,
                        position = ExpressiveItemPosition.LAST,
                        trailing = {
                            ExpressiveSwitch(
                                checked = s.skipTlsVerify,
                                onCheckedChange = { on -> if (on) showTlsWarning = true else vm.setSkipTlsVerify(false) }
                            )
                        }
                    )
                }

                "automation" -> ExpressiveListGroup {
                    ExpressiveListItem(
                        title = "广告拦截",
                        subtitle = if (s.adBlock) "内置 GEOSITE + ${s.adSources.size} 个在线规则" else "域名级广告拦截 · 支持与 ADBlocker 模块共存",
                        leadingIcon = Icons.Rounded.Block,
                        position = ExpressiveItemPosition.FIRST,
                        trailing = {
                            ExpressiveSwitch(
                                checked = s.adBlock,
                                onCheckedChange = { vm.applySettings(s.copy(adBlock = it)) }
                            )
                        }
                    )
                    if (s.adBlock) {
                        val total = s.adSources.filter { it.count > 0 }.sumOf { it.count }
                        val last = s.adSources.maxOfOrNull { it.updatedAt } ?: 0L
                        ExpressiveListItem(
                            title = "在线规则源",
                            subtitle = if (s.adSources.isEmpty()) "未添加（仅用内置规则）" else "${s.adSources.size} 个源 · $total 条规则",
                            position = ExpressiveItemPosition.MIDDLE,
                            onClick = { dialog = "ads" }
                        )
                        ExpressiveListItem(
                            title = "立即更新规则",
                            subtitle = "上次更新 ${fmtTime(last)}",
                            position = ExpressiveItemPosition.MIDDLE,
                            onClick = { vm.updateAdRules() }
                        )
                        ExpressiveListItem(
                            title = "规则自动更新",
                            subtitle = "每 ${s.adUpdateHours} 小时",
                            position = ExpressiveItemPosition.MIDDLE,
                            onClick = { dialog = "adint" }
                        )
                        ExpressiveListItem(
                            title = "深度去广告推荐 · ADBlocker",
                            subtitle = "github.com/lihenggui/ADBlocker · 兼容共存，建议自选应用或排除微信/抖音/TunClash",
                            position = ExpressiveItemPosition.MIDDLE,
                            onClick = { runCatching { uriHandler.openUri("https://github.com/lihenggui/ADBlocker") } }
                        )
                    }
                    val effectiveNonWifi = WifiPolicy.effectiveNonWifiMode(s)
                    ExpressiveListItem(
                        title = "Wi-Fi 自动策略",
                        subtitle = if (s.wifiPolicyEnabled) {
                            (if (s.wifiPolicyMode == WifiPolicy.WHITELIST) "白名单" else "黑名单") +
                                " · 非 Wi-Fi " + modeLabel(effectiveNonWifi)
                        } else "按当前 Wi-Fi SSID 自动覆盖代理模式",
                        leadingIcon = Icons.Rounded.Wifi,
                        position = ExpressiveItemPosition.MIDDLE,
                        trailing = {
                            ExpressiveSwitch(
                                checked = s.wifiPolicyEnabled,
                                onCheckedChange = { on ->
                                    vm.updateWifiPolicy(s.copy(wifiPolicyEnabled = on))
                                    if (on) {
                                        val direct = readCurrentSsid(ctx)
                                        if (direct != null) {
                                            currentSsid = direct
                                            ssidReadAttempted = true
                                        } else {
                                            vm.readRootWifiSsid { rootSsid ->
                                                currentSsid = rootSsid
                                                ssidReadAttempted = true
                                            }
                                        }
                                    }
                                }
                            )
                        }
                    )
                    if (s.wifiPolicyEnabled) {
                        val missingFineLocation = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 &&
                            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) !=
                            PackageManager.PERMISSION_GRANTED
                        val ssidHint = currentSsid?.let { "当前 SSID：$it" }
                            ?: if (missingFineLocation) {
                                "SSID 不可读：可授予精确位置权限，或由 Root 在切网时自动读取"
                            } else {
                                "SSID 不可读：请确认当前已连接 Wi-Fi 或开启系统定位"
                            }
                        val activeList = WifiPolicy.ssids(
                            if (s.wifiPolicyMode == WifiPolicy.WHITELIST) s.wifiWhitelist else s.wifiBlacklist
                        )
                        ExpressiveListItem(
                            title = "名单模式",
                            subtitle = if (s.wifiPolicyMode == WifiPolicy.WHITELIST) {
                                "白名单：名单内按规则，名单外直连"
                            } else "黑名单：名单内直连，名单外按规则",
                            position = ExpressiveItemPosition.MIDDLE,
                            onClick = { dialog = "wifimode" }
                        )
                        ExpressiveListItem(
                            title = if (s.wifiPolicyMode == WifiPolicy.WHITELIST) "编辑白名单" else "编辑黑名单",
                            subtitle = "每行一个 SSID · 严格区分大小写（已添加 ${activeList.size} 个）",
                            position = ExpressiveItemPosition.MIDDLE,
                            onClick = { dialog = "wifilist" }
                        )
                        ExpressiveListItem(
                            title = "非 Wi-Fi 策略",
                            subtitle = "蜂窝网络等自动使用${modeLabel(effectiveNonWifi)}",
                            position = ExpressiveItemPosition.MIDDLE,
                            onClick = { dialog = "nonwifi" }
                        )
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = expressiveItemShape(ExpressiveItemPosition.MIDDLE),
                            color = cs.surfaceContainerLow
                        ) {
                            Column(Modifier.padding(16.dp)) {
                                Text(
                                    ssidHint,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant
                                )
                                val liveSsid = currentSsid
                                if (liveSsid == null) {
                                    TextButton(onClick = {
                                        ssidReadAttempted = false
                                        if (missingFineLocation) {
                                            wifiPermLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                                        } else {
                                            val direct = readCurrentSsid(ctx)
                                            if (direct != null) {
                                                currentSsid = direct
                                                ssidReadAttempted = true
                                            } else {
                                                vm.readRootWifiSsid { rootSsid ->
                                                    currentSsid = rootSsid
                                                    ssidReadAttempted = true
                                                }
                                            }
                                        }
                                    }) {
                                        Text(if (missingFineLocation) "授予精确位置权限" else "重新读取 SSID")
                                    }
                                } else if (liveSsid !in activeList) {
                                    TextButton(onClick = {
                                        val updated = (activeList + liveSsid).joinToString("\n")
                                        vm.updateWifiPolicy(
                                            if (s.wifiPolicyMode == WifiPolicy.WHITELIST) s.copy(wifiWhitelist = updated)
                                            else s.copy(wifiBlacklist = updated)
                                        )
                                    }) {
                                        Text(
                                            if (s.wifiPolicyMode == WifiPolicy.WHITELIST) "将「$liveSsid」加入白名单"
                                            else "将「$liveSsid」加入黑名单"
                                        )
                                    }
                                }
                            }
                        }
                    }
                    ExpressiveListItem(
                        title = "允许外部控制",
                        subtitle = if (allowExternalControl) {
                            "Tasker / 快捷指令可通过广播与 tunclash:// 深链启停代理"
                        } else {
                            "已关闭 · 第三方应用无法操作代理"
                        },
                        leadingIcon = Icons.Rounded.Terminal,
                        position = ExpressiveItemPosition.LAST,
                        trailing = {
                            ExpressiveSwitch(
                                checked = allowExternalControl,
                                onCheckedChange = {
                                    allowExternalControl = it
                                    vm.setAllowExternalControl(it)
                                }
                            )
                        }
                    )
                }

                "appearance" -> ExpressiveListGroup {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = expressiveItemShape(
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ExpressiveItemPosition.FIRST
                            else ExpressiveItemPosition.SINGLE
                        ),
                        color = cs.surfaceContainerLow
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text("深浅外观", style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                            Spacer(Modifier.height(10.dp))
                            ConnectedThemeSelector(selected = s.themeMode, onSelect = { vm.setTheme(it) })
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        ExpressiveListItem(
                            title = "壁纸动态取色",
                            subtitle = if (s.dynamicColor) "已开启 · 随系统壁纸自动生成色调" else "使用 TunClash 矿石青灰配色",
                            leadingIcon = Icons.Rounded.Palette,
                            position = ExpressiveItemPosition.LAST,
                            trailing = {
                                ExpressiveSwitch(
                                    checked = s.dynamicColor,
                                    onCheckedChange = { vm.setDynamicColor(it) }
                                )
                            }
                        )
                    }
                }

                "about" -> ExpressiveListGroup {
                    ExpressiveListItem(
                        title = "TunClash",
                        subtitle = "v${BuildConfig.VERSION_NAME}",
                        leadingIcon = Icons.Rounded.Info,
                        position = ExpressiveItemPosition.FIRST
                    )
                    ExpressiveListItem(
                        title = "开源仓库",
                        subtitle = "github.com/De4869/tunclash",
                        position = ExpressiveItemPosition.MIDDLE,
                        onClick = { runCatching { uriHandler.openUri("https://github.com/De4869/tunclash") } }
                    )
                    ExpressiveListItem(
                        title = "检查应用更新",
                        subtitle = when {
                            update.appUpdateVersion.isNotBlank() -> "发现新版本 v${update.appUpdateVersion}"
                            update.appUpdateLatest.isNotBlank() -> "已是最新版本 v${update.appUpdateLatest}"
                            update.appUpdateError.isNotBlank() -> update.appUpdateError
                            else -> "检查 GitHub Releases"
                        },
                        leadingIcon = Icons.Rounded.SystemUpdate,
                        position = ExpressiveItemPosition.LAST,
                        onClick = {
                            if (update.appUpdateVersion.isNotBlank()) showAppUpdate = true else vm.checkAppUpdate()
                        }
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showIpv6Warning) {
        AlertDialog(
            onDismissRequest = { showIpv6Warning = false },
            title = { Text("开启 IPv6？") },
            text = {
                Text(
                    "开启后 IPv6 流量会经代理转发，需要当前节点支持 IPv6。\n\n" +
                        "节点不支持 IPv6 时，部分下载应用可能回退较慢，也可能暴露真实 IPv6 地址。不确定时建议保持关闭。",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(onClick = {
                    showIpv6Warning = false
                    vm.applySettings(s.copy(ipv6 = true))
                }) { Text("仍然开启") }
            },
            dismissButton = {
                TextButton(onClick = { showIpv6Warning = false }) { Text("保持关闭") }
            }
        )
    }

    if (showTlsWarning) {
        AlertDialog(
            onDismissRequest = { showTlsWarning = false },
            title = { Text("跳过证书校验？") },
            text = {
                Text(
                    "开启后下载订阅时不再校验 HTTPS 证书，适用于自签名或内网订阅，但存在中间人篡改风险。",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(onClick = {
                    showTlsWarning = false
                    vm.setSkipTlsVerify(true)
                }) { Text("仍然开启") }
            },
            dismissButton = {
                TextButton(onClick = { showTlsWarning = false }) { Text("取消") }
            }
        )
    }

    if (showAppUpdate && update.appUpdateVersion.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { showAppUpdate = false; vm.dismissAppUpdate() },
            title = { Text("发现新版本 v${update.appUpdateVersion}") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        update.appUpdateNotes.ifBlank { "暂无更新说明" },
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    runCatching {
                        uriHandler.openUri(
                            update.appUpdateUrl.ifBlank { "https://github.com/De4869/tunclash/releases/latest" }
                        )
                    }
                    showAppUpdate = false
                    vm.dismissAppUpdate()
                }) { Text("下载更新") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showAppUpdate = false
                    vm.dismissAppUpdate()
                }) { Text("稍后") }
            }
        )
    }

    if (dialog == "mergefilter") {
        MergeFilterDialog(s.mergeFilter, { dialog = null }) { v ->
            vm.applySettings(s.copy(mergeFilter = v))
            dialog = null
        }
    }

    if (dialog == "ads") {
        AdSourcesDialog(s, vm) { dialog = null }
    }

    if (dialog == "wifilist") {
        WifiListDialog(
            whitelist = s.wifiPolicyMode == WifiPolicy.WHITELIST,
            current = if (s.wifiPolicyMode == WifiPolicy.WHITELIST) s.wifiWhitelist else s.wifiBlacklist,
            onDismiss = { dialog = null }
        ) { value ->
            vm.updateWifiPolicy(
                if (s.wifiPolicyMode == WifiPolicy.WHITELIST) {
                    s.copy(wifiWhitelist = value)
                } else {
                    s.copy(wifiBlacklist = value)
                }
            )
            dialog = null
        }
    }

    when (dialog) {
        "mode" -> ChoiceDialog(
            "默认模式",
            listOf(
                "rule" to "规则模式（智能分流）",
                "global" to "全局代理",
                "direct" to "全局直连"
            ),
            s.mode,
            { dialog = null }
        ) { vm.setMode(it) }

        "wifimode" -> ChoiceDialog(
            "Wi-Fi 名单模式",
            listOf(
                WifiPolicy.BLACKLIST to "黑名单：名单内直连，名单外按规则",
                WifiPolicy.WHITELIST to "白名单：名单内按规则，名单外直连"
            ),
            s.wifiPolicyMode,
            { dialog = null }
        ) { vm.updateWifiPolicy(s.copy(wifiPolicyMode = it)) }

        "nonwifi" -> ChoiceDialog(
            "非 Wi-Fi 策略",
            listOf(
                "rule" to "规则模式（推荐：国内直连、海外走代理）",
                "global" to "全局代理",
                "direct" to "全局直连"
            ),
            WifiPolicy.effectiveNonWifiMode(s),
            { dialog = null }
        ) { chosen ->
            vm.updateWifiPolicy(
                s.copy(
                    nonWifiMode = chosen,
                    proxyOnNonWifi = chosen != "direct"
                )
            )
        }

        "rule" -> ChoiceDialog(
            "分流规则",
            listOf(
                "smart" to "智能分流（国内直连 / 国外代理）",
                "global" to "全局代理",
                "direct" to "全局直连"
            ),
            s.rulePreset,
            { dialog = null }
        ) { vm.applySettings(s.copy(rulePreset = it)) }

        "adint" -> ChoiceDialog(
            "规则自动更新",
            listOf(
                "6" to "每 6 小时",
                "12" to "每 12 小时",
                "24" to "每天（默认）",
                "48" to "每 2 天"
            ),
            s.adUpdateHours.toString(),
            { dialog = null }
        ) { vm.applySettings(s.copy(adUpdateHours = it.toIntOrNull() ?: 24)) }

        "subint" -> ChoiceDialog(
            "订阅定时自动更新",
            listOf(
                "0" to "关闭（仅手动更新）",
                "12" to "每 12 小时",
                "24" to "每 24 小时（推荐）",
                "72" to "每 72 小时"
            ),
            s.subUpdateHours.toString(),
            { dialog = null }
        ) { vm.setSubUpdateHours(it.toIntOrNull() ?: 24) }

        "dns" -> ChoiceDialog(
            "DNS 服务器",
            listOf(
                "cn" to "国内优化（阿里 / 腾讯 DoH，海外自动防污染）",
                "google" to "Google DNS（海外 DoH，国内直连解析）",
                "cf" to "Cloudflare DNS（海外 DoH，国内直连解析）"
            ),
            s.dnsPreset,
            { dialog = null }
        ) { vm.applySettings(s.copy(dnsPreset = it)) }

        "tether" -> ChoiceDialog(
            "热点 / USB 共享",
            listOf(
                "proxy" to "共享代理（推荐：热点 / USB 设备共享代理）",
                "bypass" to "绕过直连（热点 / USB 设备不走代理，直接联网）",
                "off" to "关闭（不接管共享网络路由）"
            ),
            s.tetherMode,
            { dialog = null }
        ) { vm.applySettings(s.copy(tetherMode = it)) }

        "stack" -> ChoiceDialog(
            "TUN 协议栈",
            listOf(
                "mixed" to "Mixed（推荐 · 兼顾 TCP 速度与 UDP 稳定）",
                "gvisor" to "gVisor（兼容性最强 · 纯用户态）",
                "system" to "System（进阶选项 · 部分机型 UDP 易抖动）"
            ),
            s.tunStack,
            { dialog = null }
        ) { vm.applySettings(s.copy(tunStack = it)) }

        "mtu" -> ChoiceDialog(
            "MTU",
            listOf("9000" to "9000（推荐）", "1500" to "1500（兼容性）", "4064" to "4064"),
            s.mtu.toString(),
            { dialog = null }
        ) { vm.applySettings(s.copy(mtu = it.toIntOrNull() ?: 9000)) }

        "log" -> ChoiceDialog(
            "日志等级",
            listOf("info" to "info", "warning" to "warning", "error" to "error", "debug" to "debug"),
            s.logLevel,
            { dialog = null }
        ) { vm.applySettings(s.copy(logLevel = it)) }
    }
}

@Composable
private fun WifiListDialog(
    whitelist: Boolean,
    current: String,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit
) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (whitelist) "Wi-Fi 白名单" else "Wi-Fi 黑名单") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 5,
                maxLines = 10,
                placeholder = { Text("Home\nOffice Guest") },
                supportingText = {
                    Text(
                        if (whitelist) "每行一个 SSID；名单内按规则，名单外直连"
                        else "每行一个 SSID；名单内直连，名单外按规则"
                    )
                },
                shape = RoundedCornerShape(14.dp)
            )
        },
        confirmButton = {
            Button(onClick = { onApply(WifiPolicy.ssids(text).joinToString("\n")) }) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Suppress("MissingPermission", "DEPRECATION")
private fun readCurrentSsid(context: android.content.Context): String? = runCatching {
    val manager = context.applicationContext.getSystemService(android.content.Context.WIFI_SERVICE)
        as? WifiManager
    manager?.connectionInfo?.ssid
        ?.takeUnless { it.isBlank() || it == WifiManager.UNKNOWN_SSID }
        ?.removeSurrounding("\"")
        ?.takeUnless { it.isBlank() }
}.getOrNull()

@Composable
private fun ConnectedThemeSelector(selected: String, onSelect: (String) -> Unit) {
    val options = remember { listOf("system" to "跟随系统", "dark" to "深色", "light" to "浅色") }
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        options.forEachIndexed { idx, (value, label) ->
            val on = selected == value
            val isFirst = idx == 0
            val isLast = idx == options.lastIndex
            val ts by animateDpAsState(if (on || isFirst) 20.dp else 6.dp, ExpressiveMotion.fastSpatial(), label = "tTS")
            val te by animateDpAsState(if (on || isLast) 20.dp else 6.dp, ExpressiveMotion.fastSpatial(), label = "tTE")
            val bg by animateColorAsState(if (on) cs.primaryContainer else cs.surfaceContainerHigh, ExpressiveMotion.fastEffects(), label = "tBg")
            val fg by animateColorAsState(if (on) cs.onPrimaryContainer else cs.onSurfaceVariant, ExpressiveMotion.fastEffects(), label = "tFg")
            val interaction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .expressivePressScale(interaction, 0.96f)
                    .clip(RoundedCornerShape(topStart = ts, bottomStart = ts, topEnd = te, bottomEnd = te))
                    .background(bg)
                    .clickable(interactionSource = interaction, indication = ripple(color = fg)) { onSelect(value) },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = fg)
            }
        }
    }
}

@Composable
private fun ExpressiveSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        thumbContent = if (checked) {
            {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    modifier = Modifier.size(SwitchDefaults.IconSize)
                )
            }
        } else {
            null
        }
    )
}

private fun fmtTime(ts: Long): String =
    if (ts <= 0L) "未更新"
    else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ts))

private fun modeLabel(m: String) = when (m) {
    "global" -> "全局代理"
    "direct" -> "全局直连"
    else -> "规则模式"
}

private fun ruleLabel(r: String) = when (r) {
    "global" -> "全局代理"
    "direct" -> "全局直连"
    else -> "智能分流"
}

private fun subUpdateLabel(hours: Int) = when {
    hours <= 0 -> "已关闭（仅手动更新）"
    hours == 24 -> "每 24 小时（推荐 · 仅联网静默更新）"
    else -> "每 $hours 小时 · 仅联网静默更新"
}

private fun dnsLabel(d: String) = when (d) {
    "google" -> "Google"
    "cf" -> "Cloudflare"
    "custom" -> "自定义"
    else -> "国内优化"
}

private fun tetherLabel(t: String) = when (t) {
    "bypass" -> "绕过直连 · 共享设备直接联网"
    "off" -> "关闭 · 不干预共享路由"
    else -> "共享代理 · 热点与 USB 设备共享代理"
}

private fun tetherShortLabel(t: String) = when (t) {
    "bypass" -> "热点直连"
    "off" -> "热点关"
    else -> "热点共享"
}

private fun themeLabel(m: String) = when (m) {
    "dark" -> "深色"
    "light" -> "浅色"
    else -> "跟随系统"
}

@Composable
private fun SettingsCategoryCard(
    title: String,
    summary: String,
    icon: ImageVector,
    onClick: () -> Unit,
    badge: (@Composable () -> Unit)? = null
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .expressivePressScale(interaction, 0.985f)
            .clip(RoundedCornerShape(22.dp))
            .clickable(interactionSource = interaction, indication = ripple(color = cs.primary)) { onClick() },
        shape = RoundedCornerShape(22.dp),
        color = cs.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.secondaryContainer.copy(alpha = 0.72f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = cs.onSecondaryContainer,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (badge != null) {
                Spacer(Modifier.width(8.dp))
                badge()
            }
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = cs.onSurfaceVariant.copy(alpha = 0.75f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

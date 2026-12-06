package com.mihomo.tproxy.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mihomo.tproxy.AppContainer
import com.mihomo.tproxy.core.AutomationGate
import com.mihomo.tproxy.data.CoreRepository
import com.mihomo.tproxy.data.ProfileRepository
import com.mihomo.tproxy.data.SettingsRepository
import com.mihomo.tproxy.model.ActiveConnection
import com.mihomo.tproxy.model.ConnectionsFilterUiState
import com.mihomo.tproxy.model.ConnectionsUiState
import com.mihomo.tproxy.model.CoreUiState
import com.mihomo.tproxy.model.CustomRulePosition
import com.mihomo.tproxy.model.DiagnosticsUiState
import com.mihomo.tproxy.model.EffectiveRule
import com.mihomo.tproxy.model.OutboundIpState
import com.mihomo.tproxy.model.PlatformResult
import com.mihomo.tproxy.model.Profile
import com.mihomo.tproxy.model.ProxiesUiState
import com.mihomo.tproxy.model.ProxySettings
import com.mihomo.tproxy.model.RuleOrigin
import com.mihomo.tproxy.model.RulesUiState
import com.mihomo.tproxy.model.SpeedTestState
import com.mihomo.tproxy.model.TrafficUiState
import com.mihomo.tproxy.model.UpdateUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class HomeViewModel(
    private val coreRepo: CoreRepository,
    private val settingsRepo: SettingsRepository
) : ViewModel() {
    val coreState: StateFlow<CoreUiState> = coreRepo.coreState
    val proxiesState: StateFlow<ProxiesUiState> = coreRepo.proxiesState
    val trafficState: StateFlow<TrafficUiState> = coreRepo.trafficState
    val connectionsState: StateFlow<ConnectionsUiState> = coreRepo.connectionsState
    val outboundIpState: StateFlow<OutboundIpState> = coreRepo.outboundIpState
    val speedTestState: StateFlow<SpeedTestState> = coreRepo.speedTestState
    val profiles: StateFlow<List<Profile>> = settingsRepo.profiles
    val activeId: StateFlow<String> = settingsRepo.activeId
    val settings: StateFlow<ProxySettings> = settingsRepo.settings
    val messages: SharedFlow<String> = coreRepo.messages

    fun setForeground(active: Boolean) = coreRepo.setForeground(active)
    fun toggleProxy() = coreRepo.toggleProxy()
    fun setMode(mode: String) = coreRepo.setMode(mode)
    fun speedTestAll() = coreRepo.speedTestAll()
    fun cancelSpeedTest() = coreRepo.cancelSpeedTest()
    fun applySettings(s: ProxySettings) = coreRepo.applySettings(s)
    fun stopCore() = coreRepo.stopCore()
    fun retryRoot() = coreRepo.retryRoot()
    fun resetTrafficTotals() = coreRepo.resetTrafficTotals()
    fun dismissNetworkEvent() = coreRepo.dismissNetworkEvent()
}

class NodesViewModel(private val coreRepo: CoreRepository) : ViewModel() {
    val proxiesState: StateFlow<ProxiesUiState> = coreRepo.proxiesState
    val coreState: StateFlow<CoreUiState> = coreRepo.coreState
    val testingNodes: StateFlow<Set<String>> = coreRepo.testingNodes
    val speedTestState: StateFlow<SpeedTestState> = coreRepo.speedTestState

    fun refreshProxies() {
        viewModelScope.launch(Dispatchers.IO) { coreRepo.refreshProxies() }
    }

    fun select(group: String, node: String) = coreRepo.selectNode(group, node)
    fun speedTestGroup(groupName: String) = coreRepo.speedTestGroup(groupName, autoSelectBest = false)
    fun cancelSpeedTest() = coreRepo.cancelSpeedTest()
    fun testSingleNode(nodeName: String) = coreRepo.testSingleNode(nodeName)
}

class SubsViewModel(
    private val coreRepo: CoreRepository,
    private val profileRepo: ProfileRepository,
    private val settingsRepo: SettingsRepository
) : ViewModel() {
    val profiles: StateFlow<List<Profile>> = settingsRepo.profiles
    val activeId: StateFlow<String> = settingsRepo.activeId

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    fun addProfile(raw: String, done: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch(Dispatchers.IO) {
            _busy.value = true
            try {
                val r = profileRepo.addProfile(raw)
                if (r.isFailure) {
                    val msg = r.exceptionOrNull()?.message ?: "添加失败"
                    coreRepo.emitMessage(msg)
                    launch(Dispatchers.Main) { done(false, msg) }
                } else {
                    val p = r.getOrThrow()
                    if (settingsRepo.activeId.value.isBlank()) {
                        coreRepo.activateProfile(p.id)
                    }
                    coreRepo.emitMessage("已添加: ${p.name} · ${p.nodeCount} 节点")
                    launch(Dispatchers.Main) { done(true, p.name) }
                }
            } finally {
                _busy.value = false
            }
        }
    }

    fun updateProfile(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _busy.value = true
            try {
                val previousProfiles = settingsRepo.profiles.value
                val r = profileRepo.updateProfile(id)
                if (r.isFailure) {
                    coreRepo.emitMessage(r.exceptionOrNull()?.message ?: "更新失败")
                } else {
                    val p = r.getOrThrow()
                    if (settingsRepo.activeId.value == id) {
                        coreRepo.applySettings(settingsRepo.settings.value) { saved ->
                            if (saved) coreRepo.emitMessage("已更新: ${p.nodeCount} 节点")
                            else {
                                settingsRepo.replaceProfiles(previousProfiles)
                                coreRepo.emitMessage("更新未生效，已恢复更新前订阅")
                            }
                        }
                    } else coreRepo.emitMessage("已更新: ${p.nodeCount} 节点")
                }
            } finally {
                _busy.value = false
            }
        }
    }

    fun updateAll() {
        viewModelScope.launch(Dispatchers.IO) {
            _busy.value = true
            try {
                val previousProfiles = settingsRepo.profiles.value
                val summary = profileRepo.updateAllDetailed()
                val ok = summary.successCount
                val failures = summary.failures
                val detail = failures.joinToString("；") { "${it.name}: ${it.error}" }
                val summaryText = "订阅更新完成：成功 $ok，失败 ${failures.size}" +
                    (if (summary.mergeUpdated) "，聚合已同步" else "") +
                    (if (detail.isNotBlank()) "；$detail" else "")
                if (ok > 0 && settingsRepo.activeId.value.isNotBlank()) {
                    coreRepo.applySettings(settingsRepo.settings.value) { saved ->
                        if (saved) coreRepo.emitMessage(summaryText)
                        else {
                            settingsRepo.replaceProfiles(previousProfiles)
                            coreRepo.emitMessage("更新未生效，已恢复更新前订阅；$detail")
                        }
                    }
                } else coreRepo.emitMessage(summaryText)
            } finally {
                _busy.value = false
            }
        }
    }

    fun mergeAll() {
        viewModelScope.launch(Dispatchers.IO) {
            _busy.value = true
            try {
                val r = profileRepo.mergeAll()
                if (r.isFailure) {
                    coreRepo.emitMessage(r.exceptionOrNull()?.message ?: "没有可整合的订阅")
                } else {
                    val (p, sourcesCount) = r.getOrThrow()
                    coreRepo.activateProfile(p.id)
                    coreRepo.emitMessage("整合完成：$sourcesCount 个订阅，去重后 ${p.nodeCount} 个节点")
                }
            } finally {
                _busy.value = false
            }
        }
    }

    fun activate(id: String) = coreRepo.activateProfile(id)

    fun deleteProfile(id: String) {
        profileRepo.deleteProfile(id)
        if (settingsRepo.activeId.value.isBlank()) coreRepo.stopCore()
    }
}

class SettingsViewModel(
    private val coreRepo: CoreRepository,
    private val profileRepo: ProfileRepository,
    private val settingsRepo: SettingsRepository
) : ViewModel() {
    val settings: StateFlow<ProxySettings> = settingsRepo.settings
    val coreState: StateFlow<CoreUiState> = coreRepo.coreState
    val connectionsState: StateFlow<ConnectionsUiState> = coreRepo.connectionsState
    val updateState: StateFlow<UpdateUiState> = coreRepo.updateState
    val diagnosticsState: StateFlow<DiagnosticsUiState> = coreRepo.diagnosticsState
    val bundledCoreVersion: String get() = coreRepo.bundledCoreVersion

    fun setMode(mode: String) = coreRepo.setMode(mode)

    fun setTheme(mode: String) {
        settingsRepo.updateSettings(settingsRepo.settings.value.copy(themeMode = mode))
    }

    fun setDynamicColor(enabled: Boolean) {
        settingsRepo.updateSettings(settingsRepo.settings.value.copy(dynamicColor = enabled))
    }

    fun setSkipTlsVerify(enabled: Boolean) {
        settingsRepo.updateSettings(settingsRepo.settings.value.copy(skipTlsVerify = enabled))
        coreRepo.emitMessage(if (enabled) "已开启：订阅下载将跳过证书校验" else "已恢复订阅证书校验")
    }

    fun applySettings(s: ProxySettings) = coreRepo.applySettings(s)
    fun setBootStart(enabled: Boolean) = coreRepo.setBootStart(enabled)

    fun setAllowExternalControl(enabled: Boolean) {
        AutomationGate.setEnabled(coreRepo.appContext, enabled)
        coreRepo.emitMessage(
            if (enabled) "已允许外部控制：Tasker 等工具可通过广播/深链操作代理"
            else "已关闭外部控制：第三方应用无法再操作代理"
        )
    }
    fun setNotifyNetworkSwitch(enabled: Boolean) = coreRepo.setNotifyNetworkSwitch(enabled)
    fun checkCoreUpdate() = coreRepo.checkCoreUpdate()
    fun updateCore() = coreRepo.updateCore()
    fun checkAppUpdate() = coreRepo.checkAppUpdate()
    fun refreshDiagnostics() = coreRepo.refreshDiagnostics()
    fun emitMessage(msg: String) = coreRepo.emitMessage(msg)
    fun exportDiagnostics(onReady: (String) -> Unit) = coreRepo.exportDiagnosticsReport(onReady)
    fun dismissAppUpdate() = coreRepo.dismissAppUpdate()
    fun restartCore() = coreRepo.restartCore()
    fun stopCore() = coreRepo.stopCore()

    fun addAdSource(url: String, behavior: String, format: String) {
        val r = profileRepo.addAdSource(url, behavior, format)
        if (r.isFailure) {
            coreRepo.emitMessage(r.exceptionOrNull()?.message ?: "请输入 http(s) 规则地址")
        } else {
            coreRepo.emitMessage("已添加规则源，重载后生效")
            coreRepo.applySettings(r.getOrThrow())
        }
    }

    fun removeAdSource(index: Int) {
        val next = profileRepo.removeAdSource(index) ?: return
        coreRepo.applySettings(next)
    }

    fun updateAdRules() {
        val s0 = settingsRepo.settings.value
        if (s0.adSources.isEmpty()) {
            coreRepo.emitMessage("还没有在线规则源")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val (ok, total, next) = profileRepo.updateAdRules()
            if (coreRepo.coreState.value.coreRunning) coreRepo.applySettings(next)
            coreRepo.emitMessage("规则已更新 $ok/${next.adSources.size} 个源 · 共 $total 条")
        }
    }
}

class LogsViewModel(private val coreRepo: CoreRepository) : ViewModel() {
    val logsState: StateFlow<List<String>> = coreRepo.logsState
    fun clearLogs() = coreRepo.clearLogs()
}

class TestViewModel(private val coreRepo: CoreRepository) : ViewModel() {
    val platformsState: StateFlow<List<PlatformResult>> = coreRepo.platformsState
    val outboundIpState: StateFlow<OutboundIpState> = coreRepo.outboundIpState
    val coreState: StateFlow<CoreUiState> = coreRepo.coreState
    fun testPlatforms() = coreRepo.testPlatforms()
    fun checkOutboundIp() = coreRepo.checkOutboundIp()
    fun emitMessage(msg: String) = coreRepo.emitMessage(msg)
}

/**
 * Pending persistence boundary for DOMAIN-SUFFIX actions. CoreRepository should replace this
 * process-local store with settings + ConfigComposer + validated reload integration.
 */
class ConnectionsViewModel(
    private val coreRepo: CoreRepository,
    private val settingsRepo: SettingsRepository? = null
) : ViewModel() {
    val connectionsState: StateFlow<ConnectionsUiState> = coreRepo.connectionsState
    val coreState: StateFlow<CoreUiState> = coreRepo.coreState
    private val _filterState = MutableStateFlow(ConnectionsFilterUiState())
    val filterState: StateFlow<ConnectionsFilterUiState> = _filterState.asStateFlow()

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) { coreRepo.refreshConnections() }
    }

    fun filterByPackage(packageName: String) {
        _filterState.value = _filterState.value.copy(packageName = packageName)
    }

    fun toggleExpanded(id: String) {
        _filterState.update { it.copy(expandedId = if (it.expandedId == id) "" else id) }
    }

    fun close(id: String) = coreRepo.closeConnection(id)
    fun closeAll() = coreRepo.closeAllConnections()

    fun routeAppThroughProxy(conn: ActiveConnection) {
        val settings = settingsRepo
        val pkg = conn.proxyPackage
        if (pkg == null) {
            coreRepo.emitMessage("此连接未返回可识别的应用包名")
            return
        }
        if (settings == null) {
            coreRepo.emitMessage("应用名单功能不可用，请重启应用后重试")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _filterState.update { it.copy(actionInFlight = true) }
            try {
                val old = settings.settings.value
                val next = if (old.perAppEnabled && old.perAppWhitelist) {
                    old.copy(perAppPackages = old.perAppPackages + pkg)
                } else if (old.perAppEnabled) {
                    old.copy(perAppPackages = old.perAppPackages - pkg)
                } else {
                    old.copy(perAppEnabled = true, perAppWhitelist = true, perAppPackages = setOf(pkg))
                }
                coreRepo.applySettings(next) { saved ->
                    if (!saved) return@applySettings
                    coreRepo.emitMessage(
                        if (old.perAppEnabled && !old.perAppWhitelist) "已将 $pkg 移出直连名单"
                        else "已将 $pkg 加入代理名单"
                    )
                }
            } finally {
                _filterState.update { it.copy(actionInFlight = false) }
            }
        }
    }

    fun addDomainSuffix(conn: ActiveConnection) {
        val domain = conn.host.trim().trimEnd('.').lowercase()
        val valid = domain.isNotBlank() && domain.length <= 253 && !domain.contains(':') &&
            domain.split('.').size >= 2 && domain.split('.').all {
                it.isNotEmpty() && it.length <= 63 && it.matches(Regex("[a-z0-9_](?:[a-z0-9_-]*[a-z0-9_])?"))
            }
        if (!valid) {
            coreRepo.emitMessage("此连接没有可用于 DOMAIN-SUFFIX 的域名")
            return
        }
        coreRepo.saveCustomRule(
            EffectiveRule(
                type = "DOMAIN-SUFFIX", payload = domain, proxy = "🚀 节点选择",
                origin = RuleOrigin.CUSTOM, sourceName = "活跃连接", position = CustomRulePosition.TOP
            )
        ) { saved ->
            if (saved) coreRepo.emitMessage("已加入自定义规则：DOMAIN-SUFFIX,$domain")
        }
    }
}

class RulesViewModel(private val coreRepo: CoreRepository) : ViewModel() {
    private val _state = MutableStateFlow(RulesUiState(loading = true))
    val state: StateFlow<RulesUiState> = _state.asStateFlow()

    init { refresh() }

    fun search(query: String) { _state.update { it.copy(query = query) } }

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(loading = true, validationMessage = "") }
            val settings = coreRepo.settingsSnapshot()
            val custom = (settings.customRulesTop.lineSequence().map { CustomRulePosition.TOP to it } +
                settings.customRulesBottom.lineSequence().map { CustomRulePosition.BOTTOM to it })
                .filter { it.second.isNotBlank() }.map { (position, text) ->
                    val parts = text.split(',', limit = 3)
                    EffectiveRule(parts.getOrElse(0) { "" }, parts.getOrElse(1) { "" }, parts.getOrElse(2) { "" },
                        origin = RuleOrigin.CUSTOM, sourceName = "自定义", position = position)
                }.toList()
            val positions = custom.associate { it.text to it.position }
            val remote = coreRepo.api.get("/rules")?.optJSONArray("rules")?.let { array ->
                buildList {
                    for (i in 0 until array.length()) {
                        val item = array.optJSONObject(i) ?: continue
                        val base = EffectiveRule(
                            type = item.optString("type"), payload = item.optString("payload"),
                            proxy = item.optString("proxy"), origin = RuleOrigin.SUBSCRIPTION,
                            sourceName = "当前内核"
                        )
                        val position = positions[base.text]
                        add(if (position == null) base else base.copy(
                            origin = RuleOrigin.CUSTOM, sourceName = "自定义", position = position
                        ))
                    }
                }
            }
            // A live /rules response already contains custom rules. Mark those in place
            // instead of appending a second copy; only missing entries are inserted.
            val present = remote?.map { it.text }?.toSet().orEmpty()
            val merged = if (remote == null) custom else {
                custom.filter { it.position == CustomRulePosition.TOP && it.text !in present } +
                    remote + custom.filter { it.position == CustomRulePosition.BOTTOM && it.text !in present }
            }
            val error = when {
                remote == null && !coreRepo.coreState.value.coreRunning -> "内核未运行，仅显示已保存的自定义规则"
                remote == null -> "读取内核规则失败，请刷新"
                merged.any { !validate(it).first } -> merged.mapNotNull { validate(it).second }.distinct().joinToString("；")
                else -> ""
            }
            _state.update { it.copy(loading = false, rules = merged, validationMessage = error) }
        }
    }

    fun moveCustomRule(rule: EffectiveRule, position: CustomRulePosition) {
        if (rule.origin == RuleOrigin.SUBSCRIPTION) {
            coreRepo.emitMessage("订阅规则顺序由订阅决定，仅自定义规则支持置顶/置底")
            return
        }
        coreRepo.saveCustomRule(rule.copy(position = position)) { saved ->
            if (saved) {
                coreRepo.emitMessage(if (position == CustomRulePosition.TOP) "自定义规则已置顶" else "自定义规则已置底")
                refresh()
            }
        }
    }

    fun deleteCustomRule(rule: EffectiveRule) {
        if (rule.origin == RuleOrigin.SUBSCRIPTION) return
        coreRepo.deleteCustomRule(rule) { saved ->
            if (saved) {
                coreRepo.emitMessage("已移除自定义规则")
                refresh()
            }
        }
    }

    companion object {
        fun validate(rule: EffectiveRule): Pair<Boolean, String> {
            val known = setOf("DOMAIN", "DOMAIN-SUFFIX", "DOMAIN-KEYWORD", "DOMAIN-REGEX", "GEOSITE",
                "IP-CIDR", "IP-CIDR6", "GEOIP", "SRC-IP-CIDR", "SRC-PORT", "DST-PORT", "PROCESS-NAME",
                "PROCESS-PATH", "UID", "NETWORK", "DSCP", "RULE-SET", "SUB-RULE", "AND", "OR", "NOT", "MATCH")
            return when {
                rule.type.isBlank() || rule.payload.isBlank() && rule.type != "MATCH" -> false to "规则缺少类型或内容"
                rule.type.uppercase() !in known -> false to "不支持的规则类型：${rule.type}"
                rule.type == "MATCH" -> true to ""
                rule.proxy.isBlank() -> false to "${rule.text} 缺少策略"
                else -> true to ""
            }
        }
    }
}

class AppViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when (modelClass) {
        HomeViewModel::class.java -> HomeViewModel(container.coreRepo, container.settingsRepo) as T
        NodesViewModel::class.java -> NodesViewModel(container.coreRepo) as T
        SubsViewModel::class.java -> SubsViewModel(container.coreRepo, container.profileRepo, container.settingsRepo) as T
        SettingsViewModel::class.java -> SettingsViewModel(container.coreRepo, container.profileRepo, container.settingsRepo) as T
        LogsViewModel::class.java -> LogsViewModel(container.coreRepo) as T
        TestViewModel::class.java -> TestViewModel(container.coreRepo) as T
        ConnectionsViewModel::class.java -> ConnectionsViewModel(container.coreRepo, container.settingsRepo) as T
        RulesViewModel::class.java -> RulesViewModel(container.coreRepo) as T
        else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}

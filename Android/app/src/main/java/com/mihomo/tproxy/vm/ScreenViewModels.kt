package com.mihomo.tproxy.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mihomo.tproxy.AppContainer
import com.mihomo.tproxy.core.AutomationGate
import com.mihomo.tproxy.core.NetworkRecovery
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
                        val saved = coreRepo.applySettingsSuspend(settingsRepo.settings.value)
                        if (saved) coreRepo.emitMessage("已更新: ${p.nodeCount} 节点")
                        else {
                            settingsRepo.replaceProfiles(previousProfiles)
                            coreRepo.emitMessage("更新未生效，已恢复更新前订阅")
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
                    val saved = coreRepo.applySettingsSuspend(settingsRepo.settings.value)
                    if (saved) coreRepo.emitMessage(summaryText)
                    else {
                        settingsRepo.replaceProfiles(previousProfiles)
                        coreRepo.emitMessage("更新未生效，已恢复更新前订阅；$detail")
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
    }

    fun applySettings(s: ProxySettings) = coreRepo.applySettings(s)
    fun updateWifiPolicy(s: ProxySettings) = coreRepo.updateWifiPolicy(s)
    fun readRootWifiSsid(onResult: (String?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val ssid = NetworkRecovery.readRootWifiSsid()
            launch(Dispatchers.Main) { onResult(ssid) }
        }
    }
    fun setBootStart(enabled: Boolean) = coreRepo.setBootStart(enabled)

    fun setAllowExternalControl(enabled: Boolean) {
        AutomationGate.setEnabled(coreRepo.appContext, enabled)
    }
    fun setHandoffAlertEnabled(enabled: Boolean) = coreRepo.setHandoffAlertEnabled(enabled)
    fun setHandoffAlertMode(notify: Boolean, overlay: Boolean) = coreRepo.setHandoffAlertMode(notify, overlay)
    fun setNotifyNetworkSwitch(enabled: Boolean) = coreRepo.setNotifyNetworkSwitch(enabled)
    fun setOverlayNetworkSwitch(enabled: Boolean) = coreRepo.setOverlayNetworkSwitch(enabled)
    fun setSubUpdateHours(hours: Int) = coreRepo.setSubUpdateHours(hours)
    fun setAutoFailover(enabled: Boolean) = coreRepo.setAutoFailover(enabled)
    fun boostBackgroundKeepAlive(includeDeviceIdle: Boolean = false, onDone: (Boolean) -> Unit = {}) {
        coreRepo.boostBackgroundKeepAlive(includeDeviceIdle = includeDeviceIdle) { ok ->
            viewModelScope.launch(Dispatchers.Main) { onDone(ok) }
        }
    }
    fun checkCoreUpdate() = coreRepo.checkCoreUpdate()
    fun updateCore() = coreRepo.updateCore()
    fun checkAppUpdate() = coreRepo.checkAppUpdate()
    fun refreshDiagnostics() = coreRepo.refreshDiagnostics()
    fun emitMessage(msg: String) = coreRepo.emitMessage(msg)
    fun exportDiagnostics(onReady: (String) -> Unit) = coreRepo.exportDiagnosticsReport(onReady)
    fun dismissAppUpdate() = coreRepo.dismissAppUpdate()
    fun restartCore() = coreRepo.restartCore()
    fun stopCore() = coreRepo.stopCore()

    fun addAdSource(url: String, behavior: String, format: String, label: String = "") {
        val r = profileRepo.addAdSource(url, behavior, format, label)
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
        val target = coreRepo.activeMainGroupName()
        coreRepo.saveCustomRule(
            EffectiveRule(
                type = "DOMAIN-SUFFIX", payload = domain, proxy = target,
                origin = RuleOrigin.CUSTOM, sourceName = "活跃连接", position = CustomRulePosition.TOP
            )
        ) { saved ->
            if (saved) coreRepo.emitMessage("已加入自定义规则：DOMAIN-SUFFIX,$domain,$target")
        }
    }
}

class RulesViewModel(private val coreRepo: CoreRepository) : ViewModel() {
    private val _state = MutableStateFlow(RulesUiState(loading = true))
    val state: StateFlow<RulesUiState> = _state.asStateFlow()

    init { refresh() }

    fun search(query: String) { _state.update { it.copy(query = query) } }

    fun defaultProxyTarget(): String = coreRepo.activeMainGroupName()

    fun addCustomRule(type: String, payload: String, proxy: String, position: CustomRulePosition) {
        val canonicalType = canonicalRuleType(type)
        val cleanPayload = payload.trim()
        val cleanProxy = proxy.trim()
        val rule = EffectiveRule(
            type = canonicalType,
            payload = cleanPayload,
            proxy = cleanProxy,
            origin = RuleOrigin.CUSTOM,
            sourceName = "自定义",
            position = position
        )
        val (valid, msg) = validate(rule)
        if (!valid) {
            coreRepo.emitMessage(msg.ifBlank { "规则格式无效" })
            return
        }
        coreRepo.saveCustomRule(rule) { saved ->
            if (saved) {
                coreRepo.emitMessage("已添加自定义规则：${rule.text}")
                refresh()
            }
        }
    }

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(loading = true, validationMessage = "") }
            val settings = coreRepo.settingsSnapshot()
            val custom = (settings.customRulesTop.lineSequence().map { CustomRulePosition.TOP to it } +
                settings.customRulesBottom.lineSequence().map { CustomRulePosition.BOTTOM to it })
                .map { it.first to it.second.trim() }
                .filter { it.second.isNotBlank() }
                .map { (position, rawLine) -> parseRuleLine(rawLine, position) }
                .toList()
            val customByKey = custom.associateBy { canonicalRuleKey(it.type, it.payload, it.proxy) }
            val matchedKeys = HashSet<String>()
            val remote = coreRepo.api.get("/rules")?.optJSONArray("rules")?.let { array ->
                buildList {
                    for (i in 0 until array.length()) {
                        val item = array.optJSONObject(i) ?: continue
                        val canonicalType = canonicalRuleType(item.optString("type"))
                        val payload = item.optString("payload").trim()
                        val proxy = item.optString("proxy").trim()
                        val key = canonicalRuleKey(canonicalType, payload, proxy)
                        val matched = customByKey[key]
                        if (matched != null) {
                            matchedKeys += key
                            add(
                                EffectiveRule(
                                    type = canonicalType,
                                    payload = payload,
                                    proxy = proxy,
                                    origin = RuleOrigin.CUSTOM,
                                    sourceName = "自定义",
                                    position = matched.position,
                                    rawText = matched.rawText
                                )
                            )
                        } else {
                            add(
                                EffectiveRule(
                                    type = canonicalType,
                                    payload = payload,
                                    proxy = proxy,
                                    origin = RuleOrigin.SUBSCRIPTION,
                                    sourceName = "当前内核"
                                )
                            )
                        }
                    }
                }
            }
            // A live /rules response already contains custom rules (serialized with Mihomo's
            // CamelCase RuleType). Mark those in place via canonical keys; only insert missing ones.
            val merged = if (remote == null) custom else {
                val missingTop = custom.filter {
                    it.position == CustomRulePosition.TOP &&
                        canonicalRuleKey(it.type, it.payload, it.proxy) !in matchedKeys
                }
                val missingBottom = custom.filter {
                    it.position == CustomRulePosition.BOTTOM &&
                        canonicalRuleKey(it.type, it.payload, it.proxy) !in matchedKeys
                }
                missingTop + remote + missingBottom
            }
            val invalidMessages = merged.mapNotNull { rule ->
                val (ok, msg) = validate(rule)
                if (ok) null else msg.takeIf { it.isNotBlank() }
            }.distinct()
            val error = when {
                remote == null && !coreRepo.coreState.value.coreRunning -> "内核未运行，仅显示已保存的自定义规则"
                remote == null -> "读取内核规则失败，请刷新"
                invalidMessages.isNotEmpty() -> invalidMessages.joinToString("；")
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
        private val MIHOMO_TYPE_MAP = mapOf(
            "DOMAIN" to "DOMAIN",
            "DOMAINSUFFIX" to "DOMAIN-SUFFIX",
            "DOMAINKEYWORD" to "DOMAIN-KEYWORD",
            "DOMAINREGEX" to "DOMAIN-REGEX",
            "DOMAINWILDCARD" to "DOMAIN-WILDCARD",
            "GEOSITE" to "GEOSITE",
            "GEOIP" to "GEOIP",
            "SRCGEOIP" to "SRC-GEOIP",
            "IPASN" to "IP-ASN",
            "SRCIPASN" to "SRC-IP-ASN",
            "IPCIDR" to "IP-CIDR",
            "IPCIDR6" to "IP-CIDR6",
            "SRCIPCIDR" to "SRC-IP-CIDR",
            "IPSUFFIX" to "IP-SUFFIX",
            "SRCIPSUFFIX" to "SRC-IP-SUFFIX",
            "SRCPORT" to "SRC-PORT",
            "DSTPORT" to "DST-PORT",
            "INPORT" to "IN-PORT",
            "INTYPE" to "IN-TYPE",
            "INUSER" to "IN-USER",
            "INNAME" to "IN-NAME",
            "PROCESSNAME" to "PROCESS-NAME",
            "PROCESSPATH" to "PROCESS-PATH",
            "PROCESSNAMEREGEX" to "PROCESS-NAME-REGEX",
            "PROCESSPATHREGEX" to "PROCESS-PATH-REGEX",
            "PROCESSNAMEWILDCARD" to "PROCESS-NAME-WILDCARD",
            "PROCESSPATHWILDCARD" to "PROCESS-PATH-WILDCARD",
            "REMATCHNAME" to "REMATCH-NAME",
            "UID" to "UID",
            "NETWORK" to "NETWORK",
            "DSCP" to "DSCP",
            "RULESET" to "RULE-SET",
            "SUBRULE" to "SUB-RULE",
            "AND" to "AND",
            "OR" to "OR",
            "NOT" to "NOT",
            "MATCH" to "MATCH"
        )

        private val KNOWN_TYPES = MIHOMO_TYPE_MAP.values.toSet()

        /** Maps both YAML hyphenated types and Mihomo `/rules` CamelCase names to canonical YAML form. */
        internal fun canonicalRuleType(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val compact = trimmed.replace("-", "").replace("_", "").uppercase()
            return MIHOMO_TYPE_MAP[compact] ?: trimmed.uppercase()
        }

        /** Normalized identity ignoring CamelCase vs YAML casing and trailing options like `,no-resolve`. */
        internal fun canonicalRuleKey(type: String, payload: String, proxy: String): String {
            val ct = canonicalRuleType(type)
            val cp = payload.trim().lowercase()
            val cProxy = proxy.substringBefore(',').trim()
            return "$ct|$cp|$cProxy"
        }

        internal fun parseRuleLine(rawLine: String, position: CustomRulePosition): EffectiveRule {
            val trimmed = rawLine.trim()
            val parts = trimmed.split(',')
            val type = canonicalRuleType(parts.getOrElse(0) { "" })
            val payload = if (type == "MATCH") "" else parts.getOrElse(1) { "" }.trim()
            val proxy = if (type == "MATCH") {
                parts.getOrElse(1) { "" }.trim()
            } else {
                parts.drop(2).joinToString(",").trim()
            }
            return EffectiveRule(
                type = type,
                payload = payload,
                proxy = proxy,
                origin = RuleOrigin.CUSTOM,
                sourceName = "自定义",
                position = position,
                rawText = trimmed
            )
        }

        fun validate(rule: EffectiveRule): Pair<Boolean, String> {
            val canonical = canonicalRuleType(rule.type)
            return when {
                canonical.isBlank() || (rule.payload.isBlank() && canonical != "MATCH") ->
                    false to "规则缺少类型或内容"
                canonical !in KNOWN_TYPES -> false to "不支持的规则类型：${rule.type}"
                canonical == "MATCH" -> true to ""
                rule.proxy.substringBefore(',').isBlank() -> false to "${rule.text} 缺少策略"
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

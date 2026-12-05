package com.mihomo.tproxy.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mihomo.tproxy.AppContainer
import com.mihomo.tproxy.data.CoreRepository
import com.mihomo.tproxy.data.ProfileRepository
import com.mihomo.tproxy.data.SettingsRepository
import com.mihomo.tproxy.model.ConnectionsUiState
import com.mihomo.tproxy.model.CoreUiState
import com.mihomo.tproxy.model.DiagnosticsUiState
import com.mihomo.tproxy.model.OutboundIpState
import com.mihomo.tproxy.model.PlatformResult
import com.mihomo.tproxy.model.Profile
import com.mihomo.tproxy.model.ProxiesUiState
import com.mihomo.tproxy.model.ProxySettings
import com.mihomo.tproxy.model.SpeedTestState
import com.mihomo.tproxy.model.TrafficUiState
import com.mihomo.tproxy.model.UpdateUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
                val r = profileRepo.updateProfile(id)
                if (r.isFailure) {
                    coreRepo.emitMessage(r.exceptionOrNull()?.message ?: "更新失败")
                } else {
                    val p = r.getOrThrow()
                    if (settingsRepo.activeId.value == id) {
                        coreRepo.applySettings(settingsRepo.settings.value)
                    }
                    coreRepo.emitMessage("已更新: ${p.nodeCount} 节点")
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
                val (ok, hasMerge) = profileRepo.updateAll()
                if (settingsRepo.activeId.value.isNotBlank()) {
                    coreRepo.applySettings(settingsRepo.settings.value)
                }
                coreRepo.emitMessage("已更新 $ok 个订阅" + if (hasMerge) "，聚合已同步" else "")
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

class ConnectionsViewModel(private val coreRepo: CoreRepository) : ViewModel() {
    val connectionsState: StateFlow<ConnectionsUiState> = coreRepo.connectionsState
    val coreState: StateFlow<CoreUiState> = coreRepo.coreState

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) { coreRepo.refreshConnections() }
    }

    fun close(id: String) = coreRepo.closeConnection(id)
    fun closeAll() = coreRepo.closeAllConnections()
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
        ConnectionsViewModel::class.java -> ConnectionsViewModel(container.coreRepo) as T
        else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}

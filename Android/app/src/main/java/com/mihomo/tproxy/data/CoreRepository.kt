package com.mihomo.tproxy.data

import android.app.Application
import com.mihomo.tproxy.BuildConfig
import com.mihomo.tproxy.HandoffNotifier
import com.mihomo.tproxy.HandoffOverlay
import com.mihomo.tproxy.SubAutoUpdateScheduler
import com.mihomo.tproxy.core.BackgroundKeepAlive
import com.mihomo.tproxy.core.ConfigComposer
import com.mihomo.tproxy.core.CoreManager
import com.mihomo.tproxy.core.CoreUpdater
import com.mihomo.tproxy.core.FailoverOutcome
import com.mihomo.tproxy.core.MihomoApi
import com.mihomo.tproxy.core.NetworkMonitor
import com.mihomo.tproxy.core.NetworkRecovery
import com.mihomo.tproxy.core.NodeFailover
import com.mihomo.tproxy.core.WifiPolicy
import com.mihomo.tproxy.core.RootShell
import com.mihomo.tproxy.model.ConnectionsUiState
import com.mihomo.tproxy.model.CoreUiState
import com.mihomo.tproxy.model.DiagnosticsUiState
import com.mihomo.tproxy.model.GroupInfo
import com.mihomo.tproxy.model.NodeInfo
import com.mihomo.tproxy.model.OutboundIpState
import com.mihomo.tproxy.model.PlatformResult
import com.mihomo.tproxy.model.PlatformTarget
import com.mihomo.tproxy.model.ProxiesUiState
import com.mihomo.tproxy.model.ProxySettings
import com.mihomo.tproxy.model.SpeedTestState
import com.mihomo.tproxy.model.TrafficSample
import com.mihomo.tproxy.model.TrafficUiState
import com.mihomo.tproxy.model.UpdateUiState
import com.mihomo.tproxy.model.formatNetworkSwitchBanner
import com.mihomo.tproxy.model.parseConnectionsSnapshot
import com.mihomo.tproxy.model.resolvePauseState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Single source of truth for Mihomo runtime control, local controller HTTP calls,
 * live traffic/log streams, platform checks, updates, and network handoff recovery.
 */
class CoreRepository(
    private val app: Application,
    private val settingsRepo: SettingsRepository,
    private val profileRepo: ProfileRepository,
    val core: CoreManager = CoreManager(app),
    val api: MihomoApi = MihomoApi(settingsRepo.secret)
) {
    val appContext: android.content.Context get() = app

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val bundledCoreVersion: String get() = core.bundledVersion()

    private val _coreState = MutableStateFlow(
        CoreUiState(
            mode = settingsRepo.settings.value.mode,
            paused = settingsRepo.paused.value
        )
    )
    val coreState: StateFlow<CoreUiState> = _coreState.asStateFlow()

    private val _proxiesState = MutableStateFlow(ProxiesUiState())
    val proxiesState: StateFlow<ProxiesUiState> = _proxiesState.asStateFlow()

    private val _trafficState = MutableStateFlow(
        settingsRepo.trafficTotals.value.let { (up, down) ->
            TrafficUiState(upTotal = up, downTotal = down)
        }
    )
    val trafficState: StateFlow<TrafficUiState> = _trafficState.asStateFlow()

    private val _logsState = MutableStateFlow<List<String>>(emptyList())
    val logsState: StateFlow<List<String>> = _logsState.asStateFlow()

    private val _platformsState = MutableStateFlow<List<PlatformResult>>(emptyList())
    val platformsState: StateFlow<List<PlatformResult>> = _platformsState.asStateFlow()

    private val _connectionsState = MutableStateFlow(ConnectionsUiState())
    val connectionsState: StateFlow<ConnectionsUiState> = _connectionsState.asStateFlow()

    private val _outboundIpState = MutableStateFlow(OutboundIpState())
    val outboundIpState: StateFlow<OutboundIpState> = _outboundIpState.asStateFlow()

    private val _testingNodes = MutableStateFlow<Set<String>>(emptySet())
    val testingNodes: StateFlow<Set<String>> = _testingNodes.asStateFlow()

    private val _speedTestState = MutableStateFlow(SpeedTestState())
    val speedTestState: StateFlow<SpeedTestState> = _speedTestState.asStateFlow()

    private val _diagnosticsState = MutableStateFlow(DiagnosticsUiState())
    val diagnosticsState: StateFlow<DiagnosticsUiState> = _diagnosticsState.asStateFlow()

    private val _updateState = MutableStateFlow(UpdateUiState())
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    companion object {
        /** Parallel latency probes; keeps the controller and the network from being flooded. */
        private const val SPEED_TEST_CONCURRENCY = 10
        /** Per-node probe deadline, well under the old all-in-one 8s group round. */
        private const val SPEED_TEST_TIMEOUT_MS = 4000
        /** Foreground status poll interval (was 3s). */
        private const val POLL_STATUS_MS = 5000L
        /** Every N status polls also refresh proxies + connections (was every 2). */
        private const val POLL_HEAVY_EVERY = 3
        /** Reuse a successful update check for an hour. */
        private const val APP_UPDATE_TTL_MS = 60L * 60L * 1000L
    }

    private val engineMutex = Mutex()
    private val logBufferLock = Any()
    private val logRingBuffer = ArrayDeque<String>(400)
    @Volatile
    private var logDirty = false

    @Volatile
    private var isForeground = false

    /** True while we stop the core on purpose, so a planned stop is not reported as a crash. */
    @Volatile
    private var expectingStop = false

    /**
     * A manual mode choice wins over the Wi-Fi policy until the network changes or the
     * policy itself is edited. Without this, picking "global" on a blacklisted Wi-Fi
     * would be silently reverted on the next policy application.
     */
    @Volatile
    private var manualModeOverride = false

    @Volatile
    private var lastTrafficPersistMs = 0L

    @Volatile
    private var lastIpNodeKey = ""

    @Volatile
    private var lastIpProbeMs = 0L

    /** timestamp -> latest version string ("" means up to date) of the last successful check. */
    @Volatile
    private var lastAppUpdateCheck: Pair<Long, String>? = null

    /** Cached result of kernel mark-routing readiness check to avoid per-poll su overhead. */
    @Volatile
    private var markRoutingCache: Pair<Long, Boolean> = 0L to false

    private val failoverRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    private val autoUpdatingSubs = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile
    private var lastFailoverMs = 0L
    @Volatile
    private var lastAutoSubUpdateMs = 0L
    @Volatile
    private var lastEmergencySubUpdateMs = 0L
    @Volatile
    private var lastEmergencyEnqueueMs = 0L

    private fun isMarkRoutingReadyCached(liveConfig: JSONObject?, force: Boolean = false): Boolean {
        if (liveConfig != null && liveConfig.optInt("routing-mark", 0) != NetworkRecovery.SELF_ROUTING_MARK) {
            return false
        }
        val now = System.currentTimeMillis()
        val (ts, ok) = markRoutingCache
        if (!force && ts > 0L && now - ts < 30_000L) return ok
        val fresh = core.isMarkRoutingReady(liveConfig)
        markRoutingCache = now to fresh
        return fresh
    }

    private fun invalidateMarkRoutingCache() {
        markRoutingCache = 0L to false
    }

    private var trafficJob: Job? = null
    private var logJob: Job? = null
    private var logFlushJob: Job? = null
    private var pollJob: Job? = null
    private var speedTestJob: Job? = null
    private var networkBannerJob: Job? = null

    private val networkMonitor = NetworkMonitor(app, scope) { snap ->
        handleNetworkSwitch(snap)
    }

    private val platformTargets = listOf(
        PlatformTarget("Google", "google", "https://www.google.com/generate_204"),
        PlatformTarget("YouTube", "youtube", "https://www.youtube.com/generate_204"),
        PlatformTarget("ChatGPT", "chatgpt", "https://chatgpt.com/cdn-cgi/trace"),
        PlatformTarget("GitHub", "github", "https://github.com/favicon.ico"),
        PlatformTarget("Netflix", "netflix", "https://www.netflix.com/"),
        PlatformTarget("Telegram", "telegram", "https://telegram.org/"),
        PlatformTarget("X / Twitter", "x", "https://x.com/"),
        PlatformTarget("Spotify", "spotify", "https://open.spotify.com/"),
        PlatformTarget("Instagram", "instagram", "https://www.instagram.com/"),
        PlatformTarget("百度（直连）", "baidu", "https://www.baidu.com", direct = true)
    )

    init {
        networkMonitor.start()
        scope.launch { bootstrap() }
    }

    fun emitMessage(msg: String) {
        _messages.tryEmit(msg)
    }

    fun setForeground(active: Boolean) {
        if (isForeground == active) return
        isForeground = active
        if (active) {
            if (_coreState.value.ready && _coreState.value.rootOk) {
                scope.launch {
                    refreshStatus(light = true)
                    startPolling()
                    if (_coreState.value.coreRunning) startStreams()
                    maybeAutoUpdateStaleSubscriptions()
                }
            }
        } else {
            stopBackgroundLoops()
            persistTrafficNow()
        }
    }

    private fun stopBackgroundLoops() {
        pollJob?.cancel(); pollJob = null
        trafficJob?.cancel(); trafficJob = null
        logJob?.cancel(); logJob = null
        logFlushJob?.cancel(); logFlushJob = null
    }

    private fun persistTrafficNow() {
        val t = _trafficState.value
        settingsRepo.saveTrafficTotals(t.upTotal, t.downTotal)
        lastTrafficPersistMs = System.currentTimeMillis()
    }

    fun resetTrafficTotals() {
        settingsRepo.resetTrafficTotals()
        _trafficState.update { it.copy(upTotal = 0L, downTotal = 0L, history = emptyList()) }
        emitMessage("累计流量已清零")
    }

    private suspend fun bootstrap() {
        profileRepo.refreshNodeCounts()
        val root = RootShell.hasRoot()
        _coreState.update { it.copy(rootOk = root, ready = true) }
        if (!root) return
        // A previous run may have died mid-flight (crash, update, force-stop), leaving
        // policy rules behind while nothing is listening: clean up before starting.
        if (!core.status()) core.cleanupStaleRouting()
        if (!ensureInstalled()) return
        val bootSettings = settingsRepo.settings.value
        core.syncNotifyFlag(bootSettings.notifyNetworkSwitch || bootSettings.overlayNetworkSwitch)
        core.syncAutoFailoverFlag(bootSettings.autoFailover)
        core.syncSubUpdateHours(bootSettings.subUpdateHours)
        core.syncTetherMode(bootSettings.tetherMode, applyNow = core.status())
        SubAutoUpdateScheduler.sync(app, bootSettings.subUpdateHours)
        refreshStatus()
        if (isForeground) {
            startStreams()
            startPolling()
            scope.launch { maybeAutoUpdateStaleSubscriptions() }
        }
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            var tick = 0
            while (isActive && isForeground) {
                // Status only: cheap loopback probes. Full proxy/connection refresh runs on a
                // slower cadence below so an idle foreground screen doesn't wake the radio.
                delay(POLL_STATUS_MS)
                if (!isForeground) break
                refreshStatus(light = true)
                tick++
                if (tick % POLL_HEAVY_EVERY == 0 && _coreState.value.coreRunning) {
                    refreshConnections()
                    refreshProxies()
                }
            }
        }
    }

    @Synchronized
    private fun ensureInstalled(): Boolean {
        val installed = core.installedVersion()
        if (installed.isNotBlank() && core.binaryExists()) {
            core.syncControlScript()
            return true
        }
        _coreState.update { it.copy(installing = "安装内核…") }
        val r = core.installCore { step -> _coreState.update { it.copy(installing = step) } }
        _coreState.update { it.copy(installing = null) }
        if (r.isFailure) {
            emitMessage(r.exceptionOrNull()?.message ?: "内核安装失败")
            return false
        }
        return true
    }

    fun retryRoot() {
        scope.launch {
            RootShell.invalidate()
            _coreState.update { it.copy(installing = "检查 Root 权限…") }
            val ok = RootShell.hasRoot()
            _coreState.update { it.copy(rootOk = ok, installing = null) }
            if (!ok) {
                emitMessage("仍未获得 Root 权限，请在 KernelSU 中允许本应用")
                return@launch
            }
            if (ensureInstalled()) {
                refreshStatus()
                if (isForeground) {
                    startStreams()
                    startPolling()
                }
            }
        }
    }

    fun dismissNetworkEvent() {
        networkBannerJob?.cancel()
        networkBannerJob = null
        _coreState.update { it.copy(lastNetworkEvent = "") }
    }

    /** Bounded rebind retry; an empty binding is still better than a dead interface. */
    private suspend fun recoverUplink(interfaceName: String): Boolean {
        for (attempt in 0 until 3) {
            if (attempt > 0) delay(400L * attempt)
            if (api.setInterfaceName(interfaceName)) {
                api.closeAllConnections()
                api.flushDnsCache()
                return true
            }
        }
        return api.setInterfaceName("")
    }

    /**
     * Last resort when the proxy cannot be recovered after a network change: stop it so
     * policy routing is removed and the phone falls back to normal direct networking.
     */
    private suspend fun stopProxyForSafety() = engineMutex.withLock {
        expectingStop = true
        try {
            core.stop()
        } finally {
            expectingStop = false
        }
        core.clearPauseFlag()
        core.cleanupStaleRouting()
        _trafficState.update { it.copy(upSpeed = 0L, downSpeed = 0L) }
        _proxiesState.value = ProxiesUiState()
        _connectionsState.value = ConnectionsUiState()
        _coreState.update {
            it.copy(coreRunning = false, paused = false, startedAt = 0L, lastNetworkEvent = "")
        }
        val msg = "网络切换后代理无法恢复 · 已停止代理并恢复直连"
        emitMessage(msg)
        if (!isForeground && !(HandoffNotifier.canPostPromoted(app) && HandoffNotifier.hasPermission(app)) && HandoffOverlay.canDraw(app)) {
            HandoffOverlay.show(app, msg, critical = true)
        }
        HandoffNotifier.show(app, msg, critical = true)
    }

    private fun enrichSnapshot(snapshot: com.mihomo.tproxy.core.NetworkSnapshot): com.mihomo.tproxy.core.NetworkSnapshot {
        if (snapshot.transportLabel != "Wi-Fi" || !snapshot.ssid.isNullOrBlank()) return snapshot
        if (!settingsRepo.settings.value.wifiPolicyEnabled) return snapshot
        val rootSsid = NetworkRecovery.readRootWifiSsid(snapshot.interfaceName)
        return if (rootSsid.isNullOrBlank()) snapshot else snapshot.copy(ssid = rootSsid)
    }

    private suspend fun handleNetworkSwitch(snapshot: com.mihomo.tproxy.core.NetworkSnapshot) {
        // A new network is a fresh context: let the Wi-Fi policy take over again.
        manualModeOverride = false
        val effectiveSnapshot = enrichSnapshot(snapshot)
        val transportLabel = effectiveSnapshot.transportLabel
        val interfaceName = effectiveSnapshot.interfaceName
        if (!_coreState.value.coreRunning && api.version() == null) return
        val lastHandled = core.readLastUplink()
        val uplinkToken = if (NetworkRecovery.isPhysicalUplink(interfaceName) && effectiveSnapshot.ipv4.isNotBlank()) {
            "$interfaceName|${effectiveSnapshot.ipv4}"
        } else {
            ""
        }
        invalidateMarkRoutingCache()
        val markRouting = isMarkRoutingReadyCached(api.configs(), force = true)
        // Only allow targeted QUIC soft-reload when no config write is currently in progress.
        val lockedForReload = engineMutex.tryLock()
        val reloadPath = if (lockedForReload) core.prepareReloadConfig(interfaceName, markRouting) else ""
        val res = try {
            NetworkRecovery.recover(
                api = api,
                transportLabel = transportLabel,
                interfaceName = interfaceName,
                softReloadPath = reloadPath,
                forceSameInterface = effectiveSnapshot.afterDrop,
                lastHandledToken = lastHandled.ifBlank { null },
                uplinkToken = uplinkToken,
                markRouting = markRouting
            )
        } finally {
            if (lockedForReload) {
                core.cleanupReloadConfig()
                engineMutex.unlock()
            }
        }
        if (!res.alreadyHandled && markRouting) {
            core.syncSelfBypass()
        }
        if (!res.alreadyHandled && uplinkToken.isNotBlank()) {
            core.writeLastUplink(uplinkToken)
        }
        applyNetworkPolicy(effectiveSnapshot)
        refreshProxies()
        refreshConnections()
        // If root-side ctl.sh netwatch already recovered & notified while frozen, avoid duplicates.
        if (res.alreadyHandled) return
        // A failed rebind means every outbound dial still points at the dead interface:
        // the proxy looks "running" while nothing can connect. Retry, then fall back to
        // the system route, and only then stop the proxy so the phone keeps working.
        var rebound = res.reboundInterface
        if (!rebound && NetworkRecovery.isPhysicalUplink(interfaceName)) {
            rebound = if (markRouting) {
                api.setInterfaceName("")
            } else {
                recoverUplink(interfaceName)
            }
            if (!rebound) {
                stopProxyForSafety()
                return
            }
        }
        val msg = when {
            res.probedGroups > 0 -> formatNetworkSwitchBanner(transportLabel, res.elapsedMs) + " · 已恢复"
            !rebound && NetworkRecovery.isPhysicalUplink(interfaceName) -> "已切换至$transportLabel · 出口恢复失败"
            markRouting -> "已切换至$transportLabel · 已秒速重连"
            else -> "已切换至$transportLabel · 出口已重绑"
        }
        deliverTransientAlert(msg)
    }

    private fun deliverTransientAlert(msg: String) {
        if (isForeground) {
            _coreState.update { it.copy(lastNetworkEvent = msg) }
            networkBannerJob?.cancel()
            networkBannerJob = scope.launch {
                delay(3500L)
                _coreState.update { if (it.lastNetworkEvent == msg) it.copy(lastNetworkEvent = "") else it }
            }
        } else {
            val curSettings = settingsRepo.settings.value
            if (curSettings.notifyNetworkSwitch || curSettings.overlayNetworkSwitch) {
                val useNativeIsland = HandoffNotifier.canPostPromoted(app) && HandoffNotifier.hasPermission(app)
                if (useNativeIsland) {
                    HandoffNotifier.show(app, msg)
                } else if (!HandoffOverlay.show(app, msg)) {
                    HandoffNotifier.show(app, msg)
                }
            }
        }
    }

    /** Updates scheduled subscription auto-update interval (0=off, 1..168h) without reloading Mihomo. */
    fun setSubUpdateHours(hours: Int) {
        scope.launch {
            val safe = if (hours <= 0) 0 else hours.coerceIn(1, 168)
            val next = settingsRepo.settings.value.copy(subUpdateHours = safe)
            settingsRepo.updateSettings(next)
            core.syncSubUpdateHours(safe)
            SubAutoUpdateScheduler.sync(app, safe)
        }
    }

    /** Toggles smart node failover (plus all-nodes-dead sub recovery) without reloading Mihomo. */
    fun setAutoFailover(enabled: Boolean) {
        scope.launch {
            val next = settingsRepo.settings.value.copy(autoFailover = enabled)
            settingsRepo.updateSettings(next)
            core.syncAutoFailoverFlag(enabled)
        }
    }

    private suspend fun maybeAutoUpdateStaleSubscriptions() {
        val hours = settingsRepo.settings.value.subUpdateHours
        if (!SubAutoUpdateScheduler.isAnySubscriptionStale(settingsRepo.profiles.value, hours)) return
        autoUpdateSubscriptions(reason = "foreground", switchToBestAfter = false)
    }

    /**
     * Silently refreshes all URL subscriptions (and refreshes merge profile if present).
     * Skips Mihomo hot reload completely when the rendered YAML did not change so active
     * connections are not disturbed. Rolls back profiles if validation or hot reload fails.
     */
    suspend fun autoUpdateSubscriptions(
        reason: String = "schedule",
        switchToBestAfter: Boolean = false
    ): Boolean {
        val now = System.currentTimeMillis()
        val isEmergency = reason == "all_nodes_dead"
        val minGapMs = if (isEmergency) 30 * 60_000L else 5 * 60_000L
        val lastMs = if (isEmergency) lastEmergencySubUpdateMs else lastAutoSubUpdateMs
        if (lastMs > 0L && now - lastMs < minGapMs) return false
        val hasUrlSubs = settingsRepo.profiles.value.any { it.kind == "url" && it.url.isNotBlank() }
        if (!hasUrlSubs) return false
        if (!autoUpdatingSubs.compareAndSet(false, true)) return false
        try {
            val previousProfiles = settingsRepo.profiles.value
            val summary = profileRepo.updateAllDetailed()
            val finishedAt = System.currentTimeMillis()
            lastAutoSubUpdateMs = finishedAt
            if (isEmergency) lastEmergencySubUpdateMs = finishedAt
            if (summary.successCount <= 0) return false

            val running = api.version() != null || core.status()
            if (running && settingsRepo.activeId.value.isNotBlank()) {
                val candidateYaml = profileRepo.composeActive(::resolveUids)
                val currentYaml = core.readConfig()
                val yamlChanged = candidateYaml.trim() != currentYaml.trim()
                if (yamlChanged) {
                    val saved = applySettingsSuspend(settingsRepo.settings.value)
                    if (!saved) {
                        settingsRepo.replaceProfiles(previousProfiles)
                        return false
                    }
                }
                if (switchToBestAfter) {
                    delay(500)
                    val picked = NodeFailover.pickFastestAfterSubUpdate(api)
                    refreshProxies()
                    if (picked != null) {
                        deliverTransientAlert("全部节点失效 · 已更新订阅并切换至 ${picked.first} (${picked.second}ms)")
                    } else {
                        deliverTransientAlert("已自动更新订阅（${summary.successCount} 份）")
                    }
                }
            }
            return true
        } finally {
            autoUpdatingSubs.set(false)
        }
    }

    /**
     * Synchronous entry point invoked by [com.mihomo.tproxy.HandoffNotifyReceiver] when
     * `ctl.sh netwatch` detects repeated proxy dial failures. All probes are tightly bounded so
     * BroadcastReceiver never approaches ANR; emergency subscription updates are handed off to
     * [SubAutoUpdateScheduler.enqueueImmediate].
     */
    fun handleNodeFailoverBlocking() {
        val s = settingsRepo.settings.value
        if (!s.autoFailover) return
        val now = System.currentTimeMillis()
        if (now - lastFailoverMs < 60_000L) return
        if (!failoverRunning.compareAndSet(false, true)) return
        try {
            if (api.version() == null) return
            val hasUrlSubs = settingsRepo.profiles.value.any { it.kind == "url" && it.url.isNotBlank() }
            val canEmergencySub = hasUrlSubs &&
                (now - lastEmergencySubUpdateMs >= 30 * 60_000L) &&
                (now - lastEmergencyEnqueueMs >= 2 * 60_000L)
            val outcome = NodeFailover.evaluateAndRecover(
                api = api,
                allowSubRefreshCheck = canEmergencySub
            )
            when (outcome) {
                is FailoverOutcome.Switched -> {
                    lastFailoverMs = System.currentTimeMillis()
                    scope.launch { refreshProxies(); refreshConnections() }
                    deliverTransientAlert("节点异常 · 已自动切换至 ${outcome.toNode} (${outcome.delayMs}ms)")
                }
                is FailoverOutcome.GroupReprobed -> {
                    lastFailoverMs = System.currentTimeMillis()
                    scope.launch { refreshProxies(); refreshConnections() }
                    deliverTransientAlert("节点异常 · 已重新优选 ${outcome.toLeaf}")
                }
                is FailoverOutcome.AllNodesDeadNeedsSubRefresh -> {
                    lastFailoverMs = System.currentTimeMillis()
                    lastEmergencyEnqueueMs = System.currentTimeMillis()
                    SubAutoUpdateScheduler.enqueueImmediate(
                        app,
                        reason = "all_nodes_dead",
                        switchToBest = true
                    )
                    deliverTransientAlert("全部节点失效 · 正在后台自动更新订阅…")
                }
                is FailoverOutcome.NoOp -> Unit
            }
        } finally {
            failoverRunning.set(false)
        }
    }

    fun setHandoffAlertEnabled(enabled: Boolean) {
        scope.launch {
            val next = settingsRepo.settings.value.copy(
                notifyNetworkSwitch = enabled,
                overlayNetworkSwitch = false
            )
            settingsRepo.updateSettings(next)
            core.syncNotifyFlag(enabled)
        }
    }

    fun setHandoffAlertMode(notify: Boolean, overlay: Boolean) {
        setHandoffAlertEnabled(notify || overlay)
    }

    fun setNotifyNetworkSwitch(enabled: Boolean) = setHandoffAlertEnabled(enabled)

    fun setOverlayNetworkSwitch(enabled: Boolean) = setHandoffAlertEnabled(enabled)

    fun boostBackgroundKeepAlive(includeDeviceIdle: Boolean = false, onDone: (Boolean) -> Unit = {}) {
        scope.launch {
            val ok = BackgroundKeepAlive.applyRootBackgroundAllow(app, includeDeviceIdle = includeDeviceIdle)
            onDone(ok)
        }
    }

    fun refreshStatus(light: Boolean = false) {
        val apiVersion = api.version()
        val running = apiVersion != null || core.status()
        val version = apiVersion ?: (if (running) api.version() ?: "" else "")
        val savedMode = settingsRepo.settings.value.mode
        val liveConfig = if (running) api.configs() else null
        val coreMode = liveConfig?.optString("mode") ?: savedMode
        // Sync WebUI <-> App pause state only when the live core is in direct mode,
        // so steady-state rule/global polling pays zero su overhead.
        val sharedPauseFlag = if (running && coreMode == "direct" && _coreState.value.rootOk) {
            core.pauseFlagState()
        } else {
            null
        }
        val (paused, effectiveMode) = resolvePauseState(
            running, coreMode, savedMode, sharedPauseFlag ?: settingsRepo.paused.value
        )
        if (settingsRepo.paused.value != paused) {
            settingsRepo.setPaused(paused)
        }
        val wasRunning = _coreState.value.coreRunning
        if (wasRunning && !running && !expectingStop) {
            // The TUN device disappears with the process, but its policy rules do not.
            // Left alone they blackhole every packet, so restore direct networking.
            core.cleanupStaleRouting()
            emitMessage("内核异常退出，已恢复直连")
            val crashMsg = "内核异常退出 · 已恢复直连，可重新开启代理"
            if (!isForeground && settingsRepo.settings.value.overlayNetworkSwitch) {
                HandoffOverlay.show(app, crashMsg, critical = true)
            }
            HandoffNotifier.show(app, crashMsg, critical = true)
        }
        val startedAt = when {
            !running -> 0L
            _coreState.value.startedAt > 0L -> _coreState.value.startedAt
            else -> core.coreStartEpochMs().takeIf { it > 0L } ?: System.currentTimeMillis()
        }
        if (running && !wasRunning) {
            if (isForeground) startStreams()
            refreshProxies()
            refreshConnections()
        }
        if (!running) {
            trafficJob?.cancel(); trafficJob = null
            logJob?.cancel(); logJob = null
            logFlushJob?.cancel(); logFlushJob = null
            _trafficState.update { it.copy(upSpeed = 0L, downSpeed = 0L) }
            _connectionsState.value = ConnectionsUiState()
        }
        _coreState.update {
            it.copy(
                coreRunning = running,
                version = version,
                mode = effectiveMode,
                paused = paused,
                startedAt = startedAt
            )
        }
        if (running) ensureUplinkBound(liveConfig)
        if (!light && running) {
            refreshProxies()
            refreshConnections()
        }
    }

    /**
     * Keeps Mihomo's outbound routing mode healthy:
     * - Preferred (mark-based routing: `routing-mark: 16777216` + kernel `pref 8920` -> Android
     *   Netd `pref 31000/22000`): ensures `interface-name` stays empty so outbound sockets follow
     *   default-route transitions in 0ms without stale SO_BINDTODEVICE ENETUNREACH errors.
     * - Fallback (custom configs without routing-mark or non-standard kernels): pins Android's
     *   current physical default uplink explicitly through the controller.
     */
    private fun ensureUplinkBound(liveConfig: org.json.JSONObject?) {
        val liveIface = liveConfig?.optString("interface-name").orEmpty()
        val uplink = NetworkRecovery.currentUplinkInterface(app)
        val markRouting = isMarkRoutingReadyCached(liveConfig)
        if (markRouting) {
            if (liveIface.isNotBlank() && api.setInterfaceName("")) {
                api.closeAllConnections()
                api.flushDnsCache()
            }
            return
        }
        if (!NetworkRecovery.isPhysicalUplink(uplink)) {
            if (liveIface.isNotBlank() && !NetworkRecovery.isPhysicalUplink(liveIface)) {
                api.setInterfaceName("")
            }
            return
        }
        if (liveIface == uplink) return
        if (api.setInterfaceName(uplink)) {
            api.closeAllConnections()
            api.flushDnsCache()
            val ipv4 = networkMonitor.currentSnapshot()
                ?.takeIf { it.interfaceName == uplink }
                ?.ipv4
                .orEmpty()
            if (ipv4.isNotBlank()) core.writeLastUplink("$uplink|$ipv4")
        }
    }

    /** Aligns outbound routing mode immediately after start or live config reload. */
    private fun alignOutboundRouting(): Boolean {
        invalidateMarkRoutingCache()
        core.syncSelfBypass()
        val liveCfg = api.configs()
        if (isMarkRoutingReadyCached(liveCfg, force = true)) {
            val liveIface = liveCfg?.optString("interface-name").orEmpty()
            return liveIface.isBlank() || api.setInterfaceName("")
        }
        val uplink = NetworkRecovery.currentUplinkInterface(app)
        if (!NetworkRecovery.isPhysicalUplink(uplink)) return false
        return api.setInterfaceName(uplink)
    }

    fun refreshAll() {
        scope.launch {
            refreshStatus()
            refreshProxies()
        }
    }

    private fun resolveUids(packages: Set<String>): Set<Int> {
        val pm = app.packageManager
        return packages.mapNotNull { p ->
            runCatching { pm.getApplicationInfo(p, 0).uid }.getOrNull()
        }.toSet()
    }

    private fun writeValidated(yaml: String): Boolean {
        val (ok, out) = core.validateConfig(yaml)
        if (!ok) {
            emitMessage("配置校验未通过：" + CoreManager.readableValidationError(out).take(160))
            return false
        }
        if (!core.writeConfig(yaml)) {
            emitMessage("写入配置失败")
            return false
        }
        // WebUI / module scripts read this file for controller auth.
        core.pushSecret(settingsRepo.secret)
        return true
    }

    /**
     * Policy override for a snapshot, or null when it must not override anything.
     * An unknown transport is not evidence of cellular, so it keeps the saved mode.
     */
    private fun policyOverride(snapshot: com.mihomo.tproxy.core.NetworkSnapshot): String? {
        if (snapshot.transportLabel == "网络") return null
        return WifiPolicy.resolve(
            snapshot.transportLabel == "Wi-Fi", snapshot.ssid, settingsRepo.settings.value
        )
    }

    private fun desiredMode(): String {
        if (manualModeOverride) return settingsRepo.settings.value.mode
        val override = networkMonitor.currentSnapshot()?.let(::enrichSnapshot)?.let(::policyOverride)
        return override ?: settingsRepo.settings.value.mode
    }

    private fun applyNetworkPolicy(snapshot: com.mihomo.tproxy.core.NetworkSnapshot) {
        if (settingsRepo.paused.value || manualModeOverride) return
        // null means no policy override (including an unreadable SSID): restore the
        // user's saved default rather than keeping the previous network's override.
        val mode = policyOverride(snapshot) ?: settingsRepo.settings.value.mode
        if (api.setMode(mode)) _coreState.update { it.copy(mode = mode, paused = false) }
    }

    private fun applyCurrentNetworkPolicy() {
        networkMonitor.currentSnapshot()?.let(::enrichSnapshot)?.let(::applyNetworkPolicy)
    }

    /**
     * Persists Wi-Fi / scenario policy fields without rewriting config.yaml or
     * triggering a disruptive Mihomo hot reload (these fields do not affect YAML).
     */
    fun updateWifiPolicy(s: ProxySettings) {
        scope.launch {
            manualModeOverride = false
            settingsRepo.updateSettings(s)
            if (api.version() != null || core.status()) {
                applyCurrentNetworkPolicy()
            }
        }
    }

    /** Must be called while holding [engineMutex]. */
    private suspend fun startEngineLocked(): Boolean {
        if (api.version() == null && !core.status()) {
            val yaml = profileRepo.composeActive(::resolveUids)
            if (!writeValidated(yaml)) return false
            core.syncTetherMode(settingsRepo.settings.value.tetherMode, applyNow = false)
            val r = core.start()
            if (!r.ok) {
                emitMessage("启动失败: " + r.message)
                return false
            }
            var ok = false
            for (i in 0 until 40) {
                if (api.version() != null) { ok = true; break }
                delay(120)
            }
            if (!ok) {
                emitMessage("内核未响应，请查看日志")
                // It may have created the TUN and rules before failing to answer; stop
                // so the device keeps working on direct networking.
                expectingStop = true
                try { core.stop() } finally { expectingStop = false }
                return false
            }
            settingsRepo.setPaused(false)
            core.clearPauseFlag()
            // Align outbound routing (zero-lag mark-based default route or fallback pinning).
            alignOutboundRouting()
            networkMonitor.currentSnapshot()?.let { snap ->
                if (NetworkRecovery.isPhysicalUplink(snap.interfaceName) && snap.ipv4.isNotBlank()) {
                    core.writeLastUplink("${snap.interfaceName}|${snap.ipv4}")
                }
            }
            val mode = desiredMode()
            api.setMode(mode)
            _coreState.update { it.copy(startedAt = System.currentTimeMillis(), paused = false, mode = mode) }
            if (isForeground) startStreams()
            refreshProxies()
            return true
        }
        return true
    }

    /** Idempotent automation entry: start/resume must never accidentally pause a live core. */
    fun startProxy(onComplete: () -> Unit = {}) {
        scope.launch {
            engineMutex.withLock {
                _coreState.update { it.copy(busy = true) }
                try {
                    if (!RootShell.hasRoot()) {
                        emitMessage("未获得 Root 权限，请先打开应用授权")
                        return@withLock
                    }
                    if (!ensureInstalled()) return@withLock
                    val running = api.version() != null || core.status()
                    if (!running) {
                        startEngineLocked()
                    } else if (settingsRepo.paused.value || core.pauseFlagState() == true) {
                        if (api.setMode(desiredMode())) {
                            settingsRepo.setPaused(false)
                            core.clearPauseFlag()
                        }
                    }
                    refreshStatus(light = true)
                } finally {
                    _coreState.update { it.copy(busy = false) }
                    onComplete()
                }
            }
        }
    }

    /** Idempotent pause: only changes a running, unpaused proxy to direct mode. */
    fun pauseProxy(onComplete: () -> Unit = {}) {
        scope.launch {
            engineMutex.withLock {
                try {
                    val running = api.version() != null || core.status()
                    if (running && !settingsRepo.paused.value && api.setMode("direct")) {
                        settingsRepo.setPaused(true)
                        core.setPauseFlag(settingsRepo.settings.value.mode)
                    }
                    refreshStatus(light = true)
                } finally {
                    onComplete()
                }
            }
        }
    }

    fun resumeProxy(onComplete: () -> Unit = {}) = startProxy(onComplete)

    fun toggleProxy(onComplete: () -> Unit = {}) {
        scope.launch {
            engineMutex.withLock {
                _coreState.update { it.copy(busy = true) }
                try {
                    val running = api.version() != null || core.status()
                    if (!running) {
                        settingsRepo.setPaused(false)
                        core.clearPauseFlag()
                        startEngineLocked()
                    } else {
                        val liveMode = api.configs()?.optString("mode").orEmpty()
                        val paused = liveMode == "direct" &&
                            (_coreState.value.paused || settingsRepo.paused.value || core.pauseFlagState() == true)
                        val target = if (paused) desiredMode() else "direct"
                        val ok = api.setMode(target)
                        if (ok) {
                            settingsRepo.setPaused(!paused)
                            if (paused) core.clearPauseFlag()
                            else core.setPauseFlag(settingsRepo.settings.value.mode)
                        }
                    }
                    refreshStatus(light = true)
                } finally {
                    _coreState.update { it.copy(busy = false) }
                    onComplete()
                }
            }
        }
    }

    fun stopCore(onComplete: () -> Unit = {}) {
        scope.launch {
            engineMutex.withLock {
                expectingStop = true
                try {
                    settingsRepo.setPaused(false)
                    core.clearPauseFlag()
                    persistTrafficNow()
                    core.stop()
                    _trafficState.update { it.copy(upSpeed = 0L, downSpeed = 0L) }
                    _proxiesState.value = ProxiesUiState()
                    _connectionsState.value = ConnectionsUiState()
                    _outboundIpState.value = OutboundIpState()
                    lastIpNodeKey = ""
                    lastIpProbeMs = 0L
                    _coreState.update {
                        it.copy(
                            coreRunning = false,
                            paused = false,
                            startedAt = 0L,
                            lastNetworkEvent = "",
                            mode = settingsRepo.settings.value.mode
                        )
                    }
                } finally {
                    expectingStop = false
                    onComplete()
                }
            }
        }
    }

    fun restartCore() {
        scope.launch {
            engineMutex.withLock {
                _coreState.update { it.copy(busy = true) }
                expectingStop = true
                try {
                    settingsRepo.setPaused(false)
                    core.clearPauseFlag()
                    core.stop()
                } finally {
                    expectingStop = false
                }
                try {
                    delay(300)
                    if (!startEngineLocked()) emitMessage("重启失败")
                    refreshStatus()
                } finally {
                    _coreState.update { it.copy(busy = false) }
                }
            }
        }
    }

    fun setMode(mode: String, onComplete: () -> Unit = {}) {
        scope.launch {
            try {
                manualModeOverride = true
                settingsRepo.setPaused(false)
                core.clearPauseFlag()
                val next = settingsRepo.settings.value.copy(mode = mode)
                settingsRepo.updateSettings(next)
                if (api.version() != null || core.status()) api.setMode(mode)
                _coreState.update { it.copy(mode = mode, paused = false) }
            } finally {
                onComplete()
            }
        }
    }

    private fun previousConfigRestore(previous: String): Boolean {
        if (previous.isBlank()) return false
        return core.writeConfig(previous)
    }

    fun applySettings(s: ProxySettings, onComplete: (Boolean) -> Unit = {}) {
        scope.launch {
            val saved = applySettingsSuspend(s)
            onComplete(saved)
        }
    }

    suspend fun applySettingsSuspend(s: ProxySettings): Boolean = engineMutex.withLock {
        val prevSettings = settingsRepo.settings.value
        if (prevSettings.wifiPolicyEnabled != s.wifiPolicyEnabled ||
            prevSettings.wifiPolicyMode != s.wifiPolicyMode ||
            prevSettings.wifiBlacklist != s.wifiBlacklist ||
            prevSettings.wifiWhitelist != s.wifiWhitelist ||
            prevSettings.proxyOnNonWifi != s.proxyOnNonWifi ||
            prevSettings.nonWifiMode != s.nonWifiMode
        ) manualModeOverride = false
        val running = api.version() != null || core.status()
        val tetherOnlyChange = prevSettings.copy(tetherMode = s.tetherMode) == s &&
            !(s.perAppEnabled && s.perAppWhitelist)
        if (tetherOnlyChange) {
            settingsRepo.updateSettings(s)
            if (core.binaryExists() || running) {
                core.syncTetherMode(s.tetherMode, applyNow = running)
            }
            return@withLock true
        }
        val previous = if (running) core.readConfig() else ""
        // Without an installed core there is nothing to validate against; settings
        // must still be savable before the first install.
        if (!running && !core.binaryExists()) {
            settingsRepo.updateSettings(s)
            return@withLock true
        }
        // Validate the candidate itself. Persisting first would allow a bad rule
        // or broken profile to poison the next cold start even after a rollback.
        val yaml = profileRepo.composeActive(s, ::resolveUids)
        if (!writeValidated(yaml)) return@withLock false
        if (!running) {
            settingsRepo.updateSettings(s)
            core.syncTetherMode(s.tetherMode, applyNow = false)
            emitMessage("设置已保存，启动内核后生效")
            return@withLock true
        }
        val uplink = NetworkRecovery.currentUplinkInterface(app)
        val markRouting = isMarkRoutingReadyCached(api.configs(), force = true)
        val reloadPath = core.prepareReloadConfig(uplink, markRouting)
        val reloaded = try {
            api.reloadConfig(reloadPath)
        } finally {
            core.cleanupReloadConfig()
        }
        if (reloaded) {
            settingsRepo.updateSettings(s)
            alignOutboundRouting()
            core.syncIpv6()
            core.syncTetherMode(s.tetherMode, applyNow = true)
            val dnsOrFakeIpChanged = prevSettings.dnsPreset != s.dnsPreset ||
                prevSettings.customDns != s.customDns ||
                prevSettings.ipv6 != s.ipv6 ||
                prevSettings.adBlock != s.adBlock
            val routingChanged = dnsOrFakeIpChanged ||
                prevSettings.rulePreset != s.rulePreset ||
                prevSettings.perAppEnabled != s.perAppEnabled ||
                prevSettings.perAppWhitelist != s.perAppWhitelist ||
                prevSettings.perAppPackages != s.perAppPackages ||
                prevSettings.customRulesTop != s.customRulesTop ||
                prevSettings.customRulesBottom != s.customRulesBottom
            if (routingChanged) {
                api.closeAllConnections()
                api.flushDnsCache()
            }
            if (dnsOrFakeIpChanged) {
                api.flushFakeIpCache()
            }
            if (settingsRepo.paused.value) api.setMode("direct") else applyCurrentNetworkPolicy()
            return@withLock true
        }
        // Keep the running and persisted configuration aligned. The new settings
        // are committed only after a successful hot reload, never merely queued.
        val recovered = previousConfigRestore(previous) && run {
            val rollbackPath = core.prepareReloadConfig(uplink, markRouting)
            try { api.reloadConfig(rollbackPath) } finally { core.cleanupReloadConfig() }
        }
        if (recovered) alignOutboundRouting()
        emitMessage(
            if (recovered) "热重载失败，修改未保存；已恢复上一份可用配置"
            else "热重载失败，修改未保存；请重启内核后再试"
        )
        false
    }

    fun setBootStart(enabled: Boolean) {
        scope.launch {
            val next = settingsRepo.settings.value.copy(bootStart = enabled)
            settingsRepo.updateSettings(next)
            core.setBootStart(enabled, next)
        }
    }

    fun activateProfile(id: String) {
        settingsRepo.setActiveId(id)
        scope.launch {
            engineMutex.withLock {
                _coreState.update { it.copy(busy = true) }
                try {
                    val name = settingsRepo.profile(id)?.name ?: ""
                    if (api.version() == null && !core.status()) {
                        if (startEngineLocked()) emitMessage("已切换到「$name」") else emitMessage("启动失败，请查看日志")
                        return@withLock
                    }
                    val yaml = profileRepo.composeActive(::resolveUids)
                    if (!writeValidated(yaml)) {
                        emitMessage("切换失败：新配置未通过校验，已保留原配置")
                        return@withLock
                    }
                    val uplink = NetworkRecovery.currentUplinkInterface(app)
                    val markRouting = isMarkRoutingReadyCached(api.configs(), force = true)
                    val reloadPath = core.prepareReloadConfig(uplink, markRouting)
                    val reloaded = try {
                        api.reloadConfig(reloadPath)
                    } finally {
                        core.cleanupReloadConfig()
                    }
                    delay(600)
                    if (!reloaded) {
                        expectingStop = true
                        try { core.stop() } finally { expectingStop = false }
                        delay(400)
                        if (!startEngineLocked()) {
                            emitMessage("切换失败：内核重启失败")
                            return@withLock
                        }
                    }
                    settingsRepo.setPaused(false)
                    core.clearPauseFlag()
                    // Re-verify mark bypass (or fallback pin) and sync IPv6/tether rules after reload.
                    if (reloaded) {
                        alignOutboundRouting()
                        core.syncIpv6()
                        core.syncTetherMode(settingsRepo.settings.value.tetherMode, applyNow = true)
                        api.closeAllConnections()
                        api.flushDnsCache()
                    }
                    val mode = desiredMode()
                    val modeApplied = api.setMode(mode)
                    delay(300)
                    refreshProxies()
                    if (modeApplied) _coreState.update { it.copy(mode = mode, paused = false) }
                    emitMessage("已切换到「$name」· ${_proxiesState.value.nodes.size} 个节点")
                } finally {
                    _coreState.update { it.copy(busy = false) }
                }
            }
        }
    }

    fun refreshProxies() {
        val j = api.proxies()?.optJSONObject("proxies") ?: return
        val groups = mutableListOf<GroupInfo>()
        val nodes = mutableListOf<NodeInfo>()
        val it = j.keys()
        while (it.hasNext()) {
            val name = it.next()
            val o = j.optJSONObject(name) ?: continue
            val type = o.optString("type")
            val all = o.optJSONArray("all")
            if (all != null) {
                val members = (0 until all.length()).map { i -> all.optString(i) }
                groups += GroupInfo(name = name, type = type, now = o.optString("now"), nodes = members)
            } else {
                val history = o.optJSONArray("history")
                var d = 0
                var alive = o.optBoolean("alive", true)
                if (history != null && history.length() > 0) {
                    val last = history.optJSONObject(history.length() - 1)
                    d = last?.optInt("delay", 0) ?: 0
                    alive = d > 0
                }
                nodes += NodeInfo(name = name, type = type, delay = d, alive = alive, udp = o.optBoolean("udp", false))
            }
        }
        val order = { g: GroupInfo ->
            when {
                g.name == ConfigComposer.TARGET -> 0
                g.name == "GLOBAL" -> 9
                g.type == "Selector" -> 1
                g.name == ConfigComposer.AUTO -> 2
                else -> 3
            }
        }
        _proxiesState.value = ProxiesUiState(groups = groups.sortedBy(order), nodes = nodes)
        profileRepo.syncMergedNodeCount(nodes.size)
        maybeCalibrateOutboundIp()
    }

    private fun resolveActiveLeafNode(groups: List<GroupInfo>): String {
        val group = groups.firstOrNull { it.name == ConfigComposer.TARGET }
            ?: groups.firstOrNull { it.type == "Selector" && it.name != "GLOBAL" }
            ?: groups.firstOrNull()
        var current = group?.now ?: ""
        var guard = 0
        while (guard < 3) {
            val nested = groups.firstOrNull { it.name == current }
            if (nested == null || nested.now.isBlank() || nested.now == current) break
            current = nested.now
            guard++
        }
        return current
    }

    private fun maybeCalibrateOutboundIp() {
        val st = _coreState.value
        if (!isForeground || !st.connected || st.mode == "direct") return
        val leaf = resolveActiveLeafNode(_proxiesState.value.groups)
        if (leaf.isBlank() || leaf.equals("DIRECT", ignoreCase = true)) return
        val now = System.currentTimeMillis()
        val sameNode = leaf == lastIpNodeKey
        if (sameNode && (_outboundIpState.value.countryCode.isNotBlank() || now - lastIpProbeMs < 15_000L)) {
            return
        }
        if (_outboundIpState.value.loading) return
        lastIpNodeKey = leaf
        lastIpProbeMs = now
        checkOutboundIp()
    }

    fun selectNode(group: String, node: String) {
        scope.launch {
            api.select(group, node)
            lastIpNodeKey = ""
            _outboundIpState.value = OutboundIpState()
            delay(120)
            refreshProxies()
            emitMessage("已切换: $node")
        }
    }

    /** Returns the active main selector group name for third-party or generated configs. */
    fun activeMainGroupName(): String {
        val groups = _proxiesState.value.groups
        groups.firstOrNull { it.name == ConfigComposer.TARGET }?.let { return it.name }
        groups.firstOrNull { it.type == "Selector" && it.name != "GLOBAL" }?.let { return it.name }
        val active = settingsRepo.profile(settingsRepo.activeId.value)
        if (active != null && !active.isMerge && active.content.isNotBlank()) {
            ConfigComposer.mainTarget(active.content)?.let { return it }
        }
        return ConfigComposer.TARGET
    }

    fun speedTestAll() {
        scope.launch {
            if (_proxiesState.value.groups.isEmpty()) refreshProxies()
            val group = _proxiesState.value.groups.firstOrNull { it.name == ConfigComposer.TARGET }
                ?: _proxiesState.value.groups.firstOrNull { it.type == "Selector" && it.name != "GLOBAL" }
            if (group == null) {
                emitMessage(if (coreReachable()) "还没有可测速的策略组，请先导入订阅" else "内核未启动，请先开启代理")
                return@launch
            }
            launchSpeedTest(group.name, autoSelectBest = true)
        }
    }

    fun speedTestGroup(groupName: String, autoSelectBest: Boolean = false) {
        scope.launch { launchSpeedTest(groupName, autoSelectBest) }
    }

    /**
     * Collects the facts that actually matter when the proxy "looks running but nothing works":
     * bound interface vs Android's uplink, leftover policy rules, foreign TUN devices, log size.
     */
    /** Persist a custom rule and atomically validate/reload the composed config. */
    fun settingsSnapshot(): com.mihomo.tproxy.model.ProxySettings = settingsRepo.settings.value

    fun saveCustomRule(rule: com.mihomo.tproxy.model.EffectiveRule, onComplete: (Boolean) -> Unit = {}) {
        val s = settingsRepo.settings.value
        val line = rule.storageLine
        val top = s.customRulesTop.lineSequence().filter { it.isNotBlank() && it != line }.toList()
        val bottom = s.customRulesBottom.lineSequence().filter { it.isNotBlank() && it != line }.toList()
        val next = if (rule.position == com.mihomo.tproxy.model.CustomRulePosition.BOTTOM) {
            s.copy(customRulesTop = top.joinToString("\n"), customRulesBottom = (bottom + line).joinToString("\n"))
        } else {
            s.copy(customRulesTop = (listOf(line) + top).joinToString("\n"), customRulesBottom = bottom.joinToString("\n"))
        }
        applySettings(next, onComplete)
    }

    fun deleteCustomRule(rule: com.mihomo.tproxy.model.EffectiveRule, onComplete: (Boolean) -> Unit = {}) {
        val s = settingsRepo.settings.value
        val line = rule.storageLine
        val next = s.copy(
            customRulesTop = s.customRulesTop.lineSequence().filter { it.isNotBlank() && it != line }.joinToString("\n"),
            customRulesBottom = s.customRulesBottom.lineSequence().filter { it.isNotBlank() && it != line }.joinToString("\n")
        )
        applySettings(next, onComplete)
    }

    fun refreshDiagnostics() {
        scope.launch {
            _diagnosticsState.update { it.copy(loading = true) }
            val uplink = NetworkRecovery.currentUplinkInterface(app)
            val liveCfg = api.configs()
            val bound = liveCfg?.optString("interface-name").orEmpty()
            val routingMark = liveCfg?.optInt("routing-mark", 0) ?: 0
            val tunStack = liveCfg?.optJSONObject("tun")?.optString("stack").orEmpty()
            val dir = CoreManager.DIR
            val sh = RootShell.exec(
                "D=" + dir + "; " +
                    "echo core=\$(cat \$D/.version 2>/dev/null); " +
                    "echo running=\$(sh \$D/ctl.sh status 2>/dev/null); " +
                    "echo rules=\$(ip rule show 2>/dev/null | grep -c 'lookup 2022'); " +
                    "echo selfbypass=\$(ip rule show 2>/dev/null | grep -q '^8920:' && echo active || echo off); " +
                    "echo routes=\$(ip route show table 2022 2>/dev/null | wc -l | tr -d ' '); " +
                    "echo tun=\$(ip -o link show 2>/dev/null | cut -d: -f2 | cut -d@ -f1 | tr -d ' ' | grep -E '^(tun|utun|wg|sing)' | grep -vx 'tunl0' | tr '\\n' ','); " +
                    "echo tmode=\$(cat \$D/tether_mode 2>/dev/null || echo proxy); " +
                    "echo tif=\$({ ip rule show 2>/dev/null; ip -6 rule show 2>/dev/null; } | grep -E '^(1[89][0-9]{3}|2[01][0-9]{3}):' | sed -n 's/.* iif \\([^ ]*\\).*/\\1/p' | grep -Ev '^(lo|mihomo0|tun|utun|dummy|abd_)' | sort -u | tr '\\n' ','); " +
                    "echo ipv6blk=\$(ip6tables -C OUTPUT -o mihomo0 -j REJECT --reject-with icmp6-port-unreachable 2>/dev/null && echo active || echo off); " +
                    "echo abd=\$({ ip link show abd_dns >/dev/null 2>&1 || pgrep -x abd >/dev/null 2>&1; } && echo running || echo none); " +
                    "echo abdscope=\$(grep -q '^scope all' /data/adb/adblocker/settings 2>/dev/null && echo all || echo scoped); " +
                    "echo logkb=\$(( \$(wc -c < \$D/logs/core.log 2>/dev/null || echo 0) / 1024 )); " +
                    "echo backup=\$(test -s \$D/bin/mihomo.prev.gz && echo yes || echo no); " +
                    "echo ctl=\$(sha256sum \$D/ctl.sh 2>/dev/null | cut -c1-12); " +
                    "echo valerr=\$(head -n 1 \$D/logs/validate.log 2>/dev/null | tr -d '\\r')",
                25
            ).out
            val kv = sh.lines().mapNotNull { line ->
                val i = line.indexOf('=')
                if (i <= 0) null else line.substring(0, i) to line.substring(i + 1).trim()
            }.toMap()
            val tetherModeLabel = when (kv["tmode"].orEmpty().ifBlank { settingsRepo.settings.value.tetherMode }) {
                "bypass" -> "绕过直连 (bypass)"
                "off" -> "关闭 (off)"
                else -> "共享代理 (proxy)"
            }
            val tetherIfaces = kv["tif"].orEmpty().trimEnd(',')
            val tetherRow = if (tetherIfaces.isBlank()) "$tetherModeLabel · 未开启热点/USB共享"
                else "$tetherModeLabel · 活动网卡: $tetherIfaces"
            val markRoutingActive = kv["selfbypass"] == "active" && routingMark == NetworkRecovery.SELF_ROUTING_MARK
            val outboundRoutingRow = when {
                markRoutingActive && bound.isBlank() ->
                    "标记跟随系统默认路由（零延迟 · 当前 ${uplink.ifBlank { "-" }}）"
                bound.isNotBlank() && uplink.isNotBlank() && bound != uplink ->
                    "显式绑定网卡 ($bound · 与当前 $uplink 不一致)"
                bound.isNotBlank() ->
                    "显式绑定网卡 ($bound)"
                else -> "未绑定（建议重启内核）"
            }
            val effectiveStack = tunStack.ifBlank { settingsRepo.settings.value.tunStack }
            val tunStackRow = if (effectiveStack.equals("system", ignoreCase = true)) {
                "$effectiveStack（建议改为 Mixed 以提升 UDP 兼容性）"
            } else {
                effectiveStack
            }
            val abdRow = when {
                kv["abd"] != "running" -> "无"
                kv["abdscope"] == "all" ->
                    "ADBlocker 运行中（全局过滤中 · 建议改为自选应用或排除微信/抖音/TunClash）"
                else -> "ADBlocker 运行中（兼容共存）"
            }
            val rows = buildList {
                add("应用版本" to BuildConfig.VERSION_NAME)
                add("内核版本" to kv["core"].orEmpty().ifBlank { core.installedVersion().ifBlank { "-" } })
                add("内核状态" to if (api.version() != null) "运行中（API 正常）" else kv["running"].orEmpty().ifBlank { "未运行" })
                add("内置内核" to bundledCoreVersion)
                add("Android 当前网络" to uplink.ifBlank { "-" })
                add("内核出站路由" to outboundRoutingRow)
                add("TUN 协议栈" to tunStackRow)
                add("热点 / USB 共享" to tetherRow)
                add("IPv6 隧道拦截" to if (kv["ipv6blk"] == "active") "已生效（防 IPv6 卡顿，不影响 VoLTE）" else "未启用")
                add("策略规则数（table 2022）" to kv["rules"].orEmpty())
                add("路由数（table 2022）" to kv["routes"].orEmpty())
                add("其它 TUN 设备" to kv["tun"].orEmpty().trimEnd(',').ifBlank { "无" })
                add("第三方广告拦截" to abdRow)
                add(
                    "后台电池策略" to if (BackgroundKeepAlive.isIgnoringBatteryOptimizations(app)) {
                        "无限制（推荐）"
                    } else {
                        "受系统省电限制（建议设为无限制）"
                    }
                )
                val curSettings = settingsRepo.settings.value
                val handoffOn = curSettings.notifyNetworkSwitch || curSettings.overlayNetworkSwitch
                add(
                    "切网提醒通道" to when {
                        !handoffOn -> "已关闭"
                        HandoffNotifier.canPostPromoted(app) && HandoffNotifier.hasPermission(app) ->
                            "自动适配 · 系统灵动岛 / 实时胶囊"
                        HandoffNotifier.canPostPromoted(app) ->
                            "待授予系统通知权限"
                        BackgroundKeepAlive.canDrawOverlays(app) ->
                            "自动适配 · 跨应用悬浮胶囊"
                        HandoffNotifier.hasPermission(app) ->
                            "系统轻通知（授予悬浮窗可升级顶部胶囊）"
                        else -> "缺少通知 / 悬浮窗权限"
                    }
                )
                add(
                    "订阅自动更新" to if (curSettings.subUpdateHours > 0) {
                        "已开启（每 ${curSettings.subUpdateHours} 小时）"
                    } else {
                        "已关闭"
                    }
                )
                add(
                    "节点异常自切" to if (curSettings.autoFailover) {
                        "已开启（支持全节点失效联动拉订阅）"
                    } else {
                        "已关闭"
                    }
                )
                add("内核日志大小" to (kv["logkb"]?.toLongOrNull()?.let { "${it} KB" } ?: "-"))
                add("回滚备份" to if (kv["backup"] == "yes") "已保留" else "无")
                add("ctl.sh 校验值" to kv["ctl"].orEmpty())
                add("最近配置校验" to kv["valerr"].orEmpty().ifBlank { "正常" })
            }
            _diagnosticsState.update { DiagnosticsUiState(loading = false, rows = rows, loadedAt = System.currentTimeMillis()) }
        }
    }

    fun exportDiagnosticsReport(onReady: (String) -> Unit) {
        val s = _diagnosticsState.value
        val text = buildString {
            appendLine("TunClash 诊断报告")
            appendLine("生成时间: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            s.rows.forEach { (k, v) -> appendLine("$k: $v") }
        }
        scope.launch { onReady(text) }
    }

    fun cancelSpeedTest() {
        val job = speedTestJob
        if (job == null || !job.isActive) return
        job.cancel()
        speedTestJob = null
        _speedTestState.value = SpeedTestState()
        emitMessage("已取消测速")
    }

    private fun coreReachable(): Boolean = api.version() != null || core.status()

    /**
     * Resolves a policy group into its real leaf nodes.
     *
     * mihomo's `/group/{name}/delay` recurses into nested groups (选择组 → 自动选择 → 地区组 …),
     * so one click used to re-test the same nodes several times over and could blow the whole
     * round's deadline. Walking the tree here lets us test each leaf exactly once and show
     * real progress.
     */
    internal fun leafNodesOf(groupName: String): List<String> {
        val groups = _proxiesState.value.groups.associateBy { it.name }
        val leaves = LinkedHashSet<String>()
        val guard = HashSet<String>()
        fun walk(name: String, depth: Int) {
            if (depth > 4 || !guard.add(name)) return
            val nested = groups[name]
            if (nested == null) {
                if (name.isNotBlank() && !ConfigComposer.isJunkNode(name)) leaves += name
            } else {
                nested.nodes.forEach { walk(it, depth + 1) }
            }
        }
        walk(groupName, 0)
        return leaves.filter { it != "DIRECT" && it != "REJECT" && it != "GLOBAL" }
    }

    private suspend fun launchSpeedTest(groupName: String, autoSelectBest: Boolean) {
        speedTestJob?.cancel()
        val job = scope.launch { runSpeedTest(groupName, autoSelectBest) }
        speedTestJob = job
        job.join()
    }

    /** Tests [groupName]'s leaf nodes in parallel (bounded), reporting progress as it goes. */
    private suspend fun runSpeedTest(groupName: String, autoSelectBest: Boolean) = coroutineScope {
        if (groupName.isBlank()) {
            emitMessage("请先选择要测速的策略组")
            return@coroutineScope
        }
        if (_proxiesState.value.groups.isEmpty()) refreshProxies()
        val targets = leafNodesOf(groupName)
        if (targets.isEmpty()) {
            emitMessage("策略组「$groupName」里没有可测速的节点")
            return@coroutineScope
        }
        _speedTestState.value = SpeedTestState(running = true, groupName = groupName, total = targets.size)
        val delays = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val pendingNodeUpdates = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val bestLock = Any()
        var doneCount = 0
        var fastestNode = ""
        var fastestDelay = 0
        val semaphore = Semaphore(SPEED_TEST_CONCURRENCY)
        val startedAt = System.currentTimeMillis()

        fun flushPendingNodes() {
            if (pendingNodeUpdates.isEmpty()) return
            val batch = HashMap<String, Int>()
            val it = pendingNodeUpdates.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                batch[entry.key] = entry.value
                it.remove()
            }
            if (batch.isEmpty()) return
            _proxiesState.update { st ->
                st.copy(nodes = st.nodes.map { n ->
                    val d = batch[n.name]
                    if (d != null) n.copy(delay = d, alive = d > 0) else n
                })
            }
        }

        val flusher = launch {
            while (isActive) {
                delay(150L)
                flushPendingNodes()
            }
        }
        try {
            targets.map { node ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        val ms = api.delay(node, timeoutMs = SPEED_TEST_TIMEOUT_MS)
                        if (ms > 0) delays[node] = ms
                        pendingNodeUpdates[node] = if (ms > 0) ms else 0
                        val progress = synchronized(bestLock) {
                            doneCount++
                            if (ms > 0 && (fastestDelay == 0 || ms < fastestDelay)) {
                                fastestDelay = ms
                                fastestNode = node
                            }
                            Triple(doneCount, fastestNode, fastestDelay)
                        }
                        _speedTestState.update {
                            it.copy(
                                done = progress.first,
                                alive = delays.size,
                                fastestNode = progress.second,
                                fastestDelay = progress.third
                            )
                        }
                    }
                }
            }.awaitAll()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } finally {
            flusher.cancel()
            flushPendingNodes()
        }
        if (!isActive) return@coroutineScope
        val best = delays.minByOrNull { it.value }
        _speedTestState.value = SpeedTestState(
            running = false,
            groupName = groupName,
            done = targets.size,
            total = targets.size,
            alive = delays.size,
            fastestNode = best?.key.orEmpty(),
            fastestDelay = best?.value ?: 0
        )
        val elapsedSec = ((System.currentTimeMillis() - startedAt) / 1000.0)
        if (best == null) {
            emitMessage("全部节点超时（${"%.1f".format(elapsedSec)}s），请检查订阅或网络")
            return@coroutineScope
        }
        if (autoSelectBest) {
            val selected = selectBestInGroup(groupName, best.key)
            if (selected) {
                delay(200)
                refreshProxies()
                emitMessage("已自动选择最快节点：${best.key} · ${best.value}ms")
            } else {
                emitMessage("测速完成：最快 ${best.key} · ${best.value}ms（当前策略组无法直接切换）")
            }
        } else {
            emitMessage("测速完成：${delays.size}/${targets.size} 可用 · 最快 ${best.value}ms")
        }
    }

    /** Selects [leafNode] directly in [groupName] or via its containing child group when nested. */
    private fun selectBestInGroup(groupName: String, leafNode: String): Boolean {
        val groups = _proxiesState.value.groups.associateBy { it.name }
        val group = groups[groupName] ?: return api.select(groupName, leafNode)
        if (leafNode in group.nodes) {
            return api.select(groupName, leafNode)
        }
        for (member in group.nodes) {
            val child = groups[member] ?: continue
            if (leafNode in child.nodes) {
                return if (child.type == "Selector") {
                    api.select(child.name, leafNode) && api.select(groupName, child.name)
                } else {
                    api.select(groupName, child.name)
                }
            }
        }
        return false
    }

    fun testSingleNode(nodeName: String) {
        if (nodeName.isBlank() || nodeName in _testingNodes.value) return
        scope.launch {
            _testingNodes.update { it + nodeName }
            try {
                val d = api.delay(nodeName, timeoutMs = 3000)
                _proxiesState.update { st ->
                    st.copy(nodes = st.nodes.map { n ->
                        if (n.name == nodeName) n.copy(delay = d, alive = d > 0) else n
                    })
                }
                if (d > 0) emitMessage("$nodeName · ${d}ms") else emitMessage("$nodeName 超时")
            } finally {
                _testingNodes.update { it - nodeName }
            }
        }
    }

    private val uidAppCache = java.util.concurrent.ConcurrentHashMap<Int, Pair<String, String>>()
    private val pkgLabelCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile private var ensuredFindProcess = false

    private fun appLabelForPackage(pkg: String): String {
        if (pkg.isBlank()) return ""
        pkgLabelCache[pkg]?.let { return it }
        val label = runCatching {
            val pm = app.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().trim()
        }.getOrDefault("")
        if (pkgLabelCache.size > 512) pkgLabelCache.clear()
        pkgLabelCache[pkg] = label
        return label
    }

    private fun resolveConnectionApp(uid: Int?, packageName: String): Pair<String, String> {
        if (packageName.isNotBlank()) {
            return packageName to appLabelForPackage(packageName)
        }
        if (uid == null || uid <= 0) return "" to ""
        uidAppCache[uid]?.let { return it }
        val resolved: Pair<String, String> = when (uid) {
            1000 -> "" to "Android 系统"
            1001 -> "" to "电话服务"
            1051 -> "" to "系统 DNS"
            1073 -> "" to "系统网络"
            2000 -> "" to "ADB Shell"
            else -> {
                val pm = app.packageManager
                val pkgs = runCatching { pm.getPackagesForUid(uid) }.getOrNull()
                    ?: if (uid >= 100_000) runCatching { pm.getPackagesForUid(uid % 100_000) }.getOrNull() else null
                val pkg = pkgs?.firstOrNull().orEmpty()
                if (pkg.isNotBlank()) pkg to appLabelForPackage(pkg) else "" to ""
            }
        }
        if (uidAppCache.size > 512) uidAppCache.clear()
        uidAppCache[uid] = resolved
        return resolved
    }

    fun refreshConnections() {
        if (!ensuredFindProcess && _coreState.value.coreRunning) {
            val cur = api.configs()?.optString("find-process-mode").orEmpty()
            if (cur.isNotBlank()) {
                if (!cur.equals("always", ignoreCase = true)) {
                    api.setFindProcessMode("always")
                }
                ensuredFindProcess = true
            }
        }
        val j = api.connections() ?: return
        val fallbackMem = if (j.optLong("memory", 0L) > 0L) 0L else {
            _connectionsState.value.memoryBytes.takeIf { it > 0L } ?: api.memoryInUseBytes()
        }
        _connectionsState.value = parseConnectionsSnapshot(j, fallbackMem, ::resolveConnectionApp)
    }

    fun closeConnection(id: String) {
        scope.launch {
            if (api.closeConnection(id)) {
                refreshConnections()
                emitMessage("已断开连接")
            }
        }
    }

    fun closeAllConnections() {
        scope.launch {
            if (api.closeAllConnections()) {
                refreshConnections()
                emitMessage("已断开全部活跃连接")
            }
        }
    }

    fun checkOutboundIp() {
        if (!_coreState.value.coreRunning) {
            _outboundIpState.value = OutboundIpState(error = "代理未运行")
            return
        }
        scope.launch {
            _outboundIpState.update { it.copy(loading = true, error = "") }
            val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 7890))
            val result = fetchOutboundIpVia(proxy)
            _outboundIpState.value = result
        }
    }

    private fun fetchOutboundIpVia(proxy: Proxy): OutboundIpState {
        // Provider 1: ip.sb (fast, clean JSON with ASN & ISP)
        fetchJson("https://api.ip.sb/geoip", proxy)?.let { j ->
            val ip = j.optString("ip")
            if (ip.isNotBlank()) {
                return OutboundIpState(
                    ip = ip,
                    countryCode = j.optString("country_code").uppercase(Locale.US),
                    country = j.optString("country"),
                    city = j.optString("city"),
                    isp = j.optString("isp").ifBlank { j.optString("organization") },
                    asn = j.optInt("asn", 0).let { if (it > 0) "AS$it" else "" }
                )
            }
        }
        // Provider 2: ipwho.is
        fetchJson("https://ipwho.is/", proxy)?.let { j ->
            val ip = j.optString("ip")
            if (ip.isNotBlank() && j.optBoolean("success", true)) {
                val conn = j.optJSONObject("connection")
                return OutboundIpState(
                    ip = ip,
                    countryCode = j.optString("country_code").uppercase(Locale.US),
                    country = j.optString("country"),
                    city = j.optString("city"),
                    isp = conn?.optString("isp").orEmpty().ifBlank { conn?.optString("org").orEmpty() },
                    asn = conn?.optInt("asn", 0)?.let { if (it > 0) "AS$it" else "" }.orEmpty()
                )
            }
        }
        // Provider 3: ipinfo.io
        fetchJson("https://ipinfo.io/json", proxy)?.let { j ->
            val ip = j.optString("ip")
            if (ip.isNotBlank()) {
                val org = j.optString("org")
                val asn = org.substringBefore(" ", "").takeIf { it.startsWith("AS") }.orEmpty()
                val isp = if (asn.isNotEmpty()) org.removePrefix(asn).trim() else org
                return OutboundIpState(
                    ip = ip,
                    countryCode = j.optString("country").uppercase(Locale.US),
                    country = j.optString("country"),
                    city = j.optString("city"),
                    isp = isp,
                    asn = asn
                )
            }
        }
        return OutboundIpState(error = "出口 IP 探测失败，请检查当前节点连通性")
    }

    private fun fetchJson(url: String, proxy: Proxy): JSONObject? = runCatching {
        val c = URL(url).openConnection(proxy) as HttpURLConnection
        c.connectTimeout = 5000
        c.readTimeout = 6000
        c.setRequestProperty("User-Agent", "TunClash/${BuildConfig.VERSION_NAME}")
        c.setRequestProperty("Accept", "application/json")
        try {
            if (c.responseCode !in 200..299) return null
            val text = c.inputStream.bufferedReader().readText()
            JSONObject(text)
        } finally {
            c.disconnect()
        }
    }.getOrNull()

    fun testPlatforms() {
        scope.launch {
            if (!_coreState.value.coreRunning) {
                emitMessage("请先开启代理再检测")
                return@launch
            }
            _platformsState.value = platformTargets.map {
                PlatformResult(it.name, it.iconKey, hostOf(it.url), "testing")
            }
            val jobs = platformTargets.map { t ->
                scope.launch {
                    val start = System.currentTimeMillis()
                    var ok = false
                    try {
                        val url = URL(t.url)
                        val conn = (if (t.direct) {
                            url.openConnection()
                        } else {
                            url.openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 7890)))
                        }) as HttpURLConnection
                        conn.connectTimeout = 6000
                        conn.readTimeout = 8000
                        conn.instanceFollowRedirects = false
                        conn.requestMethod = "GET"
                        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15)")
                        val code = conn.responseCode
                        conn.disconnect()
                        ok = code in 200..499
                    } catch (_: Exception) {
                        ok = false
                    }
                    val ms = System.currentTimeMillis() - start
                    _platformsState.update { list ->
                        list.map { r ->
                            if (r.name == t.name) r.copy(state = if (ok) "ok" else "fail", ms = ms) else r
                        }
                    }
                }
            }
            jobs.forEach { it.join() }
            val okCount = _platformsState.value.count { it.state == "ok" }
            emitMessage("检测完成：$okCount/${platformTargets.size} 可用")
        }
    }

    private fun hostOf(url: String): String = runCatching { URL(url).host }.getOrDefault(url)

    fun checkCoreUpdate() {
        scope.launch {
            val running = _coreState.value.coreRunning
            emitMessage("正在检查更新…")
            val rel = CoreUpdater.check(running)
            if (rel == null) {
                emitMessage("检查失败：无法访问 GitHub（可先开启代理再试）")
                return@launch
            }
            val current = core.installedVersion().ifBlank { core.bundledVersion() }
            if (CoreUpdater.isNewer(rel.version, current)) {
                _updateState.update { it.copy(coreUpdateVersion = rel.version, coreUpdateUrl = rel.url, coreUpdateSize = rel.size) }
                emitMessage("发现新内核 ${rel.version}")
            } else {
                _updateState.update { it.copy(coreUpdateVersion = "", coreUpdateUrl = "") }
                emitMessage("已是最新版本 $current")
            }
        }
    }

    private suspend fun stopEngineAndWait(): Boolean {
        core.stop()
        repeat(30) {
            if (api.version() == null && !core.status()) return true
            delay(100)
        }
        return api.version() == null && !core.status()
    }

    fun updateCore() {
        val url = _updateState.value.coreUpdateUrl
        val version = _updateState.value.coreUpdateVersion
        if (url.isBlank() || version.isBlank()) return
        scope.launch {
            engineMutex.withLock {
                _updateState.update { it.copy(updatingCore = true, coreUpdateProgress = 0) }
                val gzFile = core.createUpdateStagingFile()
                try {
                    val downloaded = CoreUpdater.downloadToFile(
                        url = url,
                        dest = gzFile,
                        useProxy = _coreState.value.coreRunning,
                        expectedSize = _updateState.value.coreUpdateSize,
                        onProgress = { p -> _updateState.update { it.copy(coreUpdateProgress = p) } }
                    )
                    if (!downloaded) {
                        emitMessage("下载失败，请检查网络或先开启代理")
                        return@withLock
                    }
                    emitMessage("正在安装 $version")
                    if (!core.installBinaryGzFile(gzFile, version)) {
                        emitMessage("安装失败（校验或写入内核失败）")
                        return@withLock
                    }
                    expectingStop = true
                    val stopped = try { stopEngineAndWait() } finally { expectingStop = false }
                    if (!stopped) {
                        core.restoreBackup()
                        emitMessage("旧内核未能停止，已恢复原内核；本次更新未生效")
                        return@withLock
                    }
                    val expected = version.removePrefix("v")
                    if (startEngineLocked() && core.binaryVersion() == expected) {
                        core.clearBackup()
                        _updateState.update { it.copy(coreUpdateVersion = "", coreUpdateUrl = "", coreUpdateSize = 0L) }
                        emitMessage("内核已更新到 $version")
                    } else if (core.restoreBackup()) {
                        emitMessage("新内核启动失败，正在回滚…")
                        expectingStop = true
                        val rollbackStopped = try { stopEngineAndWait() } finally { expectingStop = false }
                        if (rollbackStopped && startEngineLocked()) {
                            emitMessage("已回滚到上一个可用内核")
                        } else {
                            emitMessage("回滚后仍启动失败，请在设置里重新安装内核")
                        }
                    } else {
                        emitMessage("新内核启动失败且没有可回滚版本，请查看日志")
                    }
                } finally {
                    gzFile.delete()
                    _updateState.update { it.copy(updatingCore = false) }
                }
            }
        }
    }

    fun checkAppUpdate() {
        // GitHub allows 60 anonymous API calls/hour and the proxy path can be slow; reuse a
        // recent answer instead of hammering the endpoint on every settings visit.
        val cached = lastAppUpdateCheck
        if (cached != null && System.currentTimeMillis() - cached.first < APP_UPDATE_TTL_MS &&
            _updateState.value.appUpdateVersion == cached.second
        ) {
            emitMessage(
                if (cached.second.isBlank()) "已是最新版本 v${BuildConfig.VERSION_NAME}"
                else "发现新版本 v${cached.second}（缓存结果）"
            )
            return
        }
        emitMessage("正在检查更新…")
        scope.launch {
            val current = BuildConfig.VERSION_NAME
            val rel = CoreUpdater.latestRelease("De4869/tunclash", true)
                ?: CoreUpdater.latestRelease("De4869/tunclash", false)
            if (rel != null) {
                val latest = rel.tag.trim().removePrefix("v")
                val hasNewer = CoreUpdater.isNewer(latest, current)
                lastAppUpdateCheck = System.currentTimeMillis() to if (hasNewer) latest else ""
                if (!hasNewer) {
                    _updateState.update {
                        it.copy(appUpdateChecked = true, appUpdateLatest = current, appUpdateVersion = "", appUpdateError = "")
                    }
                    emitMessage("已是最新版本 v$current")
                } else {
                    _updateState.update {
                        it.copy(
                            appUpdateChecked = true,
                            appUpdateLatest = "",
                            appUpdateVersion = latest,
                            appUpdateNotes = rel.notes,
                            appUpdateUrl = rel.apkUrl,
                            appUpdateError = ""
                        )
                    }
                }
                return@launch
            }
            val tag = CoreUpdater.tagFromRedirect("De4869/tunclash", true)
                ?: CoreUpdater.tagFromRedirect("De4869/tunclash", false)
            if (tag != null) {
                val latest = tag.trim().removePrefix("v")
                val hasNewer = CoreUpdater.isNewer(latest, current)
                lastAppUpdateCheck = System.currentTimeMillis() to if (hasNewer) latest else ""
                if (!hasNewer) {
                    _updateState.update {
                        it.copy(appUpdateChecked = true, appUpdateLatest = current, appUpdateVersion = "", appUpdateError = "")
                    }
                    emitMessage("已是最新版本 v$current")
                } else {
                    _updateState.update {
                        it.copy(
                            appUpdateChecked = true,
                            appUpdateLatest = "",
                            appUpdateVersion = latest,
                            appUpdateNotes = "",
                            appUpdateUrl = "",
                            appUpdateError = ""
                        )
                    }
                }
            } else {
                _updateState.update { it.copy(appUpdateChecked = true, appUpdateError = "检查失败，请检查网络") }
                emitMessage("检查更新失败，请检查网络后重试")
            }
        }
    }

    fun dismissAppUpdate() {
        _updateState.update { it.copy(appUpdateVersion = "") }
    }

    private fun startStreams() {
        if (!isForeground) return
        if (trafficJob?.isActive != true) {
            trafficJob = scope.launch {
                while (isActive && isForeground) {
                    if (api.version() != null) {
                        api.stream("/traffic") { line ->
                            if (!isForeground) return@stream false
                            runCatching {
                                val o = JSONObject(line)
                                val up = o.optLong("up", 0)
                                val down = o.optLong("down", 0)
                                val sample = TrafficSample(up = up, down = down)
                                _trafficState.update {
                                    val nextHistory = (it.history + sample).takeLast(40)
                                    it.copy(
                                        upSpeed = up,
                                        downSpeed = down,
                                        upTotal = it.upTotal + up,
                                        downTotal = it.downTotal + down,
                                        history = nextHistory
                                    )
                                }
                                val now = System.currentTimeMillis()
                                if (now - lastTrafficPersistMs >= 15_000L) {
                                    persistTrafficNow()
                                }
                            }
                            isForeground
                        }
                    }
                    delay(1500)
                }
            }
        }
        if (logFlushJob?.isActive != true) {
            logFlushJob = scope.launch {
                while (isActive && isForeground) {
                    delay(150)
                    if (logDirty) {
                        val snapshot = synchronized(logBufferLock) {
                            logDirty = false
                            logRingBuffer.toList()
                        }
                        _logsState.value = snapshot
                    }
                }
            }
        }
        if (logJob?.isActive != true) {
            logJob = scope.launch {
                val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                while (isActive && isForeground) {
                    if (api.version() != null) {
                        api.stream("/logs?level=" + settingsRepo.settings.value.logLevel) { line ->
                            if (!isForeground) return@stream false
                            runCatching {
                                val o = JSONObject(line)
                                val payload = o.optString("payload")
                                val level = o.optString("type", "info").lowercase(Locale.US)
                                if (payload.isNotBlank()) {
                                    val entry = "${timeFmt.format(Date())}|$level|$payload"
                                    synchronized(logBufferLock) {
                                        if (logRingBuffer.size >= 400) logRingBuffer.removeFirst()
                                        logRingBuffer.addLast(entry)
                                        logDirty = true
                                    }
                                }
                            }
                            isForeground
                        }
                    }
                    delay(1500)
                }
            }
        }
    }

    fun clearLogs() {
        synchronized(logBufferLock) {
            logRingBuffer.clear()
            logDirty = false
        }
        _logsState.value = emptyList()
    }
}

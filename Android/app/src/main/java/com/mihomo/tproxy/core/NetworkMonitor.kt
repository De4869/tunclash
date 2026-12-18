package com.mihomo.tproxy.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import com.mihomo.tproxy.model.ProxySettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

data class NetworkSnapshot(
    val fingerprint: String,
    val transportLabel: String,
    val interfaceName: String = "",
    val ssid: String? = null,
    val ipv4: String = "",
    val afterDrop: Boolean = false
)

object WifiPolicy {
    const val BLACKLIST = "blacklist"
    const val WHITELIST = "whitelist"
    private val VALID_MODES = setOf("rule", "global", "direct")

    /** Effective mode for non-Wi-Fi transports, staying compatible with legacy boolean storage. */
    fun effectiveNonWifiMode(settings: ProxySettings): String =
        settings.nonWifiMode.takeIf { it in VALID_MODES }
            ?: if (settings.proxyOnNonWifi) "global" else "direct"

    /** Returns a proxy-mode override, or null when the current network must not be overridden. */
    fun resolve(
        isWifi: Boolean,
        ssid: String?,
        settings: ProxySettings
    ): String? {
        if (!settings.wifiPolicyEnabled) return null
        if (!isWifi) return effectiveNonWifiMode(settings)

        val currentSsid = ssid?.takeIf { it.isNotEmpty() && it != WifiManager.UNKNOWN_SSID } ?: return null
        val listed = when (settings.wifiPolicyMode) {
            BLACKLIST -> ssids(settings.wifiBlacklist).contains(currentSsid)
            WHITELIST -> ssids(settings.wifiWhitelist).contains(currentSsid)
            else -> return null
        }
        return when (settings.wifiPolicyMode) {
            BLACKLIST -> if (listed) "direct" else "rule"
            WHITELIST -> if (listed) "rule" else "direct"
            else -> null
        }
    }

    /** One SSID per line; empty lines are ignored and matching remains case-sensitive. */
    fun ssids(value: String): Set<String> = value.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toSet()
}

data class NetworkRecoveryResult(
    val transportLabel: String,
    val interfaceName: String,
    val elapsedMs: Long,
    val reboundInterface: Boolean,
    val closedConnections: Boolean,
    val flushedDns: Boolean,
    val probedGroups: Int,
    val alreadyHandled: Boolean = false
)

/**
 * Pure debouncer for default-network transitions.
 *
 * Ignores the initial network callback emitted immediately after registration,
 * deduplicates identical fingerprints, and collapses rapid interface flapping
 * (e.g. Wi-Fi -> Cellular handoff firing multiple callbacks within a few hundred ms)
 * into a single recovery invocation.
 */
class NetworkSwitchDebouncer(
    private val scope: CoroutineScope,
    private val debounceMs: Long = 500L,
    private val onSwitch: suspend (NetworkSnapshot) -> Unit
) {
    private val lock = Any()
    private var lastCommitted: String? = null
    private var pendingJob: Job? = null

    fun onNetworkChanged(snapshot: NetworkSnapshot) {
        synchronized(lock) {
            if (lastCommitted == null) {
                lastCommitted = snapshot.fingerprint
                return
            }
            if (snapshot.fingerprint == lastCommitted && pendingJob == null) {
                return
            }
            pendingJob?.cancel()
            pendingJob = scope.launch(Dispatchers.IO) {
                delay(debounceMs)
                var wasLost = false
                val shouldRun = synchronized(lock) {
                    if (snapshot.fingerprint == lastCommitted) {
                        pendingJob = null
                        false
                    } else {
                        wasLost = lastCommitted == LOST_SENTINEL
                        lastCommitted = snapshot.fingerprint
                        pendingJob = null
                        true
                    }
                }
                if (shouldRun) {
                    onSwitch(if (wasLost) snapshot.copy(afterDrop = true) else snapshot)
                }
            }
        }
    }

    fun onNetworkLost() {
        synchronized(lock) {
            // Mark last network as gone so the next available network always triggers recovery,
            // even if it returns to the same SSID/subnet after a brief drop.
            if (lastCommitted != null) {
                lastCommitted = LOST_SENTINEL
            }
            pendingJob?.cancel()
            pendingJob = null
        }
    }

    fun cancel() {
        synchronized(lock) {
            pendingJob?.cancel()
            pendingJob = null
        }
    }

    companion object {
        private const val LOST_SENTINEL = "__lost__"
    }
}

/**
 * Runs the fast post-handoff recovery sequence against Mihomo's local controller:
 * 1. Close stale TCP/UDP connections still bound to the dead interface.
 * 2. Flush Mihomo's DNS cache (without touching fake-ip mappings).
 * 3. Re-probe all URLTest / Fallback groups in parallel so Mihomo picks a live node immediately.
 */
object NetworkRecovery {

    const val SELF_ROUTING_MARK = 16777216
    private val AUTO_GROUP_TYPES = setOf("URLTest", "Fallback", "LoadBalance")
    private val STATEFUL_TRANSPORT_TYPES = setOf(
        "hysteria2", "hysteria", "tuic", "anytls", "wireguard", "ssh"
    )
    private val VALID_MODES = setOf("rule", "global", "direct")

    internal fun isStatefulTransport(proxyType: String): Boolean =
        proxyType.trim().lowercase() in STATEFUL_TRANSPORT_TYPES

    internal fun activeLeafType(proxies: JSONObject): String {
        val start = if (proxies.has(ConfigComposer.TARGET)) {
            ConfigComposer.TARGET
        } else {
            firstSelectorGroup(proxies) ?: return ""
        }
        var name = start
        repeat(5) {
            val obj = proxies.optJSONObject(name) ?: return ""
            val next = obj.optString("now")
            if (next.isBlank() || next == name || obj.optJSONArray("all") == null) {
                return obj.optString("type")
            }
            name = next
        }
        return proxies.optJSONObject(name)?.optString("type").orEmpty()
    }

    suspend fun recover(
        api: MihomoApi,
        transportLabel: String,
        interfaceName: String = "",
        probeTimeoutMs: Int = 2000,
        softReloadPath: String = "",
        forceSameInterface: Boolean = false,
        lastHandledToken: String? = null,
        uplinkToken: String = "",
        markRouting: Boolean = false
    ): NetworkRecoveryResult = coroutineScope {
        val t0 = System.nanoTime()
        // If root-side ctl.sh netwatch already recovered this exact uplink (interface + IP)
        // while the app was backgrounded/frozen, skip duplicate drops. Never skip when the IP
        // changed on the same interface (e.g. Wi-Fi A -> Wi-Fi B) or after a link drop.
        val physical = isPhysicalUplink(interfaceName)
        val liveCfg = api.configs()
        val liveIface = liveCfg?.optString("interface-name").orEmpty()
        val effectiveMark = markRouting && liveCfg?.optInt("routing-mark", 0) == SELF_ROUTING_MARK
        if (physical && !forceSameInterface) {
            val ifaceReady = if (effectiveMark) liveIface.isEmpty() else liveIface == interfaceName
            val tokenMatches = if (effectiveMark) {
                lastHandledToken != null && uplinkToken.isNotBlank() && lastHandledToken == uplinkToken
            } else {
                lastHandledToken == null || uplinkToken.isBlank() || lastHandledToken == uplinkToken
            }
            if (ifaceReady && tokenMatches) {
                val elapsedMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                return@coroutineScope NetworkRecoveryResult(
                    transportLabel = transportLabel,
                    interfaceName = interfaceName,
                    elapsedMs = elapsedMs,
                    reboundInterface = false,
                    closedConnections = false,
                    flushedDns = false,
                    probedGroups = 0,
                    alreadyHandled = true
                )
            }
        }
        val liveMode = liveCfg?.optString("mode")?.takeIf { it in VALID_MODES }
        val proxies = api.proxies()?.optJSONObject("proxies")
        // Persistent QUIC/UDP outbound clients (Hysteria2, TUIC, AnyTLS, WireGuard) keep
        // sockets bound to the dead interface until their ~30s idle timeout unless recreated.
        // `PUT /configs?force=false` leaves TUN & listeners untouched (~40ms) while resetting
        // outbound clients; normal TCP protocols skip it completely.
        if (physical && softReloadPath.isNotBlank() && liveMode != "direct" &&
            proxies != null && isStatefulTransport(activeLeafType(proxies))
        ) {
            if (api.softReloadConfig(softReloadPath) && liveMode != null) {
                api.setMode(liveMode)
            }
        }
        // Under mark-based routing (routing-mark 16777216 + kernel pref 8920 -> Android Netd
        // pref 31000/22000), leave interface-name empty so outbound dials follow default-route
        // transitions in 0ms. On fallback ROMs without mark routing, pin the physical uplink.
        val rebound = when {
            effectiveMark -> liveIface.isEmpty() || api.setInterfaceName("")
            physical -> api.setInterfaceName(interfaceName)
            else -> false
        }
        val closed = api.closeAllConnections()
        val flushed = api.flushDnsCache()
        // Probe only the currently selected group. Testing every auto group recursively
        // re-tests nested leaves and can generate hundreds of probes during handoff.
        val current = currentGroup(api)
        val probed = if (current != null && api.groupDelay(current, timeoutMs = probeTimeoutMs) != null) 1 else 0
        val elapsedMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
        NetworkRecoveryResult(
            transportLabel = transportLabel,
            interfaceName = interfaceName,
            elapsedMs = elapsedMs,
            reboundInterface = rebound,
            closedConnections = closed,
            flushedDns = flushed,
            probedGroups = probed
        )
    }

    private val SAFE_IFACE_RE = Regex("[A-Za-z0-9_.-]{1,32}")
    private val NON_UPLINK_EXACT = setOf(
        "mihomo0", "lo", "local", "main", "default", "local_network", "bt-pan"
    )
    private val NON_UPLINK_PREFIXES = listOf(
        "tun", "utun", "dummy", "abd_", "rndis", "ncm", "swlan", "ap0", "ap1", "ap_", "softap"
    )

    internal fun isPhysicalUplink(iface: String): Boolean {
        if (iface.isBlank()) return false
        if (!SAFE_IFACE_RE.matches(iface)) return false
        // Reject pure numeric routing table IDs (e.g. Android Netd table 1024/1032).
        if (iface.all { it.isDigit() }) return false
        if (iface in NON_UPLINK_EXACT) return false
        if (iface.endsWith("_local")) return false
        if (NON_UPLINK_PREFIXES.any { iface.startsWith(it) }) return false
        return true
    }

    /**
     * Interface name of Android's current default network (`wlan0`, `rmnet_data2`, ...).
     *
     * mihomo's `auto-detect-interface` relies on netlink route/rule dumps, which are not
     * reliable for a root TUN on newer Android builds: it can log
     * "Auto detect interface ... get empty name" and then fail every dial with
     * "no such device". Android itself always knows the live uplink, so pin it explicitly.
     */
    fun currentUplinkInterface(ctx: Context): String {
        val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return ""
        val network = cm.activeNetwork ?: return ""
        return cm.getLinkProperties(network)?.interfaceName.orEmpty()
    }

    internal fun currentGroup(api: MihomoApi): String? {
        val proxies = api.proxies()?.optJSONObject("proxies") ?: return null
        val start = if (proxies.has(ConfigComposer.TARGET)) {
            ConfigComposer.TARGET
        } else {
            firstSelectorGroup(proxies) ?: return null
        }
        var name = start
        // A Selector can contain nested groups and /group/delay would recursively
        // probe all of them. Follow the active chain and probe only an automatic
        // URLTest/Fallback/LoadBalance group, never the Selector itself.
        repeat(4) {
            val group = proxies.optJSONObject(name) ?: return null
            if (group.optString("type") in AUTO_GROUP_TYPES) return name
            name = group.optString("now")
            if (name.isBlank()) return null
        }
        return null
    }

    private fun firstSelectorGroup(proxies: JSONObject): String? {
        val keys = proxies.keys()
        while (keys.hasNext()) {
            val name = keys.next()
            if (name == "GLOBAL") continue
            val obj = proxies.optJSONObject(name) ?: continue
            if (obj.optString("type") == "Selector" && obj.optJSONArray("all") != null) {
                return name
            }
        }
        return null
    }

    /**
     * Parses a connected Wi-Fi SSID from `cmd wifi status` or `iw dev <if> link` output.
     * Used only on background IO threads as a root fallback when Android redacts SSID.
     */
    internal fun parseRootWifiSsid(output: String): String? {
        if (output.isBlank()) return null
        val connected = Regex("""(?m)^Wifi is connected to "(.+)"\s*$""").find(output)?.groupValues?.get(1)
        val quoted = Regex("""SSID:\s*"([^"]+)"""").find(output)?.groupValues?.get(1)
        val iwLine = Regex("""(?m)^\s*SSID:\s*(.+?)\s*$""").find(output)?.groupValues?.get(1)
        val raw = connected ?: quoted ?: iwLine ?: return null
        return raw.trim()
            .removeSurrounding("\"")
            .takeUnless { it.isBlank() || it == WifiManager.UNKNOWN_SSID || it == "<none>" }
    }

    /** Root fallback for reading the live Wi-Fi SSID when Android withholds location-gated Wi-Fi info. */
    fun readRootWifiSsid(interfaceName: String = "wlan0"): String? {
        if (!RootShell.hasRoot()) return null
        val safeIface = interfaceName.takeIf { it.matches(Regex("[A-Za-z0-9_.-]{1,32}")) } ?: "wlan0"
        val res = RootShell.exec("cmd wifi status 2>/dev/null || iw dev '$safeIface' link 2>/dev/null", 4)
        return parseRootWifiSsid(res.out)
    }
}

/**
 * Listens for Android default-network changes (Wi-Fi <-> Cellular, SSID/subnet changes)
 * and invokes [onNetworkSwitched] after debouncing.
 */
class NetworkMonitor @Suppress("MissingPermission") constructor(
    ctx: Context,
    scope: CoroutineScope,
    debounceMs: Long = 500L,
    onNetworkSwitched: suspend (NetworkSnapshot) -> Unit
) {
    private val appContext = ctx.applicationContext
    private val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val debouncer = NetworkSwitchDebouncer(scope, debounceMs, onNetworkSwitched)
    private var registered = false

    private val callback: ConnectivityManager.NetworkCallback = createCallback()

    private fun createCallback(): ConnectivityManager.NetworkCallback {
        // Android 12+ redacts WifiInfo.ssid to <unknown ssid> unless FLAG_INCLUDE_LOCATION_INFO is set.
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onAvailable(network: Network) = handleAvailable(network)
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
                    emit(network, caps, cm?.getLinkProperties(network))
                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
                    emit(network, cm?.getNetworkCapabilities(network), linkProperties)
                override fun onLost(network: Network) = debouncer.onNetworkLost()
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = handleAvailable(network)
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
                    emit(network, caps, cm?.getLinkProperties(network))
                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
                    emit(network, cm?.getNetworkCapabilities(network), linkProperties)
                override fun onLost(network: Network) = debouncer.onNetworkLost()
            }
        }
    }

    private fun handleAvailable(network: Network) {
        emit(network, cm?.getNetworkCapabilities(network), cm?.getLinkProperties(network))
    }

    private fun emit(network: Network, caps: NetworkCapabilities?, lp: LinkProperties?) {
        val label = transportLabel(caps)
        val iface = lp?.interfaceName.orEmpty()
        val ipv4 = primaryIpv4(lp)
        val addrs = lp?.linkAddresses
            ?.mapNotNull { it.address?.hostAddress }
            ?.sorted()
            ?.joinToString(",")
            .orEmpty()
        val ssid = currentSsid(caps)
        // Include SSID in the fingerprint so a same-subnet AP switch still emits a new snapshot.
        val fp = "${network.networkHandle}|$label|$iface|$addrs|${ssid.orEmpty()}"
        debouncer.onNetworkChanged(
            NetworkSnapshot(
                fingerprint = fp,
                transportLabel = label,
                interfaceName = iface,
                ssid = ssid,
                ipv4 = ipv4
            )
        )
    }

    private fun primaryIpv4(lp: LinkProperties?): String = lp?.linkAddresses
        ?.mapNotNull { it.address as? java.net.Inet4Address }
        ?.firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
        ?.hostAddress
        .orEmpty()

    private fun currentSsid(caps: NetworkCapabilities?): String? {
        if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) return null
        return runCatching {
            val fromCaps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (caps.transportInfo as? WifiInfo)?.ssid?.cleanSsid()
            } else {
                null
            }
            @Suppress("DEPRECATION")
            fromCaps ?: wifiManager?.connectionInfo?.ssid?.cleanSsid()
        }.getOrNull()
    }

    private fun String.cleanSsid(): String? =
        takeUnless { it == WifiManager.UNKNOWN_SSID || it.isBlank() }
            ?.removeSurrounding("\"")
            ?.takeUnless { it.isBlank() }

    /** Reads the actual default network once; used for startup policy evaluation. */
    @Suppress("MissingPermission")
    fun currentSnapshot(): NetworkSnapshot? {
        val manager = cm ?: return null
        val network = runCatching { manager.activeNetwork }.getOrNull() ?: return null
        val caps = runCatching { manager.getNetworkCapabilities(network) }.getOrNull()
        val lp = runCatching { manager.getLinkProperties(network) }.getOrNull()
        val label = transportLabel(caps)
        val iface = lp?.interfaceName.orEmpty()
        val ipv4 = primaryIpv4(lp)
        val ssid = currentSsid(caps)
        return NetworkSnapshot(
            fingerprint = "startup|$network|$label|$iface|${ssid.orEmpty()}",
            transportLabel = label,
            interfaceName = iface,
            ssid = ssid,
            ipv4 = ipv4
        )
    }

    fun start() {
        val manager = cm ?: return
        if (registered) return
        runCatching {
            manager.registerDefaultNetworkCallback(callback)
            registered = true
            Log.i(TAG, "default network callback registered")
        }.onFailure {
            Log.w(TAG, "failed to register network callback: ${it.message}")
        }
    }

    fun stop() {
        debouncer.cancel()
        val manager = cm ?: return
        if (!registered) return
        runCatching { manager.unregisterNetworkCallback(callback) }
        registered = false
    }

    companion object {
        private const val TAG = "TunClashNetMon"

        fun transportLabel(caps: NetworkCapabilities?): String = when {
            caps == null -> "网络"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "蜂窝网络"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "以太网"
            else -> "网络"
        }
    }
}

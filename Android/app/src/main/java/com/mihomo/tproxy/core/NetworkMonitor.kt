package com.mihomo.tproxy.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class NetworkSnapshot(
    val fingerprint: String,
    val transportLabel: String,
    val interfaceName: String = ""
)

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
                val shouldRun = synchronized(lock) {
                    if (snapshot.fingerprint == lastCommitted) {
                        pendingJob = null
                        false
                    } else {
                        lastCommitted = snapshot.fingerprint
                        pendingJob = null
                        true
                    }
                }
                if (shouldRun) {
                    onSwitch(snapshot)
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

    private val AUTO_GROUP_TYPES = setOf("URLTest", "Fallback", "LoadBalance")

    suspend fun recover(
        api: MihomoApi,
        transportLabel: String,
        interfaceName: String = "",
        probeTimeoutMs: Int = 2000
    ): NetworkRecoveryResult = coroutineScope {
        val t0 = System.nanoTime()
        // If root-side ctl.sh netwatch already rebound Mihomo to this exact uplink while the app
        // was backgrounded/frozen, skip duplicate connection drops and stale in-app banners.
        val physical = isPhysicalUplink(interfaceName)
        if (physical) {
            val liveIface = api.configs()?.optString("interface-name").orEmpty()
            if (liveIface == interfaceName) {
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
        // Android Netd flips ip rule 31000 without always waking sing-tun's netlink monitor
        // (which can stall on the dead interface for 30s). Rebind Mihomo's outbound interface first.
        val rebound = if (physical) {
            api.setInterfaceName(interfaceName)
        } else {
            false
        }
        val closed = api.closeAllConnections()
        val flushed = api.flushDnsCache()
        val groups = autoGroups(api)
        val probed = if (groups.isNotEmpty()) {
            groups.map { name ->
                async(Dispatchers.IO) {
                    api.groupDelay(name, timeoutMs = probeTimeoutMs) != null
                }
            }.awaitAll().count { it }
        } else {
            0
        }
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

    internal fun isPhysicalUplink(iface: String): Boolean {
        if (iface.isBlank()) return false
        if (iface == "mihomo0" || iface == "lo" || iface.startsWith("tun") || iface.startsWith("dummy")) return false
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

    private fun autoGroups(api: MihomoApi): List<String> {
        val proxies = api.proxies()?.optJSONObject("proxies") ?: return emptyList()
        val result = mutableListOf<String>()
        val it = proxies.keys()
        while (it.hasNext()) {
            val name = it.next()
            val obj = proxies.optJSONObject(name) ?: continue
            if (obj.optString("type") in AUTO_GROUP_TYPES && obj.optJSONArray("all") != null) {
                result += name
            }
        }
        return result
    }
}

/**
 * Listens for Android default-network changes (Wi-Fi <-> Cellular, SSID/subnet changes)
 * and invokes [onNetworkSwitched] after debouncing.
 */
class NetworkMonitor(
    ctx: Context,
    scope: CoroutineScope,
    debounceMs: Long = 500L,
    onNetworkSwitched: suspend (NetworkSnapshot) -> Unit
) {
    private val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val debouncer = NetworkSwitchDebouncer(scope, debounceMs, onNetworkSwitched)
    private var registered = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            emit(network, cm?.getNetworkCapabilities(network), cm?.getLinkProperties(network))
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            emit(network, caps, cm?.getLinkProperties(network))
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            emit(network, cm?.getNetworkCapabilities(network), linkProperties)
        }

        override fun onLost(network: Network) {
            debouncer.onNetworkLost()
        }
    }

    private fun emit(network: Network, caps: NetworkCapabilities?, lp: LinkProperties?) {
        val label = transportLabel(caps)
        val iface = lp?.interfaceName.orEmpty()
        val addrs = lp?.linkAddresses
            ?.mapNotNull { it.address?.hostAddress }
            ?.sorted()
            ?.joinToString(",")
            .orEmpty()
        val fp = "${network.networkHandle}|$label|$iface|$addrs"
        debouncer.onNetworkChanged(
            NetworkSnapshot(
                fingerprint = fp,
                transportLabel = label,
                interfaceName = iface
            )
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

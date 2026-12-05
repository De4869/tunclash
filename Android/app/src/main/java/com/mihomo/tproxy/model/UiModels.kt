package com.mihomo.tproxy.model

import org.json.JSONObject
import java.util.Locale

data class CoreUiState(
    val ready: Boolean = false,
    val rootOk: Boolean = false,
    val installing: String? = null,
    val coreRunning: Boolean = false,
    val paused: Boolean = false,
    val mode: String = "rule",
    val startedAt: Long = 0L,
    val busy: Boolean = false,
    val version: String = "",
    val lastNetworkEvent: String = ""
) {
    val connected: Boolean get() = coreRunning && !paused
}

/** Progress of the in-flight "test every node in this group" run. */
data class SpeedTestState(
    val running: Boolean = false,
    val groupName: String = "",
    val done: Int = 0,
    val total: Int = 0,
    val alive: Int = 0,
    val fastestNode: String = "",
    val fastestDelay: Int = 0
) {
    val progress: Float get() = if (total <= 0) 0f else done.toFloat() / total
}

data class ProxiesUiState(
    val groups: List<GroupInfo> = emptyList(),
    val nodes: List<NodeInfo> = emptyList()
)

data class TrafficUiState(
    val upSpeed: Long = 0L,
    val downSpeed: Long = 0L,
    val upTotal: Long = 0L,
    val downTotal: Long = 0L,
    val history: List<TrafficSample> = emptyList()
)

data class ActiveConnection(
    val id: String,
    val host: String,
    val destinationIp: String,
    val destinationPort: String,
    val network: String,
    val rule: String,
    val rulePayload: String,
    val chains: List<String>,
    val upload: Long,
    val download: Long,
    val startTime: String
) {
    val displayHost: String
        get() = host.ifBlank { destinationIp }.ifBlank { "未知目标" }

    val isDirect: Boolean
        get() = chains.firstOrNull()?.equals("DIRECT", ignoreCase = true) == true ||
            rule.equals("MATCH", ignoreCase = true) && chains.any { it.equals("DIRECT", ignoreCase = true) }

    val outboundNode: String
        get() = chains.firstOrNull().orEmpty()
}

data class ConnectionsUiState(
    val connections: List<ActiveConnection> = emptyList(),
    val totalCount: Int = 0,
    val tcpCount: Int = 0,
    val udpCount: Int = 0,
    val memoryBytes: Long = 0L,
    val uploadTotal: Long = 0L,
    val downloadTotal: Long = 0L
)

data class OutboundIpState(
    val loading: Boolean = false,
    val ip: String = "",
    val countryCode: String = "",
    val country: String = "",
    val city: String = "",
    val isp: String = "",
    val asn: String = "",
    val error: String = ""
)

data class UpdateUiState(
    val appUpdateChecked: Boolean = false,
    val appUpdateLatest: String = "",
    val appUpdateVersion: String = "",
    val appUpdateNotes: String = "",
    val appUpdateUrl: String = "",
    val appUpdateError: String = "",
    val coreUpdateVersion: String = "",
    val coreUpdateUrl: String = "",
    val updatingCore: Boolean = false,
    val coreUpdateProgress: Int = 0
)

/** One row of the built-in diagnostics report (label to value). */
data class DiagnosticsUiState(
    val loading: Boolean = false,
    val rows: List<Pair<String, String>> = emptyList(),
    val loadedAt: Long = 0L
)

data class PlatformResult(
    val name: String,
    val iconKey: String,
    val host: String,
    val state: String = "idle", // idle | testing | ok | fail
    val ms: Long = 0L
)

data class PlatformTarget(
    val name: String,
    val iconKey: String,
    val url: String,
    val direct: Boolean = false
)

/**
 * Pure state resolver separating user-chosen "direct" mode from explicit pause.
 *
 * Returns `(paused, displayMode)`.
 */
internal fun resolvePauseState(
    running: Boolean,
    coreMode: String,
    savedMode: String,
    savedPaused: Boolean
): Pair<Boolean, String> {
    if (!running) return false to savedMode
    if (savedPaused && coreMode == "direct") {
        return true to savedMode
    }
    return false to coreMode
}

/**
 * Formats a clean, user-friendly Chinese handoff banner without raw Linux interface names.
 */
internal fun formatNetworkSwitchBanner(transportLabel: String, elapsedMs: Long): String {
    val label = transportLabel.ifBlank { "网络" }
    val first = label.first()
    val target = if (first in 'A'..'Z' || first in 'a'..'z') " $label" else label
    val duration = if (elapsedMs < 1000L) {
        "${elapsedMs.coerceAtLeast(1L)}ms"
    } else {
        String.format(Locale.US, "%.1fs", elapsedMs / 1000.0)
    }
    return "已切换至${target} · ${duration} 重连"
}

/**
 * Masks an IPv4 or IPv6 address for screenshot/shoulder-surf privacy (Bettbox-inspired).
 */
internal fun maskIpAddress(ip: String): String {
    if (ip.isBlank()) return ""
    return if (ip.contains(':')) "••••:••••:••••:••••" else "•••.•••.•••.•••"
}

/**
 * Parses Mihomo's `GET /connections` snapshot JSON into structured UI state.
 */
internal fun parseConnectionsSnapshot(json: JSONObject, fallbackMemoryBytes: Long = 0L): ConnectionsUiState {
    val arr = json.optJSONArray("connections")
    val list = ArrayList<ActiveConnection>(arr?.length() ?: 0)
    var tcp = 0
    var udp = 0
    if (arr != null) {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val meta = o.optJSONObject("metadata")
            val net = meta?.optString("network").orEmpty().lowercase(Locale.US)
            when (net) {
                "tcp" -> tcp++
                "udp" -> udp++
            }
            val chainsArr = o.optJSONArray("chains")
            val chains = if (chainsArr != null) {
                List(chainsArr.length()) { idx -> chainsArr.optString(idx) }.filter { it.isNotBlank() }
            } else {
                emptyList()
            }
            list += ActiveConnection(
                id = o.optString("id"),
                host = meta?.optString("host").orEmpty(),
                destinationIp = meta?.optString("destinationIP").orEmpty(),
                destinationPort = meta?.optString("destinationPort").orEmpty(),
                network = net.ifBlank { "tcp" },
                rule = o.optString("rule"),
                rulePayload = o.optString("rulePayload"),
                chains = chains,
                upload = o.optLong("upload", 0L),
                download = o.optLong("download", 0L),
                startTime = o.optString("start")
            )
        }
    }
    val mem = json.optLong("memory", 0L).let { if (it > 0L) it else fallbackMemoryBytes }
    return ConnectionsUiState(
        connections = list.sortedByDescending { it.download + it.upload },
        totalCount = list.size,
        tcpCount = tcp,
        udpCount = udp,
        memoryBytes = mem,
        uploadTotal = json.optLong("uploadTotal", 0L),
        downloadTotal = json.optLong("downloadTotal", 0L)
    )
}

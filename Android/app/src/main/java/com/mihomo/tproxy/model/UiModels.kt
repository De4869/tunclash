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
    val startTime: String,
    val process: String = "",
    val packageName: String = "",
    val appName: String = "",
    val uid: Int? = null
) {
    val displayHost: String
        get() = host.ifBlank { destinationIp }.ifBlank { "未知目标" }

    val isDirect: Boolean
        get() = chains.firstOrNull()?.equals("DIRECT", ignoreCase = true) == true ||
            rule.equals("MATCH", ignoreCase = true) && chains.any { it.equals("DIRECT", ignoreCase = true) }

    val outboundNode: String
        get() = chains.firstOrNull().orEmpty()

    val appLabel: String
        get() = appName.ifBlank { packageName.ifBlank { process.substringBefore(':').ifBlank { "未知应用" } } }

    /** Only a valid Android package can be passed to the per-app settings API. */
    val proxyPackage: String?
        get() = packageName.takeIf { it.matches(PKG_RE) }

    /** Normalizes mihomo's optional process metadata without trusting arbitrary JSON values. */
    companion object {
        internal val PKG_RE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
        private val FILE_EXTS = setOf("apk", "so", "dex", "oat", "vdex", "odex", "jar", "zip", "sh", "bin", "exe", "elf")

        private fun looksLikePackage(s: String): Boolean {
            if (!s.matches(PKG_RE)) return false
            if (s.startsWith("android.uid.", ignoreCase = true)) return false
            val lastSeg = s.substringAfterLast('.').lowercase(Locale.US)
            return lastSeg !in FILE_EXTS
        }

        internal fun safePackage(vararg candidates: String): String {
            for (raw in candidates) {
                val base = raw.substringBefore(':').trim()
                if (looksLikePackage(base)) return base
                // Android processPath may look like /data/app/.../com.foo.bar-xyz==/base.apk
                if (base.contains('/')) {
                    for (seg in base.split('/')) {
                        val trimmed = seg.substringBefore('-').trim()
                        if (looksLikePackage(trimmed)) return trimmed
                    }
                }
            }
            return ""
        }

        internal fun fromJson(o: JSONObject): ActiveConnection {
            val meta = o.optJSONObject("metadata") ?: JSONObject()
            val processPath = meta.optString("processPath").trim().take(512)
            val rawProcess = meta.optString("process").trim().take(512)
            val rawPackage = meta.optString("package").ifBlank { meta.optString("packageName") }
            val resolvedPkg = safePackage(rawPackage, rawProcess, processPath)
            val process = rawProcess.ifBlank {
                val leaf = processPath.substringAfterLast('/')
                if (leaf.endsWith(".apk", true)) resolvedPkg else leaf
            }
            val uid = when (val value = meta.opt("uid")) {
                is Number -> value.toInt()
                is String -> value.toIntOrNull()
                else -> null
            }?.takeIf { it >= 0 }
            val chainsArr = o.optJSONArray("chains")
            val chains = if (chainsArr != null) {
                List(chainsArr.length()) { idx -> chainsArr.optString(idx) }.filter { it.isNotBlank() }
            } else emptyList()
            return ActiveConnection(
                id = o.optString("id"), host = meta.optString("host"),
                destinationIp = meta.optString("destinationIP"),
                destinationPort = meta.optString("destinationPort"),
                network = meta.optString("network").lowercase(Locale.US).ifBlank { "tcp" },
                rule = o.optString("rule"), rulePayload = o.optString("rulePayload"),
                chains = chains, upload = o.optLong("upload", 0L),
                download = o.optLong("download", 0L), startTime = o.optString("start"),
                process = process,
                packageName = resolvedPkg,
                uid = uid
            )
        }
    }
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

data class ConnectionsFilterUiState(
    val packageName: String = "",
    val expandedId: String = "",
    val actionInFlight: Boolean = false
)

enum class RuleOrigin { SUBSCRIPTION, CUSTOM, APPLICATION }
enum class CustomRulePosition { TOP, BOTTOM }

data class EffectiveRule(
    val type: String,
    val payload: String,
    val proxy: String,
    val origin: RuleOrigin = RuleOrigin.SUBSCRIPTION,
    val sourceName: String = "",
    val position: CustomRulePosition? = null,
    val valid: Boolean = true,
    val validationMessage: String = "",
    val rawText: String = ""
) {
    val text: String get() = listOf(type, payload, proxy).filter { it.isNotBlank() }.joinToString(",")
    val storageLine: String get() = rawText.ifBlank { text }
    val searchable: String get() = "$text $sourceName"
}

data class RulesUiState(
    val loading: Boolean = false,
    val rules: List<EffectiveRule> = emptyList(),
    val query: String = "",
    val validationMessage: String = "",
    val persistenceAvailable: Boolean = true
) {
    val filteredRules: List<EffectiveRule>
        get() = if (query.isBlank()) rules else rules.filter { it.searchable.contains(query, true) }
    val customCount: Int get() = rules.count { it.origin == RuleOrigin.CUSTOM || it.origin == RuleOrigin.APPLICATION }
}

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
    val coreUpdateSize: Long = 0L,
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
 * [resolveApp] optionally maps `(uid, packageName)` to `(resolvedPackageName, displayAppName)`.
 */
internal fun parseConnectionsSnapshot(
    json: JSONObject,
    fallbackMemoryBytes: Long = 0L,
    resolveApp: ((uid: Int?, packageName: String) -> Pair<String, String>)? = null
): ConnectionsUiState {
    val arr = json.optJSONArray("connections")
    val list = ArrayList<ActiveConnection>(arr?.length() ?: 0)
    var tcp = 0
    var udp = 0
    if (arr != null) {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val parsed = runCatching { ActiveConnection.fromJson(o) }.getOrNull() ?: continue
            val conn = if (resolveApp != null) {
                val (resolvedPkg, resolvedName) = resolveApp(parsed.uid, parsed.packageName)
                val finalPkg = parsed.packageName.ifBlank { ActiveConnection.safePackage(resolvedPkg) }
                parsed.copy(
                    packageName = finalPkg,
                    appName = resolvedName.ifBlank { parsed.appName }
                )
            } else parsed
            when (conn.network) {
                "tcp" -> tcp++
                "udp" -> udp++
            }
            list += conn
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

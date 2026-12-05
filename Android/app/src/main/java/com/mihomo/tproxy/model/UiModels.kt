package com.mihomo.tproxy.model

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

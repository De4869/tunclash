package com.mihomo.tproxy

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.mihomo.tproxy.core.AutomationGate
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicBoolean

internal enum class AutomationAction { START, STOP, PAUSE, RESUME, SET_MODE }

internal sealed interface AutomationRequest {
    data class Command(val action: AutomationAction, val mode: String? = null) : AutomationRequest
    data class InstallConfig(val url: String) : AutomationRequest
}

internal object AutomationContract {
    const val BROADCAST_ACTION = "com.mihomo.tproxy.action.AUTOMATION"
    const val EXTRA_ACTION = "action"
    const val EXTRA_MODE = "mode"
    const val EXTRA_PENDING_PROFILE_URL = "pending_profile_url"
    private val modes = setOf("rule", "global", "direct")

    fun fromBroadcast(intent: Intent): AutomationRequest.Command? = parseBroadcast(
        intent.action,
        intent.getStringExtra(EXTRA_ACTION),
        intent.getStringExtra(EXTRA_MODE),
        intent.data != null
    )

    internal fun parseBroadcast(
        intentAction: String?,
        actionExtra: String?,
        mode: String?,
        hasData: Boolean
    ): AutomationRequest.Command? {
        if (intentAction != BROADCAST_ACTION || hasData) return null
        return command(actionExtra?.trim()?.lowercase() ?: return null, mode)
    }

    fun fromDeepLink(uri: Uri?): AutomationRequest? = uri?.let { parseDeepLink(it.toString()) }

    internal fun parseDeepLink(value: String): AutomationRequest? {
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        if (uri.scheme != "tunclash" || !uri.userInfo.isNullOrEmpty() ||
            uri.port != -1 || !uri.path.isNullOrEmpty() || uri.fragment != null
        ) return null
        val query = parseQuery(uri.rawQuery) ?: return null
        val action = uri.host?.lowercase() ?: return null
        if (action == "install-config") {
            if (query.keys != setOf("url")) return null
            val url = query["url"]?.singleOrNull()?.trim().orEmpty()
            return if (isHttpUrl(url)) AutomationRequest.InstallConfig(url) else null
        }
        val expected = if (action == "switch") "mode" else null
        if (query.keys != setOfNotNull(expected)) return null
        return command(action, if (expected == null) null else query["mode"]?.singleOrNull())
    }

    private fun parseQuery(raw: String?): Map<String, List<String>>? {
        if (raw == null) return emptyMap()
        if (raw.isEmpty()) return null
        val result = LinkedHashMap<String, MutableList<String>>()
        for (part in raw.split('&')) {
            val pieces = part.split('=', limit = 2)
            val key = decode(pieces[0])?.takeIf { it.isNotEmpty() } ?: return null
            val value = if (pieces.size == 2) decode(pieces[1]) ?: return null else ""
            result.getOrPut(key) { mutableListOf() }.add(value)
        }
        return result
    }

    private fun decode(value: String): String? = runCatching {
        URLDecoder.decode(value, Charsets.UTF_8.name())
    }.getOrNull()

    private fun command(action: String, mode: String?): AutomationRequest.Command? = when (action) {
        "start" -> noMode(AutomationAction.START, mode)
        "stop" -> noMode(AutomationAction.STOP, mode)
        "pause" -> noMode(AutomationAction.PAUSE, mode)
        "resume" -> noMode(AutomationAction.RESUME, mode)
        "setmode", "switch" -> mode?.trim()?.lowercase()
            ?.takeIf { it in modes }
            ?.let { AutomationRequest.Command(AutomationAction.SET_MODE, it) }
        else -> null
    }

    private fun noMode(action: AutomationAction, mode: String?) =
        if (mode == null) AutomationRequest.Command(action) else null

    private fun isHttpUrl(value: String): Boolean {
        if (value.isEmpty() || value.length > 2048 || value.any { it.isWhitespace() || it.isISOControl() }) return false
        val parsed = runCatching { URI(value) }.getOrNull() ?: return false
        return (parsed.scheme == "http" || parsed.scheme == "https") &&
            !parsed.host.isNullOrBlank() && parsed.userInfo == null
    }
}

/** A UI-less deep-link endpoint; configuration installation is handed to the visible UI. */
class AutomationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == Intent.ACTION_VIEW) {
            when (val request = AutomationContract.fromDeepLink(intent.data)) {
                // Keep this translucent activity alive until the command finishes: finishing first
                // can let the system reclaim a cold-started process mid-start.
                is AutomationRequest.Command -> if (AutomationGate.isEnabled(this)) {
                    execute(request) {
                        runOnUiThread { if (!isFinishing && !isDestroyed) finish() }
                    }
                } else finish()
                is AutomationRequest.InstallConfig -> {
                    startActivity(
                        Intent(this, MainActivity::class.java)
                            .putExtra(AutomationContract.EXTRA_PENDING_PROFILE_URL, request.url)
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    )
                    finish()
                }
                null -> finish()
            }
        } else finish()
    }

    private fun execute(request: AutomationRequest.Command, onDone: () -> Unit) =
        appContainer.coreRepo.run {
            when (request.action) {
                AutomationAction.START -> startProxy(onDone)
                AutomationAction.STOP -> stopCore(onDone)
                AutomationAction.PAUSE -> pauseProxy(onDone)
                AutomationAction.RESUME -> resumeProxy(onDone)
                AutomationAction.SET_MODE -> setMode(requireNotNull(request.mode), onDone)
            }
        }
}

/** External automation receivers must use an explicit broadcast targeting this package. */
class AutomationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Off by default: an exported receiver without this gate would let any installed
        // app start/stop the proxy or change its mode.
        if (!AutomationGate.isEnabled(context)) return
        val request = AutomationContract.fromBroadcast(intent) ?: return
        val pendingResult = goAsync()
        val finished = AtomicBoolean(false)
        val mainHandler = Handler(Looper.getMainLooper())
        val timeoutTask = Runnable {
            if (finished.compareAndSet(false, true)) pendingResult.finish()
        }
        // Stay safely under Android's ~10s BroadcastReceiver ANR deadline even on cold start.
        mainHandler.postDelayed(timeoutTask, 8_500L)
        val complete = {
            mainHandler.removeCallbacks(timeoutTask)
            if (finished.compareAndSet(false, true)) pendingResult.finish()
        }
        with(context.applicationContext.appContainer.coreRepo) {
            when (request.action) {
                AutomationAction.START -> startProxy(complete)
                AutomationAction.STOP -> stopCore(complete)
                AutomationAction.PAUSE -> pauseProxy(complete)
                AutomationAction.RESUME -> resumeProxy(complete)
                AutomationAction.SET_MODE -> setMode(requireNotNull(request.mode), complete)
            }
        }
    }
}

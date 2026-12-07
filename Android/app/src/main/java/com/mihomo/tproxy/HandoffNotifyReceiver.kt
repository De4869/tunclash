package com.mihomo.tproxy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Non-exported receiver invoked exclusively by root-side `ctl.sh netwatch` when a network
 * handoff completes while TunClash is frozen or stopped in the background.
 */
class HandoffNotifyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val msg = intent.getStringExtra(EXTRA_MESSAGE)?.trim().orEmpty()
        if (msg.isBlank()) return
        val critical = intent.getBooleanExtra(EXTRA_CRITICAL, false)
        if (!critical) {
            val enabled = runCatching {
                context.applicationContext.appContainer.settingsRepo.settings.value.notifyNetworkSwitch
            }.getOrDefault(true)
            if (!enabled) return
        }
        HandoffNotifier.show(context.applicationContext, msg, critical = critical)
    }

    companion object {
        const val EXTRA_MESSAGE = "message"
        const val EXTRA_CRITICAL = "critical"
    }
}

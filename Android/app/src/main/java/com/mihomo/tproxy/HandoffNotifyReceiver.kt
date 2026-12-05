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
        val enabled = runCatching {
            context.applicationContext.appContainer.settingsRepo.settings.value.notifyNetworkSwitch
        }.getOrDefault(true)
        if (!enabled) return
        HandoffNotifier.show(context.applicationContext, msg)
    }

    companion object {
        const val EXTRA_MESSAGE = "message"
    }
}

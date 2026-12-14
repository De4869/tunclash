package com.mihomo.tproxy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Non-exported receiver invoked exclusively by root-side `ctl.sh netwatch` when a network
 * handoff completes while TunClash is frozen or stopped in the background.
 */
class HandoffNotifyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val msg = intent.getStringExtra(EXTRA_MESSAGE)?.trim().orEmpty()
        if (msg.isBlank()) return
        val critical = intent.getBooleanExtra(EXTRA_CRITICAL, false)
        val appCtx = context.applicationContext
        val settings = runCatching { appCtx.appContainer.settingsRepo.settings.value }.getOrNull()
        val enabled = (settings?.notifyNetworkSwitch ?: true) || (settings?.overlayNetworkSwitch ?: false)

        if (!critical && !enabled) return

        // Tier 1: Android 16+ native Live Updates (HyperIsland / ColorOS Fluid Cloud / One UI / Pixel).
        val useNativeIsland = HandoffNotifier.canPostPromoted(appCtx) && HandoffNotifier.hasPermission(appCtx)
        if (useNativeIsland) {
            HandoffNotifier.show(appCtx, msg, critical = critical)
            return
        }

        // Tier 2: Older Android / non-island ROMs -> non-interactive cross-app floating capsule.
        if (HandoffOverlay.canDraw(appCtx)) {
            // Keep the cold-woken broadcast process alive while the ~3.5s capsule animates out.
            val pending = goAsync()
            val finished = AtomicBoolean(false)
            val finishOnce = {
                if (finished.compareAndSet(false, true)) {
                    runCatching { pending.finish() }
                }
            }
            val safetyCapMs = if (critical) 5600L else 4600L
            Handler(Looper.getMainLooper()).postDelayed(finishOnce, safetyCapMs)
            val scheduled = HandoffOverlay.show(appCtx, msg, critical = critical, onFinished = finishOnce)
            if (critical) {
                HandoffNotifier.show(appCtx, msg, critical = true)
            } else if (!scheduled) {
                finishOnce()
                HandoffNotifier.show(appCtx, msg, critical = false)
            }
            return
        }

        // Tier 3: Graceful fallback to a 4s silent system notification.
        HandoffNotifier.show(appCtx, msg, critical = critical)
    }

    companion object {
        const val EXTRA_MESSAGE = "message"
        const val EXTRA_CRITICAL = "critical"
    }
}

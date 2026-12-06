package com.mihomo.tproxy.core

import android.content.Context

/**
 * Cold-start-safe gate for external automation.
 *
 * Settings live in DataStore and are hydrated asynchronously, so a broadcast arriving
 * in a fresh process would otherwise read defaults: an enabled setup could be ignored,
 * and worse, a disabled one could still act. SharedPreferences is read synchronously,
 * which is exactly what a BroadcastReceiver needs.
 */
object AutomationGate {
    private const val PREFS = "automation"
    private const val KEY_ENABLED = "allow_external_control"

    fun isEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, enabled)
            .commit()
    }
}

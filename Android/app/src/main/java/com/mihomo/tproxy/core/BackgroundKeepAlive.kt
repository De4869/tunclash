package com.mihomo.tproxy.core

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * Helpers for Android background keep-alive (ignoring battery optimizations) and
 * overlay permission (`SYSTEM_ALERT_WINDOW`) used by the global handoff capsule.
 */
object BackgroundKeepAlive {

    fun isIgnoringBatteryOptimizations(ctx: Context): Boolean {
        val pm = ctx.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(ctx.packageName) }.getOrDefault(false)
    }

    fun canDrawOverlays(ctx: Context): Boolean =
        runCatching { Settings.canDrawOverlays(ctx.applicationContext) }.getOrDefault(false)

    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimizations(ctx: Context): Boolean {
        val pkgUri = Uri.parse("package:${ctx.packageName}")
        val candidates = listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
        )
        return launchFirst(ctx, candidates)
    }

    fun openAppDetailsSettings(ctx: Context): Boolean {
        val pkgUri = Uri.parse("package:${ctx.packageName}")
        return launchFirst(ctx, listOf(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)))
    }

    fun openOverlayPermissionSettings(ctx: Context): Boolean {
        val pkgUri = Uri.parse("package:${ctx.packageName}")
        val candidates = listOf(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
        )
        return launchFirst(ctx, candidates)
    }

    /**
     * Reinforces Android's Doze whitelist and background run appops via root so
     * aggressive OEM tombstones (HyperOS / ColorOS / OriginOS) are less likely to
     * freeze TunClash's network handoff watcher.
     */
    fun applyRootBackgroundAllow(ctx: Context, includeDeviceIdle: Boolean = false): Boolean {
        if (!RootShell.hasRoot()) return false
        val pkg = ctx.packageName
        if (!pkg.matches(Regex("[A-Za-z0-9._]{3,128}"))) return false
        val idleCmd = if (includeDeviceIdle) "dumpsys deviceidle whitelist +$pkg 2>/dev/null; " else ""
        val cmd = "${idleCmd}cmd appops set $pkg RUN_IN_BACKGROUND allow 2>/dev/null; " +
            "cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow 2>/dev/null; echo ok"
        return RootShell.exec(cmd, 8).out.contains("ok")
    }

    private fun launchFirst(ctx: Context, intents: List<Intent>): Boolean {
        for (intent in intents) {
            if (ctx !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val started = runCatching {
                ctx.startActivity(intent)
                true
            }.getOrDefault(false)
            if (started) return true
        }
        return false
    }
}

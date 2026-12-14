package com.mihomo.tproxy

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle

/**
 * Posts a brief, silent, auto-expiring (4s) notification when the proxy automatically
 * reconnects after a Wi-Fi <-> Cellular handoff while the app is not in foreground.
 *
 * On Android 16+ (API 36+) with [Manifest.permission.POST_PROMOTED_NOTIFICATIONS] allowed,
 * also requests native Live Update / promoted status-bar chip promotion (which bridges to
 * system island surfaces on supported ROMs) and still auto-expires cleanly after 4 seconds.
 */
object HandoffNotifier {
    const val CHANNEL_ID = "net_handoff"
    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    private const val NOTIF_ID = 1042
    private const val CRITICAL_NOTIF_ID = 1043
    private const val TIMEOUT_MS = 4000L

    fun hasPermission(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    fun canPostPromoted(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return runCatching { nm.canPostPromotedNotifications() }.getOrDefault(false)
    }

    internal fun shortChipText(message: String, critical: Boolean): String = when {
        critical -> "代理已停"
        message.contains("Wi-Fi", ignoreCase = true) -> "已切 Wi-Fi"
        message.contains("5G", ignoreCase = true) -> "已切 5G"
        message.contains("移动网络") || message.contains("蜂窝") -> "已切蜂窝"
        message.contains("以太网") -> "已切有线"
        else -> "已重连"
    }

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val ch = NotificationChannel(
            CHANNEL_ID,
            "切网重连提醒",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "后台切换 Wi-Fi / 蜂窝网络完成自动重连后的短暂横幅或实时胶囊提示（4 秒自动消失）"
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    fun show(
        ctx: Context,
        message: String,
        critical: Boolean = false,
        timeoutMs: Long = TIMEOUT_MS
    ): Boolean {
        if (message.isBlank() || !hasPermission(ctx)) return false
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        ensureChannel(ctx)

        val openIntent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            ctx,
            if (critical) 1 else 0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val promoteLiveUpdate = Build.VERSION.SDK_INT >= 36 && canPostPromoted(ctx)
        val builder = Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle("TunClash")
            .setContentText(message)
            .setContentIntent(pi)
            .setAutoCancel(!promoteLiveUpdate)
            .setCategory(if (critical) Notification.CATEGORY_ERROR else Notification.CATEGORY_STATUS)
            .setOnlyAlertOnce(false)
        if (promoteLiveUpdate) {
            builder
                .setOngoing(true)
                .setShortCriticalText(shortChipText(message, critical))
                .addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        }
        if (!critical) {
            builder.setTimeoutAfter(timeoutMs.coerceAtLeast(1500L))
        }
        val notif = builder.build()

        return runCatching {
            nm.notify(if (critical) CRITICAL_NOTIF_ID else NOTIF_ID, notif)
            true
        }.getOrDefault(false)
    }
}

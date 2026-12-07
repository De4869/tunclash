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

/**
 * Posts a brief, silent, auto-expiring (4s) heads-up notification when the proxy
 * automatically reconnects after a Wi-Fi <-> Cellular handoff while the app is not in foreground.
 */
object HandoffNotifier {
    const val CHANNEL_ID = "net_handoff"
    private const val NOTIF_ID = 1042
    private const val CRITICAL_NOTIF_ID = 1043
    private const val TIMEOUT_MS = 4000L

    fun hasPermission(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val ch = NotificationChannel(
            CHANNEL_ID,
            "切网重连提醒",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "后台切换 Wi-Fi / 蜂窝网络完成自动重连后的短暂横幅提示（4 秒自动消失）"
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    fun show(ctx: Context, message: String, critical: Boolean = false): Boolean {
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

        val builder = Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle("TunClash")
            .setContentText(message)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setCategory(if (critical) Notification.CATEGORY_ERROR else Notification.CATEGORY_STATUS)
            .setOnlyAlertOnce(false)
        if (!critical) {
            builder.setTimeoutAfter(TIMEOUT_MS)
        }
        val notif = builder.build()

        return runCatching {
            nm.notify(if (critical) CRITICAL_NOTIF_ID else NOTIF_ID, notif)
            true
        }.getOrDefault(false)
    }
}

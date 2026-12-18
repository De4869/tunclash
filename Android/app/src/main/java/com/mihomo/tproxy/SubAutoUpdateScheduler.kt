package com.mihomo.tproxy

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import com.mihomo.tproxy.model.Profile

/**
 * Schedules periodic and emergency one-shot subscription updates using Android's native
 * [JobScheduler] (zero extra dependencies, network-aware, and persisted across reboots).
 */
object SubAutoUpdateScheduler {

    const val PERIODIC_JOB_ID = 48691
    const val IMMEDIATE_JOB_ID = 48692
    const val EXTRA_REASON = "reason"
    const val EXTRA_SWITCH_TO_BEST = "switch_to_best"

    /**
     * Synchronizes the periodic subscription refresh job with [intervalHours].
     * Leaves an already scheduled job untouched when its period matches so opening the app
     * never resets the countdown timer.
     */
    fun sync(context: Context, intervalHours: Int) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (intervalHours <= 0) {
            scheduler.cancel(PERIODIC_JOB_ID)
            return
        }
        val safeHours = intervalHours.coerceIn(1, 168)
        val periodMs = safeHours * 3_600_000L
        val flexMs = (periodMs / 4L).coerceIn(15 * 60_000L, 3_600_000L)
        val existing = scheduler.getPendingJob(PERIODIC_JOB_ID)
        if (existing != null && existing.intervalMillis == periodMs) return

        val extras = PersistableBundle().apply {
            putString(EXTRA_REASON, "schedule")
            putInt(EXTRA_SWITCH_TO_BEST, 0)
        }
        val info = JobInfo.Builder(
            PERIODIC_JOB_ID,
            ComponentName(context, SubAutoUpdateJobService::class.java)
        )
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(periodMs, flexMs)
            .setPersisted(true)
            .setExtras(extras)
            .build()
        runCatching { scheduler.schedule(info) }
    }

    /**
     * Enqueues a one-shot subscription refresh job outside BroadcastReceiver's ANR window
     * (used when all nodes in the active group fail while direct internet is alive).
     */
    fun enqueueImmediate(context: Context, reason: String, switchToBest: Boolean = false) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        val extras = PersistableBundle().apply {
            putString(EXTRA_REASON, reason)
            putInt(EXTRA_SWITCH_TO_BEST, if (switchToBest) 1 else 0)
        }
        val info = JobInfo.Builder(
            IMMEDIATE_JOB_ID,
            ComponentName(context, SubAutoUpdateJobService::class.java)
        )
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setOverrideDeadline(15_000L)
            .setExtras(extras)
            .build()
        runCatching { scheduler.schedule(info) }
    }

    /** Returns true when at least one URL subscription is older than [intervalHours]. */
    fun isAnySubscriptionStale(
        profiles: List<Profile>,
        intervalHours: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (intervalHours <= 0) return false
        val thresholdMs = intervalHours.coerceIn(1, 168) * 3_600_000L
        return profiles.any { p ->
            p.kind == "url" && p.url.isNotBlank() && (p.updatedAt <= 0L || nowMs - p.updatedAt >= thresholdMs)
        }
    }
}

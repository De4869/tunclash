package com.mihomo.tproxy

import android.app.job.JobParameters
import android.app.job.JobService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Background [JobService] that silently refreshes URL subscriptions, validates and hot-reloads
 * Mihomo only when the rendered config actually changed, and optionally picks the fastest node
 * after an all-nodes-dead emergency refresh.
 */
class SubAutoUpdateJobService : JobService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val reason = params.extras.getString(SubAutoUpdateScheduler.EXTRA_REASON) ?: "schedule"
        val switchToBest = params.extras.getInt(SubAutoUpdateScheduler.EXTRA_SWITCH_TO_BEST, 0) == 1
        activeJob?.cancel()
        activeJob = serviceScope.launch {
            try {
                val container = applicationContext.appContainer
                container.coreRepo.autoUpdateSubscriptions(
                    reason = reason,
                    switchToBestAfter = switchToBest
                )
                container.settingsRepo.flushWrites()
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        activeJob?.cancel()
        activeJob = null
        return false
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}

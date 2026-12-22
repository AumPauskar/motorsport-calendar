package com.beetstop.calendar.sync

import android.app.job.JobParameters
import android.app.job.JobService
import com.beetstop.calendar.data.RaceRepository
import com.beetstop.calendar.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Periodically refreshes schedule JSON from GitHub Pages and updates all home screen widgets.
 * Uses Android's built-in JobScheduler (zero extra dependencies).
 */
class ScheduleSyncJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters?): Boolean {
        scope.launch {
            val result = RaceRepository.syncFromGitHubPages(applicationContext, force = false)
            WidgetUpdater.updateAll(applicationContext)
            jobFinished(params, !result.success)
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        scope.cancel()
        return true
    }
}

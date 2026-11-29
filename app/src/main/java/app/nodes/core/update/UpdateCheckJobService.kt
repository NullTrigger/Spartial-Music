/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.update

import android.app.job.JobParameters
import android.app.job.JobService
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Runs the periodic GitHub release check outside the app process lifetime. */
class UpdateCheckJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var currentJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val parameters = params ?: return false
        currentJob?.cancel()
        currentJob = scope.launch {
            try {
                val notifier = EntryPointAccessors.fromApplication(
                    applicationContext,
                    UpdateNotifierEntryPoint::class.java,
                ).updateNotifier()
                notifier.notifyIfAvailable()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A transient failure is retried at the next periodic run.
            } finally {
                if (isActive) jobFinished(parameters, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        currentJob?.cancel()
        currentJob = null
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface UpdateNotifierEntryPoint {
    fun updateNotifier(): UpdateNotifier
}

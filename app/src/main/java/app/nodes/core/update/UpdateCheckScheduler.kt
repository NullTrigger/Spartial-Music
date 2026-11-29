/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.update

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import java.util.concurrent.TimeUnit

/**
 * A persisted JobScheduler job is enough here: it needs network access and one
 * small request, not a foreground service or a new WorkManager dependency.
 */
object UpdateCheckScheduler {
    private const val JOB_ID = 0x5A18

    fun schedule(context: Context) {
        val request = JobInfo.Builder(
            JOB_ID,
            ComponentName(context, UpdateCheckJobService::class.java),
        )
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(TimeUnit.HOURS.toMillis(12))
            .setPersisted(true)
            .build()
        runCatching {
            context.getSystemService(JobScheduler::class.java)?.schedule(request)
        }
    }
}

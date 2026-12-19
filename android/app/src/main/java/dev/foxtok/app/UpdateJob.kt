package dev.foxtok.app

import android.app.job.JobParameters
import android.app.job.JobService

class UpdateJob : JobService() {
    @Volatile private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        stopped = false
        Thread {
            var retry = false
            try {
                UpdateClient(dev.foxtok.bootstrap.EmbeddedEnvironment.wrap(this)).checkUpdates()
            } catch (_: Exception) {
                retry = true
            }
            if (!stopped) jobFinished(params, retry)
        }
            .start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stopped = true
        return true
    }
}

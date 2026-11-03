package io.fyno.core

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** Delivers queued requests after process death or while offline; WorkManager retries with backoff. */
internal class DrainWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        FynoCore.attach(applicationContext)
        return if (RequestHandler.drain(applicationContext)) Result.success() else Result.retry()
    }
}

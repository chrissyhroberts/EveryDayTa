package com.everydayta.app

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.ListenableWorker.Result
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** Sends queued observations when a connected network is available. */
class BackgroundSyncWorker(
    context: Context,
    parameters: androidx.work.WorkerParameters
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        return try {
            val result = SyncCoordinator(applicationContext).syncNow()
            if (result.retryable > 0 || result.remaining > 0) Result.retry() else Result.success()
        } catch (_: Exception) {
            // Credentials, endpoint discovery, and transient transport errors
            // must leave the immutable outbox intact for a later attempt.
            Result.retry()
        }
    }
}

object BackgroundSyncScheduler {
    private const val PERIODIC_NAME = "everydayta-background-sync-hourly"
    private const val IMMEDIATE_NAME = "everydayta-background-sync-immediate"
    private const val BACKOFF_MINUTES = 15L

    private fun constraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    /** Keeps one persistent hourly retry schedule across app restarts and reboots. */
    fun ensureScheduled(context: Context) {
        val request = PeriodicWorkRequestBuilder<BackgroundSyncWorker>(
            1, TimeUnit.HOURS, 15, TimeUnit.MINUTES
        ).setConstraints(constraints()).build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, request
        )
    }

    /** Requests a prompt attempt after a local observation is committed. */
    fun requestImmediate(context: Context) {
        val request = OneTimeWorkRequestBuilder<BackgroundSyncWorker>()
            .setConstraints(constraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            IMMEDIATE_NAME, ExistingWorkPolicy.KEEP, request
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(PERIODIC_NAME)
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(IMMEDIATE_NAME)
    }
}

package com.tgdrive.core.download.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.tgdrive.core.common.Log
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Flushes durable [com.tgdrive.core.db.entity.SyncOutboxEntity] mutations to Telegram
 * once network connectivity is available.
 */
@HiltWorker
class CloudSyncFlushWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val cloudSyncManager: CloudSyncManager,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val allOk = cloudSyncManager.flushOutbox()
            if (allOk) Result.success() else Result.retry()
        } catch (t: Throwable) {
            Log.w("CloudSyncFlushWorker failed", t)
            Result.retry()
        }
    }

    companion object {
        private const val WORK_NAME = "cloud_sync_outbox_flush"

        fun enqueue(context: Context) {
            runCatching {
                val req = OneTimeWorkRequestBuilder<CloudSyncFlushWorker>()
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build(),
                    )
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    req,
                )
            }
        }
    }
}

package com.tgdrive.feature.autobackup.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.tgdrive.core.common.Log
import com.tgdrive.core.db.dao.SyncLogDao
import com.tgdrive.feature.autobackup.ActiveBackupRegistry
import com.tgdrive.feature.autobackup.BackupFailureRecord
import com.tgdrive.feature.autobackup.BackupNotifier
import com.tgdrive.feature.autobackup.BackupOrchestrator
import com.tgdrive.feature.autobackup.BackupScheduler
import com.tgdrive.feature.autobackup.StagingManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * WorkManager worker that performs one AutoBackup job.
 *
 * This is now a thin wrapper around [BackupOrchestrator]. All scan/diff/
 * upload/finalize logic lives in the orchestrator, which is shared between
 * periodic runs (this Worker) and manual runs (also enqueued via the
 * scheduler so they go through the same code path).
 *
 * ## Cancellation
 *
 * The user can cancel via:
 *   1. The notification's "Cancel" action (handled by [BackupActionReceiver]).
 *      This calls [ActiveBackupRegistry.requestCancellation], which the
 *      orchestrator polls at every chunk boundary → throws
 *      CancellationException → exits cleanly → we return Result.failure().
 *   2. WorkManager.cancelAllWorkByTag("autobackup"). This cancels the
 *      coroutine directly → CancellationException propagates → same path.
 *
 * ## Retries
 *
 * WorkManager backs off exponentially (initial 30s, max 5min, max 3 retries).
 * We return Result.failure() for unrecoverable errors (no folders, TDLib
 * not authorized), and Result.success() for SUCCESS/PARTIAL/CANCELLED.
 *
 * Per spec §8 (WorkManager AutoBackup Job Spec) + §F-05.
 */
@HiltWorker
class BackupWorker @AssistedInject constructor(
    @Assisted private val ctx: Context,
    @Assisted params: WorkerParameters,
    private val orchestrator: BackupOrchestrator,
    private val stagingManager: StagingManager,
    private val notifier: BackupNotifier,
    private val registry: ActiveBackupRegistry,
    private val scheduler: BackupScheduler,
    private val syncLogDao: SyncLogDao,
) : CoroutineWorker(ctx, params) {

    companion object {
        const val KEY_PROGRESS_COUNT = "count"
        const val KEY_PROGRESS_TOTAL = "total"
        const val KEY_JOB_ID = "job_id"
        const val KEY_IS_MANUAL = "is_manual"
        const val KEY_RETRY_PATHS = "retry_paths"
        const val KEY_RETRY_SOURCE_JOB_ID = "retry_source_job_id"
        const val KEY_OVERRIDE_FOLDER_URI = "override_folder_uri"
        const val KEY_OVERRIDE_TARGET_ID = "override_target_id"
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        notifier.buildForegroundInfo("autobackup", 0, 0, null)

    override suspend fun doWork(): Result {
        val jobId = inputData.getString(KEY_JOB_ID) ?: java.util.UUID.randomUUID().toString()
        val effectiveJobId = when (jobId) {
            "periodic" -> "periodic_${System.currentTimeMillis()}"
            "scheduled" -> "scheduled_${System.currentTimeMillis()}"
            else -> jobId
        }
        val isManual = inputData.getBoolean(KEY_IS_MANUAL, false)
        val directRetryPaths = inputData.getStringArray(KEY_RETRY_PATHS)?.toSet()?.takeIf { it.isNotEmpty() }
        val retrySourceJobId = inputData.getString(KEY_RETRY_SOURCE_JOB_ID)?.takeIf { it.isNotBlank() }
        val retryPaths = directRetryPaths ?: retrySourceJobId?.let { srcId ->
            runCatching {
                syncLogDao.get(srcId)?.failedDetailsJson?.let { raw ->
                    BackupFailureRecord.retryablePaths(BackupFailureRecord.decode(raw))
                        .toSet()
                        .takeIf { it.isNotEmpty() }
                }
            }.getOrNull()
        }
        val overrideFolderUris = inputData.getString(KEY_OVERRIDE_FOLDER_URI)
            ?.takeIf { it.isNotBlank() }
            ?.let { listOf(it) }
        val rawTarget = inputData.getLong(KEY_OVERRIDE_TARGET_ID, Long.MIN_VALUE)
        val overrideTargetId = rawTarget.takeIf { it != Long.MIN_VALUE }

        Log.i("BackupWorker: starting $effectiveJobId (manual=$isManual, runAttemptCount=$runAttemptCount)")

        // TOP-LEVEL CRASH GUARD: This is the LAST line of defense against
        // hard crashes. Every exception that escapes the orchestrator's
        // internal try/catch is caught here and converted to a Result.failure
        // instead of crashing the app. This is critical because:
        //
        //   1. On Android 14+, an uncaught exception in a WorkManager worker
        //      process can crash the entire app (not just the worker).
        //   2. The user reported "hard crash" — meaning the app closes to
        //      the home screen. This guard ensures that NEVER happens from
        //      the backup path.
        //
        // The guard wraps EVERYTHING — the orchestrator call, the outcome
        // handling, AND the finally block. If even the finally block throws,
        // we catch it and return Result.failure.
        return try {
            val outcome = orchestrator.runBackup(
                jobId = effectiveJobId,
                isManual = isManual,
                onlyLocalPaths = retryPaths,
                overrideFolderUris = overrideFolderUris,
                overrideTargetFolderId = overrideTargetId,
                setForeground = { jId, count, total, subText ->
                    // CRITICAL: Re-throw CancellationException — never swallow.
                    try {
                        setForeground(notifier.buildForegroundInfo(jId, count, total, subText))
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Log.w("BackupWorker: setForeground failed", t)
                        throw t // Re-throw so the orchestrator can degrade gracefully.
                    }
                },
            )
            when (outcome) {
                is BackupOrchestrator.RunOutcome.Success -> {
                    Log.i("BackupWorker: $effectiveJobId SUCCESS — uploaded=${outcome.uploaded}")
                    Result.success(workDataOf(KEY_JOB_ID to effectiveJobId))
                }
                is BackupOrchestrator.RunOutcome.Partial -> {
                    Log.i("BackupWorker: $effectiveJobId PARTIAL — uploaded=${outcome.uploaded}/${outcome.total}")
                    Result.success(workDataOf(KEY_JOB_ID to effectiveJobId))
                }
                is BackupOrchestrator.RunOutcome.Cancelled -> {
                    Log.i("BackupWorker: $effectiveJobId CANCELLED — uploaded=${outcome.uploaded}/${outcome.total}")
                    Result.success(workDataOf(KEY_JOB_ID to effectiveJobId))
                }
                is BackupOrchestrator.RunOutcome.Skipped -> {
                    Log.i("BackupWorker: $effectiveJobId SKIPPED — ${outcome.reason}")
                    Result.success(workDataOf(KEY_JOB_ID to effectiveJobId))
                }
                is BackupOrchestrator.RunOutcome.Failed -> {
                    Log.w("BackupWorker: $effectiveJobId FAILED — ${outcome.message} (retryable=${outcome.retryable})")
                    if (outcome.retryable && runAttemptCount < 3) {
                        Result.retry()
                    } else {
                        try {
                            notifier.showResult(effectiveJobId, outcome.uploaded, 0, partial = false, failed = true)
                        } catch (_: Throwable) {}
                        Result.failure(workDataOf(KEY_JOB_ID to effectiveJobId))
                    }
                }
            }
        } catch (t: CancellationException) {
            Log.i("BackupWorker: $effectiveJobId coroutine cancelled")
            throw t
        } catch (t: Throwable) {
            // LAST RESORT: catch EVERYTHING. This prevents the app from
            // hard-crashing no matter what goes wrong inside the orchestrator.
            Log.e("BackupWorker: $effectiveJobId UNCAUGHT error (crash guard)", t)
            try {
                notifier.showResult(effectiveJobId, 0, 0, partial = false, failed = true)
            } catch (_: Throwable) {}
            if (runAttemptCount < 3) Result.retry()
            else Result.failure(workDataOf(KEY_JOB_ID to effectiveJobId))
        } finally {
            withContext(NonCancellable) {
                // These cleanup calls are wrapped in their own try/catch so
                // they can't cause a secondary crash even during coroutine cancellation.
                try { notifier.cancelForeground() } catch (_: Throwable) {}
                try { stagingManager.purgeStale() } catch (_: Throwable) {}
                try { if (registry.active.value?.phase?.isTerminal != true) registry.finish() } catch (_: Throwable) {}
                if (!isManual) {
                    try { scheduler.armContentUriTriggerIfEnabled(rearmFromWorker = true) } catch (_: Throwable) {}
                }
            }
        }
    }
}

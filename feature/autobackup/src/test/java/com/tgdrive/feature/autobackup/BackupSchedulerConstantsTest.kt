package com.tgdrive.feature.autobackup

import androidx.work.ExistingWorkPolicy
import com.google.common.truth.Truth.assertThat
import io.mockk.mockk
import org.junit.jupiter.api.Test

class BackupSchedulerConstantsTest {

    @Test
    fun `periodic work name is stable across releases`() {
        // Per spec §8: unique name "autobackup_periodic" with KEEP policy.
        // Changing this string would orphan any existing scheduled work
        // after an app update — keep it stable.
        assertThat(BackupScheduler.PERIODIC_WORK_NAME).isEqualTo("autobackup_periodic")
        assertThat(BackupScheduler.ONE_TIME_WORK_NAME).isEqualTo("autobackup_onetime")
    }

    @Test
    fun `contentTriggerPolicy uses APPEND_OR_REPLACE only when rearming from worker`() {
        val scheduler = BackupScheduler(
            ctx = mockk(relaxed = true),
            preferences = mockk(relaxed = true),
            registry = ActiveBackupRegistry(),
            folderWatcher = mockk(relaxed = true),
        )
        assertThat(scheduler.contentTriggerPolicy(rearmFromWorker = false))
            .isEqualTo(ExistingWorkPolicy.KEEP)
        assertThat(scheduler.contentTriggerPolicy(rearmFromWorker = true))
            .isEqualTo(ExistingWorkPolicy.APPEND_OR_REPLACE)
    }
}

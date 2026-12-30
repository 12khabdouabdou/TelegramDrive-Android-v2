package com.tgdrive.feature.browser

import android.content.Context
import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.audio.AudioPlayerController
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.datastore.AppPreferences
import com.tgdrive.core.datastore.AppPreferencesData
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.download.BatchExportManager
import com.tgdrive.core.download.BulkDeleteManager
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.DownloadQueueState
import com.tgdrive.core.download.FileTransferOps
import com.tgdrive.core.download.MediaThumbnailCache
import com.tgdrive.core.download.OfflinePinStore
import com.tgdrive.core.download.UploadManager
import com.tgdrive.core.download.UploadQueueState
import com.tgdrive.core.download.UploadTracker
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.AccessLockManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.security.BiometricHelper
import com.tgdrive.core.telegram.TelegramClient
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class FolderAccessLockTest {

    @Test
    fun `locked folder fails closed without biometrics or password and authenticateFolder stays locked`(
        @TempDir tmp: File,
    ) = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        val dispatchers = object : DispatchersProvider {
            override val io: CoroutineDispatcher = testDispatcher
            override val default: CoroutineDispatcher = testDispatcher
            override val main: CoroutineDispatcher = testDispatcher
            override val unconfined: CoroutineDispatcher = testDispatcher
        }
        val chatId = 42L
        val prefsFlow = MutableStateFlow(AppPreferencesData(lockedFolderChatIds = setOf(chatId.toString())))
        val prefs = mockk<AppPreferences>(relaxed = true) {
            every { data } returns prefsFlow
        }
        val telegramClient = mockk<TelegramClient>(relaxed = true) {
            every { newMessages } returns MutableSharedFlow()
            every { deletedMessages } returns MutableSharedFlow()
        }
        val fileCacheDao = mockk<FileCacheDao>(relaxed = true) {
            every { observeForChat(any(), any(), any()) } returns MutableStateFlow(emptyList())
        }
        val downloadManager = mockk<DownloadManager>(relaxed = true) {
            every { state } returns MutableStateFlow(DownloadQueueState())
        }
        val uploadManager = mockk<UploadManager>(relaxed = true) {
            every { uploads } returns MutableStateFlow(UploadQueueState())
            every { completedChatEvents } returns MutableSharedFlow()
            every { batchSummaryEvents } returns MutableSharedFlow()
        }
        val mediaThumbnailCache = mockk<MediaThumbnailCache>(relaxed = true) {
            every { thumbnailReady } returns MutableSharedFlow()
        }
        val cloudSyncManager = mockk<CloudSyncManager>(relaxed = true) {
            every { cloudMetaVersion } returns MutableStateFlow(0)
        }
        val bulkDeleteManager = mockk<BulkDeleteManager>(relaxed = true) {
            every { activeJobs } returns MutableStateFlow(emptyList())
            every { completions } returns MutableSharedFlow()
        }
        val biometricHelper = mockk<BiometricHelper>(relaxed = true) {
            every { availability() } returns BiometricHelper.Availability.NO_HARDWARE
        }
        val accessLockManager = mockk<AccessLockManager>(relaxed = true) {
            every { hasPassword() } returns false
            every { verifyPassword(any(), any()) } returns false
            every { lockoutRemainingMs(any()) } returns 5_000L
        }
        val filesDir = File(tmp, "files").apply { mkdirs() }
        val cacheDir = File(tmp, "cache").apply { mkdirs() }
        val appContext = mockk<Context>(relaxed = true) {
            every { this@mockk.filesDir } returns filesDir
            every { this@mockk.cacheDir } returns cacheDir
            every { getString(R.string.access_lock_biometric_unavailable_fallback) } returns "biometric unavailable"
            every { getString(R.string.access_lock_locked_out, 5L) } returns "locked out 5s"
        }

        val vm = FolderViewModel(
            telegramClient = telegramClient,
            fileCacheDao = fileCacheDao,
            folderDao = mockk<FolderDao>(relaxed = true),
            preferences = prefs,
            dispatchers = dispatchers,
            downloadManager = downloadManager,
            audioPlayerController = mockk<AudioPlayerController>(relaxed = true),
            uploadTracker = mockk<UploadTracker>(relaxed = true),
            uploadManager = uploadManager,
            backupCrypto = mockk<BackupCrypto>(relaxed = true),
            accessLockManager = accessLockManager,
            biometricHelper = biometricHelper,
            offlinePinStore = mockk<OfflinePinStore>(relaxed = true),
            trashEntryDao = mockk<TrashEntryDao>(relaxed = true),
            cloudSyncManager = cloudSyncManager,
            mediaThumbnailCache = mediaThumbnailCache,
            bulkDeleteManager = bulkDeleteManager,
            fileTransferOps = mockk<FileTransferOps>(relaxed = true),
            batchExportManager = mockk<BatchExportManager>(relaxed = true),
            appContext = appContext,
        )
        val collectJob = backgroundScope.launch { vm.state.collect {} }
        try {
            // Before bind, folderLockReady is false so content stays gated
            assertThat(vm.state.value.folderLockReady).isFalse()

            vm.bind(chatId)
            runCurrent()

            assertThat(vm.state.value.folderLockReady).isTrue()
            assertThat(vm.state.value.isFolderLockRequired).isTrue()
            assertThat(vm.state.value.isFolderUnlocked).isFalse()

            vm.authenticateFolder(mockk(relaxed = true), "Unlock", "Folder")
            runCurrent()
            assertThat(vm.state.value.isFolderUnlocked).isFalse()
            assertThat(vm.state.value.lockError).isEqualTo("biometric unavailable")

            vm.unlockFolderWithPassword("wrong!")
            runCurrent()
            assertThat(vm.state.value.isFolderUnlocked).isFalse()
            assertThat(vm.state.value.lockError).isEqualTo("locked out 5s")
        } finally {
            collectJob.cancel()
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }
}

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
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.DownloadQueueState
import com.tgdrive.core.download.MediaThumbnailCache
import com.tgdrive.core.download.OfflinePinStore
import com.tgdrive.core.download.PassVaultCloudVerifier
import com.tgdrive.core.download.UploadManager
import com.tgdrive.core.download.ai.MediaAiIndexer
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.AccessLockManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.security.BiometricHelper
import io.mockk.coEvery
import io.mockk.coVerify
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
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VaultViewModelTest {

    @Test
    fun `searchQuery updates synchronously while filteredItems debounces and clears immediately`() =
        runTest {
            val testDispatcher = StandardTestDispatcher(testScheduler)
            Dispatchers.setMain(testDispatcher)
            val dispatchers = object : DispatchersProvider {
                override val io: CoroutineDispatcher = testDispatcher
                override val default: CoroutineDispatcher = testDispatcher
                override val main: CoroutineDispatcher = testDispatcher
                override val unconfined: CoroutineDispatcher = testDispatcher
            }
            val vaultItems = listOf(
                sampleVaultItem(1L, "tax_invoice.pdf.tgenc"),
                sampleVaultItem(2L, "holiday_photo.jpg.tgenc"),
            )
            val fileCacheDao = mockk<FileCacheDao>(relaxed = true) {
                every { observeEncryptedVaultFiles() } returns MutableStateFlow(vaultItems)
            }
            val folderDao = mockk<FolderDao>(relaxed = true) {
                every { observeAll() } returns MutableStateFlow(emptyList())
            }
            val prefs = mockk<AppPreferences>(relaxed = true) {
                every { data } returns MutableStateFlow(AppPreferencesData())
            }
            val biometricHelper = mockk<BiometricHelper>(relaxed = true) {
                every { availability() } returns BiometricHelper.Availability.NO_HARDWARE
            }
            val accessLockManager = mockk<AccessLockManager>(relaxed = true) {
                coEvery { hasPassword() } returns false
            }
            val thumbReadyFlow = MutableSharedFlow<Pair<Long, Long>>(extraBufferCapacity = 8)
            val thumbCache = mockk<MediaThumbnailCache>(relaxed = true) {
                every { thumbnailReady } returns thumbReadyFlow
            }
            val downloadManager = mockk<DownloadManager>(relaxed = true) {
                every { state } returns MutableStateFlow(DownloadQueueState())
            }
            val cloudMetaFlow = MutableStateFlow(0)
            val cloudSync = mockk<CloudSyncManager>(relaxed = true) {
                every { cloudMetaVersion } returns cloudMetaFlow
            }
            val backupCrypto = mockk<BackupCrypto>(relaxed = true) {
                every { hasVaultPassphrase() } returns true
                every { passphraseFingerprint() } returns "AB12-CD34"
            }

            val vm = VaultViewModel(
                fileCacheDao = fileCacheDao,
                folderDao = folderDao,
                trashEntryDao = mockk<TrashEntryDao>(relaxed = true),
                preferences = prefs,
                biometricHelper = biometricHelper,
                accessLockManager = accessLockManager,
                mediaThumbnailCache = thumbCache,
                downloadManager = downloadManager,
                offlinePinStore = mockk<OfflinePinStore>(relaxed = true),
                uploadManager = mockk<UploadManager>(relaxed = true),
                backupCrypto = backupCrypto,
                passVaultCloudVerifier = mockk<PassVaultCloudVerifier>(relaxed = true),
                cloudSyncManager = cloudSync,
                mediaAiIndexer = mockk<MediaAiIndexer>(relaxed = true),
                audioPlayerController = mockk<AudioPlayerController>(relaxed = true),
                quickFileActions = mockk<QuickFileActions>(relaxed = true),
                batchExportManager = mockk<com.tgdrive.core.download.BatchExportManager>(relaxed = true),
                dispatchers = dispatchers,
                appContext = mockk<Context>(relaxed = true),
            )
            val collectJob = backgroundScope.launch { vm.state.collect {} }
            try {
                runCurrent()
                assertThat(vm.state.value.isUnlocked).isTrue()
                assertThat(vm.state.value.filteredItems).hasSize(2)

                vm.setSearchQuery("invoice")
                assertThat(vm.searchQuery.value).isEqualTo("invoice")

                advanceTimeBy(150L)
                runCurrent()
                assertThat(vm.state.value.filteredItems.map { it.messageId }).containsExactly(1L)

                vm.setSearchQuery("")
                assertThat(vm.searchQuery.value).isEmpty()
                runCurrent()
                assertThat(vm.state.value.filteredItems).hasSize(2)

                val target = vaultItems[1]
                vm.requestThumbnail(target, force = true)
                thumbReadyFlow.emit(target.chatId to target.messageId)
                cloudMetaFlow.value = 1
                runCurrent()

                coVerify(exactly = 1) { thumbCache.ensureEncryptedThumbnail(target, force = true) }
                assertThat(vm.state.value.thumbReadyVersions[target.chatId to target.messageId]).isEqualTo(1)
                assertThat(vm.state.value.thumbRefreshNonce).isAtLeast(1)
            } finally {
                collectJob.cancel()
                vm.viewModelScope.cancel()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `vault lock fails closed when enabled without biometrics or password and authenticate stays locked`() =
        runTest {
            val testDispatcher = StandardTestDispatcher(testScheduler)
            Dispatchers.setMain(testDispatcher)
            val dispatchers = object : DispatchersProvider {
                override val io: CoroutineDispatcher = testDispatcher
                override val default: CoroutineDispatcher = testDispatcher
                override val main: CoroutineDispatcher = testDispatcher
                override val unconfined: CoroutineDispatcher = testDispatcher
            }
            val fileCacheDao = mockk<FileCacheDao>(relaxed = true) {
                every { observeEncryptedVaultFiles() } returns MutableStateFlow(listOf(sampleVaultItem(1L, "secret.pdf.tgenc")))
            }
            val folderDao = mockk<FolderDao>(relaxed = true) {
                every { observeAll() } returns MutableStateFlow(emptyList())
            }
            val prefs = mockk<AppPreferences>(relaxed = true) {
                every { data } returns MutableStateFlow(AppPreferencesData(vaultAccessLockEnabled = true))
            }
            val biometricHelper = mockk<BiometricHelper>(relaxed = true) {
                every { availability() } returns BiometricHelper.Availability.NOT_ENROLLED
            }
            val accessLockManager = mockk<AccessLockManager>(relaxed = true) {
                every { hasPassword() } returns false
                every { verifyPassword(any(), any()) } returns false
                every { lockoutRemainingMs(any()) } returns 12_500L
            }
            val thumbCache = mockk<MediaThumbnailCache>(relaxed = true) {
                every { thumbnailReady } returns MutableSharedFlow(extraBufferCapacity = 4)
            }
            val downloadManager = mockk<DownloadManager>(relaxed = true) {
                every { state } returns MutableStateFlow(DownloadQueueState())
            }
            val cloudSync = mockk<CloudSyncManager>(relaxed = true) {
                every { cloudMetaVersion } returns MutableStateFlow(0)
            }
            val appContext = mockk<Context>(relaxed = true) {
                every { getString(R.string.access_lock_biometric_unavailable_fallback) } returns "biometric unavailable"
                every { getString(R.string.access_lock_locked_out, 13L) } returns "locked out 13s"
            }

            val vm = VaultViewModel(
                fileCacheDao = fileCacheDao,
                folderDao = folderDao,
                trashEntryDao = mockk<TrashEntryDao>(relaxed = true),
                preferences = prefs,
                biometricHelper = biometricHelper,
                accessLockManager = accessLockManager,
                mediaThumbnailCache = thumbCache,
                downloadManager = downloadManager,
                offlinePinStore = mockk<OfflinePinStore>(relaxed = true),
                uploadManager = mockk<UploadManager>(relaxed = true),
                backupCrypto = mockk<BackupCrypto>(relaxed = true),
                passVaultCloudVerifier = mockk<PassVaultCloudVerifier>(relaxed = true),
                cloudSyncManager = cloudSync,
                mediaAiIndexer = mockk<MediaAiIndexer>(relaxed = true),
                audioPlayerController = mockk<AudioPlayerController>(relaxed = true),
                quickFileActions = mockk<QuickFileActions>(relaxed = true),
                batchExportManager = mockk<com.tgdrive.core.download.BatchExportManager>(relaxed = true),
                dispatchers = dispatchers,
                appContext = appContext,
            )
            val collectJob = backgroundScope.launch { vm.state.collect {} }
            try {
                runCurrent()
                assertThat(vm.state.value.ready).isTrue()
                assertThat(vm.state.value.biometricRequired).isTrue()
                assertThat(vm.state.value.isUnlocked).isFalse()

                vm.authenticate(mockk(relaxed = true), "Unlock", "Vault")
                runCurrent()
                assertThat(vm.state.value.isUnlocked).isFalse()
                assertThat(vm.state.value.error).isEqualTo("biometric unavailable")

                vm.unlockWithPassword("wrong!")
                runCurrent()
                assertThat(vm.state.value.isUnlocked).isFalse()
                assertThat(vm.state.value.error).isEqualTo("locked out 13s")
            } finally {
                collectJob.cancel()
                vm.viewModelScope.cancel()
                Dispatchers.resetMain()
            }
        }

    private fun sampleVaultItem(id: Long, fileName: String) = FileCacheEntity(
        messageId = id,
        chatId = 100L,
        fileName = fileName,
        fileSize = 4096L,
        mimeType = "application/octet-stream",
        thumbnailPath = null,
        remoteId = "rem_$id",
        date = 1_700_000_000_000L + id,
        isEncryptedVault = true,
    )
}

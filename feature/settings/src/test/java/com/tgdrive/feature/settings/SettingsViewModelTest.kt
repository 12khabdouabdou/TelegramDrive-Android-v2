package com.tgdrive.feature.settings

import android.content.Context
import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.audio.AudioPlayerController
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.datastore.AppPreferences
import com.tgdrive.core.datastore.AppPreferencesData
import com.tgdrive.core.db.dao.AlbumDao
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.dao.PendingUploadDao
import com.tgdrive.core.db.dao.SyncLogDao
import com.tgdrive.core.db.dao.SyncedFileDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.dao.ZipEntryDao
import com.tgdrive.core.download.DecryptedTempSweeper
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.MediaThumbnailCache
import com.tgdrive.core.download.OfflinePinStore
import com.tgdrive.core.download.PassVaultCloudVerifier
import com.tgdrive.core.download.UploadManager
import com.tgdrive.core.download.index.ZipSessionPasswordStore
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.AccessLockManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.security.BiometricHelper
import com.tgdrive.core.security.KeystoreHelper
import com.tgdrive.core.telegram.TelegramClient
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private fun createVm(
        testDispatcher: CoroutineDispatcher,
        accessLockManager: AccessLockManager,
        zipSessionPasswordStore: ZipSessionPasswordStore = mockk(relaxed = true),
        appContext: Context = mockk(relaxed = true),
    ): SettingsViewModel {
        val dispatchers = object : DispatchersProvider {
            override val main: CoroutineDispatcher = testDispatcher
            override val io: CoroutineDispatcher = testDispatcher
            override val default: CoroutineDispatcher = testDispatcher
            override val unconfined: CoroutineDispatcher = testDispatcher
        }
        val prefs = mockk<AppPreferences>(relaxed = true) {
            every { data } returns MutableStateFlow(AppPreferencesData())
        }
        val cloudSync = mockk<CloudSyncManager>(relaxed = true) {
            every { syncing } returns MutableStateFlow(false)
        }
        return SettingsViewModel(
            preferences = prefs,
            keystore = mockk<KeystoreHelper>(relaxed = true),
            backupCrypto = mockk<BackupCrypto>(relaxed = true),
            accessLockManager = accessLockManager,
            biometricHelper = mockk<BiometricHelper>(relaxed = true),
            telegramClient = mockk<TelegramClient>(relaxed = true),
            downloadManager = mockk<DownloadManager>(relaxed = true),
            uploadManager = mockk<UploadManager>(relaxed = true),
            mediaThumbnailCache = mockk<MediaThumbnailCache>(relaxed = true),
            decryptedTempSweeper = mockk<DecryptedTempSweeper>(relaxed = true),
            passVaultCloudVerifier = mockk<PassVaultCloudVerifier>(relaxed = true),
            zipSessionPasswordStore = zipSessionPasswordStore,
            audioPlayerController = mockk<AudioPlayerController>(relaxed = true),
            folderDao = mockk<FolderDao>(relaxed = true),
            fileCacheDao = mockk<FileCacheDao>(relaxed = true),
            syncedFileDao = mockk<SyncedFileDao>(relaxed = true),
            syncLogDao = mockk<SyncLogDao>(relaxed = true),
            zipEntryDao = mockk<ZipEntryDao>(relaxed = true),
            trashEntryDao = mockk<TrashEntryDao>(relaxed = true),
            albumDao = mockk<AlbumDao>(relaxed = true),
            pendingUploadDao = mockk<PendingUploadDao>(relaxed = true),
            cloudSyncManager = cloudSync,
            appContext = appContext,
            dispatchers = dispatchers,
            offlinePinStore = mockk<OfflinePinStore>(relaxed = true),
        )
    }

    @Test
    fun `setAccessPasswordAsync requires verification when password exists`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        val accessLock = mockk<AccessLockManager>(relaxed = true) {
            every { hasPassword() } returns true
            every { verifyPassword("wrong123", any()) } returns false
            every { verifyPassword("oldpass1", any()) } returns true
            every { setPassword("newpass1") } returns true
            every { setPassword("12345") } returns false
        }
        val vm = createVm(testDispatcher, accessLock)
        try {
            assertThat(vm.setAccessPasswordAsync("newpass1")).isFalse()
            assertThat(vm.setAccessPasswordAsync("newpass1", currentPassword = "wrong123")).isFalse()
            verify(exactly = 0) { accessLock.setPassword(any()) }

            assertThat(vm.setAccessPasswordAsync("newpass1", currentPassword = "oldpass1")).isTrue()
            assertThat(vm.setAccessPasswordAsync("12345", biometricVerified = true)).isFalse()
            assertThat(vm.setAccessPasswordAsync("newpass1", biometricVerified = true)).isTrue()
            verify(exactly = 2) { accessLock.setPassword("newpass1") }
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `clearAccessPasswordAsync requires verification when password exists`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        val accessLock = mockk<AccessLockManager>(relaxed = true) {
            every { hasPassword() } returns true
            every { verifyPassword("wrong123", any()) } returns false
            every { verifyPassword("oldpass1", any()) } returns true
        }
        val vm = createVm(testDispatcher, accessLock)
        try {
            assertThat(vm.clearAccessPasswordAsync()).isFalse()
            assertThat(vm.clearAccessPasswordAsync(currentPassword = "wrong123")).isFalse()
            verify(exactly = 0) { accessLock.clearPassword() }

            assertThat(vm.clearAccessPasswordAsync(currentPassword = "oldpass1")).isTrue()
            assertThat(vm.clearAccessPasswordAsync(biometricVerified = true)).isTrue()
            verify(exactly = 2) { accessLock.clearPassword() }
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `logout clears zip session passwords and purges pending share and html preview dirs`(
        @TempDir tmp: File,
    ) = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        val filesRoot = File(tmp, "files").apply { mkdirs() }
        val cacheRoot = File(tmp, "cache").apply { mkdirs() }
        val pendingShare = File(filesRoot, "pending_share_uploads/secret.pdf").apply {
            parentFile?.mkdirs()
            writeBytes("secret".toByteArray())
        }
        val htmlPreview = File(cacheRoot, "${DecryptedTempSweeper.HTML_PREVIEW_PREFIX}session1/index.html").apply {
            parentFile?.mkdirs()
            writeBytes("<html/>".toByteArray())
        }
        val zipStore = mockk<ZipSessionPasswordStore>(relaxed = true)
        val ctx = mockk<Context>(relaxed = true) {
            every { filesDir } returns filesRoot
            every { cacheDir } returns cacheRoot
        }
        val vm = createVm(
            testDispatcher = testDispatcher,
            accessLockManager = mockk(relaxed = true),
            zipSessionPasswordStore = zipStore,
            appContext = ctx,
        )
        try {
            vm.logout()
            advanceUntilIdle()
            verify(exactly = 1) { zipStore.clear() }
            assertThat(pendingShare.exists()).isFalse()
            assertThat(htmlPreview.exists()).isFalse()
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }
}

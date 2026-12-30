package com.tgdrive.core.download

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.security.KeystoreHelper
import com.tgdrive.core.telegram.MessagePage
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.telegram.TelegramMessage
import com.tgdrive.core.telegram.TelegramPathTag
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.security.MessageDigest

class DuplicateDetectorTest {

    private fun testDispatchers(d: CoroutineDispatcher): DispatchersProvider =
        object : DispatchersProvider {
            override val main: CoroutineDispatcher = d
            override val io: CoroutineDispatcher = d
            override val default: CoroutineDispatcher = d
            override val unconfined: CoroutineDispatcher = d
        }

    private fun inMemoryCrypto(passphrase: String? = null): BackupCrypto {
        val map = mutableMapOf<String, String>()
        val ks = object : KeystoreHelper(object : ContextWrapper(null) {}) {
            override fun getString(key: String, default: String?): String? = map[key] ?: default
            override fun putString(key: String, value: String): Boolean {
                map[key] = value
                return true
            }
            override fun remove(key: String): Boolean {
                map.remove(key)
                return true
            }
        }
        return BackupCrypto(ks).apply {
            if (passphrase != null) setVaultPassphrase(passphrase)
        }
    }

    private fun fileUri(file: File): Uri = mockk(relaxed = true) {
        every { scheme } returns "file"
        every { path } returns file.absolutePath
        every { lastPathSegment } returns file.name
    }

    private fun sha256Hex(bytes: ByteArray): String =
        DuplicateDetector.toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun createDetector(
        d: CoroutineDispatcher,
        tg: TelegramClient = mockk(relaxed = true),
        dao: FileCacheDao = mockk(relaxed = true),
        trashDao: TrashEntryDao = mockk(relaxed = true),
        cloudSync: CloudSyncManager = mockk(relaxed = true),
        crypto: BackupCrypto = inMemoryCrypto("vault-pass-42"),
    ): DuplicateDetector = DuplicateDetector(
        ctx = mockk<Context>(relaxed = true),
        telegramClient = tg,
        fileCacheDao = dao,
        trashEntryDao = trashDao,
        cloudSyncManager = cloudSync,
        backupCrypto = crypto,
        dispatchers = testDispatchers(d),
    )

    @Test
    fun `stripLegacyStagingPrefix strips old staging and uuid prefixes without mangling date names`() {
        assertThat(DuplicateDetector.stripLegacyStagingPrefix("a1b2c3d4_photo.jpg.tgenc"))
            .isEqualTo("photo.jpg.tgenc")
        assertThat(DuplicateDetector.stripLegacyStagingPrefix("1732882200000_0f1e2d3c_IMG_001.jpg.tgenc"))
            .isEqualTo("IMG_001.jpg.tgenc")
        assertThat(DuplicateDetector.stripLegacyStagingPrefix("20261129_photo.jpg"))
            .isEqualTo("20261129_photo.jpg")
    }

    @Test
    fun `checkDuplicate detects plaintext and encrypted matches in root and subfolders including legacy prefixes`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val crypto = inMemoryCrypto("secret-vault")
        val f1 = File(tmp, "report.pdf").apply { writeBytes("report".toByteArray()) }
        val f2 = File(tmp, "IMG_001.jpg").apply { writeBytes("img".toByteArray()) }

        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { countForChat(10L) } returns 2
            coEvery { forChat(10L) } returns listOf(
                FileCacheEntity(
                    messageId = 1L,
                    chatId = 10L,
                    fileName = "a1b2c3d4_report.pdf.tgenc",
                    fileSize = 128L,
                    mimeType = "application/octet-stream",
                    thumbnailPath = null,
                    remoteId = "r1",
                    date = 100L,
                    virtualPath = "Work/2026",
                    isEncryptedVault = true,
                ),
                FileCacheEntity(
                    messageId = 2L,
                    chatId = 10L,
                    fileName = "1732882200000_deadbeef_IMG_001.jpg.tgenc",
                    fileSize = 256L,
                    mimeType = "application/octet-stream",
                    thumbnailPath = null,
                    remoteId = "r2",
                    date = 200L,
                    virtualPath = "",
                    isEncryptedVault = true,
                ),
            )
        }
        val detector = createDetector(d, dao = dao, crypto = crypto)
        val index = detector.buildIndex(10L, hydrateRemote = false)

        val resSubfolder = detector.checkDuplicate(
            index,
            DuplicateDetector.Candidate(
                chatId = 10L,
                virtualPath = "Work/2026",
                displayName = "report.pdf",
                plaintextSize = f1.length(),
                uri = fileUri(f1),
                isEncrypted = false,
            ),
        )
        assertThat(resSubfolder.isDuplicate).isTrue()
        assertThat(resSubfolder.reason).isEqualTo(DuplicateDetector.MatchReason.NAME_AND_FOLDER)
        assertThat(resSubfolder.matchedEntity?.messageId).isEqualTo(1L)

        val resRootEnc = detector.checkDuplicate(
            index,
            DuplicateDetector.Candidate(
                chatId = 10L,
                virtualPath = "",
                displayName = "IMG_001.jpg.tgenc",
                plaintextSize = f2.length(),
                uri = fileUri(f2),
                isEncrypted = true,
            ),
        )
        assertThat(resRootEnc.isDuplicate).isTrue()
        assertThat(resRootEnc.matchedEntity?.messageId).isEqualTo(2L)
    }

    @Test
    fun `same content in same subfolder is skipped while different subfolder or different content is allowed`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val crypto = inMemoryCrypto("vault-pass")
        val sameBytes = "identical-photo-content".toByteArray()
        val sameSha = sha256Hex(sameBytes)
        val blindedHash = BackupCrypto.formatBlindedContentHash(crypto.computeBlindedContentTag(sameSha)!!)

        val sameFile = File(tmp, "renamed_copy.jpg").apply { writeBytes(sameBytes) }
        val diffBytes = "completely-different-cover".toByteArray()
        val diffCover = File(tmp, "cover.jpg").apply { writeBytes(diffBytes) }

        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { countForChat(20L) } returns 2
            coEvery { forChat(20L) } returns listOf(
                FileCacheEntity(
                    messageId = 11L,
                    chatId = 20L,
                    fileName = "orig.jpg.tgenc",
                    fileSize = 200L,
                    mimeType = "application/octet-stream",
                    thumbnailPath = null,
                    remoteId = "r11",
                    date = 10L,
                    virtualPath = "FolderA",
                    isEncryptedVault = true,
                    contentSha256 = blindedHash,
                ),
                FileCacheEntity(
                    messageId = 12L,
                    chatId = 20L,
                    fileName = "cover.jpg",
                    fileSize = 50L,
                    mimeType = "image/jpeg",
                    thumbnailPath = null,
                    remoteId = "r12",
                    date = 20L,
                    virtualPath = "AlbumA",
                    contentSha256 = sha256Hex("album-a-cover".toByteArray()),
                ),
            )
        }
        val detector = createDetector(d, dao = dao, crypto = crypto)
        val index = detector.buildIndex(20L, hydrateRemote = false)

        val sameFolderHashMatch = detector.checkDuplicate(
            index,
            DuplicateDetector.Candidate(
                chatId = 20L,
                virtualPath = "FolderA",
                displayName = "renamed_copy.jpg.tgenc",
                plaintextSize = sameFile.length(),
                uri = fileUri(sameFile),
                isEncrypted = true,
            ),
        )
        assertThat(sameFolderHashMatch.isDuplicate).isTrue()
        assertThat(sameFolderHashMatch.reason).isEqualTo(DuplicateDetector.MatchReason.CONTENT_HASH)
        assertThat(sameFolderHashMatch.matchedEntity?.messageId).isEqualTo(11L)

        val otherFolderSameHash = detector.checkDuplicate(
            index,
            DuplicateDetector.Candidate(
                chatId = 20L,
                virtualPath = "FolderB/Sub",
                displayName = "renamed_copy.jpg.tgenc",
                plaintextSize = sameFile.length(),
                uri = fileUri(sameFile),
                isEncrypted = true,
            ),
        )
        assertThat(otherFolderSameHash.isDuplicate).isFalse()

        val replaceOtherFolder = detector.findAllMatchesForReplace(
            index = index,
            virtualPath = "FolderB/Sub",
            displayName = "renamed_copy.jpg.tgenc",
            plaintextSha256 = sameSha,
            blindedHash = blindedHash,
        )
        assertThat(replaceOtherFolder).isEmpty()

        val replaceSameFolder = detector.findAllMatchesForReplace(
            index = index,
            virtualPath = "FolderA",
            displayName = "renamed_copy.jpg.tgenc",
            plaintextSha256 = sameSha,
            blindedHash = blindedHash,
        )
        assertThat(replaceSameFolder.map { it.messageId }).containsExactly(11L)

        val sameNameDiffContent = detector.checkDuplicate(
            index,
            DuplicateDetector.Candidate(
                chatId = 20L,
                virtualPath = "AlbumB",
                displayName = "cover.jpg",
                plaintextSize = diffCover.length(),
                uri = fileUri(diffCover),
                isEncrypted = false,
            ),
        )
        assertThat(sameNameDiffContent.isDuplicate).isFalse()
        assertThat(sameNameDiffContent.computedSha256).isEqualTo(sha256Hex(diffBytes))
    }

    @Test
    fun `matches storage saver converted jpg and oversized split archive parts`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val heic = File(tmp, "vacation.heic").apply { writeBytes("heic-raw".toByteArray()) }
        val mkv = File(tmp, "movie.mkv").apply { writeBytes("mkv-bytes".toByteArray()) }

        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { countForChat(30L) } returns 2
            coEvery { forChat(30L) } returns listOf(
                FileCacheEntity(
                    messageId = 21L,
                    chatId = 30L,
                    fileName = "vacation.jpg.tgenc",
                    fileSize = 512L,
                    mimeType = "application/octet-stream",
                    thumbnailPath = null,
                    remoteId = "r21",
                    date = 1L,
                    virtualPath = "Camera/2026",
                    isEncryptedVault = true,
                ),
                FileCacheEntity(
                    messageId = 22L,
                    chatId = 30L,
                    fileName = "movie.mkv.z01",
                    fileSize = 1_900_000_000L,
                    mimeType = "application/zip",
                    thumbnailPath = null,
                    remoteId = "r22",
                    date = 2L,
                    virtualPath = "Movies",
                ),
            )
        }
        val detector = createDetector(d, dao = dao)
        val index = detector.buildIndex(30L, hydrateRemote = false)

        val saverDup = detector.checkDuplicate(
            index,
            DuplicateDetector.Candidate(
                chatId = 30L,
                virtualPath = "Camera/2026",
                displayName = "vacation.heic",
                plaintextSize = heic.length(),
                uri = fileUri(heic),
                isEncrypted = true,
                isStorageSaver = true,
            ),
        )
        assertThat(saverDup.isDuplicate).isTrue()
        assertThat(saverDup.reason).isEqualTo(DuplicateDetector.MatchReason.STORAGE_SAVER_STEM)

        val splitDup = detector.checkDuplicate(
            index,
            DuplicateDetector.Candidate(
                chatId = 30L,
                virtualPath = "Movies",
                displayName = "movie.mkv",
                plaintextSize = mkv.length(),
                uri = fileUri(mkv),
            ),
        )
        assertThat(splitDup.isDuplicate).isTrue()
        assertThat(splitDup.reason).isEqualTo(DuplicateDetector.MatchReason.SPLIT_ARCHIVE)
    }

    @Test
    fun `cold cache hydrates remote chat and blinded encrypted captions excluding trash`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val crypto = inMemoryCrypto("vault-pass")
        val payload = "secret-reinstall-bytes".toByteArray()
        val payloadSha = sha256Hex(payload)
        val localFile = File(tmp, "tax_return.pdf").apply { writeBytes(payload) }

        val blindedPath = crypto.computeBlindedPathTag("Finance/Taxes")!!
        val blindedSha = crypto.computeBlindedContentTag(payloadSha)!!
        val encCaption = TelegramPathTag.formatMetadataCaption(
            virtualPath = "Finance/Taxes",
            plaintextSha256 = payloadSha,
            isEncrypted = true,
            blindedPathTag = blindedPath,
            blindedShaTag = blindedSha,
        )

        val remoteMsgs = listOf(
            TelegramMessage(
                id = 501L,
                chatId = 40L,
                fileName = "tax_return.pdf.tgenc",
                fileSize = 96L,
                mimeType = "application/octet-stream",
                date = 1_700_000_000_000L,
                thumbnailPath = null,
                fileRemoteId = "rem501",
                isVideo = false,
                isImage = false,
                isAudio = false,
                isDocument = true,
                caption = encCaption,
                virtualPathFromCaption = TelegramPathTag.parseVirtualPath(encCaption),
                contentHashFromCaption = TelegramPathTag.parseContentHash(encCaption),
                blindedPathHashFromCaption = TelegramPathTag.parseBlindedPathHash(encCaption),
            ),
            TelegramMessage(
                id = 502L,
                chatId = 40L,
                fileName = "trashed.pdf",
                fileSize = 50L,
                mimeType = "application/pdf",
                date = 1_700_000_000_000L,
                thumbnailPath = null,
                fileRemoteId = "rem502",
                isVideo = false,
                isImage = false,
                isAudio = false,
                isDocument = true,
            ),
        )
        val storedRows = mutableListOf<FileCacheEntity>()
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { countForChat(40L) } answers { storedRows.size }
            coEvery { forChat(40L) } answers { storedRows.toList() }
            coEvery { upsertAll(any()) } answers {
                storedRows.addAll(firstArg<List<FileCacheEntity>>())
            }
        }
        val trashDao = mockk<TrashEntryDao>(relaxed = true) {
            coEvery { getMessageIdsForChat(40L) } returns listOf(502L)
        }
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { fetchMessagesPage(40L, 0L, 100) } returns MessagePage(
                messages = remoteMsgs,
                nextFromMessageId = 501L,
                reachedEnd = true,
            )
        }

        val detector = createDetector(d, tg = tg, dao = dao, trashDao = trashDao, crypto = crypto)
        val index = detector.buildIndex(40L, hydrateRemote = true)

        coVerify(exactly = 1) { tg.fetchMessagesPage(40L, 0L, 100) }
        assertThat(storedRows.map { it.messageId }).containsExactly(501L)

        // Matches even with a cold CloudSyncManager via blinded path + blinded content HMAC tags!
        val check = detector.checkDuplicate(
            index,
            DuplicateDetector.Candidate(
                chatId = 40L,
                virtualPath = "Finance/Taxes",
                displayName = "tax_return.pdf",
                plaintextSize = localFile.length(),
                uri = fileUri(localFile),
                isEncrypted = true,
            ),
        )
        assertThat(check.isDuplicate).isTrue()
        assertThat(check.matchedEntity?.messageId).isEqualTo(501L)

        // Same content into a different subfolder or root must NOT collide with blinded path in Finance/Taxes
        val otherSubfolderCheck = detector.checkDuplicate(
            index,
            DuplicateDetector.Candidate(
                chatId = 40L,
                virtualPath = "Other/Subfolder",
                displayName = "tax_return_copy.pdf",
                plaintextSize = localFile.length(),
                uri = fileUri(localFile),
                isEncrypted = true,
            ),
        )
        assertThat(otherSubfolderCheck.isDuplicate).isFalse()

        val rootCheck = detector.checkDuplicate(
            index,
            DuplicateDetector.Candidate(
                chatId = 40L,
                virtualPath = "",
                displayName = "tax_return_root.pdf",
                plaintextSize = localFile.length(),
                uri = fileUri(localFile),
                isEncrypted = true,
            ),
        )
        assertThat(rootCheck.isDuplicate).isFalse()
    }

    @Test
    fun `partial remote scan does not confirm scan and buildIndex exposes trashedMessageIds`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val existingRow = FileCacheEntity(
            messageId = 10L,
            chatId = 50L,
            fileName = "a.jpg",
            fileSize = 100L,
            mimeType = "image/jpeg",
            thumbnailPath = null,
            remoteId = "r10",
            date = 1L,
        )
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { countForChat(50L) } returns 1
            coEvery { forChat(50L) } returns listOf(existingRow)
        }
        val trashDao = mockk<TrashEntryDao>(relaxed = true) {
            coEvery { getMessageIdsForChat(50L) } returns listOf(99L)
        }
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { fetchMessagesPage(50L, 0L, 100) } returns MessagePage(
                messages = listOf(
                    TelegramMessage(
                        id = 10L,
                        chatId = 50L,
                        fileName = "a.jpg",
                        fileSize = 100L,
                        mimeType = "image/jpeg",
                        date = 1L,
                        thumbnailPath = null,
                        fileRemoteId = "r10",
                        isImage = true,
                        isVideo = false,
                        isAudio = false,
                        isDocument = false,
                    ),
                ),
                nextFromMessageId = 5L,
                reachedEnd = false,
            )
            coEvery { fetchMessagesPage(50L, 5L, 100) } returns MessagePage(
                messages = listOf(
                    TelegramMessage(
                        id = 10L,
                        chatId = 50L,
                        fileName = "a.jpg",
                        fileSize = 100L,
                        mimeType = "image/jpeg",
                        date = 1L,
                        thumbnailPath = null,
                        fileRemoteId = "r10",
                        isImage = true,
                        isVideo = false,
                        isAudio = false,
                        isDocument = false,
                    ),
                ),
                nextFromMessageId = 4L,
                reachedEnd = false,
            )
        }

        val detector = createDetector(d, tg = tg, dao = dao, trashDao = trashDao)
        val index = detector.buildIndex(50L, hydrateRemote = true)

        assertThat(detector.isChatHydrated(50L)).isTrue()
        assertThat(detector.hasConfirmedRemoteScan(50L)).isFalse()
        assertThat(index.trashedMessageIds).containsExactly(99L)
    }
}

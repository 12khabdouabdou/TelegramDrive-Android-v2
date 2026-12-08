package com.tgdrive.core.download

import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.dao.SmartRuleDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.SmartRuleEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.telegram.TelegramClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class SmartRulesEngineTest {

    private fun sampleFile(
        name: String,
        size: Long = 1_000_000L,
        mime: String = "application/pdf",
        aiTags: String? = null,
    ) = FileCacheEntity(
        messageId = 10L,
        chatId = 1L,
        fileName = name,
        fileSize = size,
        mimeType = mime,
        thumbnailPath = null,
        date = 1_700_000_000_000L,
        aiTags = aiTags,
    )

    @Test
    fun `matches extension glob size mime and tag conditions accurately`() {
        val pdfRule = SmartRuleEntity(
            id = "r1",
            name = "Large PDFs",
            triggerKind = SmartRulesEngine.TRIGGER_UPLOAD_COMPLETE,
            conditionPattern = "ext:pdf size:>5mb",
            actionKind = SmartRulesEngine.ACTION_STAR,
            actionTarget = "",
            enabled = true,
            createdAtMs = 1L,
        )
        assertThat(SmartRulesEngine.matches(pdfRule, sampleFile("Contract.pdf", size = 8_000_000L))).isTrue()
        assertThat(SmartRulesEngine.matches(pdfRule, sampleFile("Small.pdf", size = 500_000L))).isFalse()
        assertThat(
            SmartRulesEngine.matches(pdfRule, sampleFile("Movie.mp4", size = 20_000_000L, mime = "video/mp4")),
        ).isFalse()

        val videoRule = SmartRuleEntity(
            id = "r2",
            name = "Invoices",
            triggerKind = SmartRulesEngine.TRIGGER_UPLOAD_COMPLETE,
            conditionPattern = "name:*invoice* tag:receipt",
            actionKind = SmartRulesEngine.ACTION_PIN_OFFLINE,
            actionTarget = "",
            enabled = true,
            createdAtMs = 2L,
        )
        assertThat(
            SmartRulesEngine.matches(
                videoRule,
                sampleFile("may_invoice_2025.jpg", mime = "image/jpeg", aiTags = "paper, receipt"),
            ),
        ).isTrue()
        assertThat(
            SmartRulesEngine.matches(
                videoRule.copy(enabled = false),
                sampleFile("may_invoice_2025.jpg", aiTags = "receipt"),
            ),
        ).isFalse()
    }

    @Test
    fun `evaluateAndApply deduplicates tags syncs metadata and pins offline source file`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val dispatchers = object : DispatchersProvider {
            override val io: CoroutineDispatcher = d
            override val main: CoroutineDispatcher = d
            override val default: CoroutineDispatcher = d
            override val unconfined: CoroutineDispatcher = d
        }
        val localSrc = File(tmp, "receipt.pdf").apply { writeBytes("pdf-content".toByteArray()) }
        val rules = listOf(
            SmartRuleEntity(
                id = "star",
                name = "Star PDFs",
                triggerKind = SmartRulesEngine.TRIGGER_UPLOAD_COMPLETE,
                conditionPattern = "ext:pdf",
                actionKind = SmartRulesEngine.ACTION_STAR,
                actionTarget = "",
                enabled = true,
                createdAtMs = 1L,
            ),
            SmartRuleEntity(
                id = "tag_dup",
                name = "Tag Finance",
                triggerKind = SmartRulesEngine.TRIGGER_UPLOAD_COMPLETE,
                conditionPattern = "ext:pdf",
                actionKind = SmartRulesEngine.ACTION_TAG,
                actionTarget = "finance",
                enabled = true,
                createdAtMs = 2L,
            ),
            SmartRuleEntity(
                id = "pin",
                name = "Pin Offline",
                triggerKind = SmartRulesEngine.TRIGGER_UPLOAD_COMPLETE,
                conditionPattern = "ext:pdf",
                actionKind = SmartRulesEngine.ACTION_PIN_OFFLINE,
                actionTarget = "",
                enabled = true,
                createdAtMs = 3L,
            ),
        )
        val ruleDao = mockk<SmartRuleDao> {
            coEvery { getEnabled() } returns rules
        }
        val fileDao = mockk<FileCacheDao>(relaxed = true)
        val pinStore = mockk<OfflinePinStore>(relaxed = true) {
            coEvery { pinFile(any(), any(), any(), any()) } returns "/pinned/receipt.pdf"
        }
        val thumbCache = mockk<MediaThumbnailCache>(relaxed = true)
        val tg = mockk<TelegramClient>(relaxed = true)
        val cloudSync = mockk<CloudSyncManager>(relaxed = true)
        val folderDao = mockk<FolderDao>(relaxed = true) {
            coEvery { getByChannelId(any()) } returns null
        }
        val fileTransferOps = FileTransferOps(tg, fileDao, folderDao, pinStore, thumbCache, cloudSync, dispatchers)

        val engine = SmartRulesEngine(ruleDao, fileDao, pinStore, fileTransferOps, cloudSync, dispatchers)
        val file = sampleFile("receipt.pdf").copy(userNote = "Finance")
        val count = engine.evaluateAndApply(file, localSourcePath = localSrc.absolutePath)

        assertThat(count).isEqualTo(3)
        coVerify { fileDao.setStarred(1L, 10L, true) }
        verify { cloudSync.noteStarChanged(1L, 10L, true) }
        coVerify(exactly = 0) { fileDao.updateUserNote(any(), any(), any()) }
        coVerify { pinStore.pinFile(1L, 10L, localSrc.absolutePath, "receipt.pdf") }
    }

    @Test
    fun `matches and evaluateAndApply filter by triggerKind`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val dispatchers = object : DispatchersProvider {
            override val io: CoroutineDispatcher = d
            override val main: CoroutineDispatcher = d
            override val default: CoroutineDispatcher = d
            override val unconfined: CoroutineDispatcher = d
        }
        val mediaRule = SmartRuleEntity(
            id = "media_star",
            name = "Star AI Photos",
            triggerKind = SmartRulesEngine.TRIGGER_NEW_MEDIA,
            conditionPattern = "ext:jpg",
            actionKind = SmartRulesEngine.ACTION_STAR,
            actionTarget = "",
            enabled = true,
            createdAtMs = 1L,
        )
        assertThat(
            SmartRulesEngine.matches(mediaRule, sampleFile("pic.jpg"), SmartRulesEngine.TRIGGER_UPLOAD_COMPLETE),
        ).isFalse()
        assertThat(
            SmartRulesEngine.matches(mediaRule, sampleFile("pic.jpg"), SmartRulesEngine.TRIGGER_NEW_MEDIA),
        ).isTrue()

        val ruleDao = mockk<SmartRuleDao> { coEvery { getEnabled() } returns listOf(mediaRule) }
        val fileDao = mockk<FileCacheDao>(relaxed = true)
        val pinStore = mockk<OfflinePinStore>(relaxed = true)
        val thumbCache = mockk<MediaThumbnailCache>(relaxed = true)
        val tg = mockk<TelegramClient>(relaxed = true)
        val cloudSync = mockk<CloudSyncManager>(relaxed = true)
        val folderDao = mockk<FolderDao>(relaxed = true) { coEvery { getByChannelId(any()) } returns null }
        val ops = FileTransferOps(tg, fileDao, folderDao, pinStore, thumbCache, cloudSync, dispatchers)
        val engine = SmartRulesEngine(ruleDao, fileDao, pinStore, ops, cloudSync, dispatchers)

        val skipped = engine.evaluateAndApply(
            file = sampleFile("pic.jpg"),
            triggerKind = SmartRulesEngine.TRIGGER_UPLOAD_COMPLETE,
        )
        assertThat(skipped).isEqualTo(0)

        val applied = engine.evaluateAndApply(
            file = sampleFile("pic.jpg"),
            triggerKind = SmartRulesEngine.TRIGGER_NEW_MEDIA,
        )
        assertThat(applied).isEqualTo(1)
        coVerify { fileDao.setStarred(1L, 10L, true) }
    }

    @Test
    fun `validatePatternError accepts valid multi-token patterns and returns typed errors`() {
        assertThat(SmartRulesEngine.validatePatternError("ext:pdf|docx size:>5mb")).isNull()
        assertThat(SmartRulesEngine.validatePatternError("name:*invoice* mime:application/* tag:tax")).isNull()

        assertThat(SmartRulesEngine.validatePatternError("   "))
            .isEqualTo(SmartRulesEngine.PatternValidationError.EMPTY)
        assertThat(SmartRulesEngine.validatePatternError("ext:"))
            .isEqualTo(SmartRulesEngine.PatternValidationError.MISSING_EXT)
        assertThat(SmartRulesEngine.validatePatternError("name:"))
            .isEqualTo(SmartRulesEngine.PatternValidationError.MISSING_NAME)
        assertThat(SmartRulesEngine.validatePatternError("size:>abc"))
            .isEqualTo(SmartRulesEngine.PatternValidationError.INVALID_SIZE_VALUE)
        assertThat(SmartRulesEngine.validatePatternError("size:10mb"))
            .isEqualTo(SmartRulesEngine.PatternValidationError.INVALID_SIZE_OPERATOR)
    }

    @Test
    fun `previewMatches counts matches and caps sample names`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val dispatchers = object : DispatchersProvider {
            override val io: CoroutineDispatcher = d
            override val main: CoroutineDispatcher = d
            override val default: CoroutineDispatcher = d
            override val unconfined: CoroutineDispatcher = d
        }
        val items = listOf(
            sampleFile("Doc1.pdf"),
            sampleFile("Doc2.pdf"),
            sampleFile("Doc3.pdf"),
            sampleFile("Photo.jpg", mime = "image/jpeg"),
        )
        val ruleDao = mockk<SmartRuleDao>(relaxed = true)
        val fileDao = mockk<FileCacheDao> { coEvery { getAll() } returns items }
        val pinStore = mockk<OfflinePinStore>(relaxed = true)
        val thumbCache = mockk<MediaThumbnailCache>(relaxed = true)
        val tg = mockk<TelegramClient>(relaxed = true)
        val cloudSync = mockk<CloudSyncManager>(relaxed = true)
        val folderDao = mockk<FolderDao>(relaxed = true)
        val ops = FileTransferOps(tg, fileDao, folderDao, pinStore, thumbCache, cloudSync, dispatchers)
        val engine = SmartRulesEngine(ruleDao, fileDao, pinStore, ops, cloudSync, dispatchers)

        val preview = engine.previewMatches("ext:pdf", sampleLimit = 2)

        assertThat(preview.matchedCount).isEqualTo(3)
        assertThat(preview.sampleNames).containsExactly("Doc1.pdf", "Doc2.pdf")
    }

    @Test
    fun `runRuleOnExistingLibrary applies matching action retroactively`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val dispatchers = object : DispatchersProvider {
            override val io: CoroutineDispatcher = d
            override val main: CoroutineDispatcher = d
            override val default: CoroutineDispatcher = d
            override val unconfined: CoroutineDispatcher = d
        }
        val rule = SmartRuleEntity(
            id = "retro",
            name = "Star PDFs",
            triggerKind = SmartRulesEngine.TRIGGER_UPLOAD_COMPLETE,
            conditionPattern = "ext:pdf",
            actionKind = SmartRulesEngine.ACTION_STAR,
            actionTarget = "",
            enabled = true,
            createdAtMs = 1L,
        )
        val pdf1 = sampleFile("a.pdf").copy(messageId = 101L)
        val jpg = sampleFile("b.jpg", mime = "image/jpeg").copy(messageId = 102L)
        val ruleDao = mockk<SmartRuleDao>(relaxed = true)
        val fileDao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { getAll() } returns listOf(pdf1, jpg)
        }
        val pinStore = mockk<OfflinePinStore>(relaxed = true)
        val thumbCache = mockk<MediaThumbnailCache>(relaxed = true)
        val tg = mockk<TelegramClient>(relaxed = true)
        val cloudSync = mockk<CloudSyncManager>(relaxed = true)
        val folderDao = mockk<FolderDao>(relaxed = true)
        val ops = FileTransferOps(tg, fileDao, folderDao, pinStore, thumbCache, cloudSync, dispatchers)
        val engine = SmartRulesEngine(ruleDao, fileDao, pinStore, ops, cloudSync, dispatchers)

        val count = engine.runRuleOnExistingLibrary(rule)

        assertThat(count).isEqualTo(1)
        coVerify(exactly = 1) { fileDao.setStarred(1L, 101L, true) }
        coVerify(exactly = 0) { fileDao.setStarred(1L, 102L, true) }
    }
}

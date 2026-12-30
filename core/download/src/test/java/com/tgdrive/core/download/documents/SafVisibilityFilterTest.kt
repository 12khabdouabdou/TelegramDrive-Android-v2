package com.tgdrive.core.download.documents

import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.FolderEntity
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class SafVisibilityFilterTest {

    private fun sampleFile(
        chatId: Long = 100L,
        messageId: Long = 1L,
        fileName: String = "photo.jpg",
        isLocked: Boolean = false,
        isEncryptedVault: Boolean = false,
    ) = FileCacheEntity(
        messageId = messageId,
        chatId = chatId,
        fileName = fileName,
        fileSize = 1024L,
        mimeType = "image/jpeg",
        thumbnailPath = null,
        date = 1_700_000_000L,
        isLocked = isLocked,
        isEncryptedVault = isEncryptedVault,
    )

    @Test
    fun `public regular file is visible when not trashed or locked`() {
        val visible = !TelegramDocumentsProvider.SafVisibilityFilter.isHiddenFile(
            file = sampleFile(),
            trashedIds = emptySet(),
            vaultChatIds = emptySet(),
        )
        assertThat(visible).isTrue()
    }

    @Test
    fun `locked vault tgenc tgethumb and trashed files are hidden`() {
        val filter = TelegramDocumentsProvider.SafVisibilityFilter
        assertThat(filter.isHiddenFile(sampleFile(isLocked = true), emptySet())).isTrue()
        assertThat(filter.isHiddenFile(sampleFile(isEncryptedVault = true), emptySet())).isTrue()
        assertThat(filter.isHiddenFile(sampleFile(fileName = "secret.zip.tgenc"), emptySet())).isTrue()
        assertThat(filter.isHiddenFile(sampleFile(fileName = "thumb_100_1.tgethumb"), emptySet())).isTrue()
        assertThat(filter.isHiddenFile(sampleFile(chatId = 100L, messageId = 7L), setOf(100L to 7L))).isTrue()
        assertThat(filter.isHiddenFile(sampleFile(chatId = 555L), emptySet(), setOf(555L))).isTrue()
        assertThat(filter.isHiddenFolder(555L, setOf(555L))).isTrue()
        assertThat(filter.isHiddenFolder(100L, setOf(555L))).isFalse()
        assertThat(filter.isHiddenFolder(200L, emptySet(), setOf(200L))).isTrue()
        assertThat(filter.isHiddenFile(sampleFile(chatId = 200L), emptySet(), emptySet(), setOf(200L))).isTrue()
    }

    @Test
    fun `SafDocId encodes and parses chat, virtualDir, file, and draft IDs cleanly`() {
        val ids = TelegramDocumentsProvider.SafDocId

        val chatIdDoc = ids.chat(-100987654321L)
        assertThat(ids.parseChatId(chatIdDoc)).isEqualTo(-100987654321L)
        assertThat(ids.parseFileKey(chatIdDoc)).isNull()

        val vdirDoc = ids.virtualDir(-100123L, "Work/2026/Receipts & Taxes")
        assertThat(ids.parseVirtualDir(vdirDoc)).isEqualTo(-100123L to "Work/2026/Receipts & Taxes")
        assertThat(ids.parseChatId(vdirDoc)).isNull()

        val fileDoc = ids.file(-100123L, 424242L)
        assertThat(ids.parseFileKey(fileDoc)).isEqualTo(-100123L to 424242L)

        val draftDoc = ids.draft(-100123L, "Work/2026", "scan_01.pdf")
        assertThat(ids.parseDraft(draftDoc)).isEqualTo(Triple(-100123L, "Work/2026", "scan_01.pdf"))

        assertThat(ids.parseVirtualDir("vdir_bad_nothex!")).isNull()
        assertThat(ids.parseDraft("draft_only_two")).isNull()
    }

    @Test
    fun `SafAccessPolicy blocks writes for MEMBER vault locked folders and path traversal`(@TempDir tmp: File) {
        val policy = TelegramDocumentsProvider.SafAccessPolicy
        val ownerFolder = FolderEntity(channelId = 10L, title = "Work", createdAt = 1L, accessRole = "OWNER")
        val memberFolder = FolderEntity(channelId = 20L, title = "Shared", createdAt = 1L, accessRole = "MEMBER")
        val vaultFolder = FolderEntity(channelId = 30L, title = "Vault", createdAt = 1L, isVault = true)

        assertThat(policy.canWriteToFolder(10L, ownerFolder, emptySet())).isTrue()
        assertThat(policy.canWriteToFolder(20L, memberFolder, emptySet())).isFalse()
        assertThat(policy.canWriteToFolder(30L, vaultFolder, emptySet())).isFalse()
        assertThat(policy.canWriteToFolder(10L, ownerFolder, setOf(10L))).isFalse()

        val draftsRoot = File(tmp, "saf_drafts").apply { mkdirs() }
        val goodDraft = File(draftsRoot, "10_report.pdf")
        val traversalDraft = File(draftsRoot, "../escape.pdf")
        assertThat(policy.isDraftPathContained(draftsRoot, goodDraft)).isTrue()
        assertThat(policy.isDraftPathContained(draftsRoot, traversalDraft)).isFalse()
    }

    @Test
    fun `buildSafFtsQuery strips metacharacters and builds prefix tokens`() {
        val provider = TelegramDocumentsProvider()
        assertThat(provider.buildSafFtsQuery("   ")).isNull()
        assertThat(provider.buildSafFtsQuery("\"*^():")).isNull()
        assertThat(provider.buildSafFtsQuery("invoice \"2026\"-tax")).isEqualTo("invoice* 2026* tax*")
    }
}

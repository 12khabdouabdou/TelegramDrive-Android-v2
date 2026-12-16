package com.tgdrive.feature.browser

import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.db.entity.FileCacheEntity
import org.junit.jupiter.api.Test

class CloudFileOpenRouterTest {

    private fun entity(
        fileName: String,
        mimeType: String? = null,
        isEncryptedVault: Boolean = false,
    ): FileCacheEntity =
        FileCacheEntity(
            messageId = 10L,
            chatId = 1L,
            fileName = fileName,
            fileSize = 512L,
            mimeType = mimeType,
            thumbnailPath = null,
            remoteId = "rem_10",
            date = 1000L,
            isEncryptedVault = isEncryptedVault,
        )

    @Test
    fun `encrypted tgenc HTML routes to OpenHtml when vault passphrase is saved and DecryptVault otherwise`() {
        val encHtml = entity("index.html.tgenc", "application/octet-stream", isEncryptedVault = true)
        assertThat(decideCloudFileOpen(encHtml, hasVaultPassphrase = true))
            .isEqualTo(CloudFileOpenDecision.OpenHtml)
        assertThat(decideCloudFileOpen(encHtml, hasVaultPassphrase = false))
            .isEqualTo(CloudFileOpenDecision.DecryptVault)
    }

    @Test
    fun `non-HTML encrypted files always route to DecryptVault`() {
        assertThat(decideCloudFileOpen(entity("notes.txt.tgenc"), hasVaultPassphrase = true))
            .isEqualTo(CloudFileOpenDecision.DecryptVault)
        assertThat(decideCloudFileOpen(entity("photo.jpg", isEncryptedVault = true), hasVaultPassphrase = true))
            .isEqualTo(CloudFileOpenDecision.DecryptVault)
    }

    @Test
    fun `plain and vault-flagged zip archives route to OpenZip while tgenc zip routes to DecryptVault`() {
        assertThat(decideCloudFileOpen(entity("site.zip"), hasVaultPassphrase = false))
            .isEqualTo(CloudFileOpenDecision.OpenZip)
        assertThat(decideCloudFileOpen(entity("vault_site.ZIP", isEncryptedVault = true), hasVaultPassphrase = false))
            .isEqualTo(CloudFileOpenDecision.OpenZip)
        assertThat(decideCloudFileOpen(entity("secret.zip.tgenc"), hasVaultPassphrase = true))
            .isEqualTo(CloudFileOpenDecision.DecryptVault)
    }

    @Test
    fun `plaintext files route across HTML text media PDF and fallback in expected priority`() {
        assertThat(decideCloudFileOpen(entity("index.html", "text/html"), hasVaultPassphrase = false))
            .isEqualTo(CloudFileOpenDecision.OpenHtml)
        assertThat(decideCloudFileOpen(entity("page.XHTML"), hasVaultPassphrase = false))
            .isEqualTo(CloudFileOpenDecision.OpenHtml)
        assertThat(decideCloudFileOpen(entity("notes.md"), hasVaultPassphrase = false))
            .isEqualTo(CloudFileOpenDecision.OpenText)
        assertThat(decideCloudFileOpen(entity("doc.pdf"), hasVaultPassphrase = false))
            .isEqualTo(CloudFileOpenDecision.OpenPdf)
        assertThat(decideCloudFileOpen(entity("clip.mp4"), hasVaultPassphrase = false))
            .isEqualTo(CloudFileOpenDecision.OpenVideo)
        assertThat(decideCloudFileOpen(entity("photo.png"), hasVaultPassphrase = false))
            .isEqualTo(CloudFileOpenDecision.OpenImage)
        assertThat(decideCloudFileOpen(entity("track.mp3"), hasVaultPassphrase = false))
            .isEqualTo(CloudFileOpenDecision.OpenAudio)
        assertThat(decideCloudFileOpen(entity("binary.dat"), hasVaultPassphrase = false))
            .isEqualTo(CloudFileOpenDecision.Fallback)
    }
}

package com.tgdrive.core.download

import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.db.entity.FolderEntity
import org.junit.jupiter.api.Test

class SavedMessagesHashtagRouterTest {

    @Test
    fun `parses hashtags and routes to non-vault folder by slug or prefix`() {
        val tags = SavedMessagesInboxService.parseHashtags("Tax return #Taxes_2026 #Urgent receipt #taxes_2026")
        assertThat(tags).containsExactly("taxes_2026", "urgent").inOrder()

        val vault = FolderEntity(id = 1L, channelId = 10L, title = "Taxes 2026", createdAt = 1L, isVault = true)
        val realTaxes = FolderEntity(id = 2L, channelId = 20L, title = "Taxes 2026", createdAt = 2L, isVault = false)
        val work = FolderEntity(id = 3L, channelId = 30L, title = "Work Documents", createdAt = 3L, isVault = false)

        val picked = SavedMessagesInboxService.routeHashtagToFolder(tags, listOf(vault, realTaxes, work))
        assertThat(picked?.channelId).isEqualTo(20L)

        val workPicked = SavedMessagesInboxService.routeHashtagToFolder(
            SavedMessagesInboxService.parseHashtags("forward #work"),
            listOf(vault, realTaxes, work),
        )
        assertThat(workPicked?.channelId).isEqualTo(30L)
    }
}

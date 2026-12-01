package com.tgdrive.core.download

import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.SmartRuleEntity
import org.junit.jupiter.api.Test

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
}

package com.tgdrive.core.telegram

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TelegramPathTagTest {

    @Test
    fun `sanitizeDisplayName strips traversal, control chars, dots, and keeps unicode leaves`() {
        assertThat(TelegramPathTag.sanitizeDisplayName("../../etc/passwd")).isEqualTo("passwd")
        assertThat(TelegramPathTag.sanitizeDisplayName("""..\..\evil.txt""")).isEqualTo("evil.txt")
        assertThat(TelegramPathTag.sanitizeDisplayName("dir/sub/report.pdf")).isEqualTo("report.pdf")
        assertThat(TelegramPathTag.sanitizeDisplayName("..")).isEmpty()
        assertThat(TelegramPathTag.sanitizeDisplayName(".")).isEmpty()
        assertThat(TelegramPathTag.sanitizeDisplayName("...")).isEmpty()
        assertThat(TelegramPathTag.sanitizeDisplayName("   ")).isEmpty()
        assertThat(TelegramPathTag.sanitizeDisplayName("ab\u0000cd\u0007ef.txt")).isEqualTo("abcdef.txt")
        assertThat(TelegramPathTag.sanitizeDisplayName("line1\nline2.pdf")).isEqualTo("line1 line2.pdf")
        assertThat(TelegramPathTag.sanitizeDisplayName("été_résumé_🔒.pdf")).isEqualTo("été_résumé_🔒.pdf")
        assertThat(TelegramPathTag.sanitizeDisplayName("a".repeat(300) + ".txt").length).isEqualTo(255)
    }

    @Test
    fun `parseDisplayName and upsertDisplayNameCaption apply sanitization`() {
        val caption = "tgdrive:path=Docs\ntgdrive:name=../../secret.pdf"
        assertThat(TelegramPathTag.parseDisplayName(caption)).isEqualTo("secret.pdf")
        assertThat(TelegramPathTag.parseDisplayName("tgdrive:name=..")).isEmpty()

        val updated = TelegramPathTag.upsertDisplayNameCaption(caption, "..\\..\\new\u0000name.txt")
        assertThat(updated).isEqualTo("tgdrive:path=Docs\ntgdrive:name=newname.txt")
        assertThat(TelegramPathTag.upsertDisplayNameCaption("tgdrive:path=Docs", "...")).isEqualTo("tgdrive:path=Docs")
    }
}

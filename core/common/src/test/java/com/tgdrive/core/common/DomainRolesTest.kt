package com.tgdrive.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class DomainRolesTest {

    @Test
    fun `FolderAccessRole parses case-insensitively and enforces read-only for member`() {
        assertThat(FolderAccessRole.fromRaw("OWNER")).isEqualTo(FolderAccessRole.OWNER)
        assertThat(FolderAccessRole.fromRaw(" admin ")).isEqualTo(FolderAccessRole.ADMIN)
        assertThat(FolderAccessRole.fromRaw("member")).isEqualTo(FolderAccessRole.MEMBER)
        assertThat(FolderAccessRole.fromRaw(null)).isEqualTo(FolderAccessRole.OWNER)
        assertThat(FolderAccessRole.fromRaw("unknown")).isEqualTo(FolderAccessRole.OWNER)

        assertThat(FolderAccessRole.MEMBER.isReadOnly).isTrue()
        assertThat(FolderAccessRole.MEMBER.canWrite).isFalse()
        assertThat(FolderAccessRole.ADMIN.canWrite).isTrue()
        assertThat(FolderAccessRole.OWNER.canWrite).isTrue()
    }

    @Test
    fun `SmartRuleTrigger and SmartRuleAction parse known raw strings cleanly`() {
        assertThat(SmartRuleTrigger.fromRaw("upload_complete")).isEqualTo(SmartRuleTrigger.UPLOAD_COMPLETE)
        assertThat(SmartRuleTrigger.fromRaw("NEW_MEDIA")).isEqualTo(SmartRuleTrigger.NEW_MEDIA)
        assertThat(SmartRuleTrigger.fromRaw(" ")).isNull()

        assertThat(SmartRuleAction.fromRaw("star")).isEqualTo(SmartRuleAction.STAR)
        assertThat(SmartRuleAction.fromRaw("PIN_OFFLINE")).isEqualTo(SmartRuleAction.PIN_OFFLINE)
        assertThat(SmartRuleAction.fromRaw("move_to_folder")).isEqualTo(SmartRuleAction.MOVE_TO_FOLDER)
        assertThat(SmartRuleAction.fromRaw("tag")).isEqualTo(SmartRuleAction.TAG)
        assertThat(SmartRuleAction.fromRaw("nope")).isNull()
    }
}

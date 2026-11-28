package com.tgdrive.feature.settings

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SettingsCategoryTest {

    @Test
    fun `ALL includes every section category`() {
        for (section in SettingsCategory.entries) {
            assertTrue(SettingsCategory.ALL.includes(section))
        }
    }

    @Test
    fun `specific category includes only itself`() {
        assertTrue(SettingsCategory.GENERAL.includes(SettingsCategory.GENERAL))
        assertFalse(SettingsCategory.GENERAL.includes(SettingsCategory.STORAGE))
        assertTrue(SettingsCategory.SECURITY.includes(SettingsCategory.SECURITY))
        assertFalse(SettingsCategory.SECURITY.includes(SettingsCategory.ACCOUNT))
    }
}

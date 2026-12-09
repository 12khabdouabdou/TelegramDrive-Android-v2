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

    @Test
    fun `last unlock method guard blocks removal when locks are active without fallback`() {
        assertFalse(canRemoveAccessPassword(hasAnyLocks = true, biometricUsable = false))
        assertTrue(canRemoveAccessPassword(hasAnyLocks = true, biometricUsable = true))
        assertTrue(canRemoveAccessPassword(hasAnyLocks = false, biometricUsable = false))

        assertFalse(canDisableBiometricUnlock(hasAnyLocks = true, hasAccessPassword = false))
        assertTrue(canDisableBiometricUnlock(hasAnyLocks = true, hasAccessPassword = true))
        assertTrue(canDisableBiometricUnlock(hasAnyLocks = false, hasAccessPassword = false))
    }
}

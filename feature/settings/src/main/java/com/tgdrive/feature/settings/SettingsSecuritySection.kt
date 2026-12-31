package com.tgdrive.feature.settings

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.security.BiometricHelper
import com.tgdrive.designsystem.components.AuroraIconTile
import com.tgdrive.designsystem.editorial.EditorialPillChip
import com.tgdrive.designsystem.editorial.EditorialSectionCard
import com.tgdrive.designsystem.editorial.EditorialSwitchRow
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun SettingsSecurityCard(
    state: SettingsUiState,
    bioAvail: BiometricHelper.Availability,
    vm: SettingsViewModel,
    context: Context,
    needUnlockMethodMsg: String,
    onRequestLockReauth: (PendingLockReauthAction) -> Unit,
    onOpenPasswordSetup: (pendingEnableVaultLock: Boolean) -> Unit,
    onNotice: (String) -> Unit,
) {
    EditorialSectionCard(title = stringResource(R.string.settings_security)) {
        if (!state.isEncryptionAvailable) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .clip(TgShapes.Large)
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    Icons.Filled.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(20.dp),
                )
                Column {
                    Text(
                        text = stringResource(R.string.settings_encryption_unavailable_title),
                        style = TgTypography.Display.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Text(
                        text = stringResource(R.string.settings_encryption_unavailable_desc),
                        style = TgTypography.Display.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }
        if (state.keystoreRecoveryReset) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .clip(TgShapes.Large)
                    .background(MaterialTheme.colorScheme.tertiaryContainer)
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    Icons.Filled.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.size(20.dp),
                )
                Column {
                    Text(
                        text = stringResource(R.string.settings_keystore_reset_title),
                        style = TgTypography.Display.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    Text(
                        text = stringResource(R.string.settings_keystore_reset_desc),
                        style = TgTypography.Display.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }
        }

        val canToggle = bioAvail == BiometricHelper.Availability.AVAILABLE || state.biometricEnabled
        val bioDesc = if (bioAvail == BiometricHelper.Availability.AVAILABLE || state.biometricEnabled) {
            stringResource(R.string.settings_biometric_desc)
        } else {
            stringResource(R.string.settings_biometric_unavailable)
        }
        val confirmTitle = stringResource(R.string.settings_biometric_confirm_title)
        val confirmSubtitle = stringResource(R.string.settings_biometric_confirm_subtitle)
        var bioToggleError by remember { mutableStateOf<String?>(null) }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(TgShapes.Large)
                .toggleable(
                    value = state.biometricEnabled,
                    enabled = canToggle,
                    role = Role.Switch,
                    onValueChange = { target ->
                        if (!canToggle) return@toggleable
                        bioToggleError = null
                        if (!target && bioAvail != BiometricHelper.Availability.AVAILABLE) {
                            vm.setBiometric(false)
                            return@toggleable
                        }
                        val activity = context.findFragmentActivity()
                        if (activity == null) {
                            bioToggleError = confirmTitle
                            return@toggleable
                        }
                        vm.authenticateForBiometricToggle(
                            activity = activity,
                            title = confirmTitle,
                            subtitle = confirmSubtitle,
                            onSuccess = {
                                bioToggleError = null
                                vm.setBiometric(target)
                            },
                            onError = { msg -> bioToggleError = msg },
                        )
                    },
                )
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AuroraIconTile(
                icon = Icons.Filled.Fingerprint,
                tint = MaterialTheme.colorScheme.primary,
                size = 38.dp,
                iconSize = 18.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(R.string.settings_biometric),
                    style = TgTypography.Display.bodyMedium,
                    color = if (canToggle) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = bioDesc,
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = state.biometricEnabled,
                onCheckedChange = null,
                enabled = canToggle,
            )
        }

        bioToggleError?.let { err ->
            Text(
                text = err,
                style = TgTypography.Caption,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 6.dp),
            )
        }

        if (state.biometricEnabled) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.settings_biometric_timeout_title),
                style = TgTypography.Display.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    0 to R.string.settings_biometric_timeout_now,
                    60 to R.string.settings_biometric_timeout_1m,
                    300 to R.string.settings_biometric_timeout_5m,
                    900 to R.string.settings_biometric_timeout_15m,
                ).forEach { (sec, labelId) ->
                    EditorialPillChip(
                        selected = state.biometricTimeoutSeconds == sec,
                        onClick = { vm.setBiometricTimeoutSeconds(sec) },
                        label = stringResource(labelId),
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .toggleable(
                    value = state.blockScreenshotsEverywhere,
                    role = Role.Switch,
                    onValueChange = vm::setBlockScreenshotsEverywhere,
                )
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(R.string.settings_block_screenshots),
                    style = TgTypography.Display.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.settings_block_screenshots_desc),
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = state.blockScreenshotsEverywhere,
                onCheckedChange = null,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .toggleable(
                    value = state.showEncryptedPreviewsWhenUnlocked,
                    role = Role.Switch,
                    onValueChange = vm::setShowEncryptedPreviewsWhenUnlocked,
                )
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(R.string.settings_show_encrypted_previews),
                    style = TgTypography.Display.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.settings_show_encrypted_previews_desc),
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = state.showEncryptedPreviewsWhenUnlocked,
                onCheckedChange = null,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .toggleable(
                    value = state.allowExternalMapTiles,
                    role = Role.Switch,
                    onValueChange = vm::setAllowExternalMapTiles,
                )
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(R.string.settings_allow_external_map_tiles),
                    style = TgTypography.Display.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.settings_allow_external_map_tiles_desc),
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = state.allowExternalMapTiles,
                onCheckedChange = null,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .toggleable(
                    value = state.vaultAccessLockEnabled,
                    role = Role.Switch,
                    onValueChange = { enabled ->
                        val bioOk = bioAvail == BiometricHelper.Availability.AVAILABLE && state.accessLockBiometricEnabled
                        if (enabled && !state.hasAccessPassword && !bioOk) {
                            onOpenPasswordSetup(true)
                        } else if (!enabled && state.vaultAccessLockEnabled) {
                            onRequestLockReauth(PendingLockReauthAction.DISABLE_VAULT_LOCK)
                        } else {
                            vm.setVaultAccessLockEnabled(enabled)
                        }
                    },
                )
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(R.string.settings_access_lock_vault),
                    style = TgTypography.Display.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.settings_access_lock_vault_desc, state.lockedFolderCount),
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = state.vaultAccessLockEnabled,
                onCheckedChange = null,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .toggleable(
                    value = state.accessLockBiometricEnabled,
                    enabled = bioAvail == BiometricHelper.Availability.AVAILABLE,
                    role = Role.Switch,
                    onValueChange = { enabled ->
                        val hasLocks = state.vaultAccessLockEnabled || state.lockedFolderCount > 0
                        if (!enabled && !canDisableBiometricUnlock(hasLocks, state.hasAccessPassword)) {
                            onNotice(needUnlockMethodMsg)
                        } else if (!enabled && hasLocks) {
                            onRequestLockReauth(PendingLockReauthAction.DISABLE_BIOMETRIC_UNLOCK)
                        } else {
                            vm.setAccessLockBiometricEnabled(enabled)
                        }
                    },
                )
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(R.string.settings_access_lock_fingerprint),
                    style = TgTypography.Display.bodyMedium,
                    color = if (bioAvail == BiometricHelper.Availability.AVAILABLE) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Text(
                    text = stringResource(R.string.settings_access_lock_fingerprint_desc),
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = state.accessLockBiometricEnabled,
                enabled = bioAvail == BiometricHelper.Availability.AVAILABLE,
                onCheckedChange = null,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(TgShapes.Large)
                .clickable {
                    if (state.hasAccessPassword) {
                        onRequestLockReauth(PendingLockReauthAction.OPEN_PASSWORD_EDITOR)
                    } else {
                        onOpenPasswordSetup(false)
                    }
                }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AuroraIconTile(
                icon = Icons.Filled.Lock,
                tint = MaterialTheme.colorScheme.primary,
                size = 38.dp,
                iconSize = 18.dp,
            )
            Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(
                    text = stringResource(R.string.settings_access_lock_password_row),
                    style = TgTypography.Display.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = stringResource(
                        if (state.hasAccessPassword) {
                            R.string.settings_access_lock_password_set
                        } else {
                            R.string.settings_access_lock_password_unset
                        },
                    ),
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun SettingsPassVaultCard(
    state: SettingsUiState,
    vm: SettingsViewModel,
    scope: CoroutineScope,
    onOpenPassphraseDialog: (pendingEnableEncrypt: Boolean) -> Unit,
    onNotice: (String) -> Unit,
) {
    EditorialSectionCard(title = stringResource(R.string.settings_passvault)) {
        val modeLabel = if (state.hasVaultPassphrase && !state.passphraseFingerprint.isNullOrBlank()) {
            stringResource(R.string.settings_passvault_mode_passphrase, state.passphraseFingerprint!!)
        } else {
            stringResource(R.string.settings_passvault_mode_unset)
        }
        Text(
            text = modeLabel,
            style = TgTypography.Mono,
            color = if (state.hasVaultPassphrase) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = if (state.hasCloudVerifier) 4.dp else 10.dp),
        )
        if (state.hasCloudVerifier) {
            Text(
                text = stringResource(R.string.settings_passvault_verifier_badge),
                style = TgTypography.Caption,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.padding(bottom = 10.dp),
            )
        }
        EditorialSwitchRow(
            icon = Icons.Filled.Lock,
            iconTint = MaterialTheme.colorScheme.tertiary,
            title = stringResource(R.string.settings_passvault_encrypt_backup),
            description = stringResource(R.string.settings_passvault_encrypt_backup_desc),
            checked = state.backupEncryptAll,
            onChange = { enabled ->
                if (enabled && !state.hasVaultPassphrase) {
                    onOpenPassphraseDialog(true)
                } else {
                    vm.setBackupEncryptAll(enabled)
                }
            },
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(TgShapes.Large)
                .clickable { onOpenPassphraseDialog(false) }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AuroraIconTile(
                icon = Icons.Filled.LockOpen,
                tint = MaterialTheme.colorScheme.secondary,
                size = 38.dp,
                iconSize = 18.dp,
            )
            Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(
                    text = stringResource(R.string.settings_passvault_passphrase_row),
                    style = TgTypography.Display.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = if (state.hasVaultPassphrase) {
                        stringResource(R.string.settings_passvault_passphrase_set)
                    } else {
                        stringResource(R.string.settings_passvault_passphrase_unset)
                    },
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.settings_passvault_ttl_title),
            style = TgTypography.Display.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = stringResource(R.string.settings_passvault_ttl_desc),
            style = TgTypography.Display.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        val ttlOptions = listOf(
            0 to stringResource(R.string.settings_passvault_ttl_on_close),
            15 to stringResource(R.string.settings_passvault_ttl_15m),
            30 to stringResource(R.string.settings_passvault_ttl_30m),
            60 to stringResource(R.string.settings_passvault_ttl_60m),
            -1 to stringResource(R.string.settings_passvault_ttl_manual),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ttlOptions.forEach { (minutes, label) ->
                EditorialPillChip(
                    selected = state.decryptedTempTtlMinutes == minutes,
                    onClick = { vm.setDecryptedTempTtlMinutes(minutes) },
                    label = label,
                )
            }
        }
        Text(
            text = stringResource(
                R.string.settings_passvault_temp_stats,
                state.tempDecryptedCount,
                state.tempDecryptedBytes.toHumanSize(),
            ),
            style = TgTypography.Caption.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        val wipedMsgFmt = stringResource(R.string.settings_passvault_wiped_count)
        TextButton(
            modifier = Modifier.heightIn(min = 48.dp),
            onClick = {
                scope.launch {
                    val removed = vm.clearDecryptedTempFiles()
                    onNotice(String.format(wipedMsgFmt, removed))
                }
            },
        ) {
            Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.settings_passvault_wipe_decrypted))
        }
    }
}

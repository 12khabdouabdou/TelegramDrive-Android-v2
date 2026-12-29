package com.tgdrive.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.security.EncryptedFileFormat
import com.tgdrive.designsystem.components.AuroraIconTile
import com.tgdrive.designsystem.components.MidnightGradientButton
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography

@Composable
fun DecryptFileDialog(
    fileName: String,
    detectedFormat: EncryptedFileFormat?,
    hasSavedBackupPassphrase: Boolean = false,
    inProgress: Boolean = false,
    progressMessage: String? = null,
    errorMessage: String? = null,
    onDecryptAndOpen: (passphrase: String?, saveToVault: Boolean) -> Unit,
    onDecryptAndSave: (passphrase: String?, saveToVault: Boolean) -> Unit,
    onDismiss: () -> Unit,
    canSaveAsVaultPassphrase: Boolean = true,
) {
    var passphrase by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var saveAsPassVault by remember { mutableStateOf(false) }
    val decryptedName = remember(fileName) { BackupCrypto.stripEncryptedExtension(fileName) }
    val isLegacyVaultFormat = detectedFormat == EncryptedFileFormat.VAULT_TGE1
    val canSubmit = !inProgress && !isLegacyVaultFormat &&
        (hasSavedBackupPassphrase || passphrase.isNotBlank())

    AlertDialog(
        onDismissRequest = { if (!inProgress) onDismiss() },
        shape = TgShapes.XXLarge,
        containerColor = TgGlass.sheetContainerColor,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AuroraIconTile(
                    icon = Icons.Filled.Lock,
                    tint = MaterialTheme.colorScheme.primary,
                    size = 38.dp,
                    iconSize = 18.dp,
                    shape = TgShapes.Medium,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.decrypt_dialog_title),
                    style = TgTypography.Display.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "$fileName \u2192 $decryptedName",
                    style = TgTypography.Display.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (isLegacyVaultFormat) {
                    Text(
                        text = stringResource(R.string.decrypt_legacy_vault_unsupported),
                        style = TgTypography.Display.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    Text(
                        text = if (hasSavedBackupPassphrase) {
                            stringResource(R.string.decrypt_passphrase_or_saved_hint)
                        } else {
                            stringResource(R.string.decrypt_passphrase_hint)
                        },
                        style = TgTypography.Display.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text(stringResource(R.string.upload_zip_password)) },
                        singleLine = true,
                        enabled = !inProgress,
                        visualTransformation = if (showPassword) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = { showPassword = !showPassword },
                                enabled = !inProgress,
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = stringResource(
                                        if (showPassword) {
                                            R.string.upload_zip_hide_password
                                        } else {
                                            R.string.upload_zip_show_password
                                        },
                                    ),
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                            autoCorrectEnabled = false,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (canSubmit) {
                                    val trimmed = passphrase.takeIf { it.isNotBlank() }?.trim()
                                    val shouldSave = saveAsPassVault && trimmed != null && trimmed.length >= 8
                                    onDecryptAndOpen(trimmed, shouldSave)
                                }
                            },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                        shape = TgShapes.Large,
                    )
                    if (!hasSavedBackupPassphrase && canSaveAsVaultPassphrase) {
                        val canSave = !inProgress && passphrase.trim().length >= 8
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(TgShapes.Medium)
                                .toggleable(
                                    value = saveAsPassVault,
                                    enabled = canSave,
                                    role = Role.Checkbox,
                                    onValueChange = { saveAsPassVault = it },
                                ),
                        ) {
                            Checkbox(
                                checked = saveAsPassVault,
                                enabled = canSave,
                                onCheckedChange = null,
                            )
                            Text(
                                text = stringResource(R.string.decrypt_save_as_passvault),
                                style = TgTypography.Caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                    }
                }

                if (inProgress) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    progressMessage?.let {
                        Text(
                            text = it,
                            style = TgTypography.Caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                errorMessage?.let {
                    Text(
                        text = it,
                        style = TgTypography.Display.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        enabled = canSubmit,
                        shape = TgShapes.Large,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        onClick = {
                            val trimmed = passphrase.takeIf { it.isNotBlank() }?.trim()
                            val shouldSave = saveAsPassVault && trimmed != null && trimmed.length >= 8
                            onDecryptAndSave(trimmed, shouldSave)
                        },
                    ) {
                        Text(stringResource(R.string.decrypt_action_save), maxLines = 1)
                    }
                    MidnightGradientButton(
                        text = stringResource(R.string.decrypt_action_open),
                        enabled = canSubmit,
                        loading = inProgress,
                        onClick = {
                            val trimmed = passphrase.takeIf { it.isNotBlank() }?.trim()
                            val shouldSave = saveAsPassVault && trimmed != null && trimmed.length >= 8
                            onDecryptAndOpen(trimmed, shouldSave)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        enabled = !inProgress,
                        onClick = onDismiss,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.upload_zip_cancel))
                    }
                }
            }
        },
    )
}

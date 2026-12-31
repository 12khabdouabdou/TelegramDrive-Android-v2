package com.tgdrive.feature.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.tgdrive.core.security.AccessLockManager
import com.tgdrive.core.security.BiometricHelper
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun SettingsLogoutDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = TgShapes.XXLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                stringResource(R.string.settings_logout_title),
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Text(
                stringResource(R.string.settings_logout_msg),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        confirmButton = {
            TextButton(
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = onConfirm,
            ) {
                Text(
                    stringResource(R.string.settings_logout_confirm),
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = onDismiss,
            ) {
                Text(
                    stringResource(R.string.settings_api_cancel),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

@Composable
internal fun SettingsApiCredsDialog(
    initialApiId: String,
    initialApiHash: String,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var apiIdInput by remember(initialApiId) { mutableStateOf(initialApiId) }
    var apiHashInput by remember(initialApiHash) { mutableStateOf(initialApiHash) }
    var showApiHash by remember { mutableStateOf(false) }
    val valid = (apiIdInput.trim().toIntOrNull() ?: 0) > 0 && apiHashInput.trim().isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = TgShapes.XXLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                stringResource(R.string.settings_api_edit),
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = apiIdInput,
                    onValueChange = { v -> apiIdInput = v.filter { it.isDigit() } },
                    label = { Text(stringResource(R.string.settings_api_id)) },
                    singleLine = true,
                    shape = TgShapes.Large,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = apiHashInput,
                    onValueChange = { apiHashInput = it },
                    label = { Text(stringResource(R.string.settings_api_hash)) },
                    singleLine = true,
                    shape = TgShapes.Large,
                    visualTransformation = if (showApiHash) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(
                            onClick = { showApiHash = !showApiHash },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                if (showApiHash) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = stringResource(
                                    if (showApiHash) {
                                        R.string.settings_hide_password
                                    } else {
                                        R.string.settings_show_password
                                    },
                                ),
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.settings_api_help),
                    style = TgTypography.Caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = { onSave(apiIdInput, apiHashInput) },
            ) {
                Text(stringResource(R.string.settings_api_save))
            }
        },
        dismissButton = {
            TextButton(
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = onDismiss,
            ) {
                Text(stringResource(R.string.settings_api_cancel))
            }
        },
    )
}

@Composable
internal fun SettingsLicensesDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = TgShapes.XXLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                stringResource(R.string.settings_licenses_dialog_title),
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Text(
                stringResource(R.string.settings_licenses_dialog_msg),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        confirmButton = {
            TextButton(
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = onDismiss,
            ) {
                Text(stringResource(R.string.settings_ok))
            }
        },
    )
}

@Composable
internal fun SettingsPassphraseDialog(
    state: SettingsUiState,
    vm: SettingsViewModel,
    scope: CoroutineScope,
    pendingEnableEncrypt: Boolean,
    onClearPendingEnableEncrypt: () -> Unit,
    onSavedNotice: (String) -> Unit,
    onRequestForgetConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    var passInput by remember { mutableStateOf("") }
    var confirmInput by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }
    var passErr by remember { mutableStateOf<String?>(null) }
    var cloudMismatch by remember { mutableStateOf(false) }
    val shortErr = stringResource(R.string.settings_passvault_passphrase_short)
    val mismatchErr = stringResource(R.string.settings_passvault_passphrase_mismatch)
    val cloudMismatchMsg = stringResource(R.string.settings_passvault_cloud_mismatch)
    val savedMsg = stringResource(R.string.settings_passvault_passphrase_saved)
    val saveFailedMsg = stringResource(R.string.settings_passvault_save_failed)
    AlertDialog(
        onDismissRequest = {
            if (!state.passVaultBusy) {
                onClearPendingEnableEncrypt()
                onDismiss()
            }
        },
        shape = TgShapes.XXLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                stringResource(R.string.settings_passvault_passphrase_title),
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(R.string.settings_passvault_passphrase_desc),
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = passInput,
                    onValueChange = {
                        passInput = it
                        passErr = null
                        cloudMismatch = false
                    },
                    label = { Text(stringResource(R.string.settings_passvault_passphrase_label)) },
                    singleLine = true,
                    enabled = !state.passVaultBusy,
                    shape = TgShapes.Large,
                    visualTransformation = if (showPass) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(
                            onClick = { showPass = !showPass },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                if (showPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = stringResource(
                                    if (showPass) {
                                        R.string.settings_hide_password
                                    } else {
                                        R.string.settings_show_password
                                    },
                                ),
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = confirmInput,
                    onValueChange = {
                        confirmInput = it
                        passErr = null
                    },
                    label = { Text(stringResource(R.string.settings_passvault_passphrase_confirm)) },
                    singleLine = true,
                    enabled = !state.passVaultBusy,
                    shape = TgShapes.Large,
                    visualTransformation = if (showPass) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (state.passVaultBusy) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            stringResource(R.string.settings_passvault_verifying),
                            style = TgTypography.Caption,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                passErr?.let {
                    Text(it, style = TgTypography.Caption, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !state.passVaultBusy,
                shape = TgShapes.Large,
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = {
                    val trimmed = passInput.trim()
                    when {
                        trimmed.length < 8 -> passErr = shortErr
                        trimmed != confirmInput.trim() -> passErr = mismatchErr
                        else -> {
                            scope.launch {
                                vm.saveVaultPassphrase(trimmed, forceReplace = false)
                                    .onSuccess { res ->
                                        if (res == PassVaultSaveStatus.CLOUD_MISMATCH) {
                                            cloudMismatch = true
                                            passErr = cloudMismatchMsg
                                        } else {
                                            if (pendingEnableEncrypt) {
                                                onClearPendingEnableEncrypt()
                                                vm.setBackupEncryptAll(true)
                                            }
                                            onSavedNotice(savedMsg)
                                            onDismiss()
                                        }
                                    }
                                    .onFailure { t ->
                                        passErr = t.message ?: saveFailedMsg
                                    }
                            }
                        }
                    }
                },
            ) {
                Text(stringResource(R.string.settings_api_save))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (cloudMismatch) {
                    TextButton(
                        enabled = !state.passVaultBusy,
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = {
                            val trimmed = passInput.trim()
                            scope.launch {
                                vm.saveVaultPassphrase(trimmed, forceReplace = true)
                                    .onSuccess {
                                        if (pendingEnableEncrypt) {
                                            onClearPendingEnableEncrypt()
                                            vm.setBackupEncryptAll(true)
                                        }
                                        onSavedNotice(savedMsg)
                                        onDismiss()
                                    }
                                    .onFailure { t ->
                                        passErr = t.message ?: saveFailedMsg
                                    }
                            }
                        },
                    ) {
                        Text(
                            stringResource(R.string.settings_passvault_replace_anyway),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                } else if (state.hasVaultPassphrase) {
                    TextButton(
                        enabled = !state.passVaultBusy,
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = onRequestForgetConfirm,
                    ) {
                        Text(stringResource(R.string.settings_passvault_forget_local))
                    }
                }
                TextButton(
                    enabled = !state.passVaultBusy,
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        onClearPendingEnableEncrypt()
                        onDismiss()
                    },
                ) {
                    Text(stringResource(R.string.settings_api_cancel))
                }
            }
        },
    )
}

@Composable
internal fun SettingsAccessPasswordDialog(
    state: SettingsUiState,
    bioAvail: BiometricHelper.Availability,
    vm: SettingsViewModel,
    context: Context,
    scope: CoroutineScope,
    pendingEnableVaultLock: Boolean,
    reauthVerifiedForPasswordEditor: Boolean,
    accessPwdSavedMsg: String,
    accessPwdRemovedMsg: String,
    needUnlockMethodMsg: String,
    wrongPwdMsg: String,
    onClearPendingEnableVaultLock: () -> Unit,
    onClearReauthVerified: () -> Unit,
    onNotice: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var pwdInput by remember { mutableStateOf("") }
    var pwdConfirm by remember { mutableStateOf("") }
    var showPwd by remember { mutableStateOf(false) }
    var pwdErr by remember { mutableStateOf<String?>(null) }
    var savingPwd by remember { mutableStateOf(false) }
    val shortErr = stringResource(R.string.settings_access_lock_password_short)
    val mismatchErr = stringResource(R.string.settings_access_lock_password_mismatch)
    val hasAnyLocks = state.vaultAccessLockEnabled || state.lockedFolderCount > 0
    val bioUsable = bioAvail == BiometricHelper.Availability.AVAILABLE && state.accessLockBiometricEnabled
    AlertDialog(
        onDismissRequest = {
            if (!savingPwd) {
                onClearPendingEnableVaultLock()
                onClearReauthVerified()
                onDismiss()
            }
        },
        shape = TgShapes.XXLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                stringResource(R.string.settings_access_lock_password_title),
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(R.string.settings_access_lock_password_desc),
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = pwdInput,
                    onValueChange = {
                        pwdInput = it
                        pwdErr = null
                    },
                    enabled = !savingPwd,
                    label = { Text(stringResource(R.string.settings_access_lock_password_label)) },
                    singleLine = true,
                    shape = TgShapes.Large,
                    visualTransformation = if (showPwd) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(
                            onClick = { showPwd = !showPwd },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                if (showPwd) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = stringResource(
                                    if (showPwd) {
                                        R.string.settings_hide_password
                                    } else {
                                        R.string.settings_show_password
                                    },
                                ),
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = pwdConfirm,
                    onValueChange = {
                        pwdConfirm = it
                        pwdErr = null
                    },
                    enabled = !savingPwd,
                    label = { Text(stringResource(R.string.settings_access_lock_password_confirm)) },
                    singleLine = true,
                    shape = TgShapes.Large,
                    visualTransformation = if (showPwd) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                pwdErr?.let {
                    Text(it, style = TgTypography.Caption, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !savingPwd,
                shape = TgShapes.Large,
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = {
                    val trimmed = pwdInput.trim()
                    when {
                        trimmed.length < AccessLockManager.MIN_PASSWORD_LENGTH -> pwdErr = shortErr
                        trimmed != pwdConfirm.trim() -> pwdErr = mismatchErr
                        else -> {
                            savingPwd = true
                            val verified = reauthVerifiedForPasswordEditor
                            scope.launch {
                                val ok = vm.setAccessPasswordAsync(trimmed, biometricVerified = verified)
                                savingPwd = false
                                if (ok) {
                                    if (pendingEnableVaultLock) {
                                        onClearPendingEnableVaultLock()
                                        vm.setVaultAccessLockEnabled(true)
                                    }
                                    onClearReauthVerified()
                                    onNotice(accessPwdSavedMsg)
                                    onDismiss()
                                } else {
                                    val remMs = vm.accessLockoutRemainingMs()
                                    pwdErr = if (remMs > 0L) {
                                        val secs = ((remMs + 999L) / 1000L).coerceAtLeast(1L)
                                        context.getString(R.string.settings_access_lock_locked_out, secs)
                                    } else {
                                        wrongPwdMsg
                                    }
                                }
                            }
                        }
                    }
                },
            ) {
                Text(stringResource(R.string.settings_api_save))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (state.hasAccessPassword) {
                    TextButton(
                        enabled = !savingPwd,
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = {
                            if (!canRemoveAccessPassword(hasAnyLocks, bioUsable)) {
                                pwdErr = needUnlockMethodMsg
                            } else {
                                savingPwd = true
                                val verified = reauthVerifiedForPasswordEditor
                                scope.launch {
                                    val ok = vm.clearAccessPasswordAsync(biometricVerified = verified)
                                    savingPwd = false
                                    if (ok) {
                                        onClearPendingEnableVaultLock()
                                        onClearReauthVerified()
                                        onNotice(accessPwdRemovedMsg)
                                        onDismiss()
                                    } else {
                                        pwdErr = wrongPwdMsg
                                    }
                                }
                            }
                        },
                    ) {
                        Text(
                            stringResource(R.string.settings_access_lock_password_remove),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                TextButton(
                    enabled = !savingPwd,
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        onClearPendingEnableVaultLock()
                        onClearReauthVerified()
                        onDismiss()
                    },
                ) {
                    Text(stringResource(R.string.settings_api_cancel))
                }
            }
        },
    )
}

@Composable
internal fun SettingsLockReauthDialog(
    action: PendingLockReauthAction,
    state: SettingsUiState,
    bioAvail: BiometricHelper.Availability,
    vm: SettingsViewModel,
    context: Context,
    scope: CoroutineScope,
    reauthTitle: String,
    reauthSubtitle: String,
    wrongPwdMsg: String,
    onVerified: (PendingLockReauthAction) -> Unit,
    onDismiss: () -> Unit,
) {
    var currentPwd by remember(action) { mutableStateOf("") }
    var showCurrentPwd by remember(action) { mutableStateOf(false) }
    var reauthErr by remember(action) { mutableStateOf<String?>(null) }
    var verifying by remember(action) { mutableStateOf(false) }
    val bioUsable = bioAvail == BiometricHelper.Availability.AVAILABLE && state.accessLockBiometricEnabled
    AlertDialog(
        onDismissRequest = { if (!verifying) onDismiss() },
        shape = TgShapes.XXLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                reauthTitle,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    reauthSubtitle,
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.hasAccessPassword) {
                    OutlinedTextField(
                        value = currentPwd,
                        onValueChange = {
                            currentPwd = it
                            reauthErr = null
                        },
                        enabled = !verifying,
                        label = { Text(stringResource(R.string.settings_access_lock_current_password)) },
                        singleLine = true,
                        shape = TgShapes.Large,
                        visualTransformation = if (showCurrentPwd) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = { showCurrentPwd = !showCurrentPwd },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    if (showCurrentPwd) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = stringResource(
                                        if (showCurrentPwd) {
                                            R.string.settings_hide_password
                                        } else {
                                            R.string.settings_show_password
                                        },
                                    ),
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (bioUsable) {
                    OutlinedButton(
                        enabled = !verifying,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        onClick = {
                            context.findFragmentActivity()?.let { activity ->
                                vm.authenticateForBiometricToggle(
                                    activity = activity,
                                    title = reauthTitle,
                                    subtitle = reauthSubtitle,
                                    onSuccess = {
                                        onDismiss()
                                        onVerified(action)
                                    },
                                    onError = { msg -> reauthErr = msg },
                                )
                            }
                        },
                    ) {
                        Icon(Icons.Filled.Fingerprint, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.settings_access_lock_use_biometric))
                    }
                }
                reauthErr?.let {
                    Text(it, style = TgTypography.Caption, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            if (state.hasAccessPassword) {
                Button(
                    enabled = !verifying && currentPwd.isNotBlank(),
                    shape = TgShapes.Large,
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        verifying = true
                        val candidate = currentPwd
                        scope.launch {
                            val ok = vm.verifyAccessPassword(candidate)
                            verifying = false
                            if (ok) {
                                onDismiss()
                                onVerified(action)
                            } else {
                                val remMs = vm.accessLockoutRemainingMs()
                                reauthErr = if (remMs > 0L) {
                                    val secs = ((remMs + 999L) / 1000L).coerceAtLeast(1L)
                                    context.getString(R.string.settings_access_lock_locked_out, secs)
                                } else {
                                    wrongPwdMsg
                                }
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.settings_ok))
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !verifying,
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = onDismiss,
            ) {
                Text(stringResource(R.string.settings_api_cancel))
            }
        },
    )
}

@Composable
internal fun SettingsForgetPassphraseDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = TgShapes.XXLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                stringResource(R.string.settings_passvault_forget_title),
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Text(
                stringResource(R.string.settings_passvault_forget_msg),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        confirmButton = {
            TextButton(
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = onConfirm,
            ) {
                Text(
                    stringResource(R.string.settings_passvault_forget_local),
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = onDismiss,
            ) {
                Text(stringResource(R.string.settings_api_cancel))
            }
        },
    )
}

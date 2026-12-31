package com.tgdrive.feature.settings

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.common.toLocalShort
import com.tgdrive.core.datastore.ThemeMode
import com.tgdrive.core.security.AccessLockManager
import com.tgdrive.core.security.BiometricHelper
import com.tgdrive.core.ui.SecureWindowEffect
import com.tgdrive.designsystem.components.AuroraIconTile
import com.tgdrive.designsystem.components.AuroraSegmentedTabs
import com.tgdrive.designsystem.components.GlassPanel
import com.tgdrive.designsystem.components.MidnightBrandEmblem
import com.tgdrive.designsystem.components.MidnightStatusPill
import com.tgdrive.designsystem.editorial.EditorialHeader
import com.tgdrive.designsystem.editorial.EditorialPillChip
import com.tgdrive.designsystem.editorial.EditorialSectionCard
import com.tgdrive.designsystem.editorial.EditorialSwitchRow
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.launch

internal enum class SettingsCategory(val labelRes: Int) {
    ALL(R.string.settings_cat_all),
    GENERAL(R.string.settings_cat_general),
    STORAGE(R.string.settings_cat_storage),
    SECURITY(R.string.settings_cat_security),
    ACCOUNT(R.string.settings_cat_account),
}

private enum class PendingLockReauthAction {
    DISABLE_VAULT_LOCK,
    DISABLE_BIOMETRIC_UNLOCK,
    OPEN_PASSWORD_EDITOR,
}

internal fun SettingsCategory.includes(section: SettingsCategory): Boolean =
    this == SettingsCategory.ALL || this == section

/**
 * Settings screen — theme picker, debounced cache limit slider + Cache screen shortcut,
 * biometric lock hardware/enrollment guard, editable Telegram API credentials,
 * clickable About & license links, and destructive logout confirmation.
 */
@Composable
fun SettingsScreen(
    onOpenCache: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    showBack: Boolean = false,
    onBack: () -> Unit = {},
    vm: SettingsViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var showLogoutDialog by remember { mutableStateOf(false) }
    var showApiDialog by remember { mutableStateOf(false) }
    var showLicensesDialog by remember { mutableStateOf(false) }
    var showPassphraseDialog by remember { mutableStateOf(false) }
    var showForgetPassphraseConfirm by remember { mutableStateOf(false) }
    var showAccessPasswordDialog by remember { mutableStateOf(false) }
    var pendingReauthAction by remember { mutableStateOf<PendingLockReauthAction?>(null) }
    var reauthVerifiedForPasswordEditor by remember { mutableStateOf(false) }
    var pendingEnableEncrypt by remember { mutableStateOf(false) }
    var pendingEnableVaultLock by remember { mutableStateOf(false) }
    var passvaultNotice by remember { mutableStateOf<String?>(null) }
    var bioAvail by remember { mutableStateOf(vm.biometricAvailability()) }
    var selectedCategory by rememberSaveable { mutableStateOf(SettingsCategory.ALL) }
    val snackbarHostState = remember { SnackbarHostState() }
    val openLinkFailedMsg = stringResource(R.string.settings_open_link_failed)
    val apiSavedMsg = stringResource(R.string.settings_api_creds_saved)
    val accessPwdSavedMsg = stringResource(R.string.settings_access_password_saved)
    val accessPwdRemovedMsg = stringResource(R.string.settings_access_password_removed)
    val needUnlockMethodMsg = stringResource(R.string.settings_access_lock_need_method)
    val reauthTitle = stringResource(R.string.settings_access_lock_reauth_title)
    val reauthSubtitle = stringResource(R.string.settings_access_lock_reauth_subtitle)
    val wrongPwdMsg = stringResource(R.string.settings_access_lock_wrong_password)
    val syncDoneMsg = stringResource(R.string.settings_cloud_sync_done)
    val syncFailedMsg = stringResource(R.string.settings_cloud_sync_failed)
    val resetMsg = stringResource(R.string.settings_passvault_passphrase_reset)

    SecureWindowEffect(
        enabled = showApiDialog || showAccessPasswordDialog || showPassphraseDialog || pendingReauthAction != null,
    )

    fun executeReauthAction(action: PendingLockReauthAction) {
        when (action) {
            PendingLockReauthAction.DISABLE_VAULT_LOCK -> vm.setVaultAccessLockEnabled(false)
            PendingLockReauthAction.DISABLE_BIOMETRIC_UNLOCK -> vm.setAccessLockBiometricEnabled(false)
            PendingLockReauthAction.OPEN_PASSWORD_EDITOR -> {
                reauthVerifiedForPasswordEditor = true
                showAccessPasswordDialog = true
            }
        }
    }

    fun requestLockReauth(action: PendingLockReauthAction) {
        val bioUsable = bioAvail == BiometricHelper.Availability.AVAILABLE && state.accessLockBiometricEnabled
        if (bioUsable && !state.hasAccessPassword) {
            val activity = context.findFragmentActivity()
            if (activity != null) {
                vm.authenticateForBiometricToggle(
                    activity = activity,
                    title = reauthTitle,
                    subtitle = reauthSubtitle,
                    onSuccess = { executeReauthAction(action) },
                    onError = { msg -> passvaultNotice = msg },
                )
            } else {
                passvaultNotice = reauthSubtitle
            }
        } else {
            pendingReauthAction = action
        }
    }

    LaunchedEffect(Unit) {
        vm.refreshTempStats()
        vm.refreshCloudVerifierStatus()
    }

    LaunchedEffect(passvaultNotice) {
        passvaultNotice?.let { msg ->
            passvaultNotice = null
            snackbarHostState.showSnackbar(msg)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                bioAvail = vm.biometricAvailability()
                vm.refreshTempStats()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val versionName = remember(context) {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.4"
        } catch (_: Throwable) {
            "1.0.4"
        }
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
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
                    onClick = {
                        showLogoutDialog = false
                        vm.logout()
                    },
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
                    onClick = { showLogoutDialog = false },
                ) {
                    Text(
                        stringResource(R.string.settings_api_cancel),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )
    }

    if (showApiDialog) {
        var apiIdInput by remember(state.apiId) { mutableStateOf(state.apiId) }
        var apiHashInput by remember(state.apiHash) { mutableStateOf(state.apiHash) }
        var showApiHash by remember { mutableStateOf(false) }
        val valid = (apiIdInput.trim().toIntOrNull() ?: 0) > 0 && apiHashInput.trim().isNotEmpty()

        AlertDialog(
            onDismissRequest = { showApiDialog = false },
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
                    onClick = {
                        vm.saveApiCreds(apiIdInput, apiHashInput)
                        showApiDialog = false
                        passvaultNotice = apiSavedMsg
                    },
                ) {
                    Text(stringResource(R.string.settings_api_save))
                }
            },
            dismissButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = { showApiDialog = false },
                ) {
                    Text(stringResource(R.string.settings_api_cancel))
                }
            },
        )
    }

    if (showLicensesDialog) {
        AlertDialog(
            onDismissRequest = { showLicensesDialog = false },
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
                    onClick = { showLicensesDialog = false },
                ) {
                    Text(stringResource(R.string.settings_ok))
                }
            },
        )
    }

    if (showPassphraseDialog) {
        var passInput by remember { mutableStateOf("") }
        var confirmInput by remember { mutableStateOf("") }
        var showPass by remember { mutableStateOf(false) }
        var passErr by remember { mutableStateOf<String?>(null) }
        var cloudMismatch by remember { mutableStateOf(false) }
        val shortErr = stringResource(R.string.settings_passvault_passphrase_short)
        val mismatchErr = stringResource(R.string.settings_passvault_passphrase_mismatch)
        val cloudMismatchMsg = stringResource(R.string.settings_passvault_cloud_mismatch)
        val savedMsg = stringResource(R.string.settings_passvault_passphrase_saved)
        val resetMsg = stringResource(R.string.settings_passvault_passphrase_reset)
        val saveFailedMsg = stringResource(R.string.settings_passvault_save_failed)
        AlertDialog(
            onDismissRequest = {
                if (!state.passVaultBusy) {
                    pendingEnableEncrypt = false
                    showPassphraseDialog = false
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
                                                    pendingEnableEncrypt = false
                                                    vm.setBackupEncryptAll(true)
                                                }
                                                passvaultNotice = savedMsg
                                                showPassphraseDialog = false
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
                                                pendingEnableEncrypt = false
                                                vm.setBackupEncryptAll(true)
                                            }
                                            passvaultNotice = savedMsg
                                            showPassphraseDialog = false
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
                            onClick = {
                                showForgetPassphraseConfirm = true
                            },
                        ) {
                            Text(stringResource(R.string.settings_passvault_forget_local))
                        }
                    }
                    TextButton(
                        enabled = !state.passVaultBusy,
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = {
                            pendingEnableEncrypt = false
                            showPassphraseDialog = false
                        },
                    ) {
                        Text(stringResource(R.string.settings_api_cancel))
                    }
                }
            },
        )
    }

    if (showAccessPasswordDialog) {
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
                    pendingEnableVaultLock = false
                    reauthVerifiedForPasswordEditor = false
                    showAccessPasswordDialog = false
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
                                            pendingEnableVaultLock = false
                                            vm.setVaultAccessLockEnabled(true)
                                        }
                                        reauthVerifiedForPasswordEditor = false
                                        passvaultNotice = accessPwdSavedMsg
                                        showAccessPasswordDialog = false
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
                                            pendingEnableVaultLock = false
                                            reauthVerifiedForPasswordEditor = false
                                            passvaultNotice = accessPwdRemovedMsg
                                            showAccessPasswordDialog = false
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
                            pendingEnableVaultLock = false
                            reauthVerifiedForPasswordEditor = false
                            showAccessPasswordDialog = false
                        },
                    ) {
                        Text(stringResource(R.string.settings_api_cancel))
                    }
                }
            },
        )
    }

    pendingReauthAction?.let { action ->
        var currentPwd by remember(action) { mutableStateOf("") }
        var showCurrentPwd by remember(action) { mutableStateOf(false) }
        var reauthErr by remember(action) { mutableStateOf<String?>(null) }
        var verifying by remember(action) { mutableStateOf(false) }
        val bioUsable = bioAvail == BiometricHelper.Availability.AVAILABLE && state.accessLockBiometricEnabled
        AlertDialog(
            onDismissRequest = { if (!verifying) pendingReauthAction = null },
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
                                            pendingReauthAction = null
                                            executeReauthAction(action)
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
                                    pendingReauthAction = null
                                    executeReauthAction(action)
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
                    onClick = { pendingReauthAction = null },
                ) {
                    Text(stringResource(R.string.settings_api_cancel))
                }
            },
        )
    }

    if (showForgetPassphraseConfirm) {
        AlertDialog(
            onDismissRequest = { showForgetPassphraseConfirm = false },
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
                    onClick = {
                        showForgetPassphraseConfirm = false
                        pendingEnableEncrypt = false
                        vm.clearVaultPassphrase()
                        passvaultNotice = resetMsg
                        showPassphraseDialog = false
                    },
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
                    onClick = { showForgetPassphraseConfirm = false },
                ) {
                    Text(stringResource(R.string.settings_api_cancel))
                }
            },
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        if (showBack) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.settings_back),
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
                EditorialHeader(
                    title = stringResource(R.string.settings_title),
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = if (showBack) 8.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
        if (!showBack) {
            EditorialHeader(title = stringResource(R.string.settings_title))
        }

        GlassPanel(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                MidnightBrandEmblem(size = 48.dp, showAura = false)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "TelegramDrive",
                        style = TgTypography.Display.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (state.lastCloudSyncMs > 0L) {
                            stringResource(R.string.settings_cloud_sync_last, state.lastCloudSyncMs.toLocalShort())
                        } else {
                            "v$versionName"
                        },
                        style = TgTypography.Caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                MidnightStatusPill(
                    text = stringResource(R.string.settings_telegram_connected),
                    tint = MaterialTheme.colorScheme.tertiary,
                    icon = Icons.Filled.CloudDone,
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsCategory.entries.forEach { cat ->
                EditorialPillChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    label = stringResource(cat.labelRes),
                )
            }
        }

        if (selectedCategory.includes(SettingsCategory.GENERAL)) {
        // Appearance
        EditorialSectionCard(title = stringResource(R.string.settings_appearance)) {
            Text(
                text = stringResource(R.string.settings_theme),
                style = TgTypography.Display.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 10.dp),
            )
            val modes = ThemeMode.entries
            AuroraSegmentedTabs(
                labels = modes.map { mode ->
                    when (mode) {
                        ThemeMode.SYSTEM -> stringResource(R.string.settings_theme_system)
                        ThemeMode.LIGHT -> stringResource(R.string.settings_theme_light)
                        ThemeMode.DARK -> stringResource(R.string.settings_theme_dark)
                    }
                },
                selectedIndex = modes.indexOf(state.themeMode).coerceAtLeast(0),
                onSelect = { idx -> vm.setTheme(modes[idx]) },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Telegram Cloud Sync
        EditorialSectionCard(title = stringResource(R.string.settings_cloud_sync)) {
            Text(
                text = stringResource(R.string.settings_cloud_sync_desc),
                style = TgTypography.Display.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = if (state.lastCloudSyncMs > 0L) {
                    stringResource(R.string.settings_cloud_sync_last, state.lastCloudSyncMs.toLocalShort())
                } else {
                    stringResource(R.string.settings_cloud_sync_never)
                },
                style = TgTypography.Mono,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
            )
            OutlinedButton(
                onClick = {
                    scope.launch {
                        val ok = vm.syncNowAndReport()
                        snackbarHostState.showSnackbar(if (ok) syncDoneMsg else syncFailedMsg)
                    }
                },
                enabled = !state.cloudSyncing,
                shape = TgShapes.Large,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                if (state.cloudSyncing) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_cloud_syncing))
                } else {
                    Icon(
                        Icons.Filled.Sync,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_cloud_sync_now))
                }
            }
        }
        }

        if (selectedCategory.includes(SettingsCategory.STORAGE)) {
        // Storage (debounced Slider + Cache Management entry)
        EditorialSectionCard(title = stringResource(R.string.settings_storage)) {
            var sliderBytes by remember(state.cacheLimitBytes) {
                mutableFloatStateOf(state.cacheLimitBytes.toFloat())
            }
            val cacheLimitLabel = stringResource(R.string.settings_cache_limit)
            val cacheLimitValue = sliderBytes.toLong().toHumanSize()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = cacheLimitLabel,
                    style = TgTypography.Display.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = cacheLimitValue,
                    style = TgTypography.Mono,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
            Slider(
                value = sliderBytes.coerceIn(100f * 1024 * 1024, 2f * 1024 * 1024 * 1024),
                onValueChange = { sliderBytes = it },
                onValueChangeFinished = { vm.setCacheLimit(sliderBytes.toLong()) },
                valueRange = 100f * 1024 * 1024..2f * 1024 * 1024 * 1024,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                ),
                modifier = Modifier
                    .padding(top = 4.dp)
                    .heightIn(min = 48.dp)
                    .semantics {
                        contentDescription = cacheLimitLabel
                        stateDescription = cacheLimitValue
                    },
            )
            Spacer(Modifier.height(10.dp))
            var thumbSliderBytes by remember(state.thumbnailCacheLimitBytes) {
                mutableFloatStateOf(state.thumbnailCacheLimitBytes.toFloat())
            }
            val thumbLimitLabel = stringResource(R.string.settings_thumb_cache_limit)
            val thumbLimitValue = thumbSliderBytes.toLong().toHumanSize()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = thumbLimitLabel,
                    style = TgTypography.Display.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = thumbLimitValue,
                    style = TgTypography.Mono,
                    color = MaterialTheme.colorScheme.secondary,
                    fontWeight = FontWeight.Bold,
                )
            }
            Slider(
                value = thumbSliderBytes.coerceIn(32f * 1024 * 1024, 512f * 1024 * 1024),
                onValueChange = { thumbSliderBytes = it },
                onValueChangeFinished = { vm.setThumbnailCacheLimit(thumbSliderBytes.toLong()) },
                valueRange = 32f * 1024 * 1024..512f * 1024 * 1024,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.secondary,
                    activeTrackColor = MaterialTheme.colorScheme.secondary,
                ),
                modifier = Modifier
                    .padding(top = 4.dp)
                    .heightIn(min = 48.dp)
                    .semantics {
                        contentDescription = thumbLimitLabel
                        stateDescription = thumbLimitValue
                    },
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(TgShapes.Large)
                    .clickable(onClick = onOpenCache)
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AuroraIconTile(
                    icon = Icons.Filled.Storage,
                    tint = MaterialTheme.colorScheme.primary,
                    size = 38.dp,
                    iconSize = 18.dp,
                )
                Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(
                        text = stringResource(R.string.settings_cache_manage),
                        style = TgTypography.Display.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.settings_cache_manage_desc),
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

        EditorialSectionCard(title = stringResource(R.string.settings_transfers_section)) {
            EditorialSwitchRow(
                icon = Icons.Filled.Wifi,
                iconTint = MaterialTheme.colorScheme.secondary,
                title = stringResource(R.string.settings_uploads_wifi_only),
                description = stringResource(R.string.settings_uploads_wifi_only_desc),
                checked = state.manualUploadWifiOnly,
                onChange = vm::setManualUploadWifiOnly,
            )

            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.settings_downloads_concurrency_title),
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
                (1..4).forEach { count ->
                    EditorialPillChip(
                        selected = state.downloadConcurrency == count,
                        onClick = { vm.setDownloadConcurrency(count) },
                        label = "$count×",
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .toggleable(
                        value = state.downloadWifiOnly,
                        role = Role.Switch,
                        onValueChange = vm::setDownloadWifiOnly,
                    )
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.settings_downloads_wifi_only),
                        style = TgTypography.Display.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.settings_downloads_wifi_only_desc),
                        style = TgTypography.Display.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = state.downloadWifiOnly, onCheckedChange = null)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .toggleable(
                        value = state.autoSaveDownloadsToPublic,
                        role = Role.Switch,
                        onValueChange = vm::setAutoSaveDownloadsToPublic,
                    )
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.settings_downloads_autosave),
                        style = TgTypography.Display.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.settings_downloads_autosave_desc),
                        style = TgTypography.Display.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = state.autoSaveDownloadsToPublic, onCheckedChange = null)
            }
        }
        }

        if (selectedCategory.includes(SettingsCategory.SECURITY)) {
        // Security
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
                                pendingEnableVaultLock = true
                                reauthVerifiedForPasswordEditor = false
                                showAccessPasswordDialog = true
                            } else if (!enabled && state.vaultAccessLockEnabled) {
                                requestLockReauth(PendingLockReauthAction.DISABLE_VAULT_LOCK)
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
                                passvaultNotice = needUnlockMethodMsg
                            } else if (!enabled && hasLocks) {
                                requestLockReauth(PendingLockReauthAction.DISABLE_BIOMETRIC_UNLOCK)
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
                            requestLockReauth(PendingLockReauthAction.OPEN_PASSWORD_EDITOR)
                        } else {
                            reauthVerifiedForPasswordEditor = false
                            showAccessPasswordDialog = true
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

        if (selectedCategory.includes(SettingsCategory.SECURITY)) {
        // PassVault & Encryption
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
                        pendingEnableEncrypt = true
                        showPassphraseDialog = true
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
                    .clickable { showPassphraseDialog = true }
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
                        passvaultNotice = String.format(wipedMsgFmt, removed)
                    }
                },
            ) {
                Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.settings_passvault_wipe_decrypted))
            }
        }
        }

        if (selectedCategory.includes(SettingsCategory.ACCOUNT)) {
        // Telegram API
        EditorialSectionCard(title = stringResource(R.string.settings_telegram)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(R.string.settings_api_id),
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    state.apiId.ifBlank { "—" },
                    style = TgTypography.Mono,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(R.string.settings_api_hash),
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    if (state.apiHash.isNotEmpty()) "••••••••" else "—",
                    style = TgTypography.Mono,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                stringResource(R.string.settings_api_help),
                style = TgTypography.Display.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
            )
            OutlinedButton(
                onClick = { showApiDialog = true },
                shape = TgShapes.Large,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("  " + stringResource(R.string.settings_api_edit))
            }
        }

        // About
        EditorialSectionCard(title = stringResource(R.string.settings_about)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(TgShapes.Large)
                    .clickable(onClick = onOpenAbout)
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AuroraIconTile(
                        icon = Icons.Filled.Info,
                        tint = MaterialTheme.colorScheme.primary,
                        size = 38.dp,
                        iconSize = 18.dp,
                    )
                    Text(
                        stringResource(R.string.settings_about),
                        style = TgTypography.Display.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.settings_version, versionName),
                        style = TgTypography.Mono,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Icon(
                        Icons.Filled.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            AboutLink(
                label = stringResource(R.string.settings_github),
                onClick = {
                    try {
                        uriHandler.openUri("https://github.com/TelegramDrive")
                    } catch (_: Throwable) {
                        scope.launch { snackbarHostState.showSnackbar(openLinkFailedMsg) }
                    }
                },
            )
            AboutLink(
                label = stringResource(R.string.settings_donate),
                onClick = {
                    try {
                        uriHandler.openUri("https://github.com/sponsors")
                    } catch (_: Throwable) {
                        scope.launch { snackbarHostState.showSnackbar(openLinkFailedMsg) }
                    }
                },
            )
            AboutLink(
                label = stringResource(R.string.settings_licenses),
                onClick = { showLicensesDialog = true },
            )
        }

        // Logout callout
        Surface(
            shape = TgShapes.XLarge,
            color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.36f)),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(TgShapes.XLarge)
                .clickable { showLogoutDialog = true },
        ) {
            Row(
                modifier = Modifier.padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AuroraIconTile(
                    icon = Icons.Filled.Logout,
                    tint = MaterialTheme.colorScheme.error,
                    size = 38.dp,
                    iconSize = 18.dp,
                )
                Column(modifier = Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(
                        text = stringResource(R.string.settings_logout),
                        style = TgTypography.Display.titleMedium,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = stringResource(R.string.settings_logout_msg),
                        style = TgTypography.Display.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        }

        Spacer(Modifier.height(16.dp))
        }
    }

    SnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding(),
    )
    }
}

@Composable
private fun AboutLink(
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(TgShapes.Medium)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = TgTypography.Display.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

internal fun canRemoveAccessPassword(
    hasAnyLocks: Boolean,
    biometricUsable: Boolean,
): Boolean = !hasAnyLocks || biometricUsable

internal fun canDisableBiometricUnlock(
    hasAnyLocks: Boolean,
    hasAccessPassword: Boolean,
): Boolean = !hasAnyLocks || hasAccessPassword

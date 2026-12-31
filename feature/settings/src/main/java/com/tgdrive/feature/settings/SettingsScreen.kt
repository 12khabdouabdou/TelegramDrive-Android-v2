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

internal enum class PendingLockReauthAction {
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
        SettingsLogoutDialog(
            onConfirm = {
                showLogoutDialog = false
                vm.logout()
            },
            onDismiss = { showLogoutDialog = false },
        )
    }

    if (showApiDialog) {
        SettingsApiCredsDialog(
            initialApiId = state.apiId,
            initialApiHash = state.apiHash,
            onSave = { apiIdInput, apiHashInput ->
                vm.saveApiCreds(apiIdInput, apiHashInput)
                showApiDialog = false
                passvaultNotice = apiSavedMsg
            },
            onDismiss = { showApiDialog = false },
        )
    }

    if (showLicensesDialog) {
        SettingsLicensesDialog(onDismiss = { showLicensesDialog = false })
    }

    if (showPassphraseDialog) {
        SettingsPassphraseDialog(
            state = state,
            vm = vm,
            scope = scope,
            pendingEnableEncrypt = pendingEnableEncrypt,
            onClearPendingEnableEncrypt = { pendingEnableEncrypt = false },
            onSavedNotice = { passvaultNotice = it },
            onRequestForgetConfirm = { showForgetPassphraseConfirm = true },
            onDismiss = { showPassphraseDialog = false },
        )
    }

    if (showAccessPasswordDialog) {
        SettingsAccessPasswordDialog(
            state = state,
            bioAvail = bioAvail,
            vm = vm,
            context = context,
            scope = scope,
            pendingEnableVaultLock = pendingEnableVaultLock,
            reauthVerifiedForPasswordEditor = reauthVerifiedForPasswordEditor,
            accessPwdSavedMsg = accessPwdSavedMsg,
            accessPwdRemovedMsg = accessPwdRemovedMsg,
            needUnlockMethodMsg = needUnlockMethodMsg,
            wrongPwdMsg = wrongPwdMsg,
            onClearPendingEnableVaultLock = { pendingEnableVaultLock = false },
            onClearReauthVerified = { reauthVerifiedForPasswordEditor = false },
            onNotice = { passvaultNotice = it },
            onDismiss = { showAccessPasswordDialog = false },
        )
    }

    pendingReauthAction?.let { action ->
        SettingsLockReauthDialog(
            action = action,
            state = state,
            bioAvail = bioAvail,
            vm = vm,
            context = context,
            scope = scope,
            reauthTitle = reauthTitle,
            reauthSubtitle = reauthSubtitle,
            wrongPwdMsg = wrongPwdMsg,
            onVerified = ::executeReauthAction,
            onDismiss = { pendingReauthAction = null },
        )
    }

    if (showForgetPassphraseConfirm) {
        SettingsForgetPassphraseDialog(
            onConfirm = {
                showForgetPassphraseConfirm = false
                pendingEnableEncrypt = false
                vm.clearVaultPassphrase()
                passvaultNotice = resetMsg
                showPassphraseDialog = false
            },
            onDismiss = { showForgetPassphraseConfirm = false },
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
            SettingsSecurityCard(
                state = state,
                bioAvail = bioAvail,
                vm = vm,
                context = context,
                needUnlockMethodMsg = needUnlockMethodMsg,
                onRequestLockReauth = ::requestLockReauth,
                onOpenPasswordSetup = { enableLock ->
                    pendingEnableVaultLock = enableLock
                    reauthVerifiedForPasswordEditor = false
                    showAccessPasswordDialog = true
                },
                onNotice = { passvaultNotice = it },
            )
            SettingsPassVaultCard(
                state = state,
                vm = vm,
                scope = scope,
                onOpenPassphraseDialog = { enableEncrypt ->
                    if (enableEncrypt) pendingEnableEncrypt = true
                    showPassphraseDialog = true
                },
                onNotice = { passvaultNotice = it },
            )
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

internal tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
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

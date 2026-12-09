package com.tgdrive.core.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.tgdrive.core.download.UploadConflictStrategy
import com.tgdrive.core.download.UploadEncryptionSpec
import com.tgdrive.core.zip.ZipCompressionMode
import com.tgdrive.designsystem.editorial.EditorialPillChip
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography

/**
 * Shared encryption, PassVault passphrase, conflict-resolution, and Wi-Fi-only upload controls
 * reused across file upload review, folder upload, and ZIP upload sheets.
 */
@Stable
class UploadSecurityState internal constructor(
    defaultWifiOnly: Boolean,
    hasSavedPassphrase: Boolean,
) {
    var encrypt by mutableStateOf(false)
    var useSavedPassphrase by mutableStateOf(hasSavedPassphrase)
    var userTouchedUseSaved by mutableStateOf(false)
    var saveAsPassVault by mutableStateOf(false)
    var wifiOnly by mutableStateOf(defaultWifiOnly)
    var userTouchedWifiOnly by mutableStateOf(false)
    var password by mutableStateOf("")
    var confirm by mutableStateOf("")
    var showPassword by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    fun effectiveCustomPassphrase(): String? =
        if (encrypt && !useSavedPassphrase) password.trim() else null

    fun toEncryptionSpec(): UploadEncryptionSpec = UploadEncryptionSpec(
        enabled = encrypt,
        useSavedPassphrase = useSavedPassphrase,
        customPassphrase = effectiveCustomPassphrase(),
    )

    fun validate(
        errEmptyPwd: String,
        errMismatch: String,
        errShort: String,
        errSaveShort: String,
    ): Boolean {
        if (!encrypt || useSavedPassphrase) return true
        val trimmedPwd = password.trim()
        val trimmedConfirm = confirm.trim()
        return when {
            trimmedPwd.isBlank() -> {
                error = errEmptyPwd
                false
            }
            trimmedPwd != trimmedConfirm -> {
                error = errMismatch
                false
            }
            saveAsPassVault && trimmedPwd.length < 8 -> {
                error = errSaveShort
                false
            }
            trimmedPwd.length < 4 -> {
                error = errShort
                false
            }
            else -> true
        }
    }
}

@Composable
fun rememberUploadSecurityState(
    defaultWifiOnly: Boolean = false,
    hasSavedPassphrase: Boolean = false,
): UploadSecurityState {
    val state = remember {
        UploadSecurityState(
            defaultWifiOnly = defaultWifiOnly,
            hasSavedPassphrase = hasSavedPassphrase,
        )
    }
    LaunchedEffect(hasSavedPassphrase) {
        if (!state.userTouchedUseSaved || !hasSavedPassphrase) {
            state.useSavedPassphrase = hasSavedPassphrase
        }
    }
    LaunchedEffect(defaultWifiOnly) {
        if (!state.userTouchedWifiOnly) {
            state.wifiOnly = defaultWifiOnly
        }
    }
    return state
}

@Composable
fun ConflictStrategyRow(
    selected: UploadConflictStrategy,
    onSelect: (UploadConflictStrategy) -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    enabled: Boolean = true,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title != null) {
            Text(
                text = title,
                style = TgTypography.Caption,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EditorialPillChip(
                selected = selected == UploadConflictStrategy.SKIP,
                onClick = { onSelect(UploadConflictStrategy.SKIP) },
                enabled = enabled,
                label = stringResource(R.string.upload_conflict_skip),
            )
            EditorialPillChip(
                selected = selected == UploadConflictStrategy.KEEP_BOTH,
                onClick = { onSelect(UploadConflictStrategy.KEEP_BOTH) },
                enabled = enabled,
                label = stringResource(R.string.upload_conflict_keep_both),
            )
            EditorialPillChip(
                selected = selected == UploadConflictStrategy.REPLACE,
                onClick = { onSelect(UploadConflictStrategy.REPLACE) },
                enabled = enabled,
                label = stringResource(R.string.upload_conflict_replace),
            )
        }
    }
}

@Composable
fun ZipCompressionModeRow(
    selected: ZipCompressionMode,
    onSelect: (ZipCompressionMode) -> Unit,
    modifier: Modifier = Modifier,
    title: String? = stringResource(R.string.upload_zip_compression_label),
    enabled: Boolean = true,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title != null) {
            Text(
                text = title,
                style = TgTypography.Caption,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EditorialPillChip(
                selected = selected == ZipCompressionMode.SMART,
                onClick = { onSelect(ZipCompressionMode.SMART) },
                enabled = enabled,
                label = stringResource(R.string.upload_zip_comp_smart),
            )
            EditorialPillChip(
                selected = selected == ZipCompressionMode.STORE,
                onClick = { onSelect(ZipCompressionMode.STORE) },
                enabled = enabled,
                label = stringResource(R.string.upload_zip_comp_store),
            )
            EditorialPillChip(
                selected = selected == ZipCompressionMode.DEFLATE,
                onClick = { onSelect(ZipCompressionMode.DEFLATE) },
                enabled = enabled,
                label = stringResource(R.string.upload_zip_comp_deflate),
            )
        }
    }
}

@Composable
fun UploadSecuritySection(
    state: UploadSecurityState,
    hasSavedPassphrase: Boolean,
    canSavePassphrase: Boolean,
    encryptTitle: String = stringResource(R.string.upload_zip_password_protect),
    encryptSubtitle: String? = stringResource(R.string.upload_zip_encrypt_desc),
    showWifiOnly: Boolean = true,
    enabled: Boolean = true,
    onSubmit: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(TgShapes.Large)
            .toggleable(
                value = state.encrypt,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = {
                    state.encrypt = it
                    state.error = null
                },
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.Lock,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp),
        ) {
            Text(
                encryptTitle,
                style = TgTypography.Display.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (encryptSubtitle != null) {
                Text(
                    encryptSubtitle,
                    style = TgTypography.Caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = state.encrypt, enabled = enabled, onCheckedChange = null)
    }

    if (state.encrypt) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EditorialPillChip(
                selected = state.useSavedPassphrase,
                enabled = enabled && hasSavedPassphrase,
                onClick = {
                    if (hasSavedPassphrase) {
                        state.userTouchedUseSaved = true
                        state.useSavedPassphrase = true
                        state.error = null
                    }
                },
                label = stringResource(R.string.upload_encrypt_vault_key),
            )
            EditorialPillChip(
                selected = !state.useSavedPassphrase,
                enabled = enabled,
                onClick = {
                    state.userTouchedUseSaved = true
                    state.useSavedPassphrase = false
                    state.error = null
                },
                label = stringResource(R.string.upload_encrypt_custom_password),
            )
        }
        if (state.useSavedPassphrase) {
            Text(
                stringResource(R.string.upload_encrypt_vault_hint),
                style = TgTypography.Caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            OutlinedTextField(
                value = state.password,
                onValueChange = {
                    state.password = it
                    state.error = null
                },
                enabled = enabled,
                label = { Text(stringResource(R.string.upload_zip_password)) },
                singleLine = true,
                visualTransformation = if (state.showPassword) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Next,
                    autoCorrectEnabled = false,
                ),
                trailingIcon = {
                    IconButton(
                        onClick = { state.showPassword = !state.showPassword },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            if (state.showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = stringResource(
                                if (state.showPassword) {
                                    R.string.upload_zip_hide_password
                                } else {
                                    R.string.upload_zip_show_password
                                },
                            ),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = TgShapes.Large,
            )
            if (state.password.isNotEmpty()) {
                PasswordStrengthMeter(password = state.password)
            }
            OutlinedTextField(
                value = state.confirm,
                onValueChange = {
                    state.confirm = it
                    state.error = null
                },
                enabled = enabled,
                label = { Text(stringResource(R.string.upload_zip_confirm)) },
                singleLine = true,
                visualTransformation = if (state.showPassword) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                    autoCorrectEnabled = false,
                ),
                keyboardActions = KeyboardActions(onDone = { onSubmit?.invoke() }),
                modifier = Modifier.fillMaxWidth(),
                shape = TgShapes.Large,
            )
            if (!hasSavedPassphrase && canSavePassphrase) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(TgShapes.Medium)
                        .toggleable(
                            value = state.saveAsPassVault,
                            enabled = enabled,
                            role = Role.Checkbox,
                            onValueChange = {
                                state.saveAsPassVault = it
                                state.error = null
                            },
                        ),
                ) {
                    Checkbox(checked = state.saveAsPassVault, enabled = enabled, onCheckedChange = null)
                    Text(
                        stringResource(R.string.upload_encrypt_save_as_passvault),
                        style = TgTypography.Caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (showWifiOnly) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(TgShapes.Large)
                .toggleable(
                    value = state.wifiOnly,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = {
                        state.userTouchedWifiOnly = true
                        state.wifiOnly = it
                    },
                )
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.Wifi,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp),
            ) {
                Text(
                    stringResource(R.string.upload_wifi_only_title),
                    style = TgTypography.Display.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    stringResource(R.string.upload_wifi_only_desc),
                    style = TgTypography.Caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = state.wifiOnly, enabled = enabled, onCheckedChange = null)
        }
    }

    state.error?.let { err ->
        Text(
            text = err,
            style = TgTypography.Display.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
fun PasswordStrengthMeter(password: String) {
    val score = remember(password) { computePasswordStrength(password) }
    val (labelRes, color) = when {
        score < 0.4f -> R.string.upload_pwd_weak to MaterialTheme.colorScheme.error
        score < 0.75f -> R.string.upload_pwd_medium to MaterialTheme.colorScheme.primary
        else -> R.string.upload_pwd_strong to MaterialTheme.colorScheme.tertiary
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LinearProgressIndicator(
            progress = { score },
            color = color,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            strokeCap = StrokeCap.Round,
            modifier = Modifier
                .fillMaxWidth()
                .clip(TgShapes.Pill),
        )
        Text(
            text = stringResource(labelRes),
            style = TgTypography.Caption,
            color = color,
        )
    }
}

fun computePasswordStrength(pwd: String): Float {
    if (pwd.isEmpty()) return 0f
    var points = 0f
    if (pwd.length >= 6) points += 0.25f
    if (pwd.length >= 10) points += 0.25f
    if (pwd.any { it.isUpperCase() } && pwd.any { it.isLowerCase() }) points += 0.2f
    if (pwd.any { it.isDigit() }) points += 0.15f
    if (pwd.any { !it.isLetterOrDigit() }) points += 0.15f
    return points.coerceIn(0.15f, 1f)
}

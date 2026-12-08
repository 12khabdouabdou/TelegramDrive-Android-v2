package com.tgdrive.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.unit.dp
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.zip.ZipCompressionMode
import com.tgdrive.core.zip.ZipSelectionSummary
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ZipUploadOptions(
    val name: String,
    val password: String?,
    val useSavedPassphrase: Boolean = false,
    val compressionMode: ZipCompressionMode = ZipCompressionMode.SMART,
    val maxPartBytesOverride: Long? = null,
    val excludePatterns: String = "",
    val wifiOnly: Boolean = false,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZipUploadOptionsDialog(
    onDismiss: () -> Unit,
    onConfirm: (ZipUploadOptions) -> Unit,
    initialName: String? = null,
    title: String? = null,
    summary: ZipSelectionSummary? = null,
    summaryLoading: Boolean = false,
    showExcludePatterns: Boolean = true,
    defaultWifiOnly: Boolean = false,
    hasSavedPassphrase: Boolean = false,
    onSavePassphrase: ((String) -> Unit)? = null,
    onExcludePatternsChanged: ((String) -> Unit)? = null,
    onMaxPartSizeChanged: ((Long?) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val defaultName = remember(initialName) {
        val clean = initialName?.trim()?.removeSuffix(".zip")?.takeIf { it.isNotBlank() }
        if (clean != null) {
            clean
        } else {
            "folder_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}"
        }
    }
    var zipName by remember(defaultName) { mutableStateOf(defaultName) }
    var compressionMode by remember { mutableStateOf(ZipCompressionMode.SMART) }
    var partCapOverride by remember { mutableStateOf<Long?>(null) }
    var excludePatterns by remember { mutableStateOf("") }
    val security = rememberUploadSecurityState(
        defaultWifiOnly = defaultWifiOnly,
        hasSavedPassphrase = hasSavedPassphrase,
    )

    val errEmptyName = stringResource(R.string.upload_zip_error_empty_name)
    val errEmptyPwd = stringResource(R.string.upload_zip_error_empty_password)
    val errMismatch = stringResource(R.string.upload_zip_error_mismatch)
    val errShort = stringResource(R.string.upload_zip_error_short)
    val errSaveShort = stringResource(R.string.upload_encrypt_error_passvault_short)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = TgShapes.BottomSheet,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.FolderZip,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    title ?: stringResource(R.string.upload_zip_title),
                    style = TgTypography.Display.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                )
            }

            if (summaryLoading) {
                Surface(
                    shape = TgShapes.Large,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            stringResource(R.string.upload_zip_scanning_summary),
                            style = TgTypography.Display.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else if (summary != null) {
                Surface(
                    shape = TgShapes.Large,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            stringResource(
                                R.string.upload_zip_preview_summary,
                                summary.fileCount,
                                summary.totalBytes.toHumanSize(),
                                summary.estimatedParts.coerceAtLeast(1),
                            ),
                            style = TgTypography.Display.bodySmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (!summary.hasEnoughSpace) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Warning,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    stringResource(
                                        R.string.upload_zip_low_space_warning,
                                        summary.freeCacheBytes.toHumanSize(),
                                    ),
                                    style = TgTypography.Caption.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = zipName,
                onValueChange = {
                    zipName = it
                    security.error = null
                },
                label = { Text(stringResource(R.string.upload_zip_name_label)) },
                suffix = { Text(stringResource(R.string.upload_zip_suffix)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    imeAction = if (showExcludePatterns) ImeAction.Next else ImeAction.Done,
                ),
                modifier = Modifier.fillMaxWidth(),
                shape = TgShapes.Large,
            )

            Text(
                stringResource(R.string.upload_zip_compression_label),
                style = TgTypography.Caption,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = compressionMode == ZipCompressionMode.SMART,
                    onClick = { compressionMode = ZipCompressionMode.SMART },
                    label = { Text(stringResource(R.string.upload_zip_comp_smart)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
                FilterChip(
                    selected = compressionMode == ZipCompressionMode.STORE,
                    onClick = { compressionMode = ZipCompressionMode.STORE },
                    label = { Text(stringResource(R.string.upload_zip_comp_store)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
                FilterChip(
                    selected = compressionMode == ZipCompressionMode.DEFLATE,
                    onClick = { compressionMode = ZipCompressionMode.DEFLATE },
                    label = { Text(stringResource(R.string.upload_zip_comp_deflate)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }

            Text(
                stringResource(R.string.upload_zip_part_size_label),
                style = TgTypography.Caption,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val options = listOf<Pair<String, Long?>>(
                    stringResource(R.string.upload_zip_part_auto) to null,
                    "500 MB" to (500L * 1024 * 1024),
                    "1 GB" to (1024L * 1024 * 1024),
                )
                options.forEach { (label, cap) ->
                    FilterChip(
                        selected = partCapOverride == cap,
                        onClick = {
                            partCapOverride = cap
                            onMaxPartSizeChanged?.invoke(cap)
                        },
                        label = { Text(label) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }

            if (showExcludePatterns) {
                OutlinedTextField(
                    value = excludePatterns,
                    onValueChange = {
                        excludePatterns = it
                        onExcludePatternsChanged?.invoke(it)
                    },
                    label = { Text(stringResource(R.string.upload_zip_excludes_label)) },
                    placeholder = { Text("*.tmp, .thumbnails/, cache/") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        imeAction = ImeAction.Done,
                        autoCorrectEnabled = false,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    shape = TgShapes.Large,
                )
            }

            UploadSecuritySection(
                state = security,
                hasSavedPassphrase = hasSavedPassphrase,
                canSavePassphrase = onSavePassphrase != null,
                encryptTitle = stringResource(R.string.upload_zip_password_protect),
                encryptSubtitle = stringResource(R.string.upload_zip_encrypt_desc),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        stringResource(R.string.upload_zip_cancel),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    shape = TgShapes.Large,
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        val trimmedName = zipName.trim().removeSuffix(".zip")
                        when {
                            trimmedName.isBlank() -> security.error = errEmptyName
                            !security.validate(errEmptyPwd, errMismatch, errShort, errSaveShort) -> Unit
                            else -> {
                                val custom = security.effectiveCustomPassphrase()
                                if (custom != null && security.saveAsPassVault) {
                                    onSavePassphrase?.invoke(custom)
                                }
                                onConfirm(
                                    ZipUploadOptions(
                                        name = trimmedName,
                                        password = custom,
                                        useSavedPassphrase = security.encrypt && security.useSavedPassphrase,
                                        compressionMode = compressionMode,
                                        maxPartBytesOverride = partCapOverride,
                                        excludePatterns = excludePatterns.trim(),
                                        wifiOnly = security.wifiOnly,
                                    ),
                                )
                            }
                        }
                    },
                ) {
                    Text(
                        stringResource(R.string.upload_zip_action),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

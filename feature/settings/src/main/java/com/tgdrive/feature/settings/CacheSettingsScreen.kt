package com.tgdrive.feature.settings

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.designsystem.components.MidnightStatusPill
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.editorial.CalloutCard
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Cache management screen pushed over [RootNavHost].
 */
@Composable
fun CacheSettingsScreen(
    onBack: () -> Unit = {},
    vm: SettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var breakdown by remember { mutableStateOf(CacheBreakdown(0L, 0L, 0L, 0L)) }
    var pinnedCount by remember { mutableStateOf(0) }
    var pinnedBytes by remember { mutableLongStateOf(0L) }
    var measuring by remember { mutableStateOf(true) }
    var clearingBusy by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showClearPinsDialog by remember { mutableStateOf(false) }

    val clearedMsg = stringResource(R.string.settings_cache_cleared)
    val thumbsClearedMsg = stringResource(R.string.settings_cache_thumbs_cleared)
    val pinsClearedMsg = stringResource(R.string.settings_cache_pins_cleared)
    val measuringLabel = stringResource(R.string.settings_cache_measuring)
    val bottomPad = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    LaunchedEffect(Unit) {
        measuring = true
        breakdown = measureCacheBreakdown(context)
        val (count, bytes) = vm.offlinePinStats()
        pinnedCount = count
        pinnedBytes = bytes
        measuring = false
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            shape = TgShapes.XXLarge,
            containerColor = TgGlass.sheetContainerColor,
            title = {
                Text(
                    stringResource(R.string.settings_cache_clear_confirm_title),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(
                    stringResource(R.string.settings_cache_clear_confirm_msg),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        showClearDialog = false
                        scope.launch {
                            clearingBusy = true
                            try {
                                vm.clearCacheAndAwait()
                                breakdown = measureCacheBreakdown(context)
                                snackbarHostState.showSnackbar(clearedMsg)
                            } finally {
                                clearingBusy = false
                            }
                        }
                    },
                ) {
                    Text(
                        stringResource(R.string.settings_cache_clear_action),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = { showClearDialog = false },
                ) {
                    Text(
                        stringResource(R.string.settings_api_cancel),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )
    }

    if (showClearPinsDialog) {
        AlertDialog(
            onDismissRequest = { showClearPinsDialog = false },
            shape = TgShapes.XXLarge,
            containerColor = TgGlass.sheetContainerColor,
            title = {
                Text(
                    stringResource(R.string.settings_cache_pins_clear_confirm_title),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(
                    stringResource(R.string.settings_cache_pins_clear_confirm_msg),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        showClearPinsDialog = false
                        scope.launch {
                            clearingBusy = true
                            try {
                                vm.clearOfflinePins()
                                pinnedCount = 0
                                pinnedBytes = 0L
                                snackbarHostState.showSnackbar(pinsClearedMsg)
                            } finally {
                                clearingBusy = false
                            }
                        }
                    },
                ) {
                    Text(
                        stringResource(R.string.settings_cache_clear_action),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = { showClearPinsDialog = false },
                ) {
                    Text(
                        stringResource(R.string.settings_api_cancel),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )
    }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = bottomPad),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.settings_cache_back),
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
                Text(
                    text = stringResource(R.string.settings_cache_title),
                    style = TgTypography.Display.displayMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 6.dp, end = 8.dp),
                )
                val totalCachedBytes = breakdown.tdlibBytes + breakdown.appCacheBytes + breakdown.thumbBytes
                MidnightStatusPill(
                    text = if (measuring) measuringLabel else totalCachedBytes.toHumanSize(),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                CalloutCard(
                    label = stringResource(R.string.settings_cache_tdlib_label),
                    value = if (measuring) measuringLabel else breakdown.tdlibBytes.toHumanSize(),
                    subtitle = stringResource(R.string.settings_cache_tdlib_desc),
                    tint = MaterialTheme.colorScheme.primary,
                )

                val appCacheSubtitle = if (breakdown.stagingBytes > 0L) {
                    stringResource(
                        R.string.settings_cache_app_desc_with_staging,
                        breakdown.stagingBytes.toHumanSize(),
                    )
                } else {
                    stringResource(R.string.settings_cache_app_desc)
                }
                CalloutCard(
                    label = stringResource(R.string.settings_cache_app_label),
                    value = if (measuring) measuringLabel else breakdown.appCacheBytes.toHumanSize(),
                    subtitle = appCacheSubtitle,
                    tint = MaterialTheme.colorScheme.tertiary,
                )

                CalloutCard(
                    label = stringResource(R.string.settings_cache_thumbs_label),
                    value = if (measuring) measuringLabel else breakdown.thumbBytes.toHumanSize(),
                    subtitle = stringResource(R.string.settings_cache_thumbs_desc),
                    tint = MaterialTheme.colorScheme.primary,
                )

                if (!measuring && breakdown.thumbBytes > 0L) {
                    TextButton(
                        enabled = !state.clearingCache && !clearingBusy,
                        onClick = {
                            scope.launch {
                                clearingBusy = true
                                try {
                                    vm.clearThumbnailCache()
                                    breakdown = measureCacheBreakdown(context)
                                    snackbarHostState.showSnackbar(thumbsClearedMsg)
                                } finally {
                                    clearingBusy = false
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_cache_thumbs_clear),
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                CalloutCard(
                    label = stringResource(R.string.settings_cache_pins_label),
                    value = if (measuring) measuringLabel else pinnedBytes.toHumanSize(),
                    subtitle = stringResource(R.string.settings_cache_pins_desc, pinnedCount),
                    tint = MaterialTheme.colorScheme.secondary,
                )

                if (!measuring && pinnedCount > 0) {
                    TextButton(
                        enabled = !state.clearingCache && !clearingBusy,
                        onClick = { showClearPinsDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_cache_pins_clear),
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                Button(
                    onClick = { showClearDialog = true },
                    enabled = !state.clearingCache && !clearingBusy && !measuring,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = TgShapes.XLarge,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) {
                    if (state.clearingCache) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_clear_cache),
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

private data class CacheBreakdown(
    val tdlibBytes: Long,
    val appCacheBytes: Long,
    val stagingBytes: Long,
    val thumbBytes: Long,
)

private fun dirSize(dir: File): Long =
    if (dir.exists()) {
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    } else {
        0L
    }

private suspend fun measureCacheBreakdown(context: Context): CacheBreakdown =
    withContext(Dispatchers.IO) {
        val tdlibBytes = dirSize(File(context.filesDir, "tgdrive_tdlib/files"))
        val totalCacheBytes = dirSize(context.cacheDir)
        val thumbBytes = SettingsViewModel.THUMB_CACHE_DIRS
            .sumOf { dirName -> dirSize(File(context.cacheDir, dirName)) }
        val stagingBytes = listOf("upload_staging", "backup_staging", "share_staging")
            .sumOf { dirName -> dirSize(File(context.cacheDir, dirName)) }
        CacheBreakdown(
            tdlibBytes = tdlibBytes,
            appCacheBytes = (totalCacheBytes - thumbBytes).coerceAtLeast(0L),
            stagingBytes = stagingBytes,
            thumbBytes = thumbBytes,
        )
    }

package com.tgdrive.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.db.entity.FolderEntity
import com.tgdrive.core.db.entity.SmartRuleEntity
import com.tgdrive.core.download.SmartRulesEngine
import com.tgdrive.designsystem.editorial.EditorialEmptyState
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartRulesScreen(
    onBack: () -> Unit,
    vm: SmartRulesViewModel = hiltViewModel(),
) {
    val rules by vm.rules.collectAsStateWithLifecycle()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val inboxStatus by vm.inboxStatus.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    val runningRuleId by vm.runningRuleId.collectAsStateWithLifecycle()
    var showEditorSheet by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<SmartRuleEntity?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                ),
                title = { Text(stringResource(R.string.smart_rules_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.smart_rules_back),
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingRule = null
                    showEditorSheet = true
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.smart_rules_add))
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Surface(
                    shape = TgShapes.XLarge,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = stringResource(R.string.smart_rules_inbox_title),
                                style = TgTypography.Display.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            text = stringResource(R.string.smart_rules_inbox_desc),
                            style = TgTypography.Display.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!inboxStatus.isNullOrBlank()) {
                            Text(
                                text = inboxStatus.orEmpty(),
                                style = TgTypography.Tabular,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        OutlinedButton(
                            onClick = vm::runSavedMessagesInbox,
                            enabled = !scanning,
                            shape = TgShapes.Large,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                        ) {
                            Text(
                                if (scanning) {
                                    stringResource(R.string.smart_rules_scanning)
                                } else {
                                    stringResource(R.string.smart_rules_scan_now)
                                },
                            )
                        }
                    }
                }
            }

            if (rules.isEmpty()) {
                item {
                    EditorialEmptyState(
                        icon = Icons.Filled.AutoAwesome,
                        title = stringResource(R.string.smart_rules_empty),
                        description = stringResource(R.string.smart_rules_inbox_desc),
                    )
                }
            }

            items(rules, key = { it.id }) { rule ->
                val actionSummary = when (rule.actionKind) {
                    SmartRulesEngine.ACTION_TAG -> stringResource(R.string.smart_rules_tag_summary, rule.actionTarget)
                    SmartRulesEngine.ACTION_MOVE_TO_FOLDER -> {
                        val destTitle = folders.firstOrNull {
                            it.channelId.toString() == rule.actionTarget
                        }?.title ?: rule.actionTarget
                        stringResource(R.string.smart_rules_move_summary, destTitle)
                    }
                    else -> rule.actionKind
                }
                val isRunning = runningRuleId == rule.id
                var menuOpen by remember(rule.id) { mutableStateOf(false) }
                Surface(
                    shape = TgShapes.XLarge,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(TgShapes.XLarge)
                        .clickable {
                            editingRule = rule
                            showEditorSheet = true
                        },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = rule.name,
                                    style = TgTypography.Display.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (isRunning) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                }
                            }
                            Text(
                                text = "${rule.conditionPattern} → $actionSummary",
                                style = TgTypography.Mono,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Switch(checked = rule.enabled, onCheckedChange = { vm.toggleRule(rule.id, it) })
                        Spacer(Modifier.width(4.dp))
                        Box {
                            IconButton(
                                onClick = { menuOpen = true },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.MoreVert,
                                    contentDescription = stringResource(R.string.browser_action_more),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            DropdownMenu(
                                expanded = menuOpen,
                                onDismissRequest = { menuOpen = false },
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.smart_rules_run_now)) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.PlayArrow,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    },
                                    enabled = runningRuleId == null,
                                    onClick = {
                                        menuOpen = false
                                        vm.runRuleNow(rule)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.smart_rules_edit)) },
                                    leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        editingRule = rule
                                        showEditorSheet = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(R.string.smart_rules_delete),
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    },
                                    onClick = {
                                        menuOpen = false
                                        vm.deleteRule(rule.id)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditorSheet) {
        SmartRuleEditorSheet(
            editingRule = editingRule,
            folders = folders,
            onPreviewPattern = { pat -> vm.previewPattern(pat) },
            onSave = { name, pattern, action, target ->
                val cur = editingRule
                vm.saveRule(
                    existingId = cur?.id,
                    name = name,
                    conditionPattern = pattern,
                    actionKind = action,
                    actionTarget = target,
                    enabled = cur?.enabled ?: true,
                    createdAtMs = cur?.createdAtMs ?: System.currentTimeMillis(),
                )
                showEditorSheet = false
                editingRule = null
            },
            onDismiss = {
                showEditorSheet = false
                editingRule = null
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SmartRuleEditorSheet(
    editingRule: SmartRuleEntity?,
    folders: List<FolderEntity>,
    onPreviewPattern: suspend (String) -> SmartRulesEngine.RulePreviewResult,
    onSave: (name: String, pattern: String, action: String, target: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(editingRule?.id) { mutableStateOf(editingRule?.name.orEmpty()) }
    var pattern by remember(editingRule?.id) {
        mutableStateOf(editingRule?.conditionPattern ?: "ext:pdf")
    }
    var action by remember(editingRule?.id) {
        mutableStateOf(editingRule?.actionKind ?: SmartRulesEngine.ACTION_STAR)
    }
    var target by remember(editingRule?.id) { mutableStateOf(editingRule?.actionTarget.orEmpty()) }
    var preview by remember { mutableStateOf<SmartRulesEngine.RulePreviewResult?>(null) }

    val nonVaultFolders = remember(folders) { folders.filter { !it.isVault } }
    val patternErrorCode = remember(pattern) { SmartRulesEngine.validatePatternError(pattern) }
    val patternError = patternErrorCode?.let { err ->
        stringResource(
            when (err) {
                SmartRulesEngine.PatternValidationError.EMPTY -> R.string.smart_rules_err_empty
                SmartRulesEngine.PatternValidationError.MISSING_EXT -> R.string.smart_rules_err_ext
                SmartRulesEngine.PatternValidationError.MISSING_NAME -> R.string.smart_rules_err_name
                SmartRulesEngine.PatternValidationError.MISSING_MIME -> R.string.smart_rules_err_mime
                SmartRulesEngine.PatternValidationError.MISSING_TAG -> R.string.smart_rules_err_tag
                SmartRulesEngine.PatternValidationError.INVALID_SIZE_OPERATOR -> R.string.smart_rules_err_size_op
                SmartRulesEngine.PatternValidationError.INVALID_SIZE_VALUE -> R.string.smart_rules_err_size_val
            },
        )
    }
    val needsTarget = action == SmartRulesEngine.ACTION_TAG ||
        action == SmartRulesEngine.ACTION_MOVE_TO_FOLDER
    val canSave = patternErrorCode == null && (!needsTarget || target.isNotBlank())

    LaunchedEffect(pattern, patternErrorCode) {
        if (patternErrorCode != null) {
            preview = null
            return@LaunchedEffect
        }
        delay(250L)
        preview = onPreviewPattern(pattern)
    }

    val focusManager = LocalFocusManager.current
    val presets = listOf(
        R.string.smart_rules_preset_pdfs to "ext:pdf",
        R.string.smart_rules_preset_large_videos to "mime:video/* size:>50mb",
        R.string.smart_rules_preset_screenshots to "name:*screenshot*",
        R.string.smart_rules_preset_receipts to "tag:receipt",
        R.string.smart_rules_preset_archives to "ext:zip|rar|7z",
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = TgShapes.BottomSheet,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(
                    if (editingRule != null) R.string.smart_rules_edit_title else R.string.smart_rules_new_title,
                ),
                style = TgTypography.Display.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.smart_rules_name_label)) },
                singleLine = true,
                shape = TgShapes.Large,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = stringResource(R.string.smart_rules_presets_label),
                style = TgTypography.Caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold,
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(presets, key = { it.second }) { (labelRes, presetPattern) ->
                    val selected = pattern.trim() == presetPattern
                    FilterChip(
                        selected = selected,
                        onClick = { pattern = presetPattern },
                        label = { Text(stringResource(labelRes)) },
                        shape = TgShapes.Pill,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                        border = if (selected) null else {
                            FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = false,
                                borderColor = MaterialTheme.colorScheme.outlineVariant,
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
            OutlinedTextField(
                value = pattern,
                onValueChange = { pattern = it },
                label = { Text(stringResource(R.string.smart_rules_pattern_label)) },
                isError = patternError != null,
                supportingText = patternError?.let { err -> { Text(err) } },
                singleLine = true,
                shape = TgShapes.Large,
                keyboardOptions = KeyboardOptions(imeAction = if (needsTarget) ImeAction.Next else ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                modifier = Modifier.fillMaxWidth(),
            )
            preview?.let { snap ->
                Surface(
                    shape = TgShapes.Large,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (snap.matchedCount > 0) {
                                stringResource(R.string.smart_rules_preview_matches, snap.matchedCount)
                            } else {
                                stringResource(R.string.smart_rules_preview_none)
                            },
                            style = TgTypography.Tabular,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (snap.sampleNames.isNotEmpty()) {
                            Text(
                                text = snap.sampleNames.take(3).joinToString(" · "),
                                style = TgTypography.Caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    SmartRulesEngine.ACTION_STAR to stringResource(R.string.smart_rules_action_star),
                    SmartRulesEngine.ACTION_PIN_OFFLINE to stringResource(R.string.smart_rules_action_offline),
                    SmartRulesEngine.ACTION_TAG to stringResource(R.string.smart_rules_action_tag),
                    SmartRulesEngine.ACTION_MOVE_TO_FOLDER to stringResource(R.string.smart_rules_action_move),
                ).forEach { (k, label) ->
                    val selected = action == k
                    FilterChip(
                        selected = selected,
                        onClick = {
                            action = k
                            target = if (k == SmartRulesEngine.ACTION_MOVE_TO_FOLDER) {
                                nonVaultFolders.firstOrNull()?.channelId?.toString().orEmpty()
                            } else {
                                ""
                            }
                        },
                        label = { Text(label) },
                        shape = TgShapes.Pill,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                        border = if (selected) null else {
                            FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = false,
                                borderColor = MaterialTheme.colorScheme.outlineVariant,
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
            if (action == SmartRulesEngine.ACTION_TAG) {
                OutlinedTextField(
                    value = target,
                    onValueChange = { target = it },
                    label = { Text(stringResource(R.string.smart_rules_tag_label)) },
                    singleLine = true,
                    shape = TgShapes.Large,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else if (action == SmartRulesEngine.ACTION_MOVE_TO_FOLDER) {
                if (nonVaultFolders.isEmpty()) {
                    Text(
                        text = stringResource(R.string.smart_rules_no_folders),
                        style = TgTypography.Display.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.smart_rules_dest_folder),
                        style = TgTypography.Display.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(nonVaultFolders, key = { it.channelId }) { folder ->
                            val cidStr = folder.channelId.toString()
                            val selected = target == cidStr
                            FilterChip(
                                selected = selected,
                                onClick = { target = cidStr },
                                label = { Text(folder.title) },
                                shape = TgShapes.Pill,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                                border = if (selected) null else {
                                    FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = false,
                                        borderColor = MaterialTheme.colorScheme.outlineVariant,
                                    )
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.smart_rules_cancel))
                }
                Spacer(Modifier.size(8.dp))
                val defaultRuleName = stringResource(R.string.smart_rules_default_name, pattern)
                Button(
                    enabled = canSave,
                    onClick = { onSave(name.ifBlank { defaultRuleName }, pattern, action, target) },
                    shape = TgShapes.Large,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.smart_rules_save))
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

package com.tgdrive.feature.browser

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.download.SmartRulesEngine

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
    var showCreateDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.smart_rules_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.smart_rules_back),
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showCreateDialog = true }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.smart_rules_add))
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            text = stringResource(R.string.smart_rules_inbox_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!inboxStatus.isNullOrBlank()) {
                            Text(
                                text = inboxStatus.orEmpty(),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        OutlinedButton(
                            onClick = vm::runSavedMessagesInbox,
                            enabled = !scanning,
                            modifier = Modifier.fillMaxWidth(),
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
                    Text(
                        text = stringResource(R.string.smart_rules_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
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
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(rule.name, fontWeight = FontWeight.Medium)
                            Text(
                                text = "${rule.conditionPattern} → $actionSummary",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = rule.enabled, onCheckedChange = { vm.toggleRule(rule.id, it) })
                        IconButton(onClick = { vm.deleteRule(rule.id) }) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = stringResource(R.string.smart_rules_delete),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        var pattern by remember { mutableStateOf("ext:pdf") }
        var action by remember { mutableStateOf(SmartRulesEngine.ACTION_STAR) }
        var target by remember { mutableStateOf("") }
        val nonVaultFolders = remember(folders) { folders.filter { !it.isVault } }
        val needsTarget = action == SmartRulesEngine.ACTION_TAG || action == SmartRulesEngine.ACTION_MOVE_TO_FOLDER
        val canSave = pattern.isNotBlank() && (!needsTarget || target.isNotBlank())
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text(stringResource(R.string.smart_rules_new_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource(R.string.smart_rules_name_label)) },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = pattern,
                        onValueChange = { pattern = it },
                        label = { Text(stringResource(R.string.smart_rules_pattern_label)) },
                        singleLine = true,
                    )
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
                            FilterChip(
                                selected = action == k,
                                onClick = {
                                    action = k
                                    target = if (k == SmartRulesEngine.ACTION_MOVE_TO_FOLDER) {
                                        nonVaultFolders.firstOrNull()?.channelId?.toString().orEmpty()
                                    } else {
                                        ""
                                    }
                                },
                                label = { Text(label) },
                            )
                        }
                    }
                    if (action == SmartRulesEngine.ACTION_TAG) {
                        OutlinedTextField(
                            value = target,
                            onValueChange = { target = it },
                            label = { Text(stringResource(R.string.smart_rules_tag_label)) },
                            singleLine = true,
                        )
                    } else if (action == SmartRulesEngine.ACTION_MOVE_TO_FOLDER) {
                        if (nonVaultFolders.isEmpty()) {
                            Text(
                                text = stringResource(R.string.smart_rules_no_folders),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.smart_rules_dest_folder),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(nonVaultFolders, key = { it.channelId }) { folder ->
                                    val cidStr = folder.channelId.toString()
                                    FilterChip(
                                        selected = target == cidStr,
                                        onClick = { target = cidStr },
                                        label = { Text(folder.title) },
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                }
            },
            confirmButton = {
                val defaultRuleName = stringResource(R.string.smart_rules_default_name, pattern)
                Button(
                    enabled = canSave,
                    onClick = {
                        vm.addRule(name.ifBlank { defaultRuleName }, pattern, action, target)
                        showCreateDialog = false
                    },
                ) {
                    Text(stringResource(R.string.smart_rules_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) {
                    Text(stringResource(R.string.smart_rules_cancel))
                }
            },
        )
    }
}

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.dao.SmartRuleDao
import com.tgdrive.core.db.entity.FolderEntity
import com.tgdrive.core.db.entity.SmartRuleEntity
import com.tgdrive.core.download.SavedMessagesInboxService
import com.tgdrive.core.download.SmartRulesEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class SmartRulesViewModel @Inject constructor(
    private val smartRuleDao: SmartRuleDao,
    private val folderDao: FolderDao,
    private val savedMessagesInboxService: SavedMessagesInboxService,
    private val dispatchers: DispatchersProvider,
) : ViewModel() {

    val rules: StateFlow<List<SmartRuleEntity>> =
        smartRuleDao.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val folders: StateFlow<List<FolderEntity>> =
        folderDao.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _inboxStatus = MutableStateFlow<String?>(null)
    val inboxStatus: StateFlow<String?> = _inboxStatus.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    fun addRule(name: String, conditionPattern: String, actionKind: String, actionTarget: String) {
        val cleanName = name.trim()
        val cleanPattern = conditionPattern.trim()
        val cleanTarget = actionTarget.trim()
        if (cleanName.isBlank() || cleanPattern.isBlank()) return
        if (
            (actionKind == SmartRulesEngine.ACTION_TAG || actionKind == SmartRulesEngine.ACTION_MOVE_TO_FOLDER) &&
            cleanTarget.isBlank()
        ) {
            return
        }
        viewModelScope.launch(dispatchers.io) {
            smartRuleDao.upsert(
                SmartRuleEntity(
                    id = UUID.randomUUID().toString(),
                    name = cleanName,
                    triggerKind = SmartRulesEngine.TRIGGER_UPLOAD_COMPLETE,
                    conditionPattern = cleanPattern,
                    actionKind = actionKind,
                    actionTarget = cleanTarget,
                    enabled = true,
                    createdAtMs = System.currentTimeMillis(),
                ),
            )
        }
    }

    fun toggleRule(id: String, enabled: Boolean) {
        viewModelScope.launch(dispatchers.io) {
            smartRuleDao.setEnabled(id, enabled)
        }
    }

    fun deleteRule(id: String) {
        viewModelScope.launch(dispatchers.io) {
            smartRuleDao.deleteById(id)
        }
    }

    fun runSavedMessagesInbox() {
        if (_scanning.value) return
        viewModelScope.launch(dispatchers.io) {
            _scanning.value = true
            _inboxStatus.value = "Scanning Saved Messages…"
            try {
                val routed = savedMessagesInboxService.scanAndRouteSavedMessages()
                _inboxStatus.value = "Routed $routed file(s) from Saved Messages #hashtags"
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _inboxStatus.value = "Scan failed: ${t.message ?: "Unknown error"}"
            } finally {
                _scanning.value = false
            }
        }
    }
}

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
                title = { Text("Smart Automation Rules") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showCreateDialog = true }) {
                Icon(Icons.Filled.Add, contentDescription = "Add smart rule")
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
                            Text("Saved Messages #hashtag Inbox", fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            text = "Forward files with captions like #taxes or #work " +
                                "to Saved Messages to route them automatically.",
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
                            Text(if (scanning) "Scanning Saved Messages…" else "Scan & Route Saved Messages Now")
                        }
                    }
                }
            }

            if (rules.isEmpty()) {
                item {
                    Text(
                        text = "No automation rules yet. Tap + to auto-star receipts, " +
                            "pin work PDFs offline, or tag large videos.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
            }

            items(rules, key = { it.id }) { rule ->
                val actionSummary = when (rule.actionKind) {
                    SmartRulesEngine.ACTION_TAG -> "Tag: ${rule.actionTarget}"
                    SmartRulesEngine.ACTION_MOVE_TO_FOLDER -> {
                        val destTitle = folders.firstOrNull {
                            it.channelId.toString() == rule.actionTarget
                        }?.title ?: rule.actionTarget
                        "Move → $destTitle"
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
                            Icon(Icons.Filled.Delete, contentDescription = "Delete rule")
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
            title = { Text("New Smart Rule") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Rule name") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = pattern,
                        onValueChange = { pattern = it },
                        label = { Text("Pattern (e.g. ext:pdf size:>5mb)") },
                        singleLine = true,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            SmartRulesEngine.ACTION_STAR to "Star",
                            SmartRulesEngine.ACTION_PIN_OFFLINE to "Offline",
                            SmartRulesEngine.ACTION_TAG to "Tag",
                            SmartRulesEngine.ACTION_MOVE_TO_FOLDER to "Move",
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
                            label = { Text("Tag text (required)") },
                            singleLine = true,
                        )
                    } else if (action == SmartRulesEngine.ACTION_MOVE_TO_FOLDER) {
                        if (nonVaultFolders.isEmpty()) {
                            Text(
                                text = "Create a Drive folder first to use Move rules.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        } else {
                            Text(
                                text = "Destination folder",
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
                Button(
                    enabled = canSave,
                    onClick = {
                        vm.addRule(name.ifBlank { "Rule ($pattern)" }, pattern, action, target)
                        showCreateDialog = false
                    },
                ) {
                    Text("Save Rule")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            },
        )
    }
}

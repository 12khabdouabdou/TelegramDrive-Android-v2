package com.tgdrive.feature.browser

import androidx.lifecycle.ViewModel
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

/**
 * ViewModel managing Smart Automation Rules, live dry-run matching, retroactive library
 * execution, and the Saved Messages #hashtag inbox scan.
 */
@HiltViewModel
class SmartRulesViewModel @Inject constructor(
    private val smartRuleDao: SmartRuleDao,
    private val folderDao: FolderDao,
    private val savedMessagesInboxService: SavedMessagesInboxService,
    private val smartRulesEngine: SmartRulesEngine,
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

    private val _runningRuleId = MutableStateFlow<String?>(null)
    val runningRuleId: StateFlow<String?> = _runningRuleId.asStateFlow()

    fun addRule(name: String, conditionPattern: String, actionKind: String, actionTarget: String) {
        saveRule(
            existingId = null,
            name = name,
            conditionPattern = conditionPattern,
            actionKind = actionKind,
            actionTarget = actionTarget,
        )
    }

    fun saveRule(
        existingId: String?,
        name: String,
        conditionPattern: String,
        actionKind: String,
        actionTarget: String,
        enabled: Boolean = true,
        createdAtMs: Long = System.currentTimeMillis(),
    ) {
        val cleanName = name.trim()
        val cleanPattern = conditionPattern.trim()
        val cleanTarget = actionTarget.trim()
        if (cleanName.isBlank() || SmartRulesEngine.validatePattern(cleanPattern) != null) return
        if (
            (actionKind == SmartRulesEngine.ACTION_TAG || actionKind == SmartRulesEngine.ACTION_MOVE_TO_FOLDER) &&
            cleanTarget.isBlank()
        ) {
            return
        }
        viewModelScope.launch(dispatchers.io) {
            smartRuleDao.upsert(
                SmartRuleEntity(
                    id = existingId ?: UUID.randomUUID().toString(),
                    name = cleanName,
                    triggerKind = SmartRulesEngine.TRIGGER_UPLOAD_COMPLETE,
                    conditionPattern = cleanPattern,
                    actionKind = actionKind,
                    actionTarget = cleanTarget,
                    enabled = enabled,
                    createdAtMs = createdAtMs,
                ),
            )
        }
    }

    suspend fun previewPattern(pattern: String): SmartRulesEngine.RulePreviewResult =
        smartRulesEngine.previewMatches(pattern)

    fun runRuleNow(rule: SmartRuleEntity) {
        if (_runningRuleId.value != null) return
        viewModelScope.launch(dispatchers.io) {
            _runningRuleId.value = rule.id
            try {
                val applied = smartRulesEngine.runRuleOnExistingLibrary(rule)
                _inboxStatus.value = "Applied \"${rule.name}\" to $applied file(s)"
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _inboxStatus.value = "Rule run failed: ${t.message ?: "Unknown error"}"
            } finally {
                _runningRuleId.value = null
            }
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

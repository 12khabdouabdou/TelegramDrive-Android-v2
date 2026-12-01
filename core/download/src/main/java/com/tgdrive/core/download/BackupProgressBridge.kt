package com.tgdrive.core.download

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class BackupProgressSnapshot(
    val active: Boolean = false,
    val label: String = "",
    val current: Int = 0,
    val total: Int = 0,
)

/**
 * Lightweight process-wide bridge allowing `:feature:browser` (e.g. Photos timeline)
 * to observe live AutoBackup status without a reverse module dependency on `:feature:autobackup`.
 */
@Singleton
class BackupProgressBridge @Inject constructor() {
    private val _snapshot = MutableStateFlow(BackupProgressSnapshot())
    val snapshot: StateFlow<BackupProgressSnapshot> = _snapshot.asStateFlow()

    fun publish(snapshot: BackupProgressSnapshot) {
        _snapshot.value = snapshot
    }

    fun clear() {
        _snapshot.value = BackupProgressSnapshot()
    }
}

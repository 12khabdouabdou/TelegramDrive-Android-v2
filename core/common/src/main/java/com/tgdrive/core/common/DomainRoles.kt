package com.tgdrive.core.common

import java.util.Locale

/**
 * Typed folder permission role persisted in `FolderEntity.accessRole`.
 */
enum class FolderAccessRole {
    OWNER,
    ADMIN,
    MEMBER,
    ;

    val isReadOnly: Boolean get() = this == MEMBER
    val canWrite: Boolean get() = this != MEMBER

    companion object {
        fun fromRaw(raw: String?): FolderAccessRole = when (raw?.trim()?.uppercase(Locale.US)) {
            "ADMIN" -> ADMIN
            "MEMBER" -> MEMBER
            else -> OWNER
        }
    }
}

/**
 * Typed trigger event for [com.tgdrive.core.db.entity.SmartRuleEntity.triggerKind].
 */
enum class SmartRuleTrigger {
    UPLOAD_COMPLETE,
    NEW_MEDIA,
    ;

    companion object {
        fun fromRaw(raw: String?): SmartRuleTrigger? {
            val normalized = raw?.trim().orEmpty()
            if (normalized.isEmpty()) return null
            return entries.firstOrNull { it.name.equals(normalized, ignoreCase = true) }
        }
    }
}

/**
 * Typed automation action for [com.tgdrive.core.db.entity.SmartRuleEntity.actionKind].
 */
enum class SmartRuleAction {
    STAR,
    PIN_OFFLINE,
    MOVE_TO_FOLDER,
    TAG,
    ;

    companion object {
        fun fromRaw(raw: String?): SmartRuleAction? {
            val normalized = raw?.trim().orEmpty()
            if (normalized.isEmpty()) return null
            return entries.firstOrNull { it.name.equals(normalized, ignoreCase = true) }
        }
    }
}

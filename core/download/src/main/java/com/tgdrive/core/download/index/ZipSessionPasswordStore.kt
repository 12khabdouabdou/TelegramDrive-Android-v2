package com.tgdrive.core.download.index

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-memory session password cache for encrypted `.zip` archives opened in the browser
 * so linked sub-viewers (e.g., HTML viewer loading linked CSS/JS/images from the same ZIP)
 * never persist or pass archive passwords inside navigation route strings.
 */
@Singleton
class ZipSessionPasswordStore @Inject constructor() {
    private val passwords = ConcurrentHashMap<Pair<Long, Long>, String>()

    fun put(chatId: Long, messageId: Long, password: String) {
        if (messageId == 0L || password.isEmpty()) return
        passwords[chatId to messageId] = password
    }

    fun get(chatId: Long, messageId: Long): String? {
        if (messageId == 0L) return null
        return passwords[chatId to messageId]
            ?: passwords.entries.firstOrNull { it.key.second == messageId }?.value
    }

    fun remove(chatId: Long, messageId: Long) {
        passwords.remove(chatId to messageId)
    }

    fun clear() {
        passwords.clear()
    }
}

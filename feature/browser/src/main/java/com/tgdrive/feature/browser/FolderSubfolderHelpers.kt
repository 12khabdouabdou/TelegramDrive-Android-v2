package com.tgdrive.feature.browser

/**
 * Pure virtual-subfolder path normalization, sanitization, and prefix-matching helpers
 * used across [FolderViewModel] and tests.
 */
internal object FolderSubfolderHelpers {

    fun normalizeVirtualPath(raw: String): String =
        raw.trim().trim('/').replace('\\', '/')

    fun sanitizeSubfolderSegment(rawName: String): String =
        rawName.trim().replace('\\', '/').trim('/').replace('/', '_')

    fun matchesSubfolderPrefix(
        itemPath: String,
        prefix: String,
    ): Boolean {
        if (prefix.isEmpty()) return itemPath.isEmpty()
        return itemPath == prefix || itemPath.startsWith("$prefix/")
    }

    fun rewriteSubfolderPrefix(
        itemPath: String,
        oldPrefix: String,
        newPrefix: String,
    ): String = when {
        itemPath == oldPrefix -> newPrefix
        itemPath.startsWith("$oldPrefix/") -> "$newPrefix/${itemPath.removePrefix("$oldPrefix/")}"
        else -> itemPath
    }
}

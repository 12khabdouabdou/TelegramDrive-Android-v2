package com.tgdrive.feature.browser

import java.io.File

/**
 * Pure virtual-subfolder path normalization, sanitization, prefix-matching, and
 * disk persistence helpers used across [FolderViewModel] and tests.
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

    fun loadCustomVirtualFolders(file: File?): Map<Long, Set<String>> {
        val loaded = LinkedHashMap<Long, MutableSet<String>>()
        if (file == null || !file.isFile || file.length() <= 0L) return loaded
        runCatching {
            file.forEachLine { line ->
                if (line.isBlank()) return@forEachLine
                val idx = line.indexOf('\t')
                if (idx <= 0) return@forEachLine
                val cid = line.substring(0, idx).toLongOrNull() ?: return@forEachLine
                val vpath = normalizeVirtualPath(line.substring(idx + 1))
                if (vpath.isNotEmpty()) {
                    loaded.getOrPut(cid) { LinkedHashSet() }.add(vpath)
                }
            }
        }
        return loaded
    }

    fun persistCustomVirtualFolders(
        target: File?,
        snapshot: Map<Long, Set<String>>,
        tmpFileName: String,
    ) {
        if (target == null) return
        runCatching {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, tmpFileName)
            tmp.bufferedWriter().use { writer ->
                for ((cid, paths) in snapshot) {
                    for (p in paths) {
                        val norm = normalizeVirtualPath(p)
                        if (norm.isNotEmpty()) {
                            writer.write("$cid\t$norm\n")
                        }
                    }
                }
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }
}

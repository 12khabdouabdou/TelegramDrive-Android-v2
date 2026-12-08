package com.tgdrive.core.download

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.PublicDownloadsExporter
import java.io.OutputStream

/**
 * Streaming SAF (`OpenDocumentTree`) folder writer supporting nested relative
 * subdirectories, collision-safe unique naming, and partial-file cleanup on failure.
 */
object SafFolderWriter {

    fun resolveTreeDisplayName(ctx: Context, treeUri: String): String {
        val parsed = runCatching { Uri.parse(treeUri) }.getOrNull() ?: return "Selected folder"
        val docName = runCatching { DocumentFile.fromTreeUri(ctx, parsed)?.name }.getOrNull()
        if (!docName.isNullOrBlank()) return docName
        val decoded = runCatching { Uri.decode(parsed.lastPathSegment ?: "") }.getOrDefault("")
        return decoded.substringAfterLast(':').substringAfterLast('/').ifBlank { "Selected folder" }
    }

    fun hasWriteAccess(ctx: Context, treeUri: String): Boolean {
        val parsed = runCatching { Uri.parse(treeUri) }.getOrNull() ?: return false
        return runCatching {
            DocumentFile.fromTreeUri(ctx, parsed)?.let { it.exists() && it.canWrite() } == true
        }.getOrDefault(false)
    }

    fun resolveRelativeSubdir(
        root: DocumentFile,
        relativePath: String,
        dirCache: MutableMap<String, DocumentFile>,
    ): DocumentFile? {
        val clean = PublicDownloadsExporter.sanitizeSubDirectory(relativePath)
        if (clean.isEmpty()) return root
        dirCache[clean]?.let { return it }

        var current = root
        var built = ""
        for (segment in clean.split('/')) {
            if (segment.isEmpty()) continue
            built = if (built.isEmpty()) segment else "$built/$segment"
            val cached = dirCache[built]
            if (cached != null) {
                current = cached
                continue
            }
            val next = current.findFile(segment)?.takeIf { it.isDirectory }
                ?: current.createDirectory(segment)
                ?: return null
            dirCache[built] = next
            current = next
        }
        return current
    }

    fun pickUniqueName(
        parent: DocumentFile,
        desiredName: String,
        dirKey: String,
        usedPaths: MutableSet<String>,
    ): String {
        val safe = PublicDownloadsExporter.sanitizeFileName(desiredName)
        val dot = safe.lastIndexOf('.')
        val stem = if (dot > 0) safe.substring(0, dot) else safe
        val ext = if (dot > 0) safe.substring(dot) else ""

        var candidate = safe
        var counter = 1
        while (true) {
            val pathKey = if (dirKey.isEmpty()) candidate else "$dirKey/$candidate"
            val usedInBatch = pathKey.lowercase() in usedPaths
            val existsOnDisk = !usedInBatch && parent.findFile(candidate) != null
            if (!usedInBatch && !existsOnDisk) {
                usedPaths.add(pathKey.lowercase())
                return candidate
            }
            candidate = "$stem ($counter)$ext"
            counter++
        }
    }

    fun writeStream(
        ctx: Context,
        treeUri: String,
        relativeSubdir: String,
        displayName: String,
        mimeType: String,
        dirCache: MutableMap<String, DocumentFile>,
        usedPaths: MutableSet<String>,
        writer: (OutputStream) -> Boolean,
    ): Boolean {
        val parsed = runCatching { Uri.parse(treeUri) }.getOrNull() ?: return false
        val root = runCatching { DocumentFile.fromTreeUri(ctx, parsed) }.getOrNull()
        if (root == null || !root.exists() || !root.canWrite()) return false

        val cleanSub = PublicDownloadsExporter.sanitizeSubDirectory(relativeSubdir)
        val targetDir = resolveRelativeSubdir(root, cleanSub, dirCache) ?: return false
        val uniqueName = pickUniqueName(targetDir, displayName, cleanSub, usedPaths)
        val doc = targetDir.createFile(mimeType, uniqueName) ?: return false
        return try {
            val ok = ctx.contentResolver.openOutputStream(doc.uri)?.use { out ->
                writer(out)
            } ?: false
            if (!ok) {
                runCatching { doc.delete() }
            }
            ok
        } catch (t: Throwable) {
            Log.w("SafFolderWriter: writeStream failed for '$uniqueName'", t)
            runCatching { doc.delete() }
            false
        }
    }
}

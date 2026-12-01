package com.tgdrive.core.download.documents

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.datastore.AppPreferences
import com.tgdrive.core.datastore.AppPreferencesData
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.DownloadStatus
import com.tgdrive.core.download.MediaThumbnailCache
import com.tgdrive.core.download.OfflinePinStore
import com.tgdrive.core.security.AccessLockManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileNotFoundException

/**
 * Read-only DocumentsProvider exposing TelegramDrive's cached files via Android SAF.
 *
 * Security hardening:
 *   - Enforces biometric lock state (`biometricLockEnabled`) before listing or opening files.
 *   - Canonical path validation prevents directory traversal attacks via filenames.
 *   - Throws [FileNotFoundException] when missing or blocked (never returns null).
 *   - Advertises read-only capabilities only (no unimplemented create/delete flags).
 */
class TelegramDocumentsProvider : DocumentsProvider() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface DocumentsProviderEntryPoint {
        fun fileCacheDao(): FileCacheDao
        fun folderDao(): FolderDao
        fun trashEntryDao(): TrashEntryDao
        fun appPreferences(): AppPreferences
        fun offlinePinStore(): OfflinePinStore
        fun downloadManager(): DownloadManager
        fun accessLockManager(): AccessLockManager
    }

    /**
     * Central privacy guard deciding whether a cached cloud file or folder should be exposed
     * through Android's Storage Access Framework (`TelegramDocumentsProvider`).
     */
    internal object SafVisibilityFilter {
        fun isHiddenFolder(
            chatId: Long,
            vaultChatIds: Set<Long>,
            lockedChatIds: Set<Long> = emptySet(),
        ): Boolean = chatId in vaultChatIds || chatId in lockedChatIds

        fun isHiddenFile(
            file: FileCacheEntity,
            trashedIds: Set<Pair<Long, Long>>,
            vaultChatIds: Set<Long> = emptySet(),
            lockedChatIds: Set<Long> = emptySet(),
        ): Boolean {
            if (file.chatId in vaultChatIds || file.chatId in lockedChatIds) return true
            if (file.isLocked || file.isEncryptedVault) return true
            val lower = file.fileName.lowercase()
            if (lower.endsWith(".tgenc") || lower.endsWith(MediaThumbnailCache.ENCRYPTED_THUMB_EXT)) {
                return true
            }
            if ((file.chatId to file.messageId) in trashedIds) return true
            return false
        }
    }

    private fun entryPoint(): DocumentsProviderEntryPoint? = try {
        context?.applicationContext?.let { appCtx ->
            EntryPointAccessors.fromApplication(
                appCtx,
                DocumentsProviderEntryPoint::class.java,
            )
        }
    } catch (t: Throwable) {
        Log.w("DocumentsProvider: failed to get EntryPoint", t)
        null
    }

    private fun isSafLocked(ep: DocumentsProviderEntryPoint, prefs: AppPreferencesData): Boolean = try {
        !ep.accessLockManager().isAppSessionUnlocked(
            biometricEnabled = prefs.biometricLockEnabled,
            biometricLastBgTimeMs = prefs.biometricLastBgTime,
            timeoutSeconds = prefs.biometricTimeoutSeconds,
        )
    } catch (_: Throwable) {
        prefs.biometricLockEnabled
    }

    companion object {
        const val ROOT_ID = "tgdrive"
        const val ROOT_DISPLAY_NAME = "TelegramDrive"

        private val TDLIB_SUBDIRS = listOf("", "documents", "photos", "videos", "music", "voice")

        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            DocumentsContract.Root.COLUMN_ROOT_ID,
            DocumentsContract.Root.COLUMN_FLAGS,
            DocumentsContract.Root.COLUMN_ICON,
            DocumentsContract.Root.COLUMN_TITLE,
            DocumentsContract.Root.COLUMN_DOCUMENT_ID,
        )

        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS,
        )
    }

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_ROOT_PROJECTION)
        val row = cursor.newRow()
        row.add(DocumentsContract.Root.COLUMN_ROOT_ID, ROOT_ID)
        row.add(DocumentsContract.Root.COLUMN_FLAGS, 0)
        row.add(DocumentsContract.Root.COLUMN_ICON, android.R.drawable.ic_menu_save)
        row.add(DocumentsContract.Root.COLUMN_TITLE, ROOT_DISPLAY_NAME)
        row.add(DocumentsContract.Root.COLUMN_DOCUMENT_ID, ROOT_ID)
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        if (documentId == ROOT_ID) {
            addFolderRow(cursor, ROOT_ID, ROOT_DISPLAY_NAME, 0)
            return cursor
        }
        val ep = entryPoint() ?: return cursor
        runBlocking {
            try {
                val prefs = ep.appPreferences().data.first()
                if (isSafLocked(ep, prefs)) return@runBlocking
                val lockedChatIds = prefs.lockedFolderIdsAsLong()
                if (documentId.startsWith("chat_")) {
                    val chatId = documentId.removePrefix("chat_").toLongOrNull() ?: return@runBlocking
                    val folder = ep.folderDao().getByChannelId(chatId)
                    if (folder?.isVault == true || chatId in lockedChatIds) return@runBlocking
                    val title = if (chatId == 0L) {
                        "Saved Messages"
                    } else {
                        folder?.title ?: "Folder $chatId"
                    }
                    addFolderRow(cursor, documentId, title, 0)
                } else if (documentId.startsWith("file_")) {
                    val parts = documentId.removePrefix("file_").split("_")
                    if (parts.size == 2) {
                        val chatId = parts[0].toLongOrNull() ?: return@runBlocking
                        val messageId = parts[1].toLongOrNull() ?: return@runBlocking
                        val file = ep.fileCacheDao().getById(chatId, messageId)
                        val trashedIds = ep.trashEntryDao().getAll()
                            .mapTo(HashSet()) { it.chatId to it.messageId }
                        val vaultChatIds = ep.folderDao().getAll()
                            .filter { it.isVault }
                            .mapTo(HashSet()) { it.channelId }
                        val hidden = file == null ||
                            SafVisibilityFilter.isHiddenFile(file, trashedIds, vaultChatIds, lockedChatIds)
                        if (!hidden && file != null) {
                            addFileRow(cursor, documentId, file)
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w("DocumentsProvider: queryDocument failed", t)
            }
        }
        return cursor
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        val ep = entryPoint() ?: return cursor
        runBlocking {
            try {
                val prefs = ep.appPreferences().data.first()
                if (isSafLocked(ep, prefs)) return@runBlocking
                val lockedChatIds = prefs.lockedFolderIdsAsLong()
                when {
                    parentDocumentId == ROOT_ID -> {
                        val chatIds = ep.fileCacheDao().getAllChatIds()
                        val foldersByChat = ep.folderDao().getAll().associateBy { it.channelId }
                        val vaultChatIds = foldersByChat.values
                            .filter { it.isVault }
                            .mapTo(HashSet()) { it.channelId }
                        for (chatId in chatIds) {
                            if (SafVisibilityFilter.isHiddenFolder(chatId, vaultChatIds, lockedChatIds)) continue
                            val title = if (chatId == 0L) {
                                "Saved Messages"
                            } else {
                                foldersByChat[chatId]?.title ?: "Folder $chatId"
                            }
                            addFolderRow(cursor, "chat_$chatId", title, 0)
                        }
                    }
                    parentDocumentId.startsWith("chat_") -> {
                        val chatId = parentDocumentId.removePrefix("chat_").toLongOrNull() ?: return@runBlocking
                        val vaultChatIds = ep.folderDao().getAll()
                            .filter { it.isVault }
                            .mapTo(HashSet()) { it.channelId }
                        if (SafVisibilityFilter.isHiddenFolder(chatId, vaultChatIds, lockedChatIds)) return@runBlocking
                        val trashedIds = ep.trashEntryDao().getAll()
                            .mapTo(HashSet()) { it.chatId to it.messageId }
                        val files = ep.fileCacheDao().forChat(chatId)
                        for (file in files) {
                            if (!SafVisibilityFilter.isHiddenFile(file, trashedIds, vaultChatIds, lockedChatIds)) {
                                addFileRow(cursor, "file_${chatId}_${file.messageId}", file)
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w("DocumentsProvider: queryChildDocuments failed", t)
            }
        }
        return cursor
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?,
    ): ParcelFileDescriptor {
        if (mode != "r") {
            throw FileNotFoundException("Read-only provider: unsupported mode '$mode'")
        }
        if (!documentId.startsWith("file_")) {
            throw FileNotFoundException("Invalid document ID: $documentId")
        }
        val parts = documentId.removePrefix("file_").split("_")
        if (parts.size != 2) {
            throw FileNotFoundException("Malformed document ID: $documentId")
        }
        val chatId = parts[0].toLongOrNull() ?: throw FileNotFoundException("Invalid chat ID")
        val messageId = parts[1].toLongOrNull() ?: throw FileNotFoundException("Invalid message ID")

        val ctx = context ?: throw FileNotFoundException("Provider context unavailable")
        val ep = entryPoint() ?: throw FileNotFoundException("Application graph unavailable")

        val file = runBlocking {
            val prefs = ep.appPreferences().data.first()
            if (isSafLocked(ep, prefs)) {
                throw FileNotFoundException("TelegramDrive is locked")
            }
            val lockedChatIds = prefs.lockedFolderIdsAsLong()
            val candidate = ep.fileCacheDao().getById(chatId, messageId)
                ?: return@runBlocking null
            val trashedIds = ep.trashEntryDao().getAll()
                .mapTo(HashSet()) { it.chatId to it.messageId }
            val vaultChatIds = ep.folderDao().getAll()
                .filter { it.isVault }
                .mapTo(HashSet()) { it.channelId }
            if (SafVisibilityFilter.isHiddenFile(candidate, trashedIds, vaultChatIds, lockedChatIds)) {
                throw FileNotFoundException("Document is private or trashed: $documentId")
            }
            candidate
        } ?: throw FileNotFoundException("Document not in cache: $documentId")

        val rawName = file.fileName
        if (rawName.contains('/') || rawName.contains('\\') || rawName.contains('\u0000')) {
            throw FileNotFoundException("Unsafe filename rejected")
        }
        val safeName = File(rawName).name
        if (safeName.isBlank() || safeName == "." || safeName == "..") {
            throw FileNotFoundException("Invalid filename")
        }

        ep.offlinePinStore().getPinnedFilePathSync(chatId, messageId)?.let { pinnedPath ->
            val pinnedFile = File(pinnedPath)
            if (pinnedFile.isFile) {
                return ParcelFileDescriptor.open(pinnedFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }
        }

        ep.downloadManager().findItem(chatId, messageId)
            ?.takeIf { it.status == DownloadStatus.DONE }
            ?.localPath
            ?.let { dlPath ->
                val dlFile = File(dlPath)
                if (dlFile.isFile) {
                    return ParcelFileDescriptor.open(dlFile, ParcelFileDescriptor.MODE_READ_ONLY)
                }
            }

        val downloadsRoot = File(ctx.cacheDir, "downloads")
        findContainedFile(downloadsRoot, "", safeName)?.let { safeFile ->
            return ParcelFileDescriptor.open(safeFile, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        val tdlibRoot = File(ctx.filesDir, "tgdrive_tdlib/files")
        for (subdir in TDLIB_SUBDIRS) {
            findContainedFile(tdlibRoot, subdir, safeName)?.let { safeFile ->
                return ParcelFileDescriptor.open(safeFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }
        }

        throw FileNotFoundException("Cached file not downloaded locally: $documentId")
    }

    private fun findContainedFile(root: File, subdir: String, fileName: String): File? {
        return try {
            val rootCanonical = root.canonicalPath + File.separator
            val parent = if (subdir.isEmpty()) root else File(root, subdir)
            val candidate = File(parent, fileName)
            val candidateCanonical = candidate.canonicalPath
            if (candidateCanonical.startsWith(rootCanonical) && candidate.isFile) {
                candidate
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun addFolderRow(cursor: MatrixCursor, docId: String, name: String, lastModified: Long) {
        val row = cursor.newRow()
        row.add(DocumentsContract.Document.COLUMN_DOCUMENT_ID, docId)
        row.add(DocumentsContract.Document.COLUMN_DISPLAY_NAME, name)
        row.add(DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.MIME_TYPE_DIR)
        row.add(DocumentsContract.Document.COLUMN_SIZE, 0)
        row.add(DocumentsContract.Document.COLUMN_LAST_MODIFIED, lastModified)
        row.add(DocumentsContract.Document.COLUMN_FLAGS, 0)
    }

    private fun addFileRow(cursor: MatrixCursor, docId: String, file: FileCacheEntity) {
        val row = cursor.newRow()
        row.add(DocumentsContract.Document.COLUMN_DOCUMENT_ID, docId)
        row.add(DocumentsContract.Document.COLUMN_DISPLAY_NAME, file.fileName)
        row.add(DocumentsContract.Document.COLUMN_MIME_TYPE, file.mimeType ?: "application/octet-stream")
        row.add(DocumentsContract.Document.COLUMN_SIZE, file.fileSize)
        row.add(DocumentsContract.Document.COLUMN_LAST_MODIFIED, file.date)
        row.add(DocumentsContract.Document.COLUMN_FLAGS, 0)
    }
}

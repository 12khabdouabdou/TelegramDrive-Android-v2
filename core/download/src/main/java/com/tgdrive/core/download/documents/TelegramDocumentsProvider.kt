package com.tgdrive.core.download.documents

import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import android.system.ErrnoException
import android.system.OsConstants
import android.webkit.MimeTypeMap
import com.tgdrive.core.common.FolderAccessRole
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.PublicDownloadsExporter
import com.tgdrive.core.datastore.AppPreferences
import com.tgdrive.core.datastore.AppPreferencesData
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.FolderEntity
import com.tgdrive.core.db.entity.TrashEntryEntity
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.DownloadStatus
import com.tgdrive.core.download.MediaThumbnailCache
import com.tgdrive.core.download.NormalUploadOptions
import com.tgdrive.core.download.OfflinePinStore
import com.tgdrive.core.download.UploadFileItem
import com.tgdrive.core.download.UploadManager
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.AccessLockManager
import com.tgdrive.core.telegram.ChunkedFileManifest
import com.tgdrive.core.telegram.StreamFileInfo
import com.tgdrive.core.telegram.TelegramClient
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileNotFoundException
import java.io.RandomAccessFile
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Writable, streaming, subfolder-aware, and searchable DocumentsProvider exposing
 * TelegramDrive files via Android SAF (`minSdk = 26`).
 *
 * Security hardening:
 *   - Enforces active unlocked app session (`AccessLockManager.isAppSessionUnlocked`)
 *     before listing, searching, creating, renaming, deleting, or streaming files.
 *   - Canonical path validation prevents directory traversal attacks via filenames.
 *   - Throws [FileNotFoundException] when missing or blocked (never returns null).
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
        fun telegramClient(): TelegramClient
        fun uploadManager(): UploadManager
        fun cloudSyncManager(): CloudSyncManager
    }

    /** Pure-Kotlin encoder/decoder for SAF document IDs across root, chats, virtual subfolders, files, and write drafts. */
    internal object SafDocId {
        private val HEX = "0123456789abcdef".toCharArray()

        fun chat(chatId: Long): String = "chat_$chatId"
        fun file(chatId: Long, messageId: Long): String = "file_${chatId}_$messageId"
        fun virtualDir(chatId: Long, virtualPath: String): String =
            "vdir_${chatId}_${encodeHex(virtualPath.trim('/'))}"
        fun draft(chatId: Long, virtualPath: String, fileName: String): String =
            "draft_${chatId}_${encodeHex(virtualPath.trim('/'))}_${encodeHex(fileName)}"

        fun parseChatId(docId: String): Long? =
            if (docId.startsWith("chat_")) docId.removePrefix("chat_").toLongOrNull() else null

        fun parseFileKey(docId: String): Pair<Long, Long>? {
            if (!docId.startsWith("file_")) return null
            val parts = docId.removePrefix("file_").split("_")
            if (parts.size != 2) return null
            val cid = parts[0].toLongOrNull() ?: return null
            val mid = parts[1].toLongOrNull() ?: return null
            return cid to mid
        }

        fun parseVirtualDir(docId: String): Pair<Long, String>? {
            if (!docId.startsWith("vdir_")) return null
            val rest = docId.removePrefix("vdir_")
            val sep = rest.indexOf('_')
            if (sep <= 0) return null
            val cid = rest.substring(0, sep).toLongOrNull() ?: return null
            val vpath = decodeHex(rest.substring(sep + 1)) ?: return null
            return cid to vpath.trim('/')
        }

        fun parseDraft(docId: String): Triple<Long, String, String>? {
            if (!docId.startsWith("draft_")) return null
            val rest = docId.removePrefix("draft_")
            val parts = rest.split("_", limit = 3)
            if (parts.size != 3) return null
            val cid = parts[0].toLongOrNull() ?: return null
            val vpath = decodeHex(parts[1]) ?: return null
            val name = decodeHex(parts[2]) ?: return null
            return Triple(cid, vpath.trim('/'), name)
        }

        private fun encodeHex(raw: String): String {
            val bytes = raw.toByteArray(Charsets.UTF_8)
            val sb = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                val i = b.toInt() and 0xFF
                sb.append(HEX[i ushr 4]).append(HEX[i and 0x0F])
            }
            return sb.toString()
        }

        private fun decodeHex(hex: String): String? {
            if (hex.length % 2 != 0) return null
            return runCatching {
                val out = ByteArray(hex.length / 2)
                var i = 0
                while (i < hex.length) {
                    out[i / 2] = hex.substring(i, i + 2).toInt(16).toByte()
                    i += 2
                }
                String(out, Charsets.UTF_8)
            }.getOrNull()
        }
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

    internal object SafAccessPolicy {
        fun canWriteToFolder(
            chatId: Long,
            folder: FolderEntity?,
            lockedChatIds: Set<Long> = emptySet(),
        ): Boolean {
            if (chatId in lockedChatIds) return false
            if (folder?.isVault == true) return false
            if (FolderAccessRole.fromRaw(folder?.accessRole).isReadOnly) return false
            return true
        }

        fun isDraftPathContained(draftsRoot: File, draftFile: File): Boolean = runCatching {
            val rootCanonical = draftsRoot.canonicalPath + File.separator
            draftFile.canonicalPath.startsWith(rootCanonical)
        }.getOrDefault(false)
    }

    private suspend fun assertFolderWritable(
        ep: DocumentsProviderEntryPoint,
        prefs: AppPreferencesData,
        chatId: Long,
    ) {
        if (isSafLocked(ep, prefs)) throw FileNotFoundException("TelegramDrive is locked")
        val lockedChatIds = prefs.lockedFolderIdsAsLong()
        val folder = ep.folderDao().getByChannelId(chatId)
        if (folder?.isVault == true || chatId in lockedChatIds) {
            throw FileNotFoundException("Cannot modify private or locked folder")
        }
        if (FolderAccessRole.fromRaw(folder?.accessRole).isReadOnly) {
            throw FileNotFoundException("Folder is read-only for members")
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

        private const val SAF_QUERY_TIMEOUT_MS = 15_000L
        private const val SAF_STREAM_TIMEOUT_MS = 30_000L
        private const val SAF_CANCEL_TIMEOUT_MS = 5_000L
    }

    private fun <T> runSafBlocking(
        timeoutMs: Long,
        block: suspend CoroutineScope.() -> T,
    ): T? = runBlocking(Dispatchers.IO) {
        withTimeoutOrNull(timeoutMs, block)
    }

    private fun <T> runSafMutationBlocking(
        operation: String,
        timeoutMs: Long = SAF_QUERY_TIMEOUT_MS,
        block: suspend CoroutineScope.() -> T,
    ): T = runSafBlocking(timeoutMs, block)
        ?: throw FileNotFoundException("Timed out during SAF $operation")

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_ROOT_PROJECTION)
        val row = cursor.newRow()
        row.add(DocumentsContract.Root.COLUMN_ROOT_ID, ROOT_ID)
        row.add(
            DocumentsContract.Root.COLUMN_FLAGS,
            DocumentsContract.Root.FLAG_SUPPORTS_CREATE or DocumentsContract.Root.FLAG_SUPPORTS_SEARCH,
        )
        row.add(DocumentsContract.Root.COLUMN_ICON, android.R.drawable.ic_menu_save)
        row.add(DocumentsContract.Root.COLUMN_TITLE, ROOT_DISPLAY_NAME)
        row.add(DocumentsContract.Root.COLUMN_DOCUMENT_ID, ROOT_ID)
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        if (documentId == ROOT_ID) {
            addFolderRow(cursor, ROOT_ID, ROOT_DISPLAY_NAME, 0L, supportsCreate = false)
            return cursor
        }
        val ep = entryPoint() ?: return cursor
        runSafBlocking(SAF_QUERY_TIMEOUT_MS) {
            try {
                val prefs = ep.appPreferences().data.first()
                if (isSafLocked(ep, prefs)) return@runSafBlocking
                val lockedChatIds = prefs.lockedFolderIdsAsLong()
                val chatIdOnly = SafDocId.parseChatId(documentId)
                val vdir = SafDocId.parseVirtualDir(documentId)
                val fileKey = SafDocId.parseFileKey(documentId)
                val draft = SafDocId.parseDraft(documentId)
                when {
                    chatIdOnly != null -> {
                        val folder = ep.folderDao().getByChannelId(chatIdOnly)
                        if (folder?.isVault == true || chatIdOnly in lockedChatIds) return@runSafBlocking
                        val title = if (chatIdOnly == 0L) "Saved Messages" else folder?.title ?: "Folder $chatIdOnly"
                        val canWrite = SafAccessPolicy.canWriteToFolder(chatIdOnly, folder, lockedChatIds)
                        addFolderRow(cursor, documentId, title, 0L, supportsCreate = canWrite)
                    }
                    vdir != null -> {
                        val (cid, vp) = vdir
                        val folder = ep.folderDao().getByChannelId(cid)
                        if (folder?.isVault == true || cid in lockedChatIds) return@runSafBlocking
                        val leaf = vp.substringAfterLast('/', vp).ifEmpty { "Folder" }
                        val canWrite = SafAccessPolicy.canWriteToFolder(cid, folder, lockedChatIds)
                        addFolderRow(cursor, documentId, leaf, 0L, supportsCreate = canWrite)
                    }
                    fileKey != null -> {
                        val (cid, mid) = fileKey
                        val file = ep.fileCacheDao().getById(cid, mid)
                        val folder = ep.folderDao().getByChannelId(cid)
                        val trashedIds = ep.trashEntryDao().getAll().mapTo(HashSet()) { it.chatId to it.messageId }
                        val vaultChatIds = ep.folderDao().getAll().filter { it.isVault }.mapTo(HashSet()) { it.channelId }
                        val hidden = file == null ||
                            SafVisibilityFilter.isHiddenFile(file, trashedIds, vaultChatIds, lockedChatIds)
                        if (!hidden && file != null) {
                            val canWrite = SafAccessPolicy.canWriteToFolder(cid, folder, lockedChatIds)
                            addFileRow(cursor, documentId, file, allowWrite = canWrite)
                        }
                    }
                    draft != null -> {
                        val (_, _, name) = draft
                        val row = cursor.newRow()
                        row.add(DocumentsContract.Document.COLUMN_DOCUMENT_ID, documentId)
                        row.add(DocumentsContract.Document.COLUMN_DISPLAY_NAME, name)
                        row.add(DocumentsContract.Document.COLUMN_MIME_TYPE, guessMimeType(name))
                        row.add(DocumentsContract.Document.COLUMN_SIZE, 0L)
                        row.add(DocumentsContract.Document.COLUMN_LAST_MODIFIED, System.currentTimeMillis())
                        row.add(DocumentsContract.Document.COLUMN_FLAGS, DocumentsContract.Document.FLAG_SUPPORTS_WRITE)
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
        runSafBlocking(SAF_QUERY_TIMEOUT_MS) {
            try {
                val prefs = ep.appPreferences().data.first()
                if (isSafLocked(ep, prefs)) return@runSafBlocking
                val lockedChatIds = prefs.lockedFolderIdsAsLong()
                val chatId = SafDocId.parseChatId(parentDocumentId)
                val vdir = SafDocId.parseVirtualDir(parentDocumentId)
                when {
                    parentDocumentId == ROOT_ID -> {
                        val chatIds = ep.fileCacheDao().getAllChatIds()
                        val folders = ep.folderDao().getAll()
                        val allChatIds = (chatIds + folders.map { it.channelId }).distinct()
                        val foldersByChat = folders.associateBy { it.channelId }
                        val vaultChatIds = folders.filter { it.isVault }.mapTo(HashSet()) { it.channelId }
                        for (cid in allChatIds) {
                            if (SafVisibilityFilter.isHiddenFolder(cid, vaultChatIds, lockedChatIds)) continue
                            val folder = foldersByChat[cid]
                            val title = if (cid == 0L) "Saved Messages" else folder?.title ?: "Folder $cid"
                            val canWrite = SafAccessPolicy.canWriteToFolder(cid, folder, lockedChatIds)
                            addFolderRow(cursor, SafDocId.chat(cid), title, 0L, supportsCreate = canWrite)
                        }
                    }
                    chatId != null || vdir != null -> {
                        val targetChatId = chatId ?: vdir!!.first
                        val activeVpath = vdir?.second.orEmpty().trim('/')
                        val folders = ep.folderDao().getAll()
                        val targetFolder = folders.firstOrNull { it.channelId == targetChatId }
                        val vaultChatIds = folders.filter { it.isVault }.mapTo(HashSet()) { it.channelId }
                        if (SafVisibilityFilter.isHiddenFolder(targetChatId, vaultChatIds, lockedChatIds)) {
                            return@runSafBlocking
                        }
                        val canWrite = SafAccessPolicy.canWriteToFolder(targetChatId, targetFolder, lockedChatIds)
                        val trashedIds = ep.trashEntryDao().getAll().mapTo(HashSet()) { it.chatId to it.messageId }
                        val files = ep.fileCacheDao().forChat(targetChatId)
                        val customDirs = ep.cloudSyncManager().getCustomVirtualFolders(targetChatId)
                        val directSubdirs = LinkedHashSet<String>()
                        for (vp in (files.map { it.virtualPath } + customDirs)) {
                            val clean = vp.trim('/')
                            if (clean.isEmpty()) continue
                            val childSeg = if (activeVpath.isEmpty()) {
                                clean.substringBefore('/')
                            } else if (clean.startsWith("$activeVpath/")) {
                                clean.removePrefix("$activeVpath/").substringBefore('/')
                            } else {
                                ""
                            }
                            if (childSeg.isNotEmpty()) directSubdirs.add(childSeg)
                        }
                        for (seg in directSubdirs.sorted()) {
                            val fullChild = if (activeVpath.isEmpty()) seg else "$activeVpath/$seg"
                            addFolderRow(
                                cursor,
                                SafDocId.virtualDir(targetChatId, fullChild),
                                seg,
                                0L,
                                supportsCreate = canWrite,
                            )
                        }
                        for (file in files) {
                            if (file.virtualPath.trim('/') != activeVpath) continue
                            if (!SafVisibilityFilter.isHiddenFile(file, trashedIds, vaultChatIds, lockedChatIds)) {
                                addFileRow(
                                    cursor,
                                    SafDocId.file(targetChatId, file.messageId),
                                    file,
                                    allowWrite = canWrite,
                                )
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

    override fun querySearchDocuments(
        rootId: String,
        query: String,
        projection: Array<out String>?,
    ): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty()) return cursor
        val ep = entryPoint() ?: return cursor
        runSafBlocking(SAF_QUERY_TIMEOUT_MS) {
            try {
                val prefs = ep.appPreferences().data.first()
                if (isSafLocked(ep, prefs)) return@runSafBlocking
                val lockedChatIds = prefs.lockedFolderIdsAsLong()
                val trashedIds = ep.trashEntryDao().getAll().mapTo(HashSet()) { it.chatId to it.messageId }
                val folders = ep.folderDao().getAll()
                val foldersByChat = folders.associateBy { it.channelId }
                val vaultChatIds = folders.filter { it.isVault }.mapTo(HashSet()) { it.channelId }
                val matches = ep.fileCacheDao().getAll().asSequence()
                    .filter { !SafVisibilityFilter.isHiddenFile(it, trashedIds, vaultChatIds, lockedChatIds) }
                    .filter {
                        it.fileName.lowercase(Locale.US).contains(q) ||
                            it.virtualPath.lowercase(Locale.US).contains(q)
                    }
                    .take(100)
                for (file in matches) {
                    val canWrite = SafAccessPolicy.canWriteToFolder(
                        file.chatId,
                        foldersByChat[file.chatId],
                        lockedChatIds,
                    )
                    addFileRow(cursor, SafDocId.file(file.chatId, file.messageId), file, allowWrite = canWrite)
                }
            } catch (t: Throwable) {
                Log.w("DocumentsProvider: querySearchDocuments failed", t)
            }
        }
        return cursor
    }

    override fun createDocument(
        parentDocumentId: String,
        mimeType: String,
        displayName: String,
    ): String? {
        val ep = entryPoint() ?: throw FileNotFoundException("Application graph unavailable")
        val cleanName = PublicDownloadsExporter.sanitizeFileName(displayName, fallback = "untitled")
        val parentChatId: Long
        val parentVpath: String
        when {
            SafDocId.parseChatId(parentDocumentId) != null -> {
                parentChatId = SafDocId.parseChatId(parentDocumentId)!!
                parentVpath = ""
            }
            SafDocId.parseVirtualDir(parentDocumentId) != null -> {
                val parsed = SafDocId.parseVirtualDir(parentDocumentId)!!
                parentChatId = parsed.first
                parentVpath = parsed.second
            }
            else -> throw FileNotFoundException("Cannot create document inside $parentDocumentId")
        }
        return runSafMutationBlocking("createDocument") {
            val prefs = ep.appPreferences().data.first()
            assertFolderWritable(ep, prefs, parentChatId)
            if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                val fullVpath = if (parentVpath.isEmpty()) cleanName else "$parentVpath/$cleanName"
                ep.cloudSyncManager().noteCustomVirtualFolderChanged(parentChatId, fullVpath, deleted = false)
                SafDocId.virtualDir(parentChatId, fullVpath)
            } else {
                SafDocId.draft(parentChatId, parentVpath, cleanName)
            }
        }
    }

    override fun renameDocument(documentId: String, displayName: String): String? {
        val ep = entryPoint() ?: throw FileNotFoundException("Application graph unavailable")
        val cleanName = PublicDownloadsExporter.sanitizeFileName(displayName, fallback = "renamed")
        val fileKey = SafDocId.parseFileKey(documentId)
            ?: throw FileNotFoundException("Rename unsupported for $documentId")
        runSafMutationBlocking("renameDocument") {
            val prefs = ep.appPreferences().data.first()
            val (cid, mid) = fileKey
            assertFolderWritable(ep, prefs, cid)
            val item = ep.fileCacheDao().getById(cid, mid) ?: throw FileNotFoundException("File not found")
            val lockedChatIds = prefs.lockedFolderIdsAsLong()
            val trashedIds = ep.trashEntryDao().getAll().mapTo(HashSet()) { it.chatId to it.messageId }
            val vaultChatIds = ep.folderDao().getAll().filter { it.isVault }.mapTo(HashSet()) { it.channelId }
            if (SafVisibilityFilter.isHiddenFile(item, trashedIds, vaultChatIds, lockedChatIds)) {
                throw FileNotFoundException("Cannot rename hidden or locked document")
            }
            ep.fileCacheDao().updateFileName(cid, mid, cleanName)
            ep.cloudSyncManager().noteFileRenamed(cid, mid, cleanName)
            runCatching { ep.telegramClient().renameFile(cid, mid, cleanName) }
        }
        return documentId
    }

    override fun deleteDocument(documentId: String) {
        val ep = entryPoint() ?: throw FileNotFoundException("Application graph unavailable")
        runSafMutationBlocking("deleteDocument") {
            val prefs = ep.appPreferences().data.first()
            if (isSafLocked(ep, prefs)) throw FileNotFoundException("TelegramDrive is locked")
            val lockedChatIds = prefs.lockedFolderIdsAsLong()
            val vaultChatIds = ep.folderDao().getAll().filter { it.isVault }.mapTo(HashSet()) { it.channelId }
            val vdir = SafDocId.parseVirtualDir(documentId)
            if (vdir != null) {
                assertFolderWritable(ep, prefs, vdir.first)
                ep.cloudSyncManager().noteCustomVirtualFolderChanged(vdir.first, vdir.second, deleted = true)
                return@runSafMutationBlocking
            }
            val fileKey = SafDocId.parseFileKey(documentId)
                ?: throw FileNotFoundException("Cannot delete $documentId")
            val (cid, mid) = fileKey
            assertFolderWritable(ep, prefs, cid)
            val item = ep.fileCacheDao().getById(cid, mid) ?: throw FileNotFoundException("File not found")
            val trashedIds = ep.trashEntryDao().getAll().mapTo(HashSet()) { it.chatId to it.messageId }
            if (SafVisibilityFilter.isHiddenFile(item, trashedIds, vaultChatIds, lockedChatIds)) {
                throw FileNotFoundException("Cannot delete hidden or locked document")
            }
            ep.trashEntryDao().upsertAll(
                listOf(
                    TrashEntryEntity(
                        messageId = item.messageId,
                        chatId = item.chatId,
                        fileName = item.fileName,
                        fileSize = item.fileSize,
                        mimeType = item.mimeType,
                        thumbnailPath = item.thumbnailPath,
                        remoteId = item.remoteId,
                        originalDate = item.date,
                        isStarred = item.isStarred,
                        deletedAt = System.currentTimeMillis(),
                    ),
                ),
            )
            ep.fileCacheDao().deleteById(cid, mid)
            ep.cloudSyncManager().onFilesDeleted(cid, listOf(mid), permanent = false)
            ep.cloudSyncManager().schedulePushMetadata()
        }
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?,
    ): ParcelFileDescriptor {
        val ctx = context ?: throw FileNotFoundException("Provider context unavailable")
        val ep = entryPoint() ?: throw FileNotFoundException("Application graph unavailable")

        val draft = SafDocId.parseDraft(documentId)
        if (draft != null) {
            if (!mode.contains("w")) {
                throw FileNotFoundException("Draft document requires write mode: $documentId")
            }
            val (cid, vpath, rawDraftName) = draft
            runSafMutationBlocking("openDraft") {
                val prefs = ep.appPreferences().data.first()
                assertFolderWritable(ep, prefs, cid)
            }
            val safeDraftName = PublicDownloadsExporter.sanitizeFileName(rawDraftName, fallback = "upload")
            val draftsDir = File(ctx.cacheDir, "saf_drafts").apply { mkdirs() }
            val draftFile = File(draftsDir, "${cid}_${System.currentTimeMillis()}_$safeDraftName")
            if (!SafAccessPolicy.isDraftPathContained(draftsDir, draftFile)) {
                throw FileNotFoundException("Unsafe draft target rejected")
            }
            val handler = Handler(proxyThread.looper)
            return ParcelFileDescriptor.open(
                draftFile,
                ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_READ_WRITE,
                handler,
            ) { closeErr ->
                if (closeErr == null && draftFile.isFile && draftFile.length() > 0L) {
                    val mime = guessMimeType(safeDraftName)
                    ep.uploadManager().enqueueFiles(
                        chatId = cid,
                        files = listOf(
                            UploadFileItem(
                                uri = Uri.fromFile(draftFile),
                                displayName = safeDraftName,
                                mimeType = mime,
                                sizeBytes = draftFile.length(),
                            ),
                        ),
                        options = NormalUploadOptions(virtualPath = vpath),
                    )
                }
            }
        }

        if (mode != "r") {
            throw FileNotFoundException("Unsupported mode '$mode' for existing document")
        }
        val (chatId, messageId) = SafDocId.parseFileKey(documentId)
            ?: throw FileNotFoundException("Invalid document ID: $documentId")

        val file = runSafBlocking(SAF_QUERY_TIMEOUT_MS) {
            val prefs = ep.appPreferences().data.first()
            if (isSafLocked(ep, prefs)) {
                throw FileNotFoundException("TelegramDrive is locked")
            }
            val lockedChatIds = prefs.lockedFolderIdsAsLong()
            val candidate = ep.fileCacheDao().getById(chatId, messageId)
                ?: return@runSafBlocking null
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

        // Stream multi-part (>2 GB) files seamlessly across ordered chunk manifests when uncached
        val manifest = ChunkedFileManifest.fromJson(file.chunkManifestJson)
        val storageMgr = ctx.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
        if (manifest != null && manifest.parts.size > 1 && storageMgr != null) {
            val partStreams = ConcurrentHashMap<Int, StreamFileInfo>()
            val totalBytes = manifest.totalSize.coerceAtLeast(file.fileSize)
            val callback = object : ProxyFileDescriptorCallback() {
                override fun onGetSize(): Long = totalBytes

                override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
                    if (signal?.isCanceled == true) {
                        throw ErrnoException("onRead", OsConstants.ECANCELED)
                    }
                    if (offset >= totalBytes) return 0
                    val maxLen = minOf(size.toLong(), totalBytes - offset).toInt().coerceAtLeast(0)
                    if (maxLen == 0) return 0
                    var totalRead = 0
                    while (totalRead < maxLen) {
                        val globalPos = offset + totalRead
                        val located = ChunkedFileManifest.locateOffset(manifest, globalPos) ?: break
                        val (part, localOffset) = located
                        val partRemaining = (part.size - localOffset).coerceAtLeast(0L)
                        val step = minOf((maxLen - totalRead).toLong(), partRemaining).toInt()
                        if (step <= 0) break
                        val info = partStreams[part.index] ?: runSafBlocking(SAF_STREAM_TIMEOUT_MS) {
                            ep.telegramClient().openStreamFile(part.remoteId)
                        }?.also { opened -> partStreams.putIfAbsent(part.index, opened) }
                            ?: throw ErrnoException("onRead", OsConstants.EIO)
                        val state = runSafBlocking(SAF_STREAM_TIMEOUT_MS) {
                            ep.telegramClient().ensureFileRangeDownloaded(info.fileId, localOffset, step.toLong())
                        } ?: throw ErrnoException("onRead", OsConstants.EIO)
                        val f = File(state.localPath)
                        if (!f.isFile) throw ErrnoException("onRead", OsConstants.ENOENT)
                        val readFromPart = RandomAccessFile(f, "r").use { raf ->
                            raf.seek(localOffset)
                            var got = 0
                            while (got < step) {
                                val r = raf.read(data, totalRead + got, step - got)
                                if (r < 0) break
                                got += r
                            }
                            got
                        }
                        if (readFromPart <= 0) break
                        totalRead += readFromPart
                    }
                    return totalRead
                }

                override fun onRelease() {
                    partStreams.values.forEach { info ->
                        runSafBlocking(SAF_CANCEL_TIMEOUT_MS) { ep.telegramClient().cancelFileStream(info.fileId) }
                    }
                    partStreams.clear()
                }
            }
            return storageMgr.openProxyFileDescriptor(
                ParcelFileDescriptor.MODE_READ_ONLY,
                callback,
                Handler(proxyThread.looper),
            )
        }

        // Stream directly over Telegram chunks when file isn't cached locally
        if (file.remoteId.isNotBlank() && storageMgr != null) {
            val streamInfo = runSafBlocking(SAF_STREAM_TIMEOUT_MS) {
                ep.telegramClient().openStreamFile(file.remoteId)
            }
            if (streamInfo != null) {
                val callback = object : ProxyFileDescriptorCallback() {
                    override fun onGetSize(): Long = streamInfo.size.coerceAtLeast(file.fileSize)

                    override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
                        if (signal?.isCanceled == true) {
                            throw ErrnoException("onRead", OsConstants.ECANCELED)
                        }
                        val total = onGetSize()
                        if (offset >= total) return 0
                        val reqLen = minOf(size.toLong(), total - offset).toInt().coerceAtLeast(0)
                        if (reqLen == 0) return 0
                        val state = runSafBlocking(SAF_STREAM_TIMEOUT_MS) {
                            ep.telegramClient().ensureFileRangeDownloaded(streamInfo.fileId, offset, reqLen.toLong())
                        } ?: throw ErrnoException("onRead", OsConstants.EIO)
                        val f = File(state.localPath)
                        if (!f.isFile) throw ErrnoException("onRead", OsConstants.ENOENT)
                        return RandomAccessFile(f, "r").use { raf ->
                            raf.seek(offset)
                            var totalRead = 0
                            while (totalRead < reqLen) {
                                val r = raf.read(data, totalRead, reqLen - totalRead)
                                if (r < 0) break
                                totalRead += r
                            }
                            totalRead
                        }
                    }

                    override fun onRelease() {
                        runSafBlocking(SAF_CANCEL_TIMEOUT_MS) {
                            ep.telegramClient().cancelFileStream(streamInfo.fileId)
                        }
                    }
                }
                return storageMgr.openProxyFileDescriptor(
                    ParcelFileDescriptor.MODE_READ_ONLY,
                    callback,
                    Handler(proxyThread.looper),
                )
            }
        }

        throw FileNotFoundException("Cached file unavailable and cannot stream: $documentId")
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

    private fun guessMimeType(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    private fun addFolderRow(
        cursor: MatrixCursor,
        docId: String,
        name: String,
        lastModified: Long,
        supportsCreate: Boolean = false,
    ) {
        val flags = if (supportsCreate) {
            DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE
        } else {
            0
        }
        val row = cursor.newRow()
        row.add(DocumentsContract.Document.COLUMN_DOCUMENT_ID, docId)
        row.add(DocumentsContract.Document.COLUMN_DISPLAY_NAME, name)
        row.add(DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.MIME_TYPE_DIR)
        row.add(DocumentsContract.Document.COLUMN_SIZE, 0)
        row.add(DocumentsContract.Document.COLUMN_LAST_MODIFIED, lastModified)
        row.add(DocumentsContract.Document.COLUMN_FLAGS, flags)
    }

    private fun addFileRow(
        cursor: MatrixCursor,
        docId: String,
        file: FileCacheEntity,
        allowWrite: Boolean = true,
    ) {
        val row = cursor.newRow()
        row.add(DocumentsContract.Document.COLUMN_DOCUMENT_ID, docId)
        row.add(DocumentsContract.Document.COLUMN_DISPLAY_NAME, file.fileName)
        row.add(DocumentsContract.Document.COLUMN_MIME_TYPE, file.mimeType ?: "application/octet-stream")
        row.add(DocumentsContract.Document.COLUMN_SIZE, file.fileSize)
        row.add(DocumentsContract.Document.COLUMN_LAST_MODIFIED, file.date)
        row.add(
            DocumentsContract.Document.COLUMN_FLAGS,
            if (allowWrite) {
                DocumentsContract.Document.FLAG_SUPPORTS_DELETE or DocumentsContract.Document.FLAG_SUPPORTS_RENAME
            } else {
                0
            },
        )
    }

    private val proxyThread: HandlerThread by lazy {
        HandlerThread("tgdrive-saf-proxy").apply { start() }
    }
}

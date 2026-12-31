package com.tgdrive.feature.browser

import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.datastore.FileFilter
import com.tgdrive.core.datastore.FileSort
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.MediaThumbnailCache
import com.tgdrive.feature.browser.search.SearchScopeFilter
import com.tgdrive.feature.browser.search.SmartSearchEngine
import com.tgdrive.feature.browser.search.SmartSearchHit

/**
 * Pure virtual-folder scoping, thumbnail cover selection, search, filter, sort,
 * and subfolder statistics helpers extracted from [FolderViewModel].
 */
internal object FolderSortFilterLogic {

    data class FolderScopeResult(
        val items: List<FileCacheEntity>,
        val childVirtualFolders: List<Pair<String, Int>>,
        val childVirtualFolderThumbs: Map<String, List<SubfolderThumbItem>>,
        val allVirtualPaths: List<String>,
    )

    fun scopeFilterAndSort(
        rawItems: List<FileCacheEntity>,
        search: String,
        rawVirtualPath: String,
        customForChat: Collection<String>,
        fileFilter: FileFilter,
        fileSort: FileSort,
        isUnlockedNow: Boolean,
        encFp: String?,
        isEncryptedEntity: (FileCacheEntity) -> Boolean,
        resolveEncryptedLocalThumb: (FileCacheEntity) -> String?,
        hasCloudEncryptedThumb: (FileCacheEntity) -> Boolean,
    ): FolderScopeResult {
        val unlockedItems = rawItems.filterNot { it.isLocked }
        val inDirectVirtualMode = search.isBlank() && fileFilter == FileFilter.ALL

        val childCounts = LinkedHashMap<String, Int>()
        val childThumbs = LinkedHashMap<String, MutableList<SubfolderThumbItem>>()
        val allVPaths = LinkedHashSet<String>()
        for (cv in customForChat) {
            val normCv = FolderSubfolderHelpers.normalizeVirtualPath(cv)
            if (normCv.isNotEmpty()) allVPaths.add(normCv)
        }

        val folderScoped = unlockedItems.filter { item ->
            val itemPath = FolderSubfolderHelpers.normalizeVirtualPath(item.virtualPath)
            if (itemPath.isNotEmpty()) allVPaths.add(itemPath)

            val childKey = when {
                rawVirtualPath.isEmpty() && itemPath.isNotEmpty() -> itemPath.substringBefore('/')
                rawVirtualPath.isNotEmpty() && itemPath.startsWith("$rawVirtualPath/") ->
                    itemPath.removePrefix("$rawVirtualPath/").substringBefore('/')
                else -> ""
            }
            if (childKey.isNotEmpty()) {
                childCounts[childKey] = (childCounts[childKey] ?: 0) + 1
                val existingThumbs = childThumbs[childKey]
                if ((existingThumbs?.size ?: 0) < 4) {
                    val isEnc = isEncryptedEntity(item)
                    val candidateThumb: SubfolderThumbItem? = if (isEnc) {
                        if (encFp != null) {
                            val validLocal = resolveEncryptedLocalThumb(item)
                            val hasCloud = validLocal != null || hasCloudEncryptedThumb(item)
                            if (hasCloud) {
                                SubfolderThumbItem(
                                    chatId = item.chatId,
                                    messageId = item.messageId,
                                    localPath = validLocal,
                                    isEncrypted = true,
                                )
                            } else {
                                null
                            }
                        } else {
                            null
                        }
                    } else {
                        item.thumbnailPath?.takeIf { path ->
                            path.isNotBlank() &&
                                !path.endsWith(MediaThumbnailCache.ENCRYPTED_THUMB_EXT, ignoreCase = true)
                        }?.let { path ->
                            SubfolderThumbItem(
                                chatId = item.chatId,
                                messageId = item.messageId,
                                localPath = path,
                                isEncrypted = false,
                            )
                        }
                    }
                    if (candidateThumb != null) {
                        val list = existingThumbs ?: ArrayList<SubfolderThumbItem>(4).also {
                            childThumbs[childKey] = it
                        }
                        list.add(candidateThumb)
                    }
                }
            }

            when {
                inDirectVirtualMode -> itemPath == rawVirtualPath
                rawVirtualPath.isNotEmpty() -> FolderSubfolderHelpers.matchesSubfolderPrefix(itemPath, rawVirtualPath)
                else -> true
            }
        }
        if (inDirectVirtualMode) {
            for (cv in customForChat) {
                val normCv = FolderSubfolderHelpers.normalizeVirtualPath(cv)
                if (normCv.isEmpty()) continue
                if (rawVirtualPath.isEmpty()) {
                    val top = normCv.substringBefore('/')
                    if (top.isNotEmpty() && top !in childCounts) {
                        childCounts[top] = 0
                    }
                } else if (normCv.startsWith("$rawVirtualPath/")) {
                    val directChild = normCv.removePrefix("$rawVirtualPath/").substringBefore('/')
                    if (directChild.isNotEmpty() && directChild !in childCounts) {
                        childCounts[directChild] = 0
                    }
                }
            }
        }
        val childFolders = childCounts.entries
            .filter { (folderName, _) ->
                search.isBlank() || folderName.contains(search.trim(), ignoreCase = true)
            }
            .sortedBy { it.key.lowercase() }
            .map { it.key to it.value }

        val trimmedSearch = search.trim()
        val searched =
            if (trimmedSearch.isEmpty()) {
                folderScoped
            } else {
                val lowerQ = trimmedSearch.lowercase()
                val directMatches = folderScoped.filter { item ->
                    item.fileName.lowercase().contains(lowerQ) ||
                        SmartSearchEngine.effectiveFileName(item.fileName).lowercase().contains(lowerQ) ||
                        item.virtualPath.lowercase().contains(lowerQ) ||
                        item.userNote.orEmpty().lowercase().contains(lowerQ) ||
                        item.ocrText.orEmpty().lowercase().contains(lowerQ) ||
                        item.aiTags.orEmpty().lowercase().contains(lowerQ)
                }
                val semanticMatches = SmartSearchEngine.search(
                    query = trimmedSearch,
                    files = folderScoped,
                    zipEntries = emptyList(),
                    scope = SearchScopeFilter.ALL,
                    includeLocked = isUnlockedNow,
                ).filterIsInstance<SmartSearchHit.CloudFileHit>().map { it.entity }
                (directMatches + semanticMatches).distinctBy { it.chatId to it.messageId }
            }
        val filtered = applyFilter(searched, fileFilter)
        val sorted = applySort(filtered, fileSort)
        return FolderScopeResult(
            items = sorted,
            childVirtualFolders = childFolders,
            childVirtualFolderThumbs = childThumbs,
            allVirtualPaths = allVPaths.sorted(),
        )
    }

    fun computeSubfolderStats(
        targetVirtualPath: String,
        items: List<FileCacheEntity>,
        createdFolders: Set<String>,
    ): SubfolderDeleteStats {
        val target = FolderSubfolderHelpers.normalizeVirtualPath(targetVirtualPath)
        val leaf = target.substringAfterLast('/', target)
        if (target.isEmpty()) {
            return SubfolderDeleteStats("", "", 0, 0)
        }
        val nestedFolders = LinkedHashSet<String>()
        var count = 0
        for (item in items) {
            if (item.isLocked) continue
            val p = FolderSubfolderHelpers.normalizeVirtualPath(item.virtualPath)
            if (FolderSubfolderHelpers.matchesSubfolderPrefix(p, target)) {
                count++
                if (p.length > target.length) {
                    nestedFolders.add(p)
                }
            }
        }
        for (cv in createdFolders) {
            val normCv = FolderSubfolderHelpers.normalizeVirtualPath(cv)
            if (normCv.startsWith("$target/")) {
                nestedFolders.add(normCv)
            }
        }
        return SubfolderDeleteStats(
            virtualPath = target,
            displayName = leaf,
            fileCount = count,
            nestedSubfolderCount = nestedFolders.size,
        )
    }

    fun applyFilter(
        items: List<FileCacheEntity>,
        filter: FileFilter,
    ): List<FileCacheEntity> {
        if (filter == FileFilter.ALL) return items
        return items.filter { item ->
            val bucket = classifyFile(item.mimeType, item.fileName)
            when (filter) {
                FileFilter.ALL -> true
                FileFilter.IMAGES -> bucket == FileBucket.IMAGES
                FileFilter.VIDEOS -> bucket == FileBucket.VIDEOS
                FileFilter.AUDIO -> bucket == FileBucket.AUDIO
                FileFilter.DOCUMENTS ->
                    bucket == FileBucket.PDF ||
                        bucket == FileBucket.DOCUMENTS
                FileFilter.ARCHIVES -> bucket == FileBucket.ARCHIVES
            }
        }
    }

    fun applySort(
        items: List<FileCacheEntity>,
        sort: FileSort,
    ): List<FileCacheEntity> =
        items.sortedWith(
            Comparator { a, b ->
                when (sort) {
                    FileSort.NAME_ASC -> a.fileName.compareTo(b.fileName, ignoreCase = true)
                    FileSort.NAME_DESC -> b.fileName.compareTo(a.fileName, ignoreCase = true)
                    FileSort.SIZE_ASC -> a.fileSize.compareTo(b.fileSize)
                    FileSort.SIZE_DESC -> b.fileSize.compareTo(a.fileSize)
                    FileSort.DATE_ASC -> a.date.compareTo(b.date)
                    FileSort.DATE_DESC -> b.date.compareTo(a.date)
                }
            },
        )

    fun hasThumbnailableKind(entity: FileCacheEntity): Boolean {
        val ext = entity.fileName.substringAfterLast('.', "").lowercase()
        return ext in THUMBNAILABLE_EXTS ||
            entity.mimeType?.startsWith("image/") == true ||
            entity.mimeType?.startsWith("video/") == true ||
            entity.mimeType.equals("application/pdf", ignoreCase = true)
    }
}

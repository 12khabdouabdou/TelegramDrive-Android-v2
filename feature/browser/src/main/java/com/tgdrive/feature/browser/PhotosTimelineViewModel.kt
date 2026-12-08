package com.tgdrive.feature.browser

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.PublicDownloadsExporter
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.datastore.AppPreferences
import com.tgdrive.core.db.dao.AlbumDao
import com.tgdrive.core.db.dao.FaceClusterDao
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.entity.AlbumEntity
import com.tgdrive.core.db.entity.AlbumItemEntity
import com.tgdrive.core.db.entity.FaceClusterEntity
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.TrashEntryEntity
import com.tgdrive.core.download.BackupProgressBridge
import com.tgdrive.core.download.BackupProgressSnapshot
import com.tgdrive.core.download.DownloadItem
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.DownloadStatus
import com.tgdrive.core.download.FileTransferOps
import com.tgdrive.core.download.LocalFileResolver
import com.tgdrive.core.download.MediaThumbnailCache
import com.tgdrive.core.download.OfflinePinStore
import com.tgdrive.core.download.ShareCopyHelper
import com.tgdrive.core.download.VideoDurationCache
import com.tgdrive.core.download.ai.MediaAiIndexer
import com.tgdrive.core.download.ai.MemoryEngine
import com.tgdrive.core.download.ai.SimilarPhotoDetector
import com.tgdrive.core.download.ai.SimilarPhotoGroup
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.telegram.TelegramFolder
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import kotlin.math.roundToInt

enum class PhotosViewMode {
    TIMELINE,
    ALBUMS,
    PEOPLE,
    PLACES,
}

enum class TimelineZoomLevel {
    DAY,
    MONTH,
    YEAR,
}

enum class MediaFilter {
    ALL,
    PHOTOS,
    VIDEOS,
    FAVORITES,
    OFFLINE,
}

enum class AlbumSortOrder {
    NEWEST,
    OLDEST,
    NAME_ASC,
}

data class MediaDateSection(
    val key: String,
    val label: String,
    val monthLabel: String,
    val monthKey: String,
    val items: List<FileCacheEntity>,
)

data class MemoryHighlight(
    val title: String,
    val subtitle: String,
    val items: List<FileCacheEntity>,
)

data class AlbumCollection(
    val id: String,
    val title: String,
    val isCustom: Boolean,
    val items: List<FileCacheEntity>,
    val coverItem: FileCacheEntity? = items.firstOrNull(),
)

data class PlaceCluster(
    val id: String,
    val title: String,
    val lat: Double,
    val lng: Double,
    val items: List<FileCacheEntity>,
)

@Immutable
data class PhotosTimelineUiState(
    val viewMode: PhotosViewMode = PhotosViewMode.TIMELINE,
    val zoomLevel: TimelineZoomLevel = TimelineZoomLevel.DAY,
    val sections: List<MediaDateSection> = emptyList(),
    val memories: List<MemoryHighlight> = emptyList(),
    val albums: List<AlbumCollection> = emptyList(),
    val customAlbums: List<AlbumCollection> = emptyList(),
    val openedAlbumId: String? = null,
    val peopleClusters: List<PeopleClusterUi> = emptyList(),
    val openedClusterId: String? = null,
    val places: List<PlaceCluster> = emptyList(),
    val openedPlaceId: String? = null,
    val geotaggedMedia: List<FileCacheEntity> = emptyList(),
    val allMedia: List<FileCacheEntity> = emptyList(),
    val localMedia: List<LocalDeviceMedia> = emptyList(),
    val showLocalDeviceMedia: Boolean = false,
    val filter: MediaFilter = MediaFilter.ALL,
    val columns: Int = 3,
    val selectedIds: Set<Pair<Long, Long>> = emptySet(),
    val totalCount: Int = 0,
    val cloudSyncing: Boolean = false,
    val isRefreshing: Boolean = false,
    val scanningExif: Boolean = false,
    val videoDurations: Map<Pair<Long, Long>, String> = emptyMap(),
    val similarScanRunning: Boolean = false,
    val similarGroups: List<SimilarPhotoGroup>? = null,
    val snackbarEvent: FolderSnackbarEvent? = null,
    val albumSort: AlbumSortOrder = AlbumSortOrder.NEWEST,
    val backupProgress: BackupProgressSnapshot = BackupProgressSnapshot(),
    val scanningFaces: Boolean = false,
) {
    val activeAlbum: AlbumCollection?
        get() = openedAlbumId?.let { id -> albums.firstOrNull { it.id == id } }

    val activePlace: PlaceCluster?
        get() = openedPlaceId?.let { id -> places.firstOrNull { it.id == id } }

    val activePerson: PeopleClusterUi?
        get() = openedClusterId?.let { id -> peopleClusters.firstOrNull { it.clusterId == id } }
}

@HiltViewModel
class PhotosTimelineViewModel @Inject constructor(
    private val fileCacheDao: FileCacheDao,
    private val albumDao: AlbumDao,
    private val faceClusterDao: FaceClusterDao,
    private val trashEntryDao: TrashEntryDao,
    private val downloadManager: DownloadManager,
    private val offlinePinStore: OfflinePinStore,
    private val cloudSyncManager: CloudSyncManager,
    private val mediaThumbnailCache: MediaThumbnailCache,
    private val mediaAiIndexer: MediaAiIndexer,
    private val similarPhotoDetector: SimilarPhotoDetector,
    private val videoDurationCache: VideoDurationCache,
    private val backupProgressBridge: BackupProgressBridge,
    private val fileTransferOps: FileTransferOps,
    private val telegramClient: TelegramClient,
    private val preferences: AppPreferences,
    private val dispatchers: DispatchersProvider,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    private val attemptedThumbKeys = Collections.synchronizedSet(HashSet<Pair<Long, Long>>())
    private val thumbChannel = Channel<FileCacheEntity>(
        capacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val thumbSemaphore = Semaphore(4)
    private val attemptedDurationKeys = HashSet<Pair<Long, Long>>()

    private val _viewMode = MutableStateFlow(PhotosViewMode.TIMELINE)
    private val _zoomLevel = MutableStateFlow(TimelineZoomLevel.DAY)
    private val _filter = MutableStateFlow(MediaFilter.ALL)
    private val _openedAlbumId = MutableStateFlow<String?>(null)
    private val _openedClusterId = MutableStateFlow<String?>(null)
    private val _openedPlaceId = MutableStateFlow<String?>(null)
    private val _localMedia = MutableStateFlow<List<LocalDeviceMedia>>(emptyList())
    private val _showLocalDeviceMedia = MutableStateFlow(false)
    private val _albumSort = MutableStateFlow(AlbumSortOrder.NEWEST)
    private val _selected = MutableStateFlow<Set<Pair<Long, Long>>>(emptySet())
    private val _isRefreshing = MutableStateFlow(false)
    private val _scanningExif = MutableStateFlow(false)
    private val _scanningFaces = MutableStateFlow(false)
    private val _videoDurations = MutableStateFlow<Map<Pair<Long, Long>, String>>(emptyMap())
    private val _similarScanRunning = MutableStateFlow(false)
    private val _similarGroups = MutableStateFlow<List<SimilarPhotoGroup>?>(null)
    private val _snackbarEvent = MutableStateFlow<FolderSnackbarEvent?>(null)

    private var latestItemsByKey: Map<Pair<Long, Long>, FileCacheEntity> = emptyMap()
    private var latestActiveMedia: List<FileCacheEntity> = emptyList()
    private var lastTrashedBatch: List<TrashEntryEntity> = emptyList()
    private var lastMergedFaceRows: List<FaceClusterEntity> = emptyList()

    init {
        viewModelScope.launch(dispatchers.io) {
            for (entity in thumbChannel) {
                launch {
                    thumbSemaphore.withPermit {
                        try {
                            mediaThumbnailCache.ensureThumbnail(entity)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {}
                    }
                }
            }
        }
    }

    fun requestThumbnail(entity: FileCacheEntity) {
        if (!mediaThumbnailCache.needsThumbnailUpgrade(entity.thumbnailPath)) return
        val key = entity.chatId to entity.messageId
        if (attemptedThumbKeys.add(key)) {
            if (!thumbChannel.trySend(entity).isSuccess) {
                attemptedThumbKeys.remove(key)
            }
        }
    }

    private data class ModeControls(
        val viewMode: PhotosViewMode,
        val filter: MediaFilter,
        val openedAlbumId: String?,
        val openedPlaceId: String?,
        val columns: Int,
    )

    private data class ActionControls(
        val selected: Set<Pair<Long, Long>>,
        val syncing: Boolean,
        val refreshing: Boolean,
        val scanningExif: Boolean,
        val durations: Map<Pair<Long, Long>, String>,
    )

    private data class OverlayControls(
        val similarRunning: Boolean,
        val similarGroups: List<SimilarPhotoGroup>?,
        val snackbar: FolderSnackbarEvent?,
        val backupProgress: BackupProgressSnapshot,
        val scanningFaces: Boolean,
    )

    private data class HeavyMediaState(
        val viewMode: PhotosViewMode,
        val zoomLevel: TimelineZoomLevel,
        val sections: List<MediaDateSection>,
        val memories: List<MemoryHighlight>,
        val albums: List<AlbumCollection>,
        val customAlbums: List<AlbumCollection>,
        val openedAlbumId: String?,
        val peopleClusters: List<PeopleClusterUi>,
        val openedClusterId: String?,
        val places: List<PlaceCluster>,
        val openedPlaceId: String?,
        val geotaggedMedia: List<FileCacheEntity>,
        val allMedia: List<FileCacheEntity>,
        val localMedia: List<LocalDeviceMedia>,
        val showLocalDeviceMedia: Boolean,
        val filter: MediaFilter,
        val columns: Int,
        val albumSort: AlbumSortOrder,
    )

    private data class NextGenControls(
        val zoomLevel: TimelineZoomLevel,
        val faceRows: List<FaceClusterEntity>,
        val openedClusterId: String?,
        val localMedia: List<LocalDeviceMedia>,
        val showLocalMedia: Boolean,
    )

    private val mediaAndAlbumsFlow = combine(
        fileCacheDao.observeActiveMediaItems(),
        albumDao.observeAll(),
        albumDao.observeAllItems(),
        preferences.data.map { it.lockedFolderIdsAsLong() }.distinctUntilChanged(),
    ) { activeMediaRaw, albums, albumItems, lockedFolders ->
        val activeMedia = if (lockedFolders.isEmpty()) {
            activeMediaRaw
        } else {
            activeMediaRaw.filterNot { it.chatId in lockedFolders }
        }
        var queued = 0
        for (item in activeMedia) {
            if (queued >= 24) break
            if (mediaThumbnailCache.needsThumbnailUpgrade(item.thumbnailPath) &&
                attemptedThumbKeys.add(item.chatId to item.messageId)
            ) {
                thumbChannel.trySend(item)
                queued++
            }
        }
        Triple(activeMedia, albums, albumItems)
    }

    private val modeControlsFlow = combine(
        _viewMode,
        _filter,
        _openedAlbumId,
        _openedPlaceId,
        preferences.data.map { it.photosColumns.coerceIn(2, 5) }.distinctUntilChanged(),
    ) { mode, filter, albumId, placeId, cols ->
        ModeControls(mode, filter, albumId, placeId, cols)
    }

    private val actionControlsFlow = combine(
        _selected,
        cloudSyncManager.syncing,
        _isRefreshing,
        _scanningExif,
        _videoDurations,
    ) { selected, syncing, refreshing, scanningExif, durations ->
        ActionControls(selected, syncing, refreshing, scanningExif, durations)
    }

    private val overlayControlsFlow = combine(
        _similarScanRunning,
        _similarGroups,
        _snackbarEvent,
        backupProgressBridge.snapshot,
        _scanningFaces,
    ) { running, groups, snackbar, backupSnap, scanningFaces ->
        OverlayControls(running, groups, snackbar, backupSnap, scanningFaces)
    }

    private val nextGenControlsFlow = combine(
        _zoomLevel,
        faceClusterDao.observeAll(),
        _openedClusterId,
        _localMedia,
        _showLocalDeviceMedia,
    ) { zoomLevel, faceRows, openedClusterId, localMedia, showLocalMedia ->
        NextGenControls(zoomLevel, faceRows, openedClusterId, localMedia, showLocalMedia)
    }

    val allowExternalMapTiles: StateFlow<Boolean> = preferences.data
        .map { it.allowExternalMapTiles }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setAllowExternalMapTiles(enabled: Boolean) {
        viewModelScope.launch(dispatchers.io) {
            preferences.update { it.copy(allowExternalMapTiles = enabled) }
        }
    }

    private val heavyMediaFlow = combine(
        mediaAndAlbumsFlow,
        modeControlsFlow,
        nextGenControlsFlow,
        _albumSort,
    ) { (activeMedia, dbAlbums, dbAlbumItems), modeCtrl, ngCtrl, albumSort ->
        val itemsByKey = activeMedia.associateBy { it.chatId to it.messageId }
        latestItemsByKey = itemsByKey
        latestActiveMedia = activeMedia

        val todayLabel = appContext.getString(R.string.photos_today)
        val yesterdayLabel = appContext.getString(R.string.photos_yesterday)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val yesterday = today.minusDays(1)
        val (dateFmt, monthFmt) = dateAndMonthFormatters(Locale.getDefault())

        val filtered = when (modeCtrl.filter) {
            MediaFilter.ALL -> activeMedia
            MediaFilter.PHOTOS -> activeMedia.filter { classifyFile(it.mimeType, it.fileName) == FileBucket.IMAGES }
            MediaFilter.VIDEOS -> activeMedia.filter { classifyFile(it.mimeType, it.fileName) == FileBucket.VIDEOS }
            MediaFilter.FAVORITES -> activeMedia.filter { it.isStarred }
            MediaFilter.OFFLINE -> activeMedia.filter { it.isPinnedOffline }
        }

        val sections = when (ngCtrl.zoomLevel) {
            TimelineZoomLevel.DAY -> {
                val byDate = LinkedHashMap<LocalDate, MutableList<FileCacheEntity>>()
                for (item in filtered) {
                    byDate.getOrPut(toLocalDate(item.date, zone)) { mutableListOf() }.add(item)
                }
                byDate.entries
                    .sortedByDescending { it.key }
                    .map { (date, list) ->
                        val label = when (date) {
                            today -> todayLabel
                            yesterday -> yesterdayLabel
                            else -> dateFmt.format(date)
                        }
                        MediaDateSection(
                            key = date.toString(),
                            label = label,
                            monthLabel = monthFmt.format(date),
                            monthKey = YearMonth.from(date).toString(),
                            items = list,
                        )
                    }
            }
            TimelineZoomLevel.MONTH -> {
                val byMonth = LinkedHashMap<YearMonth, MutableList<FileCacheEntity>>()
                for (item in filtered) {
                    val ym = YearMonth.from(toLocalDate(item.date, zone))
                    byMonth.getOrPut(ym) { mutableListOf() }.add(item)
                }
                byMonth.entries
                    .sortedByDescending { it.key }
                    .map { (ym, list) ->
                        val label = monthFmt.format(ym.atDay(1))
                        MediaDateSection(
                            key = "m_$ym",
                            label = label,
                            monthLabel = label,
                            monthKey = ym.toString(),
                            items = list,
                        )
                    }
            }
            TimelineZoomLevel.YEAR -> {
                val byYear = LinkedHashMap<Int, MutableList<FileCacheEntity>>()
                for (item in filtered) {
                    val year = toLocalDate(item.date, zone).year
                    byYear.getOrPut(year) { mutableListOf() }.add(item)
                }
                byYear.entries
                    .sortedByDescending { it.key }
                    .map { (year, list) ->
                        MediaDateSection(
                            key = "y_$year",
                            label = year.toString(),
                            monthLabel = year.toString(),
                            monthKey = year.toString(),
                            items = list,
                        )
                    }
            }
        }

        val peopleClusters = buildPeopleClusters(ngCtrl.faceRows, itemsByKey)
        val memories = buildMemories(activeMedia, today, zone, monthFmt)
        val smartAlbums = buildSmartCollections(activeMedia)
        val itemsByAlbumId = dbAlbumItems.groupBy { it.albumId }
        val customAlbums = dbAlbums.map { alb ->
            val rawMedia = itemsByAlbumId[alb.id].orEmpty()
                .mapNotNull { itemsByKey[it.chatId to it.messageId] }
            val albMedia = when (albumSort) {
                AlbumSortOrder.NEWEST -> rawMedia.sortedByDescending { it.date }
                AlbumSortOrder.OLDEST -> rawMedia.sortedBy { it.date }
                AlbumSortOrder.NAME_ASC -> rawMedia.sortedBy { it.fileName.lowercase() }
            }
            val explicitCover = if (alb.coverChatId != null && alb.coverMessageId != null) {
                itemsByKey[alb.coverChatId!! to alb.coverMessageId!!]
            } else {
                null
            }
            AlbumCollection(
                id = alb.id,
                title = alb.name,
                isCustom = true,
                items = albMedia,
                coverItem = explicitCover ?: albMedia.firstOrNull(),
            )
        }
        val allAlbums = customAlbums + smartAlbums.filter { it.items.isNotEmpty() }
        val places = buildPlaceClusters(activeMedia)
        val geotaggedMedia = activeMedia.filter { it.exifLat != null && it.exifLng != null }

        HeavyMediaState(
            viewMode = modeCtrl.viewMode,
            zoomLevel = ngCtrl.zoomLevel,
            sections = sections,
            memories = memories,
            albums = allAlbums,
            customAlbums = customAlbums,
            openedAlbumId = modeCtrl.openedAlbumId,
            peopleClusters = peopleClusters,
            openedClusterId = ngCtrl.openedClusterId,
            places = places,
            openedPlaceId = modeCtrl.openedPlaceId,
            geotaggedMedia = geotaggedMedia,
            allMedia = activeMedia,
            localMedia = ngCtrl.localMedia,
            showLocalDeviceMedia = ngCtrl.showLocalMedia,
            filter = modeCtrl.filter,
            columns = modeCtrl.columns,
            albumSort = albumSort,
        )
    }.flowOn(dispatchers.default)

    val state: StateFlow<PhotosTimelineUiState> = combine(
        heavyMediaFlow,
        actionControlsFlow,
        overlayControlsFlow,
    ) { heavy, actCtrl, ovCtrl ->
        PhotosTimelineUiState(
            viewMode = heavy.viewMode,
            zoomLevel = heavy.zoomLevel,
            sections = heavy.sections,
            memories = heavy.memories,
            albums = heavy.albums,
            customAlbums = heavy.customAlbums,
            openedAlbumId = heavy.openedAlbumId,
            peopleClusters = heavy.peopleClusters,
            openedClusterId = heavy.openedClusterId,
            places = heavy.places,
            openedPlaceId = heavy.openedPlaceId,
            geotaggedMedia = heavy.geotaggedMedia,
            allMedia = heavy.allMedia,
            localMedia = heavy.localMedia,
            showLocalDeviceMedia = heavy.showLocalDeviceMedia,
            filter = heavy.filter,
            columns = heavy.columns,
            selectedIds = actCtrl.selected,
            totalCount = heavy.allMedia.size,
            cloudSyncing = actCtrl.syncing,
            isRefreshing = actCtrl.refreshing,
            scanningExif = actCtrl.scanningExif,
            videoDurations = actCtrl.durations,
            similarScanRunning = ovCtrl.similarRunning,
            similarGroups = ovCtrl.similarGroups,
            snackbarEvent = ovCtrl.snackbar,
            albumSort = heavy.albumSort,
            backupProgress = ovCtrl.backupProgress,
            scanningFaces = ovCtrl.scanningFaces,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PhotosTimelineUiState())

    private fun buildSmartCollections(allMedia: List<FileCacheEntity>): List<AlbumCollection> {
        val screenshots = ArrayList<FileCacheEntity>()
        val gifs = ArrayList<FileCacheEntity>()
        val largeVideos = ArrayList<FileCacheEntity>()
        val withNotes = ArrayList<FileCacheEntity>()
        val favorites = ArrayList<FileCacheEntity>()
        val offline = ArrayList<FileCacheEntity>()
        val geotagged = ArrayList<FileCacheEntity>()
        for (item in allMedia) {
            val lower = item.fileName.lowercase()
            if (lower.contains("screenshot") || lower.contains("screen_") || lower.startsWith("scr_")) {
                screenshots.add(item)
            }
            if (item.mimeType.equals("image/gif", ignoreCase = true) || lower.endsWith(".gif")) {
                gifs.add(item)
            }
            if (classifyFile(item.mimeType, item.fileName) == FileBucket.VIDEOS &&
                item.fileSize >= 50L * 1024L * 1024L
            ) {
                largeVideos.add(item)
            }
            if (!item.userNote.isNullOrBlank()) withNotes.add(item)
            if (item.isStarred) favorites.add(item)
            if (item.isPinnedOffline) offline.add(item)
            if (item.exifLat != null && item.exifLng != null) geotagged.add(item)
        }

        return listOf(
            AlbumCollection("smart_favorites", appContext.getString(R.string.photos_filter_favorites), false, favorites),
            AlbumCollection("smart_screenshots", appContext.getString(R.string.photos_album_screenshots), false, screenshots),
            AlbumCollection(
                "smart_large_videos",
                appContext.getString(R.string.photos_album_large_videos),
                false,
                largeVideos,
            ),
            AlbumCollection("smart_gifs", appContext.getString(R.string.photos_album_gifs), false, gifs),
            AlbumCollection("smart_notes", appContext.getString(R.string.photos_album_with_notes), false, withNotes),
            AlbumCollection("smart_offline", appContext.getString(R.string.photos_filter_offline), false, offline),
            AlbumCollection("smart_geotagged", appContext.getString(R.string.photos_album_geotagged), false, geotagged),
        )
    }

    private fun buildPlaceClusters(allMedia: List<FileCacheEntity>): List<PlaceCluster> {
        val geoItems = allMedia.filter { it.exifLat != null && it.exifLng != null }
        if (geoItems.isEmpty()) return emptyList()
        val grouped = geoItems.groupBy { item ->
            val latBucket = ((item.exifLat ?: 0.0) * 10.0).roundToInt()
            val lngBucket = ((item.exifLng ?: 0.0) * 10.0).roundToInt()
            "${latBucket}_$lngBucket"
        }
        return grouped.entries.map { (bucketKey, list) ->
            val sorted = list.sortedByDescending { it.date }
            val avgLat = sorted.mapNotNull { it.exifLat }.average()
            val avgLng = sorted.mapNotNull { it.exifLng }.average()
            val placeName = resolveBucketPlaceName(sorted)
            val latStr = String.format(Locale.US, "%.2f", avgLat)
            val lngStr = String.format(Locale.US, "%.2f", avgLng)
            PlaceCluster(
                id = "place_$bucketKey",
                title = placeName ?: "$latStr, $lngStr",
                lat = avgLat,
                lng = avgLng,
                items = sorted,
            )
        }.sortedByDescending { it.items.size }
    }

    internal fun resolveBucketPlaceName(items: List<FileCacheEntity>): String? {
        val locCounts = LinkedHashMap<String, Int>()
        for (item in items) {
            val rawTags = item.aiTags ?: continue
            val firstLoc = rawTags.split(',')
                .asSequence()
                .map { it.trim() }
                .filter { it.startsWith("loc:", ignoreCase = true) }
                .map { it.substringAfter(':').trim() }
                .firstOrNull { it.isNotEmpty() }
                ?: continue
            locCounts[firstLoc] = (locCounts[firstLoc] ?: 0) + 1
        }
        val topLoc = locCounts.maxByOrNull { it.value }?.key ?: return null
        return topLoc.split(' ')
            .filter { it.isNotEmpty() }
            .joinToString(" ") { word ->
                word.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.getDefault()) else ch.toString()
                }
            }
            .ifBlank { null }
    }

    private fun buildMemories(
        allMedia: List<FileCacheEntity>,
        today: LocalDate,
        zone: ZoneId,
        monthFmt: DateTimeFormatter,
    ): List<MemoryHighlight> {
        if (allMedia.isEmpty()) return emptyList()

        val onThisDay = allMedia
            .map { it to toLocalDate(it.date, zone) }
            .filter { (_, date) ->
                date.month == today.month && date.dayOfMonth == today.dayOfMonth && date.year < today.year
            }
            .groupBy { (_, date) -> today.year - date.year }
            .entries
            .sortedBy { it.key }
            .map { (yearsAgo, pairs) ->
                val title = if (yearsAgo == 1) "1 year ago" else "$yearsAgo years ago"
                val subtitle = "${pairs.size} memories"
                MemoryHighlight(title = title, subtitle = subtitle, items = pairs.map { it.first })
            }
        val trips = MemoryEngine.buildTripMemories(allMedia, zone)
            .map { MemoryHighlight(title = it.title, subtitle = it.subtitle, items = it.items) }
        val themes = MemoryEngine.buildThemeMemories(allMedia)
            .map { MemoryHighlight(title = it.title, subtitle = it.subtitle, items = it.items) }
        val smartCombined = (onThisDay + trips + themes).take(8)
        if (smartCombined.isNotEmpty()) return smartCombined

        return allMedia
            .map { it to toLocalDate(it.date, zone) }
            .groupBy { (_, date) -> YearMonth.from(date) }
            .entries
            .filter { it.value.size >= 3 }
            .sortedByDescending { it.key }
            .take(5)
            .map { (_, pairs) ->
                val firstDate = pairs.first().second
                MemoryHighlight(
                    title = monthFmt.format(firstDate),
                    subtitle = "${pairs.size} items",
                    items = pairs.map { it.first },
                )
            }
    }

    private fun buildPeopleClusters(
        rows: List<FaceClusterEntity>,
        itemsByKey: Map<Pair<Long, Long>, FileCacheEntity>,
    ): List<PeopleClusterUi> {
        if (rows.isEmpty()) return emptyList()
        var personIdx = 1
        return rows.groupBy { it.clusterId }
            .entries
            .mapNotNull { (cid, group) ->
                val media = group.mapNotNull { itemsByKey[it.chatId to it.messageId] }
                    .distinctBy { it.chatId to it.messageId }
                    .sortedByDescending { it.date }
                if (media.isEmpty()) return@mapNotNull null
                val isPet = group.any { it.isPet }
                val rawName = group.firstOrNull { it.clusterName.isNotBlank() }?.clusterName.orEmpty()
                val label = rawName.ifBlank {
                    if (isPet) "Pet #${personIdx++}" else "Person #${personIdx++}"
                }
                PeopleClusterUi(
                    clusterId = cid,
                    displayName = label,
                    isPet = isPet,
                    photoCount = media.size,
                    mediaItems = media,
                    coverItem = media.firstOrNull(),
                )
            }
            .sortedByDescending { it.photoCount }
    }

    private fun toLocalDate(rawEpoch: Long, zone: ZoneId): LocalDate {
        val millis = when {
            rawEpoch <= 0L -> 0L
            rawEpoch < 10_000_000_000L -> rawEpoch * 1000L
            else -> rawEpoch
        }
        return Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    }

    fun setViewMode(mode: PhotosViewMode) {
        _viewMode.value = mode
        _openedAlbumId.value = null
        _openedClusterId.value = null
        _openedPlaceId.value = null
        clearSelection()
    }

    fun setZoomLevel(level: TimelineZoomLevel, applySuggestedColumns: Boolean = true) {
        _zoomLevel.value = level
        if (applySuggestedColumns) {
            val suggestedCols = when (level) {
                TimelineZoomLevel.DAY -> 3
                TimelineZoomLevel.MONTH -> 4
                TimelineZoomLevel.YEAR -> 5
            }
            setColumns(suggestedCols)
        }
    }

    fun openPersonCluster(clusterId: String?) {
        _openedClusterId.value = clusterId
        clearSelection()
    }

    fun renamePersonCluster(clusterId: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            runCatching { faceClusterDao.renameCluster(clusterId, clean) }
        }
    }

    fun mergePersonClusters(sourceId: String, targetId: String, targetName: String) {
        if (sourceId == targetId) return
        viewModelScope.launch(dispatchers.io) {
            runCatching {
                val previousRows = faceClusterDao.getByCluster(sourceId)
                faceClusterDao.mergeClusters(sourceId, targetId, targetName)
                lastMergedFaceRows = previousRows
                _snackbarEvent.value = FolderSnackbarEvent(
                    id = System.nanoTime(),
                    message = appContext.getString(R.string.people_merged_snackbar, targetName),
                    canUndoMerge = previousRows.isNotEmpty(),
                )
            }
        }
    }

    fun undoLastFaceMerge() {
        val rows = lastMergedFaceRows
        if (rows.isEmpty()) return
        lastMergedFaceRows = emptyList()
        viewModelScope.launch(dispatchers.io) {
            runCatching { faceClusterDao.insertAll(rows) }
        }
    }

    fun scanFacesNow() {
        if (_scanningFaces.value) return
        viewModelScope.launch(dispatchers.io) {
            _scanningFaces.value = true
            try {
                val sysId = runCatching { telegramClient.getOrCreateSystemChannel() }.getOrNull()
                val excluded = sysId?.let { setOf(it) } ?: emptySet()
                val count = runCatching { mediaAiIndexer.indexUnindexedBatch(excluded, maxCount = 40) }.getOrDefault(0)
                val msg = if (count > 0) {
                    appContext.getString(R.string.people_scan_indexed, count)
                } else {
                    appContext.getString(R.string.people_scan_up_to_date)
                }
                showMessage(msg)
            } finally {
                _scanningFaces.value = false
            }
        }
    }

    fun setShowDeviceMedia(enabled: Boolean) {
        _showLocalDeviceMedia.value = enabled
        if (enabled) refreshLocalMedia()
    }

    fun toggleShowDeviceMedia() {
        setShowDeviceMedia(!_showLocalDeviceMedia.value)
    }

    fun refreshLocalMedia() {
        viewModelScope.launch(dispatchers.io) {
            val scanned = LocalMediaScanner.scanDeviceMedia(appContext, latestActiveMedia, dispatchers.io)
            _localMedia.value = scanned
        }
    }

    fun trashCustomList(items: List<FileCacheEntity>) {
        if (items.isNotEmpty()) trashEntities(items)
    }

    fun openAlbum(albumId: String?) {
        _openedAlbumId.value = albumId
        clearSelection()
    }

    fun openPlace(placeId: String?) {
        _openedPlaceId.value = placeId
        clearSelection()
    }

    fun setFilter(filter: MediaFilter) {
        _filter.value = filter
    }

    fun setColumns(columns: Int) {
        val clamped = columns.coerceIn(2, 5)
        viewModelScope.launch(dispatchers.io) {
            preferences.update { it.copy(photosColumns = clamped) }
        }
    }

    fun cycleColumns() {
        val current = state.value.columns
        val next = when (current) {
            2 -> 3
            3 -> 4
            4 -> 5
            else -> 2
        }
        setColumns(next)
    }

    fun refresh() {
        if (_isRefreshing.value) return
        viewModelScope.launch(dispatchers.io) {
            _isRefreshing.value = true
            try {
                runCatching { cloudSyncManager.syncNow() }
                val sysId = runCatching { telegramClient.getOrCreateSystemChannel() }.getOrNull()
                val excluded = sysId?.let { setOf(it) } ?: emptySet()
                runCatching { mediaAiIndexer.scanLocalExifLocations(excluded) }
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    fun scanLocalExifLocations() {
        if (_scanningExif.value) return
        viewModelScope.launch(dispatchers.io) {
            _scanningExif.value = true
            try {
                val sysId = runCatching { telegramClient.getOrCreateSystemChannel() }.getOrNull()
                val excluded = sysId?.let { setOf(it) } ?: emptySet()
                val found = runCatching { mediaAiIndexer.scanLocalExifLocations(excluded) }.getOrDefault(0)
                showMessage(
                    if (found > 0) {
                        appContext.getString(R.string.photos_places_found, found)
                    } else {
                        appContext.getString(R.string.photos_places_none_new)
                    },
                )
            } finally {
                _scanningExif.value = false
            }
        }
    }

    fun ensureVideoDuration(entity: FileCacheEntity) {
        val key = entity.chatId to entity.messageId
        if (key in _videoDurations.value || !attemptedDurationKeys.add(key)) return
        viewModelScope.launch(dispatchers.io) {
            val ms = videoDurationCache.resolveDurationMs(entity) ?: return@launch
            val formatted = VideoDurationCache.formatDuration(ms)
            _videoDurations.update { cur -> cur + (key to formatted) }
        }
    }

    fun toggleSelect(chatId: Long, messageId: Long) {
        val key = chatId to messageId
        _selected.update { if (key in it) it - key else it + key }
    }

    fun selectItem(chatId: Long, messageId: Long) {
        val key = chatId to messageId
        _selected.update { if (key in it) it else it + key }
    }

    fun selectSection(section: MediaDateSection) {
        val keys = section.items.map { it.chatId to it.messageId }
        _selected.update { cur ->
            val allSelected = keys.isNotEmpty() && keys.all { it in cur }
            if (allSelected) cur - keys.toSet() else cur + keys
        }
    }

    fun clearSelection() {
        _selected.value = emptySet()
    }

    fun clearSnackbar() {
        _snackbarEvent.value = null
    }

    private fun showMessage(msg: String) {
        _snackbarEvent.value = FolderSnackbarEvent(id = System.nanoTime(), message = msg)
    }

    fun starSelected() {
        val keys = _selected.value.toList()
        if (keys.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            try {
                val items = keys.mapNotNull { latestItemsByKey[it] ?: fileCacheDao.getById(it.first, it.second) }
                if (items.isEmpty()) return@launch
                val targetStar = !items.all { it.isStarred }
                for (item in items) {
                    fileCacheDao.setStarred(item.chatId, item.messageId, targetStar)
                    cloudSyncManager.noteStarChanged(item.chatId, item.messageId, targetStar)
                }
                _selected.value = emptySet()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("PhotosTimelineViewModel: starSelected failed", t)
            }
        }
    }

    fun pinSelectedOffline() {
        val keys = _selected.value.toList()
        if (keys.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            try {
                val items = keys.mapNotNull { latestItemsByKey[it] ?: fileCacheDao.getById(it.first, it.second) }
                for (item in items) {
                    val dlLocal = downloadManager.findItem(item.chatId, item.messageId)
                        ?.takeIf { it.status == DownloadStatus.DONE }
                        ?.localPath
                        ?.takeIf { File(it).exists() }
                    if (dlLocal != null) {
                        offlinePinStore.pinFile(item.chatId, item.messageId, dlLocal, item.fileName)
                    } else if (item.remoteId.isNotEmpty()) {
                        downloadManager.enqueue(
                            DownloadItem(
                                id = item.messageId,
                                chatId = item.chatId,
                                remoteId = item.remoteId,
                                fileName = item.fileName,
                                totalBytes = item.fileSize,
                                pinOfflineWhenDone = true,
                            ),
                        )
                        fileCacheDao.setPinnedOffline(item.chatId, item.messageId, true)
                    }
                }
                _selected.value = emptySet()
                showMessage(appContext.getString(R.string.details_pin_offline))
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("PhotosTimelineViewModel: pinSelectedOffline failed", t)
            }
        }
    }

    fun createAlbum(name: String, addSelection: Boolean = false) {
        val cleaned = name.trim()
        if (cleaned.isEmpty()) return
        val keys = if (addSelection) _selected.value.toList() else emptyList()
        viewModelScope.launch(dispatchers.io) {
            try {
                val now = System.currentTimeMillis()
                val firstItem = keys.firstOrNull()
                val album = AlbumEntity(
                    id = "alb_${UUID.randomUUID().toString().take(8)}",
                    name = cleaned,
                    coverChatId = firstItem?.first,
                    coverMessageId = firstItem?.second,
                    createdAt = now,
                    updatedAt = now,
                )
                albumDao.upsert(album)
                cloudSyncManager.noteAlbumUpserted(album)
                if (keys.isNotEmpty()) {
                    val albumItems = keys.map { (chatId, msgId) ->
                        AlbumItemEntity(albumId = album.id, chatId = chatId, messageId = msgId, addedAt = now)
                    }
                    albumDao.addItems(albumItems)
                    albumItems.forEach {
                        cloudSyncManager.noteAlbumItemChanged(album.id, it.chatId, it.messageId, added = true)
                    }
                    _selected.value = emptySet()
                }
                showMessage(appContext.getString(R.string.photos_album_created, cleaned))
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("PhotosTimelineViewModel: createAlbum failed", t)
            }
        }
    }

    fun deleteCustomAlbum(albumId: String) {
        viewModelScope.launch(dispatchers.io) {
            runCatching {
                albumDao.deleteById(albumId)
                cloudSyncManager.noteAlbumDeleted(albumId)
                if (_openedAlbumId.value == albumId) {
                    _openedAlbumId.value = null
                }
            }
        }
    }

    fun renameCustomAlbum(albumId: String, newName: String) {
        val cleaned = newName.trim()
        if (cleaned.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            runCatching {
                val existing = albumDao.getById(albumId) ?: return@launch
                val updated = existing.copy(name = cleaned, updatedAt = System.currentTimeMillis())
                albumDao.upsert(updated)
                cloudSyncManager.noteAlbumUpserted(updated)
            }
        }
    }

    fun setAlbumCover(albumId: String, coverChatId: Long, coverMessageId: Long) {
        viewModelScope.launch(dispatchers.io) {
            runCatching {
                val existing = albumDao.getById(albumId) ?: return@launch
                val updated = existing.copy(
                    coverChatId = coverChatId,
                    coverMessageId = coverMessageId,
                    updatedAt = System.currentTimeMillis(),
                )
                albumDao.upsert(updated)
                cloudSyncManager.noteAlbumUpserted(updated)
            }
        }
    }

    fun setAlbumSort(sort: AlbumSortOrder) {
        _albumSort.value = sort
    }

    fun moveSelectedToVault() {
        val keys = _selected.value.toList()
        if (keys.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            var hiddenCount = 0
            for ((chatId, msgId) in keys) {
                runCatching {
                    fileCacheDao.setLocked(chatId, msgId, true)
                    cloudSyncManager.noteLockChanged(chatId, msgId, true)
                    hiddenCount++
                }
            }
            _selected.value = emptySet()
            if (hiddenCount > 0) {
                showMessage(appContext.getString(R.string.photos_moved_to_vault, hiddenCount))
            }
        }
    }

    fun addSelectedToAlbum(albumId: String) {
        val keys = _selected.value.toList()
        if (keys.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            try {
                val now = System.currentTimeMillis()
                val entities = keys.map { (chatId, msgId) ->
                    AlbumItemEntity(albumId = albumId, chatId = chatId, messageId = msgId, addedAt = now)
                }
                albumDao.addItems(entities)
                val existing = albumDao.getById(albumId)
                if (existing != null) {
                    val updated = existing.copy(
                        coverChatId = existing.coverChatId ?: keys.first().first,
                        coverMessageId = existing.coverMessageId ?: keys.first().second,
                        updatedAt = now,
                    )
                    albumDao.upsert(updated)
                    cloudSyncManager.noteAlbumUpserted(updated)
                }
                entities.forEach {
                    cloudSyncManager.noteAlbumItemChanged(albumId, it.chatId, it.messageId, added = true)
                }
                _selected.value = emptySet()
                showMessage(appContext.getString(R.string.photos_added_to_album, keys.size))
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("PhotosTimelineViewModel: addSelectedToAlbum failed", t)
            }
        }
    }

    fun removeSelectedFromAlbum(albumId: String) {
        val keys = _selected.value.toList()
        if (keys.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            for ((chatId, msgId) in keys) {
                albumDao.removeItem(albumId, chatId, msgId)
                cloudSyncManager.noteAlbumItemChanged(albumId, chatId, msgId, added = false)
            }
            _selected.value = emptySet()
            showMessage(appContext.getString(R.string.photos_removed_from_album, keys.size))
        }
    }

    fun saveMemoryAsAlbum(memory: MemoryHighlight) {
        if (memory.items.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            try {
                val now = System.currentTimeMillis()
                val lead = memory.items.first()
                val album = AlbumEntity(
                    id = "alb_${UUID.randomUUID().toString().take(8)}",
                    name = memory.title,
                    coverChatId = lead.chatId,
                    coverMessageId = lead.messageId,
                    createdAt = now,
                    updatedAt = now,
                )
                albumDao.upsert(album)
                cloudSyncManager.noteAlbumUpserted(album)
                val entries = memory.items.map { item ->
                    AlbumItemEntity(albumId = album.id, chatId = item.chatId, messageId = item.messageId, addedAt = now)
                }
                albumDao.addItems(entries)
                entries.forEach {
                    cloudSyncManager.noteAlbumItemChanged(album.id, it.chatId, it.messageId, added = true)
                }
                showMessage(appContext.getString(R.string.photos_album_created, memory.title))
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("PhotosTimelineViewModel: saveMemoryAsAlbum failed", t)
            }
        }
    }

    fun saveSelectedToDownloads() {
        val keys = _selected.value.toList()
        if (keys.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            var savedCount = 0
            val items = keys.mapNotNull { latestItemsByKey[it] ?: fileCacheDao.getById(it.first, it.second) }
            val missingCount = items.count { resolveLocalFilePath(it) == null && it.remoteId.isNotBlank() }
            if (missingCount > 0) {
                showMessage(appContext.getString(R.string.photos_downloading_count, missingCount))
            }
            for (item in items) {
                val localPath = LocalFileResolver.resolveOrDownload(offlinePinStore, downloadManager, item) ?: continue
                if (copyFileToDownloads(File(localPath), item.fileName, item.mimeType)) {
                    savedCount++
                }
            }
            _selected.value = emptySet()
            if (savedCount > 0) {
                showMessage(appContext.getString(R.string.photos_saved_downloads, savedCount))
            } else {
                showMessage(appContext.getString(R.string.browser_share_failed))
            }
        }
    }

    fun shareSelected(uiContext: Context) {
        val keys = _selected.value.toList()
        if (keys.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            val items = keys.mapNotNull { latestItemsByKey[it] ?: fileCacheDao.getById(it.first, it.second) }
            val missingCount = items.count { resolveLocalFilePath(it) == null && it.remoteId.isNotBlank() }
            if (missingCount > 0) {
                showMessage(appContext.getString(R.string.photos_downloading_count, missingCount))
            }
            val localPairs = items.mapNotNull { item ->
                val resolved = LocalFileResolver.resolveOrDownload(offlinePinStore, downloadManager, item)
                resolved?.let { File(it) to item.mimeType }
            }
            if (localPairs.isEmpty()) {
                showMessage(appContext.getString(R.string.browser_share_failed))
                return@launch
            }
            _selected.value = emptySet()
            withContext(dispatchers.main) {
                ShareCopyHelper.shareFiles(
                    uiContext = uiContext,
                    files = localPairs,
                    chooserTitle = uiContext.getString(R.string.photos_action_share),
                )
            }
        }
    }

    suspend fun resolveStoryLocalPath(item: FileCacheEntity): String? = withContext(dispatchers.io) {
        LocalFileResolver.resolveOrDownload(offlinePinStore, downloadManager, item)
    }

    suspend fun listFoldersForMove(): List<TelegramFolder> = withContext(dispatchers.io) {
        try {
            telegramClient.listFolders()
        } catch (t: Throwable) {
            Log.w("PhotosTimelineViewModel: listFoldersForMove failed", t)
            emptyList()
        }
    }

    suspend fun loadSubfoldersForChat(chatId: Long): List<String> = withContext(dispatchers.io) {
        runCatching { cloudSyncManager.getVirtualPathsInChat(chatId) }.getOrDefault(emptyList())
    }

    fun createSubfolderInChat(chatId: Long, fullVirtualPath: String) {
        cloudSyncManager.noteCustomVirtualFolderChanged(chatId, fullVirtualPath, deleted = false)
    }

    fun moveSelectedToFolder(targetChatId: Long, targetVirtualPath: String = "") {
        val keys = _selected.value.toList()
        if (keys.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            var moved = 0
            try {
                for (key in keys) {
                    val entity = latestItemsByKey[key] ?: continue
                    val res = fileTransferOps.moveFile(entity, targetChatId, targetVirtualPath)
                    if (res is FileTransferOps.TransferResult.Success) {
                        moved++
                    }
                }
                _selected.value = emptySet()
                showMessage(
                    if (moved > 0) {
                        appContext.getString(R.string.photos_moved_folder, moved)
                    } else {
                        appContext.getString(R.string.photos_moved_folder_failed)
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("PhotosTimelineViewModel: moveSelectedToFolder failed", t)
            }
        }
    }

    fun scanSimilarShots() {
        if (_similarScanRunning.value) return
        viewModelScope.launch(dispatchers.io) {
            _similarScanRunning.value = true
            try {
                val groups = similarPhotoDetector.findSimilarGroups(latestActiveMedia)
                _similarGroups.value = groups
            } finally {
                _similarScanRunning.value = false
            }
        }
    }

    fun dismissSimilarShots() {
        _similarGroups.value = null
    }

    fun trashSimilarDuplicates() {
        val groups = _similarGroups.value.orEmpty()
        val duplicates = groups.flatMap { it.items.drop(1) }
        _similarGroups.value = null
        if (duplicates.isEmpty()) return
        trashEntities(duplicates)
    }

    fun trashSimilarKeeping(keepKeys: Set<Pair<Long, Long>>) {
        val groups = _similarGroups.value.orEmpty()
        val duplicates = groups.flatMap { g ->
            g.items.filterNot { (it.chatId to it.messageId) in keepKeys }
        }
        _similarGroups.value = null
        if (duplicates.isEmpty()) return
        trashEntities(duplicates)
    }

    fun trashSelected() {
        val keys = _selected.value.toList()
        if (keys.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            val items = keys.mapNotNull { latestItemsByKey[it] ?: fileCacheDao.getById(it.first, it.second) }
            if (items.isNotEmpty()) {
                trashEntitiesInternal(items)
            }
        }
    }

    private fun trashEntities(items: List<FileCacheEntity>) {
        viewModelScope.launch(dispatchers.io) {
            trashEntitiesInternal(items)
        }
    }

    private suspend fun trashEntitiesInternal(items: List<FileCacheEntity>) {
        try {
            val now = System.currentTimeMillis()
            val trashed = items.map { item ->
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
                    deletedAt = now,
                )
            }
            trashEntryDao.upsertAll(trashed)
            for (item in items) {
                fileCacheDao.deleteById(item.chatId, item.messageId)
            }
            items.groupBy { it.chatId }.forEach { (cid, list) ->
                runCatching { cloudSyncManager.onFilesDeleted(cid, list.map { it.messageId }, permanent = false) }
            }
            _selected.value = emptySet()
            lastTrashedBatch = trashed
            cloudSyncManager.schedulePushMetadata()
            _snackbarEvent.value = FolderSnackbarEvent(
                id = System.nanoTime(),
                message = appContext.getString(R.string.trash_moved_snackbar, trashed.size),
                canUndoTrash = true,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w("PhotosTimelineViewModel: trashEntities failed", t)
        }
    }

    fun undoLastTrash() {
        val batch = lastTrashedBatch
        if (batch.isEmpty()) return
        lastTrashedBatch = emptyList()
        viewModelScope.launch(dispatchers.io) {
            try {
                fileCacheDao.upsertAll(
                    batch.map { entry ->
                        FileCacheEntity(
                            messageId = entry.messageId,
                            chatId = entry.chatId,
                            fileName = entry.fileName,
                            fileSize = entry.fileSize,
                            mimeType = entry.mimeType,
                            thumbnailPath = entry.thumbnailPath,
                            remoteId = entry.remoteId,
                            date = entry.originalDate,
                            isStarred = entry.isStarred,
                        )
                    },
                )
                for (entry in batch) {
                    trashEntryDao.deleteById(entry.chatId, entry.messageId)
                    cloudSyncManager.noteTrashRemoved(entry.chatId, entry.messageId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("PhotosTimelineViewModel: undoLastTrash failed", t)
            }
        }
    }

    fun openMedia(
        item: FileCacheEntity,
        onOpenImage: (Long, Long) -> Unit,
        onOpenVideo: (Long, Long) -> Unit,
    ) {
        viewModelScope.launch(dispatchers.io) {
            runCatching {
                fileCacheDao.updateLastAccessed(item.chatId, item.messageId, System.currentTimeMillis())
            }
        }
        val bucket = classifyFile(item.mimeType, item.fileName)
        if (bucket == FileBucket.VIDEOS) {
            onOpenVideo(item.chatId, item.messageId)
        } else {
            val hasLocal = resolveLocalFilePath(item) != null
            if (!hasLocal && item.remoteId.isNotEmpty()) {
                downloadManager.enqueue(
                    DownloadItem(
                        id = item.messageId,
                        chatId = item.chatId,
                        remoteId = item.remoteId,
                        fileName = item.fileName,
                        totalBytes = item.fileSize,
                    ),
                )
            }
            onOpenImage(item.chatId, item.messageId)
        }
    }

    private fun resolveLocalFilePath(item: FileCacheEntity): String? =
        com.tgdrive.core.download.LocalFileResolver.resolve(
            offlinePinStore = offlinePinStore,
            downloadManager = downloadManager,
            chatId = item.chatId,
            messageId = item.messageId,
        )

    private fun copyFileToDownloads(source: File, fileName: String, mimeType: String?): Boolean =
        PublicDownloadsExporter.saveToPublicDownloads(
            ctx = appContext,
            source = source,
            displayName = fileName,
            mimeType = mimeType,
        ) != null

    companion object {
        @Volatile
        private var cachedFmtTriple: Triple<Locale, DateTimeFormatter, DateTimeFormatter>? = null

        private fun dateAndMonthFormatters(locale: Locale): Pair<DateTimeFormatter, DateTimeFormatter> {
            val cached = cachedFmtTriple
            if (cached != null && cached.first == locale) {
                return cached.second to cached.third
            }
            val dateFmt = DateTimeFormatter.ofPattern("MMM d, yyyy", locale)
            val monthFmt = DateTimeFormatter.ofPattern("MMM yyyy", locale)
            cachedFmtTriple = Triple(locale, dateFmt, monthFmt)
            return dateFmt to monthFmt
        }
    }
}

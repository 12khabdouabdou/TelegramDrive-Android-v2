package com.tgdrive.feature.browser

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.tgdrive.core.db.entity.FileCacheEntity
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

enum class MediaSyncOrigin {
    LOCAL_ONLY,
    SYNCED,
    CLOUD_ONLY,
}

data class LocalDeviceMedia(
    val mediaStoreId: Long,
    val contentUri: Uri,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val dateTakenMs: Long,
    val isVideo: Boolean,
    val durationMs: Long,
    val bucketName: String,
    val matchedCloudKey: Pair<Long, Long>? = null,
) {
    val origin: MediaSyncOrigin
        get() = if (matchedCloudKey != null) MediaSyncOrigin.SYNCED else MediaSyncOrigin.LOCAL_ONLY
}

/**
 * Scans device [MediaStore] images/videos when read permission is granted, correlates them
 * with synced cloud [FileCacheEntity] items, and safely requests system deletion ONLY for
 * already cloud-synced local copies.
 */
object LocalMediaScanner {

    fun hasFullMediaAccess(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_IMAGES,
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_VIDEO,
                ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasPartialMediaAccessOnly(context: Context): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            !hasFullMediaAccess(context) &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasMediaReadPermission(context: Context): Boolean =
        hasFullMediaAccess(context) || hasPartialMediaAccessOnly(context)

    fun requiredMediaPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
        )
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    suspend fun scanDeviceMedia(
        context: Context,
        cloudMedia: List<FileCacheEntity>,
        ioDispatcher: CoroutineDispatcher,
        limit: Int = 250,
    ): List<LocalDeviceMedia> = withContext(ioDispatcher) {
        if (!hasMediaReadPermission(context)) return@withContext emptyList()
        val cloudBySig = HashMap<Pair<String, Long>, Pair<Long, Long>>(cloudMedia.size)
        for (c in cloudMedia) {
            val sigSize = if (c.originalSize > 0L) c.originalSize else c.fileSize
            cloudBySig[c.fileName.lowercase() to sigSize] = c.chatId to c.messageId
            if (c.fileSize != sigSize) {
                cloudBySig[c.fileName.lowercase() to c.fileSize] = c.chatId to c.messageId
            }
        }

        val out = ArrayList<LocalDeviceMedia>(limit.coerceAtMost(256))
        queryMediaCollection(
            context = context,
            collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            isVideo = false,
            cloudBySig = cloudBySig,
            limit = limit,
            into = out,
        )
        queryMediaCollection(
            context = context,
            collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            isVideo = true,
            cloudBySig = cloudBySig,
            limit = (limit / 2).coerceAtLeast(40),
            into = out,
        )
        out.sortByDescending { it.dateTakenMs }
        out.take(limit)
    }

    private fun queryMediaCollection(
        context: Context,
        collection: Uri,
        isVideo: Boolean,
        cloudBySig: Map<Pair<String, Long>, Pair<Long, Long>>,
        limit: Int,
        into: MutableList<LocalDeviceMedia>,
    ) {
        val projection = arrayListOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
        )
        if (isVideo) {
            projection += MediaStore.Video.VideoColumns.DURATION
        }
        val sortOrder = "${MediaStore.MediaColumns.DATE_ADDED} DESC"
        runCatching {
            context.contentResolver.query(
                collection,
                projection.toTypedArray(),
                "${MediaStore.MediaColumns.SIZE} > 0",
                null,
                sortOrder,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val addedIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val modIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                val bucketIdx = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                val durIdx = if (isVideo) cursor.getColumnIndex(MediaStore.Video.VideoColumns.DURATION) else -1

                var count = 0
                while (cursor.moveToNext() && count < limit) {
                    val id = cursor.getLong(idIdx)
                    val name = cursor.getString(nameIdx) ?: continue
                    val mime = cursor.getString(mimeIdx)
                        ?: if (isVideo) "video/mp4" else "image/jpeg"
                    val size = cursor.getLong(sizeIdx)
                    val secAdded = cursor.getLong(addedIdx)
                    val secMod = cursor.getLong(modIdx)
                    val dateMs = (if (secAdded > 0L) secAdded else secMod) * 1000L
                    val bucket = if (bucketIdx >= 0) cursor.getString(bucketIdx).orEmpty() else ""
                    val durMs = if (durIdx >= 0) cursor.getLong(durIdx) else 0L
                    val contentUri = ContentUris.withAppendedId(collection, id)
                    val cloudKey = cloudBySig[name.lowercase() to size]
                    into += LocalDeviceMedia(
                        mediaStoreId = id,
                        contentUri = contentUri,
                        fileName = name,
                        mimeType = mime,
                        sizeBytes = size,
                        dateTakenMs = dateMs,
                        isVideo = isVideo,
                        durationMs = durMs,
                        bucketName = bucket,
                        matchedCloudKey = cloudKey,
                    )
                    count++
                }
            }
        }
    }

    /**
     * Guards "Delete from device" strictly to media items verified in [cloudMedia], returning an
     * Android 11+ system confirmation [IntentSender] when applicable.
     */
    fun createVerifiedDeleteRequest(
        context: Context,
        syncedItems: List<LocalDeviceMedia>,
    ): IntentSender? {
        val verifiedUris = syncedItems.filter { it.matchedCloudKey != null }.map { it.contentUri }
        if (verifiedUris.isEmpty()) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            MediaStore.createDeleteRequest(context.contentResolver, verifiedUris).intentSender
        } else {
            null
        }
    }

    fun deleteVerifiedLegacy(
        context: Context,
        syncedItems: List<LocalDeviceMedia>,
    ): Int {
        var deleted = 0
        for (item in syncedItems) {
            if (item.matchedCloudKey == null) continue
            val rows = runCatching { context.contentResolver.delete(item.contentUri, null, null) }.getOrDefault(0)
            if (rows > 0) deleted += rows
        }
        return deleted
    }
}

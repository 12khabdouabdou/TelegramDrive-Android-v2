package com.tgdrive.core.ui

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import com.tgdrive.core.telegram.ChunkPart
import com.tgdrive.core.telegram.ChunkedFileManifest
import com.tgdrive.core.telegram.StreamFileInfo
import com.tgdrive.core.telegram.StreamFileState
import com.tgdrive.core.telegram.TelegramClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

/**
 * Progressive Media3 [androidx.media3.datasource.DataSource] that streams byte ranges
 * directly from TDLib while downloading on demand, enabling near-instant playback
 * and scrubbing before the full video finishes caching.
 */
@OptIn(UnstableApi::class)
class TdLibVideoDataSource(
    private val telegramClient: TelegramClient,
    private val remoteId: String,
    private val fallbackTotalBytes: Long,
    private val chatId: Long = 0L,
    private val messageId: Long = 0L,
    private val onOpenedFileId: (Int) -> Unit = {},
    private val chunkManifest: ChunkedFileManifest? = null,
    private val ioDispatcher: CoroutineDispatcher,
) : BaseDataSource(/* isNetwork = */ true) {

    @Volatile
    private var fileId: Int = 0
    @Volatile
    private var closed: Boolean = false
    @Volatile
    private var activeJob: Job? = null
    @Volatile
    private var lookaheadJob: Job? = null
    @Volatile
    private var lastLookaheadOffset: Long = -1L
    @Volatile
    private var lookaheadScope: CoroutineScope? = null
    @Volatile
    private var totalSize: Long = 0L
    @Volatile
    private var position: Long = 0L
    @Volatile
    private var bytesRemaining: Long = 0L
    @Volatile
    private var opened: Boolean = false
    @Volatile
    private var dataUri: Uri? = null
    @Volatile
    private var cachedState: StreamFileState? = null
    @Volatile
    private var raf: RandomAccessFile? = null
    @Volatile
    private var openedPath: String? = null
    private val ioLock = Any()
    private val chunkInfos = ConcurrentHashMap<Int, StreamFileInfo>()
    private val chunkStates = ConcurrentHashMap<Int, StreamFileState>()

    override fun open(dataSpec: DataSpec): Long {
        closed = false
        lastLookaheadOffset = -1L
        lookaheadJob?.cancel()
        lookaheadJob = null
        lookaheadScope?.cancel()
        lookaheadScope = CoroutineScope(SupervisorJob() + ioDispatcher)
        transferInitializing(dataSpec)
        dataUri = dataSpec.uri
        val manifest = chunkManifest
        if (manifest != null && manifest.parts.isNotEmpty()) {
            totalSize = manifest.totalSize.coerceAtLeast(fallbackTotalBytes)
            position = dataSpec.position.coerceAtLeast(0L)
            if (totalSize in 1 until position) {
                throw IOException("Requested offset $position exceeds chunked size $totalSize")
            }
            bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                dataSpec.length
            } else if (totalSize > 0L) {
                (totalSize - position).coerceAtLeast(0L)
            } else {
                C.LENGTH_UNSET.toLong()
            }
            val firstPart = ChunkedFileManifest.locateOffset(manifest, position)?.first ?: manifest.parts.first()
            val partInfo = resolvePartInfo(firstPart)
            if (partInfo != null) {
                fileId = partInfo.fileId
                onOpenedFileId(fileId)
            }
            opened = true
            transferStarted(dataSpec)
            return bytesRemaining
        }
        val info = try {
            runBlocking {
                activeJob = coroutineContext[Job]
                try {
                    telegramClient.openStreamFile(remoteId) ?: run {
                        if (chatId != 0L && messageId != 0L) {
                            val refreshed = telegramClient.refreshMessageRemoteId(chatId, messageId)
                            if (!refreshed.isNullOrBlank() && refreshed != remoteId) {
                                telegramClient.openStreamFile(refreshed)
                            } else {
                                null
                            }
                        } else {
                            null
                        }
                    }
                } finally {
                    activeJob = null
                }
            }
        } catch (e: CancellationException) {
            throw IOException("Stream cancelled", e)
        } ?: throw IOException("Unable to open Telegram stream")

        fileId = info.fileId
        onOpenedFileId(fileId)
        totalSize = if (info.size > 0L) info.size else fallbackTotalBytes.coerceAtLeast(0L)
        position = dataSpec.position.coerceAtLeast(0L)

        if (totalSize in 1 until position) {
            throw IOException("Requested offset $position exceeds file size $totalSize")
        }

        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.length
        } else if (totalSize > 0L) {
            (totalSize - position).coerceAtLeast(0L)
        } else {
            C.LENGTH_UNSET.toLong()
        }

        if (info.isCompleted && info.localPath.isNotEmpty()) {
            cachedState = StreamFileState(
                localPath = info.localPath,
                downloadOffset = 0L,
                downloadedPrefixSize = totalSize,
                isCompleted = true,
            )
        }

        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (closed) throw IOException("Stream closed")
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        if (totalSize > 0L && position >= totalSize) return C.RESULT_END_OF_INPUT

        val maxToRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
            length.toLong()
        } else {
            minOf(length.toLong(), bytesRemaining)
        }

        val manifest = chunkManifest
        if (manifest != null && manifest.parts.isNotEmpty()) {
            return readFromChunkManifest(manifest, buffer, offset, maxToRead)
        }

        var readCount = -1
        var attempt = 0
        while (attempt < 3) {
            if (closed) throw IOException("Stream closed")
            val state = ensureByteAvailable(position, maxToRead)
                ?: if (totalSize > 0L && position >= totalSize) return C.RESULT_END_OF_INPUT
                else throw IOException("Timed out waiting for stream chunk at offset $position")

            if (state.localPath.isEmpty()) {
                throw IOException("TDLib local stream path unavailable")
            }

            val avail = if (state.isCompleted) {
                maxToRead
            } else {
                (state.downloadOffset + state.downloadedPrefixSize - position).coerceIn(1L, maxToRead)
            }

            readCount = synchronized(ioLock) {
                if (closed) throw IOException("Stream closed")
                val fileHandle = ensureRandomAccessFile(state.localPath)
                fileHandle.seek(position)
                fileHandle.read(buffer, offset, avail.toInt())
            }
            if (readCount > 0) break
            if (state.isCompleted || (totalSize > 0L && position >= totalSize)) {
                return C.RESULT_END_OF_INPUT
            }
            cachedState = null
            attempt++
            try {
                Thread.sleep(50L)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("Stream interrupted", e)
            }
        }
        if (readCount <= 0) {
            throw IOException("Incomplete TDLib stream read at offset $position")
        }

        position += readCount
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            bytesRemaining -= readCount
        }
        bytesTransferred(readCount)
        return readCount
    }

    private fun ensureByteAvailable(targetOffset: Long, requestedBytes: Long): StreamFileState? {
        val current = cachedState
        val covered = current != null && current.localPath.isNotEmpty() && (
            current.isCompleted || (
                current.downloadOffset <= targetOffset &&
                    current.downloadOffset + current.downloadedPrefixSize > targetOffset
                )
            )
        if (covered) return current

        val remainingInFile = if (totalSize > 0L) (totalSize - targetOffset).coerceAtLeast(1L) else PREFETCH_CHUNK_BYTES
        val chunkLen = minOf(maxOf(requestedBytes, PREFETCH_CHUNK_BYTES), remainingInFile)
        val refreshed = try {
            runBlocking {
                activeJob = coroutineContext[Job]
                try {
                    telegramClient.ensureFileRangeDownloaded(fileId, targetOffset, chunkLen)
                } finally {
                    activeJob = null
                }
            }
        } catch (e: CancellationException) {
            throw IOException("Stream cancelled", e)
        }
        if (refreshed != null && refreshed.localPath.isNotEmpty() && (
                refreshed.isCompleted || (
                    refreshed.downloadOffset <= targetOffset &&
                        refreshed.downloadOffset + refreshed.downloadedPrefixSize > targetOffset
                    )
                )
        ) {
            cachedState = refreshed
            if (!refreshed.isCompleted && !closed) {
                val nextOffset = targetOffset + chunkLen
                if ((totalSize <= 0L || nextOffset < totalSize) && lastLookaheadOffset != nextOffset) {
                    lastLookaheadOffset = nextOffset
                    val nextLen = if (totalSize > 0L) {
                        minOf(PREFETCH_CHUNK_BYTES, (totalSize - nextOffset).coerceAtLeast(1L))
                    } else {
                        PREFETCH_CHUNK_BYTES
                    }
                    lookaheadJob?.cancel()
                    lookaheadJob = lookaheadScope?.launch {
                        runCatching {
                            telegramClient.ensureFileRangeDownloaded(fileId, nextOffset, nextLen)
                        }
                    }
                }
            }
            return refreshed
        }
        return null
    }

    private fun resolvePartInfo(part: ChunkPart): StreamFileInfo? {
        chunkInfos[part.index]?.let { return it }
        val info = try {
            runBlocking {
                activeJob = coroutineContext[Job]
                try {
                    telegramClient.openStreamFile(part.remoteId) ?: run {
                        if (chatId != 0L && part.messageId != 0L) {
                            val refreshed = telegramClient.refreshMessageRemoteId(chatId, part.messageId)
                            if (!refreshed.isNullOrBlank() && refreshed != part.remoteId) {
                                telegramClient.openStreamFile(refreshed)
                            } else {
                                null
                            }
                        } else {
                            null
                        }
                    }
                } finally {
                    activeJob = null
                }
            }
        } catch (e: CancellationException) {
            throw IOException("Stream cancelled", e)
        }
        if (info != null) {
            chunkInfos[part.index] = info
            if (info.isCompleted && info.localPath.isNotEmpty()) {
                chunkStates[part.index] = StreamFileState(
                    localPath = info.localPath,
                    downloadOffset = 0L,
                    downloadedPrefixSize = part.size.coerceAtLeast(info.size),
                    isCompleted = true,
                )
            }
        }
        return info
    }

    private fun readFromChunkManifest(
        manifest: ChunkedFileManifest,
        buffer: ByteArray,
        offset: Int,
        maxToRead: Long,
    ): Int {
        val located = ChunkedFileManifest.locateOffset(manifest, position)
            ?: return C.RESULT_END_OF_INPUT
        val (part, localOffset) = located
        val info = resolvePartInfo(part)
            ?: throw IOException("Unable to open chunk ${part.index} for stream")
        val partRemaining = (part.size - localOffset).coerceAtLeast(0L)
        if (partRemaining == 0L) return C.RESULT_END_OF_INPUT
        val boundedMax = minOf(maxToRead, partRemaining)

        var readCount = -1
        var attempt = 0
        while (attempt < 3) {
            if (closed) throw IOException("Stream closed")
            val state = ensurePartByteAvailable(part, info, localOffset, boundedMax)
                ?: throw IOException("Timed out waiting for chunk ${part.index} at offset $localOffset")
            if (state.localPath.isEmpty()) {
                throw IOException("Chunk ${part.index} local path unavailable")
            }
            val avail = if (state.isCompleted) {
                boundedMax
            } else {
                (state.downloadOffset + state.downloadedPrefixSize - localOffset).coerceIn(1L, boundedMax)
            }
            readCount = synchronized(ioLock) {
                if (closed) throw IOException("Stream closed")
                val fileHandle = ensureRandomAccessFile(state.localPath)
                fileHandle.seek(localOffset)
                fileHandle.read(buffer, offset, avail.toInt())
            }
            if (readCount > 0) break
            chunkStates.remove(part.index)
            attempt++
            try {
                Thread.sleep(50L)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("Stream interrupted", e)
            }
        }
        if (readCount <= 0) {
            throw IOException("Incomplete TDLib chunk read at global offset $position")
        }
        position += readCount
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            bytesRemaining -= readCount
        }
        bytesTransferred(readCount)
        return readCount
    }

    private fun ensurePartByteAvailable(
        part: ChunkPart,
        info: StreamFileInfo,
        localOffset: Long,
        requestedBytes: Long,
    ): StreamFileState? {
        val current = chunkStates[part.index]
        val covered = current != null && current.localPath.isNotEmpty() && (
            current.isCompleted || (
                current.downloadOffset <= localOffset &&
                    current.downloadOffset + current.downloadedPrefixSize > localOffset
                )
            )
        if (covered) return current

        val remainingInPart = (part.size - localOffset).coerceAtLeast(1L)
        val chunkLen = minOf(maxOf(requestedBytes, PREFETCH_CHUNK_BYTES), remainingInPart)
        val refreshed = try {
            runBlocking {
                activeJob = coroutineContext[Job]
                try {
                    telegramClient.ensureFileRangeDownloaded(info.fileId, localOffset, chunkLen)
                } finally {
                    activeJob = null
                }
            }
        } catch (e: CancellationException) {
            throw IOException("Stream cancelled", e)
        }
        if (refreshed != null && refreshed.localPath.isNotEmpty() && (
                refreshed.isCompleted || (
                    refreshed.downloadOffset <= localOffset &&
                        refreshed.downloadOffset + refreshed.downloadedPrefixSize > localOffset
                    )
                )
        ) {
            chunkStates[part.index] = refreshed
            return refreshed
        }
        return null
    }

    private fun ensureRandomAccessFile(path: String): RandomAccessFile {
        val existing = raf
        if (existing != null && openedPath == path) return existing
        runCatching { existing?.close() }
        val openedRaf = RandomAccessFile(path, "r")
        raf = openedRaf
        openedPath = path
        return openedRaf
    }

    override fun getUri(): Uri? = dataUri

    override fun close() {
        closed = true
        activeJob?.cancel()
        activeJob = null
        lookaheadJob?.cancel()
        lookaheadJob = null
        lookaheadScope?.cancel()
        lookaheadScope = null
        dataUri = null
        cachedState = null
        chunkStates.clear()
        chunkInfos.clear()
        var ended = false
        synchronized(ioLock) {
            openedPath = null
            try {
                raf?.close()
            } catch (_: IOException) {
            } finally {
                raf = null
                if (opened) {
                    opened = false
                    ended = true
                }
            }
        }
        if (ended) {
            transferEnded()
        }
    }

    companion object {
        private const val PREFETCH_CHUNK_BYTES = 512L * 1024L
    }
}

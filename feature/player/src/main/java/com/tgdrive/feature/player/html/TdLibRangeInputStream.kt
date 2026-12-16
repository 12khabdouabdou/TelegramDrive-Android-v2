package com.tgdrive.feature.player.html

import com.tgdrive.core.telegram.StreamFileInfo
import com.tgdrive.core.telegram.TelegramClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import kotlin.coroutines.CoroutineContext

/**
 * Opens TDLib [StreamFileInfo] for a Telegram remote file, refreshing stale `remoteId`
 * automatically when [chatId] and [messageId] are available.
 */
internal suspend fun openStreamInfoWithRefresh(
    telegramClient: TelegramClient,
    chatId: Long,
    messageId: Long,
    remoteId: String,
): StreamFileInfo? {
    if (remoteId.isBlank()) return null
    telegramClient.openStreamFile(remoteId)?.let { return it }
    if (chatId != 0L && messageId != 0L) {
        val refreshed = runCatching {
            telegramClient.refreshMessageRemoteId(chatId, messageId)
        }.getOrNull()
        if (!refreshed.isNullOrBlank() && refreshed != remoteId) {
            telegramClient.openStreamFile(refreshed)?.let { return it }
        }
    }
    return null
}

/**
 * Seek-free streaming [InputStream] over a Telegram file slice `[startOffset .. endInclusive]`,
 * fetching chunks on demand from TDLib without downloading unrequested parts of the file.
 */
internal class TdLibRangeInputStream(
    private val telegramClient: TelegramClient,
    private val streamInfo: StreamFileInfo,
    private val startOffset: Long,
    private val endInclusive: Long,
    private val ioContext: CoroutineContext,
) : InputStream() {
    private val totalSize = streamInfo.size
    private var position = startOffset.coerceAtLeast(0L)
    private var raf: RandomAccessFile? = null
    private var rafPath: String = ""
    private var closed = false
    private val singleByte = ByteArray(1)

    override fun read(): Int {
        val n = read(singleByte, 0, 1)
        return if (n <= 0) -1 else singleByte[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (off < 0 || len < 0 || off + len > b.size) {
            throw IndexOutOfBoundsException("Invalid buffer bounds")
        }
        if (len == 0) return 0
        if (closed) throw IOException("Stream closed")
        val effectiveEnd = if (totalSize > 0L) minOf(endInclusive, totalSize - 1L) else endInclusive
        if (position > effectiveEnd) return -1

        val remainingInSlice = effectiveEnd - position + 1L
        val want = minOf(len.toLong(), remainingInSlice)
        val chunkLen = minOf(maxOf(want, MIN_PREFETCH_BYTES), remainingInSlice)

        val state = try {
            runBlocking(ioContext) {
                withTimeoutOrNull(RANGE_READ_TIMEOUT_MS) {
                    telegramClient.ensureFileRangeDownloaded(streamInfo.fileId, position, chunkLen)
                }
            } ?: throw IOException("Telegram stream read timed out")
        } catch (e: CancellationException) {
            throw IOException("Telegram stream cancelled", e)
        } catch (e: IOException) {
            throw e
        } catch (t: Throwable) {
            throw IOException("Telegram range fetch failed: ${t.message}", t)
        } ?: throw IOException("Telegram range unavailable at offset $position")

        if (state.localPath.isBlank()) {
            throw IOException("Telegram local cache path unavailable at offset $position")
        }
        val activeRaf = ensureRaf(state.localPath)
        val availEnd = if (state.isCompleted && totalSize > 0L) {
            totalSize
        } else {
            state.downloadOffset + state.downloadedPrefixSize
        }
        val readable = minOf(want, (availEnd - position).coerceAtLeast(0L))
        if (readable <= 0L) return -1
        activeRaf.seek(position)
        val n = activeRaf.read(b, off, readable.toInt())
        if (n <= 0) return -1
        position += n
        return n
    }

    override fun close() {
        closed = true
        val handle = raf
        raf = null
        rafPath = ""
        try {
            handle?.close()
        } catch (_: Throwable) {
        }
    }

    private fun ensureRaf(path: String): RandomAccessFile {
        val existing = raf
        if (existing != null && rafPath == path) return existing
        try {
            existing?.close()
        } catch (_: Throwable) {
        }
        return RandomAccessFile(path, "r").also {
            raf = it
            rafPath = path
        }
    }

    private companion object {
        const val MIN_PREFETCH_BYTES = 256L * 1024L
        const val RANGE_READ_TIMEOUT_MS = 30_000L
    }
}

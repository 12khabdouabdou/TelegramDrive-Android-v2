package com.tgdrive.core.download.sync

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Persists local virtual-path overlay mutations in a lightweight TSV sidecar
 * so re-organizes survive process restart even before cloud snapshot push finishes.
 */
internal class VirtualPathOverlayStore(
    private val fileProvider: () -> File,
) {
    constructor(file: File) : this({ file })

    private val lock = ReentrantLock()

    fun loadInto(target: ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudVirtualPathRecord>) {
        lock.withLock {
            runCatching {
                val file = fileProvider()
                if (!file.isFile || file.length() <= 0L) return
                file.forEachLine { line ->
                    if (line.isBlank()) return@forEachLine
                    val parts = line.split('\t', limit = 4)
                    if (parts.size < 4) return@forEachLine
                    val chatId = parts[0].toLongOrNull() ?: return@forEachLine
                    val msgId = parts[1].toLongOrNull() ?: return@forEachLine
                    val updatedAt = parts[2].toLongOrNull() ?: 0L
                    val vpath = unescape(parts[3])
                    target[chatId to msgId] = CloudSyncCodec.CloudVirtualPathRecord(
                        chatId = chatId,
                        messageId = msgId,
                        virtualPath = vpath,
                        updatedAtMs = updatedAt,
                    )
                }
            }
        }
    }

    fun persist(records: Collection<CloudSyncCodec.CloudVirtualPathRecord>) {
        lock.withLock {
            val file = fileProvider()
            val tmp = File(file.parentFile, "${file.name}.${UUID.randomUUID()}.tmp")
            try {
                runCatching {
                    file.parentFile?.mkdirs()
                    val snapshot = records.toList()
                    tmp.bufferedWriter().use { writer ->
                        for (rec in snapshot) {
                            writer.write(rec.chatId.toString())
                            writer.write('\t'.code)
                            writer.write(rec.messageId.toString())
                            writer.write('\t'.code)
                            writer.write(rec.updatedAtMs.toString())
                            writer.write('\t'.code)
                            writer.write(escape(rec.virtualPath))
                            writer.newLine()
                        }
                    }
                    try {
                        Files.move(
                            tmp.toPath(),
                            file.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE,
                        )
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(
                            tmp.toPath(),
                            file.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                        )
                    } catch (_: Throwable) {
                        try {
                            Files.move(
                                tmp.toPath(),
                                file.toPath(),
                                StandardCopyOption.REPLACE_EXISTING,
                            )
                        } catch (_: Throwable) {
                            tmp.copyTo(file, overwrite = true)
                        }
                    }
                }
            } finally {
                if (tmp.exists()) runCatching { tmp.delete() }
            }
        }
    }

    fun clear() {
        lock.withLock {
            runCatching { fileProvider().delete() }
        }
    }

    companion object {
        internal fun escape(raw: String): String =
            raw.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

        internal fun unescape(raw: String): String = buildString(raw.length) {
            var i = 0
            while (i < raw.length) {
                val ch = raw[i]
                if (ch == '\\' && i + 1 < raw.length) {
                    when (raw[i + 1]) {
                        '\\' -> append('\\')
                        'n' -> append('\n')
                        'r' -> append('\r')
                        't' -> append('\t')
                        else -> append(raw[i + 1])
                    }
                    i += 2
                } else {
                    append(ch)
                    i += 1
                }
            }
        }
    }
}

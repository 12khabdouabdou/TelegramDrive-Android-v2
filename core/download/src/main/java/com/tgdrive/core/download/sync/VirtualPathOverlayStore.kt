package com.tgdrive.core.download.sync

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Persists local virtual-path overlay mutations in a lightweight TSV sidecar
 * so re-organizes survive process restart even before cloud snapshot push finishes.
 */
internal class VirtualPathOverlayStore(
    private val fileProvider: () -> File,
) {
    constructor(file: File) : this({ file })

    fun loadInto(target: ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudVirtualPathRecord>) {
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

    fun persist(records: Collection<CloudSyncCodec.CloudVirtualPathRecord>) {
        runCatching {
            val file = fileProvider()
            file.parentFile?.mkdirs()
            val snapshot = records.toList()
            val tmp = File(file.parentFile, "${file.name}.tmp")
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
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun clear() {
        runCatching { fileProvider().delete() }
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

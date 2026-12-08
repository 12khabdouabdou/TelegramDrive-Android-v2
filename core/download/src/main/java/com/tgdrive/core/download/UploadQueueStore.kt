package com.tgdrive.core.download

import android.content.Context
import com.tgdrive.core.common.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.locks.ReentrantLock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.concurrent.withLock

/**
 * Lightweight durable JSON persistence for [UploadTracker]'s upload queue and
 * terminal history (`filesDir/upload_queue.json`). Uses a pure-Kotlin encoder/decoder
 * and atomic `.tmp` + `fsync` rename so upload history survives process death and
 * can be unit-tested cleanly on the JVM.
 */
@Singleton
class UploadQueueStore private constructor(
    private val file: File,
) {
    @Inject
    constructor(@ApplicationContext ctx: Context) : this(File(ctx.filesDir, FILE_NAME))

    private val lock = ReentrantLock()

    fun load(): List<UploadItem> = lock.withLock {
        if (!file.isFile || file.length() <= 0L) return@withLock emptyList()
        return@withLock runCatching {
            decode(file.readText(Charsets.UTF_8))
        }.onFailure { t ->
            Log.w("UploadQueueStore: failed loading queue", t)
        }.getOrDefault(emptyList())
    }

    fun save(items: List<UploadItem>) = lock.withLock {
        runCatching {
            file.parentFile?.mkdirs()
            val bounded = applyRetentionCap(items)
            val encoded = encode(bounded)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            FileOutputStream(tmp, false).use { fos ->
                fos.write(encoded.toByteArray(Charsets.UTF_8))
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }.onFailure { t ->
            Log.w("UploadQueueStore: failed saving queue", t)
        }
    }

    internal companion object {
        private const val FILE_NAME = "upload_queue.json"
        internal const val MAX_TERMINAL_HISTORY = 1000
        internal const val RESTART_DETAIL = "Paused after restart"

        fun createForTest(file: File): UploadQueueStore = UploadQueueStore(file)

        internal fun applyRetentionCap(
            items: List<UploadItem>,
            maxTerminal: Int = MAX_TERMINAL_HISTORY,
        ): List<UploadItem> {
            val terminal = items.filterNot { it.status.isInQueue }
            if (terminal.size <= maxTerminal) return items
            val keepTerminalIds = terminal
                .sortedByDescending { it.startedAtMs }
                .take(maxTerminal)
                .mapTo(HashSet()) { it.id }
            return items.filter { it.status.isInQueue || it.id in keepTerminalIds }
        }

        internal fun encode(items: List<UploadItem>): String = buildString {
            append('[')
            items.forEachIndexed { idx, item ->
                if (idx > 0) append(',')
                append('{')
                append("\"id\":").append(jsonStr(item.id))
                append(",\"chatId\":").append(item.chatId)
                append(",\"fileName\":").append(jsonStr(item.fileName))
                append(",\"totalBytes\":").append(item.totalBytes)
                append(",\"uploadedBytes\":").append(item.uploadedBytes)
                append(",\"progress\":").append(item.progress.takeIf { it.isFinite() } ?: 0f)
                append(",\"status\":").append(jsonStr(item.status.name))
                append(",\"errorMessage\":").append(item.errorMessage?.let(::jsonStr) ?: "null")
                append(",\"startedAtMs\":").append(item.startedAtMs)
                append(",\"statusDetail\":").append(item.statusDetail?.let(::jsonStr) ?: "null")
                append(",\"isEncrypted\":").append(item.isEncrypted)
                append(",\"canCancel\":").append(item.canCancel)
                append(",\"canRetry\":").append(item.canRetry)
                append('}')
            }
            append(']')
        }

        internal fun decode(raw: String): List<UploadItem> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed == "[]") return emptyList()
            val arr = MiniJsonParser(trimmed).parseArray() ?: return emptyList()
            val out = ArrayList<UploadItem>(arr.size)
            for (el in arr) {
                val o = el as? Map<*, *> ?: continue
                val id = o.strVal("id") ?: continue
                val fileName = o.strVal("fileName") ?: continue
                val statusName = o.strVal("status") ?: UploadStatus.PAUSED.name
                val rawStatus = runCatching { UploadStatus.valueOf(statusName) }
                    .getOrDefault(UploadStatus.PAUSED)
                val normalizedStatus = if (rawStatus.isActive) UploadStatus.PAUSED else rawStatus
                val rawDetail = o.strVal("statusDetail")
                val normalizedDetail = if (rawStatus.isActive) {
                    rawDetail ?: RESTART_DETAIL
                } else {
                    rawDetail
                }
                val canCancel = if (normalizedStatus.isInQueue) {
                    o.boolVal("canCancel") ?: true
                } else {
                    false
                }
                val canRetry = when (normalizedStatus) {
                    UploadStatus.PAUSED -> o.boolVal("canRetry") ?: true
                    UploadStatus.FAILED, UploadStatus.CANCELLED -> o.boolVal("canRetry") ?: true
                    else -> false
                }
                out.add(
                    UploadItem(
                        id = id,
                        chatId = o.longVal("chatId") ?: 0L,
                        fileName = fileName,
                        totalBytes = o.longVal("totalBytes") ?: 0L,
                        uploadedBytes = o.longVal("uploadedBytes") ?: 0L,
                        progress = o.floatVal("progress") ?: 0f,
                        speedBytesPerSec = 0L,
                        etaSeconds = null,
                        status = normalizedStatus,
                        errorMessage = o.strVal("errorMessage"),
                        startedAtMs = o.longVal("startedAtMs") ?: System.currentTimeMillis(),
                        statusDetail = normalizedDetail,
                        isEncrypted = o.boolVal("isEncrypted") ?: false,
                        canCancel = canCancel,
                        canRetry = canRetry,
                    ),
                )
            }
            return out
        }

        private fun jsonStr(s: String): String = buildString(s.length + 4) {
            append('"')
            for (ch in s) {
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch.code < 0x20) {
                        append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        append(ch)
                    }
                }
            }
            append('"')
        }

        private fun Map<*, *>.strVal(k: String): String? = this[k] as? String
        private fun Map<*, *>.longVal(k: String): Long? = (this[k] as? Number)?.toLong()
        private fun Map<*, *>.floatVal(k: String): Float? = (this[k] as? Number)?.toFloat()
        private fun Map<*, *>.boolVal(k: String): Boolean? = this[k] as? Boolean

        private class MiniJsonParser(private val src: String) {
            private var pos = 0

            fun parseArray(): List<Any?>? {
                skipWs()
                if (pos >= src.length || src[pos] != '[') return null
                pos++
                val list = ArrayList<Any?>()
                skipWs()
                if (pos < src.length && src[pos] == ']') {
                    pos++
                    return list
                }
                while (pos < src.length) {
                    val v = parseValue() ?: return null
                    list.add(v)
                    skipWs()
                    if (pos < src.length && src[pos] == ',') {
                        pos++
                        continue
                    }
                    if (pos < src.length && src[pos] == ']') {
                        pos++
                        return list
                    }
                    return null
                }
                return null
            }

            private fun parseObject(): Map<String, Any?>? {
                skipWs()
                if (pos >= src.length || src[pos] != '{') return null
                pos++
                val map = LinkedHashMap<String, Any?>()
                skipWs()
                if (pos < src.length && src[pos] == '}') {
                    pos++
                    return map
                }
                while (pos < src.length) {
                    skipWs()
                    val k = parseString() ?: return null
                    skipWs()
                    if (pos >= src.length || src[pos] != ':') return null
                    pos++
                    val v = parseValue()
                    map[k] = v
                    skipWs()
                    if (pos < src.length && src[pos] == ',') {
                        pos++
                        continue
                    }
                    if (pos < src.length && src[pos] == '}') {
                        pos++
                        return map
                    }
                    return null
                }
                return null
            }

            private fun parseValue(): Any? {
                skipWs()
                if (pos >= src.length) return null
                return when (src[pos]) {
                    '{' -> parseObject()
                    '[' -> parseArray()
                    '"' -> parseString()
                    't', 'f' -> parseBool()
                    'n' -> {
                        if (src.startsWith("null", pos)) {
                            pos += 4
                            null
                        } else null
                    }
                    else -> parseNumber()
                }
            }

            private fun parseString(): String? {
                if (pos >= src.length || src[pos] != '"') return null
                pos++
                val sb = StringBuilder()
                while (pos < src.length) {
                    val c = src[pos++]
                    if (c == '"') return sb.toString()
                    if (c == '\\' && pos < src.length) {
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 <= src.length) {
                                    val code = src.substring(pos, pos + 4).toIntOrNull(16) ?: return null
                                    sb.append(code.toChar())
                                    pos += 4
                                }
                            }
                            else -> sb.append(esc)
                        }
                    } else {
                        sb.append(c)
                    }
                }
                return null
            }

            private fun parseBool(): Boolean? = when {
                src.startsWith("true", pos) -> { pos += 4; true }
                src.startsWith("false", pos) -> { pos += 5; false }
                else -> null
            }

            private fun parseNumber(): Number? {
                val start = pos
                while (pos < src.length && (src[pos].isDigit() || src[pos] in "-+.eE")) pos++
                val tok = src.substring(start, pos)
                return tok.toLongOrNull() ?: tok.toDoubleOrNull()
            }

            private fun skipWs() {
                while (pos < src.length && src[pos].isWhitespace()) pos++
            }
        }
    }
}

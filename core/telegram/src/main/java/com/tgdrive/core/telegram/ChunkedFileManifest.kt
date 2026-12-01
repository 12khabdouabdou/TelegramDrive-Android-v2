package com.tgdrive.core.telegram

/**
 * Virtual manifest describing a >2 GB / >4 GB file split into ordered Telegram message chunks
 * so [ChunkedFileManifest.locateOffset] and progressive readers can seek and stream arbitrary
 * byte ranges across chunk boundaries without reassembling the full file on disk.
 */
data class ChunkPart(
    val index: Int,
    val messageId: Long,
    val remoteId: String,
    val offset: Long,
    val size: Long,
    val fileName: String,
)

data class ChunkedFileManifest(
    val version: Int = CURRENT_VERSION,
    val fileName: String,
    val mimeType: String,
    val totalSize: Long,
    val sha256: String? = null,
    val isEncrypted: Boolean = false,
    val parts: List<ChunkPart>,
) {
    fun toJson(): String {
        val sb = StringBuilder(256)
        sb.append('{')
        sb.append("\"version\":").append(version).append(',')
        sb.append("\"fileName\":\"").append(escapeJson(fileName)).append("\",")
        sb.append("\"mimeType\":\"").append(escapeJson(mimeType)).append("\",")
        sb.append("\"totalSize\":").append(totalSize).append(',')
        if (sha256 != null) {
            sb.append("\"sha256\":\"").append(escapeJson(sha256)).append("\",")
        }
        sb.append("\"isEncrypted\":").append(isEncrypted).append(',')
        sb.append("\"parts\":[")
        parts.sortedBy { it.index }.forEachIndexed { idx, p ->
            if (idx > 0) sb.append(',')
            sb.append('{')
            sb.append("\"index\":").append(p.index).append(',')
            sb.append("\"messageId\":").append(p.messageId).append(',')
            sb.append("\"remoteId\":\"").append(escapeJson(p.remoteId)).append("\",")
            sb.append("\"offset\":").append(p.offset).append(',')
            sb.append("\"size\":").append(p.size).append(',')
            sb.append("\"fileName\":\"").append(escapeJson(p.fileName)).append('"')
            sb.append('}')
        }
        sb.append("]}")
        return sb.toString()
    }

    companion object {
        const val CURRENT_VERSION = 1

        /**
         * Maps a global [byteOffset] within `[0, manifest.totalSize)` to the owning [ChunkPart]
         * and the relative byte offset inside that chunk.
         */
        fun locateOffset(manifest: ChunkedFileManifest, byteOffset: Long): Pair<ChunkPart, Long>? {
            if (byteOffset < 0L || manifest.parts.isEmpty()) return null
            val sorted = manifest.parts.sortedBy { it.offset }
            var lo = 0
            var hi = sorted.lastIndex
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val part = sorted[mid]
                val end = part.offset + part.size
                when {
                    byteOffset < part.offset -> hi = mid - 1
                    byteOffset >= end -> lo = mid + 1
                    else -> return part to (byteOffset - part.offset)
                }
            }
            return null
        }

        fun fromJson(raw: String?): ChunkedFileManifest? {
            if (raw.isNullOrBlank()) return null
            val trimmed = raw.trim()
            if (!trimmed.startsWith('{') || !trimmed.endsWith('}')) return null
            return runCatching {
                val version = extractInt(trimmed, "version") ?: CURRENT_VERSION
                val fileName = extractString(trimmed, "fileName") ?: return null
                val mimeType = extractString(trimmed, "mimeType") ?: "application/octet-stream"
                val totalSize = extractLong(trimmed, "totalSize") ?: return null
                val sha256 = extractString(trimmed, "sha256")
                val isEncrypted = extractBoolean(trimmed, "isEncrypted") ?: false
                val partsRaw = extractArrayBody(trimmed, "parts") ?: return null
                val parts = parseObjectsInArray(partsRaw).mapNotNull { obj ->
                    val index = extractInt(obj, "index") ?: return@mapNotNull null
                    val messageId = extractLong(obj, "messageId") ?: return@mapNotNull null
                    val remoteId = extractString(obj, "remoteId") ?: return@mapNotNull null
                    val offset = extractLong(obj, "offset") ?: return@mapNotNull null
                    val size = extractLong(obj, "size") ?: return@mapNotNull null
                    val pName = extractString(obj, "fileName") ?: ""
                    ChunkPart(
                        index = index,
                        messageId = messageId,
                        remoteId = remoteId,
                        offset = offset,
                        size = size,
                        fileName = pName,
                    )
                }.sortedBy { it.index }
                if (parts.isEmpty()) return null
                ChunkedFileManifest(
                    version = version,
                    fileName = fileName,
                    mimeType = mimeType,
                    totalSize = totalSize,
                    sha256 = sha256,
                    isEncrypted = isEncrypted,
                    parts = parts,
                )
            }.getOrNull()
        }

        private fun escapeJson(value: String): String {
            val out = StringBuilder(value.length)
            for (ch in value) {
                when (ch) {
                    '\\' -> out.append("\\\\")
                    '"' -> out.append("\\\"")
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    '\t' -> out.append("\\t")
                    else -> out.append(ch)
                }
            }
            return out.toString()
        }

        private fun extractString(json: String, key: String): String? {
            val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
            val match = regex.find(json) ?: return null
            val raw = match.groupValues[1]
            val sb = StringBuilder(raw.length)
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                if (c == '\\' && i + 1 < raw.length) {
                    when (val nxt = raw[i + 1]) {
                        '\\' -> sb.append('\\')
                        '"' -> sb.append('"')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        else -> sb.append(nxt)
                    }
                    i += 2
                } else {
                    sb.append(c)
                    i++
                }
            }
            return sb.toString()
        }

        private fun extractLong(json: String, key: String): Long? {
            val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(-?\\d+)")
            return regex.find(json)?.groupValues?.get(1)?.toLongOrNull()
        }

        private fun extractInt(json: String, key: String): Int? =
            extractLong(json, key)?.toInt()

        private fun extractBoolean(json: String, key: String): Boolean? {
            val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(true|false)")
            return regex.find(json)?.groupValues?.get(1)?.toBooleanStrictOrNull()
        }

        private fun extractArrayBody(json: String, key: String): String? {
            val idx = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\\[").find(json)?.range?.last ?: return null
            var depth = 0
            var inString = false
            var escaped = false
            for (i in idx until json.length) {
                val ch = json[i]
                if (escaped) {
                    escaped = false
                    continue
                }
                if (ch == '\\' && inString) {
                    escaped = true
                    continue
                }
                if (ch == '"') {
                    inString = !inString
                    continue
                }
                if (!inString) {
                    if (ch == '[') depth++
                    else if (ch == ']') {
                        depth--
                        if (depth == 0) return json.substring(idx + 1, i)
                    }
                }
            }
            return null
        }

        private fun parseObjectsInArray(body: String): List<String> {
            val objs = ArrayList<String>()
            var depth = 0
            var inString = false
            var escaped = false
            var start = -1
            for (i in body.indices) {
                val ch = body[i]
                if (escaped) {
                    escaped = false
                    continue
                }
                if (ch == '\\' && inString) {
                    escaped = true
                    continue
                }
                if (ch == '"') {
                    inString = !inString
                    continue
                }
                if (!inString) {
                    if (ch == '{') {
                        if (depth == 0) start = i
                        depth++
                    } else if (ch == '}') {
                        depth--
                        if (depth == 0 && start >= 0) {
                            objs += body.substring(start, i + 1)
                            start = -1
                        }
                    }
                }
            }
            return objs
        }
    }
}

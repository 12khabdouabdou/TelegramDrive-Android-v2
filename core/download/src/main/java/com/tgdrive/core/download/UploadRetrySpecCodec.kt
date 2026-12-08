package com.tgdrive.core.download

import android.net.Uri
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.zip.ZipCompressionMode

internal sealed interface UploadRetrySpec {
    data class SingleFile(
        val chatId: Long,
        val file: UploadFileItem,
        val options: NormalUploadOptions,
        val virtualPath: String = "",
        val lastModifiedMs: Long = 0L,
    ) : UploadRetrySpec

    data class FolderZip(
        val treeUri: Uri,
        val request: ZipUploadRequest,
    ) : UploadRetrySpec

    data class UrisZip(
        val files: List<UploadFileItem>,
        val request: ZipUploadRequest,
    ) : UploadRetrySpec
}

internal object UploadRetrySpecCodec {
    private const val KIND_SINGLE = "SINGLE"
    private const val KIND_FOLDER_ZIP = "FOLDER_ZIP"
    private const val KIND_URIS_ZIP = "URIS_ZIP"

    fun serialize(spec: UploadRetrySpec, backupCrypto: BackupCrypto): Pair<String, String>? {
        return when (spec) {
            is UploadRetrySpec.SingleFile -> {
                val map = linkedMapOf(
                    "chatId" to spec.chatId.toString(),
                    "uri" to spec.file.uri.toString(),
                    "name" to spec.file.displayName,
                    "mime" to spec.file.mimeType,
                    "size" to spec.file.sizeBytes.toString(),
                    "vpath" to spec.virtualPath,
                    "mtime" to spec.lastModifiedMs.toString(),
                    "conflict" to spec.options.conflictStrategy.name,
                    "split" to spec.options.autoSplitOversized.toString(),
                    "wifi" to spec.options.wifiOnly.toString(),
                    "enc" to spec.options.encryption.enabled.toString(),
                    "saved_pass" to spec.options.encryption.useSavedPassphrase.toString(),
                )
                val pass = spec.options.encryption.customPassphrase
                if (spec.options.encryption.enabled && !spec.options.encryption.useSavedPassphrase && !pass.isNullOrBlank()) {
                    backupCrypto.encryptLocalQueueSecret(pass)?.let { map["pass"] = it }
                }
                KIND_SINGLE to encodeKvMap(map)
            }
            is UploadRetrySpec.FolderZip -> {
                val req = spec.request
                val map = linkedMapOf(
                    "treeUri" to spec.treeUri.toString(),
                    "chatId" to req.chatId.toString(),
                    "baseName" to req.baseName,
                    "mode" to req.compressionMode.name,
                    "excl" to req.excludePatterns,
                    "wifi" to req.wifiOnly.toString(),
                    "vpath" to req.virtualPath,
                    "enc" to req.encryption.enabled.toString(),
                    "saved_pass" to req.encryption.useSavedPassphrase.toString(),
                )
                req.maxPartBytesOverride?.let { map["maxPart"] = it.toString() }
                val pass = req.encryption.customPassphrase
                if (req.encryption.enabled && !req.encryption.useSavedPassphrase && !pass.isNullOrBlank()) {
                    backupCrypto.encryptLocalQueueSecret(pass)?.let { map["pass"] = it }
                }
                KIND_FOLDER_ZIP to encodeKvMap(map)
            }
            is UploadRetrySpec.UrisZip -> {
                if (spec.files.isEmpty()) return null
                val req = spec.request
                val map = linkedMapOf(
                    "chatId" to req.chatId.toString(),
                    "baseName" to req.baseName,
                    "mode" to req.compressionMode.name,
                    "excl" to req.excludePatterns,
                    "wifi" to req.wifiOnly.toString(),
                    "vpath" to req.virtualPath,
                    "enc" to req.encryption.enabled.toString(),
                    "saved_pass" to req.encryption.useSavedPassphrase.toString(),
                    "count" to spec.files.size.toString(),
                )
                req.maxPartBytesOverride?.let { map["maxPart"] = it.toString() }
                val pass = req.encryption.customPassphrase
                if (req.encryption.enabled && !req.encryption.useSavedPassphrase && !pass.isNullOrBlank()) {
                    backupCrypto.encryptLocalQueueSecret(pass)?.let { map["pass"] = it }
                }
                spec.files.forEachIndexed { idx, f ->
                    map["f_${idx}_uri"] = f.uri.toString()
                    map["f_${idx}_name"] = f.displayName
                    map["f_${idx}_mime"] = f.mimeType
                    map["f_${idx}_size"] = f.sizeBytes.toString()
                }
                KIND_URIS_ZIP to encodeKvMap(map)
            }
        }
    }

    fun deserialize(kind: String, payload: String, backupCrypto: BackupCrypto): UploadRetrySpec? {
        val map = decodeKvMap(payload)
        if (map.isEmpty()) return null
        val customPass = map["pass"]?.let { backupCrypto.decryptLocalQueueSecret(it) }
        val encSpec = UploadEncryptionSpec(
            enabled = map["enc"]?.toBooleanStrictOrNull() ?: false,
            useSavedPassphrase = (map["saved_pass"] ?: map["vault"])?.toBooleanStrictOrNull() ?: true,
            customPassphrase = customPass,
        )
        return when (kind) {
            KIND_SINGLE -> {
                val uriStr = map["uri"]?.takeIf { it.isNotBlank() } ?: return null
                val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return null
                val conflict = map["conflict"]?.let { name ->
                    UploadConflictStrategy.entries.firstOrNull { it.name == name }
                } ?: UploadConflictStrategy.SKIP
                UploadRetrySpec.SingleFile(
                    chatId = map["chatId"]?.toLongOrNull() ?: 0L,
                    file = UploadFileItem(
                        uri = uri,
                        displayName = map["name"].orEmpty().ifBlank { "file" },
                        mimeType = map["mime"].orEmpty().ifBlank { "application/octet-stream" },
                        sizeBytes = map["size"]?.toLongOrNull() ?: 0L,
                    ),
                    options = NormalUploadOptions(
                        conflictStrategy = conflict,
                        encryption = encSpec,
                        autoSplitOversized = map["split"]?.toBooleanStrictOrNull() ?: true,
                        wifiOnly = map["wifi"]?.toBooleanStrictOrNull() ?: false,
                    ),
                    virtualPath = map["vpath"].orEmpty(),
                    lastModifiedMs = map["mtime"]?.toLongOrNull() ?: 0L,
                )
            }
            KIND_FOLDER_ZIP -> {
                val treeStr = map["treeUri"]?.takeIf { it.isNotBlank() } ?: return null
                val treeUri = runCatching { Uri.parse(treeStr) }.getOrNull() ?: return null
                val mode = map["mode"]?.let { m ->
                    ZipCompressionMode.entries.firstOrNull { it.name == m }
                } ?: ZipCompressionMode.SMART
                UploadRetrySpec.FolderZip(
                    treeUri = treeUri,
                    request = ZipUploadRequest(
                        chatId = map["chatId"]?.toLongOrNull() ?: 0L,
                        baseName = map["baseName"].orEmpty().ifBlank { "archive" },
                        compressionMode = mode,
                        maxPartBytesOverride = map["maxPart"]?.toLongOrNull(),
                        excludePatterns = map["excl"].orEmpty(),
                        encryption = encSpec,
                        wifiOnly = map["wifi"]?.toBooleanStrictOrNull() ?: false,
                        virtualPath = map["vpath"].orEmpty(),
                    ),
                )
            }
            KIND_URIS_ZIP -> {
                val count = map["count"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                if (count <= 0) return null
                val files = buildList {
                    for (i in 0 until count) {
                        val uStr = map["f_${i}_uri"]?.takeIf { it.isNotBlank() } ?: continue
                        val uri = runCatching { Uri.parse(uStr) }.getOrNull() ?: continue
                        add(
                            UploadFileItem(
                                uri = uri,
                                displayName = map["f_${i}_name"].orEmpty().ifBlank { "file_$i" },
                                mimeType = map["f_${i}_mime"].orEmpty().ifBlank { "application/octet-stream" },
                                sizeBytes = map["f_${i}_size"]?.toLongOrNull() ?: 0L,
                            ),
                        )
                    }
                }
                if (files.isEmpty()) return null
                val mode = map["mode"]?.let { m ->
                    ZipCompressionMode.entries.firstOrNull { it.name == m }
                } ?: ZipCompressionMode.SMART
                UploadRetrySpec.UrisZip(
                    files = files,
                    request = ZipUploadRequest(
                        chatId = map["chatId"]?.toLongOrNull() ?: 0L,
                        baseName = map["baseName"].orEmpty().ifBlank { "archive" },
                        compressionMode = mode,
                        maxPartBytesOverride = map["maxPart"]?.toLongOrNull(),
                        excludePatterns = map["excl"].orEmpty(),
                        encryption = encSpec,
                        wifiOnly = map["wifi"]?.toBooleanStrictOrNull() ?: false,
                        virtualPath = map["vpath"].orEmpty(),
                    ),
                )
            }
            else -> null
        }
    }

    internal fun encodeKvMap(map: Map<String, String>): String =
        map.entries.joinToString("\n") { (k, v) ->
            "${escapeKv(k)}=${escapeKv(v)}"
        }

    internal fun decodeKvMap(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        raw.split('\n').forEach { line ->
            if (line.isEmpty()) return@forEach
            var eqIdx = -1
            var escaped = false
            for (i in line.indices) {
                val c = line[i]
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '=') {
                    eqIdx = i
                    break
                }
            }
            if (eqIdx > 0) {
                val k = unescapeKv(line.substring(0, eqIdx))
                val v = unescapeKv(line.substring(eqIdx + 1))
                result[k] = v
            }
        }
        return result
    }

    private fun escapeKv(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '\\' -> append("\\\\")
                '=' -> append("\\=")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(ch)
            }
        }
    }

    private fun unescapeKv(raw: String): String = buildString(raw.length) {
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < raw.length) {
                when (raw[i + 1]) {
                    '\\' -> append('\\')
                    '=' -> append('=')
                    'n' -> append('\n')
                    'r' -> append('\r')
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

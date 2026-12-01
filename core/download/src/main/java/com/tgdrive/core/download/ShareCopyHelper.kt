package com.tgdrive.core.download

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.PublicDownloadsExporter
import java.io.File

/**
 * Shared helper for launching Android `ACTION_SEND` / `ACTION_SEND_MULTIPLE` sheets
 * backed by TelegramDrive's FileProvider for one or more local files.
 */
object ShareCopyHelper {

    fun shareFiles(
        uiContext: Context,
        files: List<Pair<File, String?>>,
        chooserTitle: String,
    ): Boolean {
        val valid = files.filter { it.first.isFile && it.first.length() > 0L }
        if (valid.isEmpty()) return false
        return runCatching {
            val uris = ArrayList(
                valid.map { (file, _) ->
                    FileProvider.getUriForFile(
                        uiContext,
                        "${uiContext.packageName}.fileprovider",
                        file,
                    )
                },
            )
            val resolvedMimes = valid.map { (file, mime) ->
                PublicDownloadsExporter.resolveMimeType(file.name, mime)
            }.distinct()
            val commonMime = when {
                resolvedMimes.size == 1 -> resolvedMimes.first()
                resolvedMimes.all { it.startsWith("image/") } -> "image/*"
                resolvedMimes.all { it.startsWith("video/") } -> "video/*"
                resolvedMimes.all { it.startsWith("audio/") } -> "audio/*"
                else -> "*/*"
            }
            val intent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    type = commonMime
                    putExtra(Intent.EXTRA_STREAM, uris.first())
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = commonMime
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            uiContext.startActivity(
                Intent.createChooser(intent, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            true
        }.onFailure {
            Log.w("ShareCopyHelper: shareFiles failed", it)
        }.getOrDefault(false)
    }
}

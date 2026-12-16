package com.tgdrive.feature.browser

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.isHtmlFile
import com.tgdrive.core.common.isTextPreviewable

private val VIDEO_EXTS = setOf("mp4", "m4v", "mkv", "mov", "webm", "avi", "3gp", "ts", "flv")
private val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "wma", "aiff")

/**
 * Shared side-effect router for opening freshly decrypted files inside browser screens
 * (images via inline viewer, video/audio/PDF/text via built-in viewers, or system ACTION_VIEW).
 */
@Composable
internal fun DecryptedFileOpenEffect(
    event: DecryptedOpenEvent?,
    onClearEvent: () -> Unit,
    onOpenImagePath: (String) -> Unit,
    onOpenLocalVideo: (String) -> Unit,
    onPlayLocalAudio: (String, String) -> Unit,
    onOpenLocalPdf: (String, String) -> Unit,
    onOpenLocalText: (String, String) -> Unit,
    onOpenLocalHtml: (String, String) -> Unit = { _, _ -> },
    onNoAppFound: suspend () -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(event?.id) {
        val ev = event ?: return@LaunchedEffect
        onClearEvent()
        val file = ev.outcome.file
        val ext = file.extension.lowercase()
        val isVideo = ev.outcome.mimeType.startsWith("video/", ignoreCase = true) || ext in VIDEO_EXTS
        val isAudio = ev.outcome.mimeType.startsWith("audio/", ignoreCase = true) || ext in AUDIO_EXTS
        val isPdf = ev.outcome.mimeType.equals("application/pdf", ignoreCase = true) || ext == "pdf"
        val isHtml = isHtmlFile(ev.outcome.mimeType, ev.outcome.displayName)
        val isText = isTextPreviewable(ev.outcome.mimeType, ev.outcome.displayName)
        when {
            ev.outcome.mimeType.startsWith("image/", ignoreCase = true) -> {
                onOpenImagePath(file.absolutePath)
            }
            isVideo -> onOpenLocalVideo(file.absolutePath)
            isAudio -> onPlayLocalAudio(file.absolutePath, ev.outcome.displayName)
            isPdf -> onOpenLocalPdf(file.absolutePath, ev.outcome.displayName)
            isHtml -> onOpenLocalHtml(file.absolutePath, ev.outcome.displayName)
            isText -> onOpenLocalText(file.absolutePath, ev.outcome.displayName)
            else -> {
                try {
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file,
                    )
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, ev.outcome.mimeType)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                } catch (t: Throwable) {
                    Log.w("DecryptedFileOpenEffect: failed opening decrypted file", t)
                    onNoAppFound()
                }
            }
        }
    }
}

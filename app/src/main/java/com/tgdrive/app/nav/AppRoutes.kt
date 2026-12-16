package com.tgdrive.app.nav

import androidx.compose.runtime.Immutable
import com.tgdrive.core.datastore.FileFilter
import java.net.URLEncoder

@Immutable
data class MediaNavigationCallbacks(
    val onOpenVideo: (Long, Long) -> Unit = { _, _ -> },
    val onOpenLocalVideo: (String) -> Unit = {},
    val onOpenImage: (Long, Long) -> Unit = { _, _ -> },
    val onOpenTimelineImage: (Long, Long, String?) -> Unit = { chatId, msgId, _ -> onOpenImage(chatId, msgId) },
    val onOpenPdf: (Long, Long) -> Unit = { _, _ -> },
    val onOpenLocalPdf: (String, String) -> Unit = { _, _ -> },
    val onOpenZip: (Long, Long) -> Unit = { _, _ -> },
    val onOpenZipEntry: (Long, Long, String) -> Unit = { chatId, msgId, _ -> onOpenZip(chatId, msgId) },
    val onOpenText: (Long, Long) -> Unit = { _, _ -> },
    val onOpenLocalText: (String, String) -> Unit = { _, _ -> },
    val onOpenHtml: (Long, Long) -> Unit = { _, _ -> },
    val onOpenLocalHtml: (String, String) -> Unit = { _, _ -> },
    val onPlayLocalAudio: (String, String) -> Unit = { _, _ -> },
)

/**
 * Centralized navigation route patterns and URI-safe route builders shared across
 * [RootNavHost] and [MainBottomNav].
 */
object AppRoutes {
    const val ONBOARDING = "onboarding"
    const val AUTH = "auth"
    const val MAIN = "main"
    const val HISTORY = "history"
    const val SYNC_LOG_PATTERN = "synclog/{jobId}"
    const val VIDEO_PATTERN = "video/{msgId}?chatId={chatId}"
    const val LOCAL_VIDEO_PATTERN = "local_video?path={path}"
    const val LOCAL_PDF_PATTERN = "local_pdf?path={path}&title={title}"
    const val LOCAL_TEXT_PATTERN = "local_text?path={path}&title={title}"
    const val LOCAL_HTML_PATTERN = "local_html?path={path}&title={title}"
    const val VAULT = "vault"
    const val PDF_PATTERN = "pdf/{msgId}?chatId={chatId}"
    const val IMAGE_PATTERN = "image/{msgId}?chatId={chatId}&timeline={timeline}&albumId={albumId}"
    const val TEXT_PATTERN = "text/{msgId}?chatId={chatId}"
    const val HTML_PATTERN = "html/{msgId}?chatId={chatId}"
    const val ZIP_HTML_PATTERN = "zip_html/{msgId}?chatId={chatId}&entry={entry}&localZip={localZip}"
    const val ZIP_PATTERN = "zip/{msgId}?chatId={chatId}&entry={entry}"
    const val DOWNLOADS = "downloads"
    const val SETTINGS = "settings"
    const val TRASH = "trash"
    const val FREE_UP_SPACE = "free_up_space"
    const val CACHE_SETTINGS = "cache_settings"
    const val ABOUT = "about"
    const val SMART_RULES = "smart_rules"

    const val ANALYTICS = "analytics"
    const val SEARCH_BASE = "search"
    const val SEARCH_PATTERN = "search?q={q}"
    const val CATEGORY_PATTERN = "category/{filter}"
    const val FOLDER_PATTERN = "folder/{chatId}/{title}?filter={filter}&virtualPath={virtualPath}"

    private val FULLSCREEN_PREFIXES = listOf(
        "video/",
        "local_video",
        "image/",
        "pdf/",
        "local_pdf",
        "text/",
        "local_text",
        "html/",
        "zip_html/",
        "local_html",
    )

    fun isFullscreenMediaRoute(route: String?): Boolean =
        route != null && FULLSCREEN_PREFIXES.any { route.startsWith(it) }

    fun syncLog(jobId: String): String = "synclog/${encodeArg(jobId)}"

    fun video(chatId: Long, msgId: Long): String = "video/$msgId?chatId=$chatId"

    fun localVideo(path: String): String = "local_video?path=${encodeArg(path)}"

    fun localPdf(path: String, title: String): String =
        "local_pdf?path=${encodeArg(path)}&title=${encodeArg(title)}"

    fun localText(path: String, title: String): String =
        "local_text?path=${encodeArg(path)}&title=${encodeArg(title)}"

    fun html(chatId: Long, msgId: Long): String = "html/$msgId?chatId=$chatId"

    fun zipHtml(chatId: Long, msgId: Long, entry: String, localZipPath: String?): String {
        val encEntry = encodeArg(entry)
        val encLocal = encodeArg(localZipPath.orEmpty())
        return "zip_html/$msgId?chatId=$chatId&entry=$encEntry&localZip=$encLocal"
    }

    fun localHtml(path: String, title: String): String =
        "local_html?path=${encodeArg(path)}&title=${encodeArg(title)}"

    fun pdf(chatId: Long, msgId: Long): String = "pdf/$msgId?chatId=$chatId"

    fun image(chatId: Long, msgId: Long): String = "image/$msgId?chatId=$chatId"

    fun timelineImage(chatId: Long, msgId: Long, albumId: String?): String =
        "image/$msgId?chatId=$chatId&timeline=true&albumId=${encodeArg(albumId.orEmpty())}"

    fun text(chatId: Long, msgId: Long): String = "text/$msgId?chatId=$chatId"

    fun zip(chatId: Long, msgId: Long): String = "zip/$msgId?chatId=$chatId"

    fun zipEntry(chatId: Long, zipMsgId: Long, entryPath: String): String =
        "zip/$zipMsgId?chatId=$chatId&entry=${encodeArg(entryPath)}"

    fun search(query: String = ""): String =
        if (query.isBlank()) SEARCH_BASE else "search?q=${encodeArg(query)}"

    fun category(filter: FileFilter): String = "category/${filter.name}"

    fun folder(
        chatId: Long,
        title: String,
        filter: FileFilter? = null,
        virtualPath: String = "",
    ): String {
        val base = "folder/$chatId/${encodeArg(title)}"
        val params = buildList {
            if (filter != null) add("filter=${filter.name}")
            if (virtualPath.isNotBlank()) add("virtualPath=${encodeArg(virtualPath)}")
        }
        return if (params.isEmpty()) base else "$base?${params.joinToString("&")}"
    }

    internal fun encodeArg(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}

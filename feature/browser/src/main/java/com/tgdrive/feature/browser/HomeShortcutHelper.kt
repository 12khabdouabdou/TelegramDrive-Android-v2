package com.tgdrive.feature.browser

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat

/**
 * Requests launcher pinned shortcuts for TelegramDrive folders and files without coupling
 * `:feature:browser` directly to `:app` symbols.
 */
object HomeShortcutHelper {
    private const val EXTRA_SHORTCUT_ROUTE = "shortcut_route"

    fun pinFolderShortcut(
        context: Context,
        chatId: Long,
        title: String,
    ): Boolean = requestPin(
        context = context,
        id = "tgdrive_folder_$chatId",
        label = title.ifBlank { "Folder $chatId" },
        route = "folder:$chatId:${title.ifBlank { "Folder $chatId" }}",
    )

    fun pinSearchQueryShortcut(
        context: Context,
        id: String,
        title: String,
        query: String,
    ): Boolean = requestPin(
        context = context,
        id = "tgdrive_smart_$id",
        label = title.ifBlank { query },
        route = "search:$query",
    )

    fun pinFileShortcut(
        context: Context,
        chatId: Long,
        messageId: Long,
        fileName: String,
    ): Boolean = requestPin(
        context = context,
        id = "tgdrive_file_${chatId}_$messageId",
        label = fileName,
        route = "search:$fileName",
    )

    private fun requestPin(
        context: Context,
        id: String,
        label: String,
        route: String,
    ): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return false
        val intent = Intent(launchIntent).apply {
            action = Intent.ACTION_VIEW
            putExtra(EXTRA_SHORTCUT_ROUTE, route)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val icon = IconCompat.createWithResource(context, android.R.drawable.ic_menu_myplaces)
        val shortcut = ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(label.take(25))
            .setLongLabel(label.take(60))
            .setIcon(icon)
            .setIntent(intent)
            .build()
        return ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }
}

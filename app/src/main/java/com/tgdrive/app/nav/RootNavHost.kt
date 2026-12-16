package com.tgdrive.app.nav

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.tgdrive.app.RootState
import com.tgdrive.app.RootViewModel
import com.tgdrive.app.onboarding.OnboardingScreen
import com.tgdrive.feature.auth.AuthFlow
import com.tgdrive.feature.autobackup.BackupHistoryScreen
import com.tgdrive.feature.autobackup.FreeUpSpaceScreen
import com.tgdrive.feature.autobackup.SyncLogDetailsScreen
import com.tgdrive.feature.browser.TrashScreen
import com.tgdrive.feature.browser.VaultScreen
import com.tgdrive.feature.browser.ZipBrowserScreen
import com.tgdrive.feature.download.DownloadListScreen
import com.tgdrive.feature.player.AudioPlayerScaffold
import com.tgdrive.feature.player.ImagePlayerScreen
import com.tgdrive.feature.player.PdfViewerScreen
import com.tgdrive.feature.player.TextViewerScreen
import com.tgdrive.feature.player.VideoPlayerScreen
import com.tgdrive.feature.player.html.HtmlViewerScreen
import com.tgdrive.feature.settings.AboutScreen
import com.tgdrive.feature.settings.CacheSettingsScreen
import com.tgdrive.feature.settings.SettingsScreen

/**
 * Root navigation host.
 */
@Composable
fun RootNavHost(
    state: RootState,
    rootVm: RootViewModel,
) {
    if (state.isInitializing) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp),
            )
        }
        return
    }

    val nav = rememberNavController()
    val targetRoute = when {
        !state.onboardingCompleted -> AppRoutes.ONBOARDING
        !state.isAuthorized -> AppRoutes.AUTH
        else -> AppRoutes.MAIN
    }
    val initialRoute = remember { targetRoute }

    LaunchedEffect(targetRoute) {
        val current = nav.currentDestination?.route
        val inAuthorizedArea = current != null && current != AppRoutes.ONBOARDING && current != AppRoutes.AUTH
        if (targetRoute == AppRoutes.MAIN && inAuthorizedArea) {
            return@LaunchedEffect
        }
        if (current != targetRoute) {
            nav.navigate(targetRoute) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    LaunchedEffect(state.isAuthorized, state.pendingShortcutRoute) {
        if (!state.isAuthorized) return@LaunchedEffect
        val route = state.pendingShortcutRoute ?: return@LaunchedEffect
        when (route) {
            AppRoutes.VAULT -> {
                rootVm.consumeShortcutRoute()
                nav.navigate(AppRoutes.VAULT) { launchSingleTop = true }
            }
            AppRoutes.DOWNLOADS -> {
                rootVm.consumeShortcutRoute()
                nav.navigate(AppRoutes.DOWNLOADS) { launchSingleTop = true }
            }
            else -> {
                if (nav.currentDestination?.route != AppRoutes.MAIN) {
                    nav.popBackStack(AppRoutes.MAIN, inclusive = false)
                }
            }
        }
    }

    val navContent: @Composable () -> Unit = {
        val mediaNav = MediaNavigationCallbacks(
            onOpenVideo = { chatId, msgId -> nav.navigate(AppRoutes.video(chatId, msgId)) },
            onOpenLocalVideo = { path -> nav.navigate(AppRoutes.localVideo(path)) },
            onOpenImage = { chatId, msgId -> nav.navigate(AppRoutes.image(chatId, msgId)) },
            onOpenTimelineImage = { chatId, msgId, albumId ->
                nav.navigate(AppRoutes.timelineImage(chatId, msgId, albumId))
            },
            onOpenPdf = { chatId, msgId -> nav.navigate(AppRoutes.pdf(chatId, msgId)) },
            onOpenLocalPdf = { path, title -> nav.navigate(AppRoutes.localPdf(path, title)) },
            onOpenZip = { chatId, msgId -> nav.navigate(AppRoutes.zip(chatId, msgId)) },
            onOpenZipEntry = { chatId, zipMsgId, entryPath ->
                nav.navigate(AppRoutes.zipEntry(chatId, zipMsgId, entryPath))
            },
            onOpenText = { chatId, msgId -> nav.navigate(AppRoutes.text(chatId, msgId)) },
            onOpenLocalText = { path, title -> nav.navigate(AppRoutes.localText(path, title)) },
            onOpenHtml = { chatId, msgId -> nav.navigate(AppRoutes.html(chatId, msgId)) },
            onOpenLocalHtml = { path, title -> nav.navigate(AppRoutes.localHtml(path, title)) },
            onPlayLocalAudio = { path, name -> rootVm.playLocalAudio(path, name) },
        )
        NavHost(
            navController = nav,
            startDestination = initialRoute,
            enterTransition = { fadeIn(animationSpec = tween(200)) },
            exitTransition = { fadeOut(animationSpec = tween(180)) },
            popEnterTransition = { fadeIn(animationSpec = tween(200)) },
            popExitTransition = { fadeOut(animationSpec = tween(180)) },
        ) {
            composable(AppRoutes.ONBOARDING) {
                OnboardingScreen(
                    onDone = {
                        val dest = if (state.isAuthorized) AppRoutes.MAIN else AppRoutes.AUTH
                        nav.navigate(dest) {
                            popUpTo(0) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                )
            }
            composable(AppRoutes.AUTH) { AuthFlow() }

            composable(AppRoutes.MAIN) {
                MainBottomNav(
                    rootVm = rootVm,
                    mediaNav = mediaNav,
                    onOpenHistory = { nav.navigate(AppRoutes.HISTORY) },
                    onOpenDownloads = { nav.navigate(AppRoutes.DOWNLOADS) },
                    onOpenSettings = { nav.navigate(AppRoutes.SETTINGS) },
                    onOpenTrash = { nav.navigate(AppRoutes.TRASH) },
                    onOpenFreeUpSpace = { nav.navigate(AppRoutes.FREE_UP_SPACE) },
                    onOpenVault = { nav.navigate(AppRoutes.VAULT) },
                    onOpenSmartRules = { nav.navigate(AppRoutes.SMART_RULES) },
                )
            }

            composable(AppRoutes.HISTORY) {
                BackupHistoryScreen(
                    onBack = { nav.popBackStack() },
                    onOpenDetails = { jobId -> nav.navigate(AppRoutes.syncLog(jobId)) },
                )
            }

            composable(
                AppRoutes.SYNC_LOG_PATTERN,
                arguments = listOf(navArgument("jobId") { type = NavType.StringType }),
            ) { entry ->
                val jobId = entry.arguments?.getString("jobId") ?: return@composable
                SyncLogDetailsScreen(jobId = jobId, onBack = { nav.popBackStack() })
            }

            composable(
                AppRoutes.VIDEO_PATTERN,
                arguments = listOf(
                    navArgument("msgId") { type = NavType.LongType },
                    navArgument("chatId") {
                        type = NavType.LongType
                        defaultValue = 0L
                    },
                ),
            ) { entry ->
                val msgId = entry.arguments?.getLong("msgId") ?: return@composable
                val chatId = entry.arguments?.getLong("chatId") ?: 0L
                VideoPlayerScreen(messageId = msgId, chatId = chatId, onBack = { nav.popBackStack() })
            }

            composable(
                AppRoutes.LOCAL_VIDEO_PATTERN,
                arguments = listOf(
                    navArgument("path") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                ),
            ) { entry ->
                val path = entry.arguments?.getString("path").orEmpty()
                if (path.isBlank()) {
                    LaunchedEffect(Unit) { nav.popBackStack() }
                } else {
                    DisposableEffect(path) {
                        onDispose { rootVm.onTempViewerClosed(path) }
                    }
                    VideoPlayerScreen(
                        messageId = 0L,
                        chatId = 0L,
                        initialLocalPath = path,
                        onBack = {
                            rootVm.onTempViewerClosed(path)
                            nav.popBackStack()
                        },
                    )
                }
            }

            composable(
                AppRoutes.LOCAL_PDF_PATTERN,
                arguments = listOf(
                    navArgument("path") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                    navArgument("title") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                ),
            ) { entry ->
                val path = entry.arguments?.getString("path").orEmpty()
                val title = entry.arguments?.getString("title").orEmpty().takeIf { it.isNotBlank() }
                if (path.isBlank()) {
                    LaunchedEffect(Unit) { nav.popBackStack() }
                } else {
                    DisposableEffect(path) {
                        onDispose { rootVm.onTempViewerClosed(path) }
                    }
                    PdfViewerScreen(
                        messageId = 0L,
                        initialLocalPath = path,
                        initialTitle = title,
                        onBack = {
                            rootVm.onTempViewerClosed(path)
                            nav.popBackStack()
                        },
                    )
                }
            }

            composable(
                AppRoutes.LOCAL_TEXT_PATTERN,
                arguments = listOf(
                    navArgument("path") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                    navArgument("title") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                ),
            ) { entry ->
                val path = entry.arguments?.getString("path").orEmpty()
                val title = entry.arguments?.getString("title").orEmpty().takeIf { it.isNotBlank() }
                if (path.isBlank()) {
                    LaunchedEffect(Unit) { nav.popBackStack() }
                } else {
                    DisposableEffect(path) {
                        onDispose { rootVm.onTempViewerClosed(path) }
                    }
                    TextViewerScreen(
                        messageId = 0L,
                        chatId = 0L,
                        initialLocalPath = path,
                        initialTitle = title,
                        onBack = {
                            rootVm.onTempViewerClosed(path)
                            nav.popBackStack()
                        },
                    )
                }
            }

            composable(AppRoutes.VAULT) {
                VaultScreen(
                    onBack = { nav.popBackStack() },
                    onOpenZip = mediaNav.onOpenZip,
                    onOpenVideo = mediaNav.onOpenVideo,
                    onOpenImage = mediaNav.onOpenImage,
                    onOpenPdf = mediaNav.onOpenPdf,
                    onOpenText = mediaNav.onOpenText,
                    onOpenHtml = mediaNav.onOpenHtml,
                    onOpenLocalVideo = mediaNav.onOpenLocalVideo,
                    onOpenLocalPdf = mediaNav.onOpenLocalPdf,
                    onOpenLocalText = mediaNav.onOpenLocalText,
                    onOpenLocalHtml = mediaNav.onOpenLocalHtml,
                    onPlayLocalAudio = mediaNav.onPlayLocalAudio,
                )
            }

            composable(
                AppRoutes.PDF_PATTERN,
                arguments = listOf(
                    navArgument("msgId") { type = NavType.LongType },
                    navArgument("chatId") {
                        type = NavType.LongType
                        defaultValue = 0L
                    },
                ),
            ) { entry ->
                val msgId = entry.arguments?.getLong("msgId") ?: return@composable
                val chatId = entry.arguments?.getLong("chatId") ?: 0L
                PdfViewerScreen(messageId = msgId, chatId = chatId, onBack = { nav.popBackStack() })
            }

            composable(
                AppRoutes.IMAGE_PATTERN,
                arguments = listOf(
                    navArgument("msgId") { type = NavType.LongType },
                    navArgument("chatId") {
                        type = NavType.LongType
                        defaultValue = 0L
                    },
                    navArgument("timeline") {
                        type = NavType.BoolType
                        defaultValue = false
                    },
                    navArgument("albumId") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                ),
            ) { entry ->
                val msgId = entry.arguments?.getLong("msgId") ?: return@composable
                val chatId = entry.arguments?.getLong("chatId") ?: 0L
                val timeline = entry.arguments?.getBoolean("timeline") ?: false
                val albumId = entry.arguments?.getString("albumId").orEmpty()
                ImagePlayerScreen(
                    messageId = msgId,
                    chatId = chatId,
                    timeline = timeline,
                    albumId = albumId,
                    onOpenVideo = mediaNav.onOpenVideo,
                    onBack = { nav.popBackStack() },
                )
            }

            composable(
                AppRoutes.TEXT_PATTERN,
                arguments = listOf(
                    navArgument("msgId") { type = NavType.LongType },
                    navArgument("chatId") {
                        type = NavType.LongType
                        defaultValue = 0L
                    },
                ),
            ) { entry ->
                val msgId = entry.arguments?.getLong("msgId") ?: return@composable
                val chatId = entry.arguments?.getLong("chatId") ?: 0L
                TextViewerScreen(messageId = msgId, chatId = chatId, onBack = { nav.popBackStack() })
            }

            composable(
                AppRoutes.HTML_PATTERN,
                arguments = listOf(
                    navArgument("msgId") { type = NavType.LongType },
                    navArgument("chatId") {
                        type = NavType.LongType
                        defaultValue = 0L
                    },
                ),
            ) { entry ->
                val msgId = entry.arguments?.getLong("msgId") ?: return@composable
                val chatId = entry.arguments?.getLong("chatId") ?: 0L
                HtmlViewerScreen(
                    chatId = chatId,
                    messageId = msgId,
                    onOpenChannelSource = mediaNav.onOpenText,
                    onOpenLocalSource = mediaNav.onOpenLocalText,
                    onBack = { nav.popBackStack() },
                )
            }

            composable(
                AppRoutes.ZIP_HTML_PATTERN,
                arguments = listOf(
                    navArgument("msgId") { type = NavType.LongType },
                    navArgument("chatId") {
                        type = NavType.LongType
                        defaultValue = 0L
                    },
                    navArgument("entry") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                    navArgument("localZip") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                ),
            ) { entry ->
                val msgId = entry.arguments?.getLong("msgId") ?: return@composable
                val chatId = entry.arguments?.getLong("chatId") ?: 0L
                val entryPath = entry.arguments?.getString("entry").orEmpty()
                val localZip = entry.arguments?.getString("localZip").orEmpty().takeIf { it.isNotBlank() }
                if (entryPath.isBlank()) {
                    LaunchedEffect(Unit) { nav.popBackStack() }
                } else {
                    HtmlViewerScreen(
                        chatId = chatId,
                        zipMessageId = msgId,
                        zipEntryPath = entryPath,
                        localZipPath = localZip,
                        onOpenLocalSource = mediaNav.onOpenLocalText,
                        onBack = { nav.popBackStack() },
                    )
                }
            }

            composable(
                AppRoutes.LOCAL_HTML_PATTERN,
                arguments = listOf(
                    navArgument("path") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                    navArgument("title") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                ),
            ) { entry ->
                val path = entry.arguments?.getString("path").orEmpty()
                val title = entry.arguments?.getString("title").orEmpty().takeIf { it.isNotBlank() }
                if (path.isBlank()) {
                    LaunchedEffect(Unit) { nav.popBackStack() }
                } else {
                    DisposableEffect(path) {
                        onDispose { rootVm.onTempViewerClosed(path) }
                    }
                    HtmlViewerScreen(
                        initialLocalPath = path,
                        initialTitle = title,
                        onOpenLocalSource = mediaNav.onOpenLocalText,
                        onBack = {
                            rootVm.onTempViewerClosed(path)
                            nav.popBackStack()
                        },
                    )
                }
            }

            composable(
                AppRoutes.ZIP_PATTERN,
                arguments = listOf(
                    navArgument("msgId") { type = NavType.LongType },
                    navArgument("chatId") {
                        type = NavType.LongType
                        defaultValue = 0L
                    },
                    navArgument("entry") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                ),
            ) { entry ->
                val msgId = entry.arguments?.getLong("msgId") ?: return@composable
                val chatId = entry.arguments?.getLong("chatId") ?: 0L
                val entryPath = entry.arguments?.getString("entry").orEmpty()
                ZipBrowserScreen(
                    messageId = msgId,
                    chatId = chatId,
                    initialEntryPath = entryPath,
                    onOpenLocalVideo = mediaNav.onOpenLocalVideo,
                    onOpenLocalPdf = mediaNav.onOpenLocalPdf,
                    onOpenLocalText = mediaNav.onOpenLocalText,
                    onOpenLocalHtml = mediaNav.onOpenLocalHtml,
                    onOpenZipHtml = { c, m, e, lz -> nav.navigate(AppRoutes.zipHtml(c, m, e, lz)) },
                    onPlayLocalAudio = mediaNav.onPlayLocalAudio,
                    onBack = { nav.popBackStack() },
                )
            }

            composable(AppRoutes.DOWNLOADS) {
                DownloadListScreen(
                    showBack = true,
                    onBack = { nav.popBackStack() },
                    onOpenLocalVideo = mediaNav.onOpenLocalVideo,
                    onOpenLocalPdf = mediaNav.onOpenLocalPdf,
                    onOpenLocalText = mediaNav.onOpenLocalText,
                    onOpenLocalHtml = mediaNav.onOpenLocalHtml,
                    onPlayLocalAudio = mediaNav.onPlayLocalAudio,
                )
            }

            composable(AppRoutes.SETTINGS) {
                SettingsScreen(
                    showBack = true,
                    onBack = { nav.popBackStack() },
                    onOpenCache = { nav.navigate(AppRoutes.CACHE_SETTINGS) },
                    onOpenAbout = { nav.navigate(AppRoutes.ABOUT) },
                )
            }

            composable(AppRoutes.TRASH) {
                TrashScreen(onBack = { nav.popBackStack() })
            }

            composable(AppRoutes.FREE_UP_SPACE) {
                FreeUpSpaceScreen(onBack = { nav.popBackStack() })
            }

            composable(AppRoutes.CACHE_SETTINGS) {
                CacheSettingsScreen(onBack = { nav.popBackStack() })
            }

            composable(AppRoutes.ABOUT) {
                AboutScreen(onBack = { nav.popBackStack() })
            }

            composable(AppRoutes.SMART_RULES) {
                com.tgdrive.feature.browser.SmartRulesScreen(onBack = { nav.popBackStack() })
            }
        }
    }

    val navBackStackEntry by nav.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val isFullscreenMedia = AppRoutes.isFullscreenMediaRoute(currentRoute)
    AudioPlayerScaffold(
        showMiniPlayer = state.isAuthorized && currentRoute != AppRoutes.MAIN && !isFullscreenMedia,
        content = navContent,
    )

    if (state.isAuthorized && state.pendingShareUris.isNotEmpty()) {
        ShareUploadSheet(
            count = state.pendingShareUris.size,
            folders = state.shareFolders,
            inProgress = state.shareUploadInProgress,
            message = state.shareUploadMessage,
            defaultWifiOnly = state.manualUploadWifiOnly,
            hasSavedPassphrase = state.hasSavedPassphrase,
            onSavePassphrase = rootVm::saveVaultPassphrase,
            onConfirm = rootVm::confirmShareUpload,
            onDismiss = rootVm::cancelShareUpload,
        )
    }
}

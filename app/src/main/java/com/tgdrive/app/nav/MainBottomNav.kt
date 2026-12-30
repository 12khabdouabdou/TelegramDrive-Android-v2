package com.tgdrive.app.nav

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.tgdrive.app.R
import com.tgdrive.app.RootViewModel
import com.tgdrive.app.ShareTargetFolder
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.datastore.FileFilter
import com.tgdrive.core.download.UploadFileItem
import com.tgdrive.core.ui.UploadSecuritySection
import com.tgdrive.core.ui.ZipCompressionModeRow
import com.tgdrive.core.ui.rememberUploadSecurityState
import com.tgdrive.core.zip.ZipCompressionMode
import com.tgdrive.designsystem.components.GlassPanel
import com.tgdrive.designsystem.components.MidnightGradientButton
import com.tgdrive.designsystem.components.MidnightSheetHeader
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.delay
import com.tgdrive.feature.autobackup.AutoBackupScreen
import com.tgdrive.feature.browser.CategoryFilesScreen
import com.tgdrive.feature.browser.FolderScreen
import com.tgdrive.feature.browser.FoldersManagementScreen
import com.tgdrive.feature.browser.GlobalSearchScreen
import com.tgdrive.feature.browser.HomeScreen
import com.tgdrive.feature.browser.PhotosTimelineScreen
import com.tgdrive.feature.browser.analytics.StorageAnalyticsScreen
import com.tgdrive.feature.download.DownloadListScreen
import com.tgdrive.feature.player.MiniAudioPlayerBar

private enum class Tab(val route: String, val labelRes: Int) {
    HOME("tab/home", R.string.tab_home),
    PHOTOS("tab/photos", R.string.tab_photos),
    FOLDERS("tab/folders", R.string.tab_folders),
    TRANSFERS("tab/transfers", R.string.tab_transfers),
    BACKUP("tab/backup", R.string.tab_backup),
}

private fun tabIcon(tab: Tab, selected: Boolean): ImageVector = when (tab) {
    Tab.HOME -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
    Tab.PHOTOS -> if (selected) Icons.Filled.PhotoLibrary else Icons.Outlined.PhotoLibrary
    Tab.FOLDERS -> if (selected) Icons.Filled.Folder else Icons.Outlined.Folder
    Tab.TRANSFERS -> Icons.Filled.SwapVert
    Tab.BACKUP -> if (selected) Icons.Filled.CloudUpload else Icons.Outlined.CloudUpload
}

@Immutable
private data class NavScaffoldArgs(
    val hostModifier: Modifier,
    val currentRoute: String,
    val isTopLevelTab: Boolean,
    val useNavRail: Boolean,
    val activeTransferCount: Int,
)

private fun navigateToTab(nav: NavHostController, route: String) {
    nav.navigate(route) {
        popUpTo(nav.graph.startDestinationId) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainBottomNav(
    rootVm: RootViewModel,
    onOpenVideo: (Long, Long) -> Unit,
    onOpenLocalVideo: (String) -> Unit = {},
    onOpenLocalPdf: (String, String) -> Unit = { _, _ -> },
    onOpenLocalText: (String, String) -> Unit = { _, _ -> },
    onOpenLocalHtml: (String, String) -> Unit = { _, _ -> },
    onPlayLocalAudio: (String, String) -> Unit = { _, _ -> },
    onOpenImage: (Long, Long) -> Unit = { _, _ -> },
    onOpenTimelineImage: (Long, Long, String?) -> Unit = { chatId, msgId, _ -> onOpenImage(chatId, msgId) },
    onOpenPdf: (Long, Long) -> Unit = { _, _ -> },
    onOpenZip: (Long, Long) -> Unit = { _, _ -> },
    onOpenZipEntry: (Long, Long, String) -> Unit = { chatId, msgId, _ -> onOpenZip(chatId, msgId) },
    onOpenText: (Long, Long) -> Unit = { _, _ -> },
    onOpenHtml: (Long, Long) -> Unit = { _, _ -> },
    onOpenHistory: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenTrash: () -> Unit = {},
    onOpenFreeUpSpace: () -> Unit = {},
    onOpenVault: () -> Unit = {},
    onOpenSmartRules: () -> Unit = {},
) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route ?: Tab.HOME.route
    val isTopLevelTab = Tab.entries.any { it.route == current }
    val useNavRail = LocalConfiguration.current.screenWidthDp >= 600
    val rootState by rootVm.state.collectAsStateWithLifecycle()

    LaunchedEffect(rootState.pendingShortcutRoute, rootState.shareFolders) {
        val route = rootState.pendingShortcutRoute ?: return@LaunchedEffect
        when {
            route == "vault" -> {
                rootVm.consumeShortcutRoute()
                onOpenVault()
            }
            route == "downloads" -> {
                rootVm.consumeShortcutRoute()
                onOpenDownloads()
            }
            route == "scan" || route == "upload" -> {
                val savedTarget = rootState.shareFolders.firstOrNull { it.chatId != 0L }
                if (savedTarget != null) {
                    rootVm.consumeShortcutRoute()
                    nav.navigate("folder/${savedTarget.chatId}/${Uri.encode(savedTarget.title)}")
                } else {
                    delay(2_500L)
                    rootVm.consumeShortcutRoute()
                    navigateToTab(nav, Tab.HOME.route)
                }
            }
            else -> {
                rootVm.consumeShortcutRoute()
                when {
                    route == "search" -> nav.navigate("search")
                    route.startsWith("search:") -> {
                        val q = route.removePrefix("search:").trim()
                        if (q.isNotEmpty()) nav.navigate("search?q=${Uri.encode(q)}") else nav.navigate("search")
                    }
                    route == "transfers" -> navigateToTab(nav, Tab.TRANSFERS.route)
                    route == "folders" -> navigateToTab(nav, Tab.FOLDERS.route)
                    route == "backup" -> navigateToTab(nav, Tab.BACKUP.route)
                    route.startsWith("folder:") -> {
                        val rest = route.removePrefix("folder:")
                        val cid = rest.substringBefore(':').toLongOrNull()
                        val title = rest.substringAfter(':', "Folder")
                        if (cid != null) {
                            nav.navigate("folder/$cid/${Uri.encode(title)}")
                        } else {
                            navigateToTab(nav, Tab.FOLDERS.route)
                        }
                    }
                }
            }
        }
    }

    val haptic = LocalHapticFeedback.current
    val onOpenVideoState by rememberUpdatedState(onOpenVideo)
    val onOpenLocalVideoState by rememberUpdatedState(onOpenLocalVideo)
    val onOpenLocalPdfState by rememberUpdatedState(onOpenLocalPdf)
    val onOpenLocalTextState by rememberUpdatedState(onOpenLocalText)
    val onOpenLocalHtmlState by rememberUpdatedState(onOpenLocalHtml)
    val onPlayLocalAudioState by rememberUpdatedState(onPlayLocalAudio)
    val onOpenImageState by rememberUpdatedState(onOpenImage)
    val onOpenTimelineImageState by rememberUpdatedState(onOpenTimelineImage)
    val onOpenPdfState by rememberUpdatedState(onOpenPdf)
    val onOpenZipState by rememberUpdatedState(onOpenZip)
    val onOpenZipEntryState by rememberUpdatedState(onOpenZipEntry)
    val onOpenTextState by rememberUpdatedState(onOpenText)
    val onOpenHtmlState by rememberUpdatedState(onOpenHtml)
    val onOpenHistoryState by rememberUpdatedState(onOpenHistory)
    val onOpenSettingsState by rememberUpdatedState(onOpenSettings)
    val onOpenTrashState by rememberUpdatedState(onOpenTrash)
    val onOpenFreeUpSpaceState by rememberUpdatedState(onOpenFreeUpSpace)
    val onOpenVaultState by rememberUpdatedState(onOpenVault)
    val onOpenSmartRulesState by rememberUpdatedState(onOpenSmartRules)

    val openCategory: (FileFilter) -> Unit = { filter ->
        if (filter == FileFilter.IMAGES) {
            navigateToTab(nav, Tab.PHOTOS.route)
        } else {
            nav.navigate("category/${filter.name}")
        }
    }

    val scaffoldContent = remember {
        movableContentOf<NavScaffoldArgs> { args ->
            Scaffold(
            modifier = args.hostModifier,
            containerColor = Color.Transparent,
            bottomBar = {
                if (args.useNavRail) {
                    MiniAudioPlayerBar(includeNavBarPadding = true)
                } else {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        MiniAudioPlayerBar(includeNavBarPadding = !args.isTopLevelTab)
                        if (args.isTopLevelTab) {
                            CompactBottomBar(
                                currentRoute = args.currentRoute,
                                activeTransferCount = args.activeTransferCount,
                                onSelectTab = { route ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    navigateToTab(nav, route)
                                },
                            )
                        }
                    }
                }
            },
        ) { padding ->
        NavHost(
            navController = nav,
            startDestination = Tab.HOME.route,
            modifier = Modifier
                .padding(padding)
                .consumeWindowInsets(padding),
        ) {
            composable(Tab.HOME.route) {
                HomeScreen(
                    onOpenFolder = { chatId, title ->
                        nav.navigate("folder/$chatId/${Uri.encode(title)}")
                    },
                    onOpenVideo = { c, m -> onOpenVideoState(c, m) },
                    onOpenImage = { c, m -> onOpenImageState(c, m) },
                    onOpenPdf = { c, m -> onOpenPdfState(c, m) },
                    onOpenZip = { c, m -> onOpenZipState(c, m) },
                    onOpenText = { c, m -> onOpenTextState(c, m) },
                    onOpenHtml = { c, m -> onOpenHtmlState(c, m) },
                    onOpenLocalVideo = { p -> onOpenLocalVideoState(p) },
                    onOpenLocalPdf = { p, t -> onOpenLocalPdfState(p, t) },
                    onOpenLocalText = { p, t -> onOpenLocalTextState(p, t) },
                    onOpenLocalHtml = { p, t -> onOpenLocalHtmlState(p, t) },
                    onPlayLocalAudio = { p, n -> onPlayLocalAudioState(p, n) },
                    onOpenAnalytics = { nav.navigate("analytics") },
                    onOpenSearch = { nav.navigate("search") },
                    onOpenCategory = openCategory,
                    onOpenCategoryFolder = { chatId, title, filter ->
                        nav.navigate("folder/$chatId/${Uri.encode(title)}?filter=${filter.name}")
                    },
                    onOpenSettings = { onOpenSettingsState() },
                    onOpenTrash = { onOpenTrashState() },
                    onOpenFreeUpSpace = { onOpenFreeUpSpaceState() },
                    onOpenVault = { onOpenVaultState() },
                    onOpenSmartRules = { onOpenSmartRulesState() },
                    onOpenSearchQuery = { q -> nav.navigate("search?q=${Uri.encode(q)}") },
                )
            }
            composable(Tab.PHOTOS.route) {
                PhotosTimelineScreen(
                    onOpenImage = { c, m -> onOpenImageState(c, m) },
                    onOpenVideo = { c, m -> onOpenVideoState(c, m) },
                    onOpenSearch = { nav.navigate("search") },
                    onOpenSettings = { onOpenSettingsState() },
                    onOpenTimelineImage = { c, m, a -> onOpenTimelineImageState(c, m, a) },
                    onOpenFreeUpSpace = { onOpenFreeUpSpaceState() },
                    onOpenAutoBackup = { navigateToTab(nav, Tab.BACKUP.route) },
                    onOpenSmartRules = { onOpenSmartRulesState() },
                )
            }
            composable(Tab.TRANSFERS.route) {
                DownloadListScreen(
                    showBack = false,
                    onBack = { nav.popBackStack() },
                    onOpenLocalVideo = { p -> onOpenLocalVideoState(p) },
                    onOpenLocalPdf = { p, t -> onOpenLocalPdfState(p, t) },
                    onOpenLocalText = { p, t -> onOpenLocalTextState(p, t) },
                    onOpenLocalHtml = { p, t -> onOpenLocalHtmlState(p, t) },
                    onPlayLocalAudio = { p, n -> onPlayLocalAudioState(p, n) },
                )
            }
            composable(Tab.FOLDERS.route) {
                FoldersManagementScreen(
                    onOpenFolder = { chatId, title ->
                        nav.navigate("folder/$chatId/${Uri.encode(title)}")
                    },
                    onOpenTrash = { onOpenTrashState() },
                )
            }
            composable(Tab.BACKUP.route) {
                AutoBackupScreen(
                    onOpenHistory = { onOpenHistoryState() },
                    onOpenFreeUpSpace = { onOpenFreeUpSpaceState() },
                    onOpenSmartRules = { onOpenSmartRulesState() },
                )
            }

            composable("analytics") {
                StorageAnalyticsScreen(
                    onBack = { nav.popBackStack() },
                    onOpenFolder = { chatId, title ->
                        nav.navigate("folder/$chatId/${Uri.encode(title)}")
                    },
                    onOpenCategory = openCategory,
                )
            }

            composable(
                "search?q={q}",
                arguments = listOf(navArgument("q") { defaultValue = "" }),
            ) { entry ->
                val initQ = entry.arguments?.getString("q").orEmpty()
                GlobalSearchScreen(
                    initialQuery = initQ,
                    onBack = { nav.popBackStack() },
                    onOpenFolder = { chatId, folderTitle ->
                        nav.navigate("folder/$chatId/${Uri.encode(folderTitle)}")
                    },
                    onOpenFolderSubpath = { chatId, folderTitle, virtualPath ->
                        val vpQuery = if (virtualPath.isNotBlank()) {
                            "?virtualPath=${Uri.encode(virtualPath)}"
                        } else {
                            ""
                        }
                        nav.navigate("folder/$chatId/${Uri.encode(folderTitle)}$vpQuery")
                    },
                    onOpenVideo = { c, m -> onOpenVideoState(c, m) },
                    onOpenImage = { c, m -> onOpenImageState(c, m) },
                    onOpenPdf = { c, m -> onOpenPdfState(c, m) },
                    onOpenZip = { c, m -> onOpenZipState(c, m) },
                    onOpenText = { c, m -> onOpenTextState(c, m) },
                    onOpenHtml = { c, m -> onOpenHtmlState(c, m) },
                    onOpenZipEntry = { c, m, e -> onOpenZipEntryState(c, m, e) },
                    onOpenLocalVideo = { p -> onOpenLocalVideoState(p) },
                    onOpenLocalPdf = { p, t -> onOpenLocalPdfState(p, t) },
                    onOpenLocalText = { p, t -> onOpenLocalTextState(p, t) },
                    onOpenLocalHtml = { p, t -> onOpenLocalHtmlState(p, t) },
                    onPlayLocalAudio = { p, n -> onPlayLocalAudioState(p, n) },
                )
            }

            composable(
                "category/{filter}",
                arguments = listOf(navArgument("filter") { type = NavType.StringType }),
            ) { entry ->
                val raw = entry.arguments?.getString("filter").orEmpty()
                val filter = runCatching { FileFilter.valueOf(raw) }.getOrNull() ?: FileFilter.VIDEOS
                CategoryFilesScreen(
                    filter = filter,
                    onBack = { nav.popBackStack() },
                    onOpenVideo = { c, m -> onOpenVideoState(c, m) },
                    onOpenImage = { c, m -> onOpenImageState(c, m) },
                    onOpenPdf = { c, m -> onOpenPdfState(c, m) },
                    onOpenZip = { c, m -> onOpenZipState(c, m) },
                    onOpenText = { c, m -> onOpenTextState(c, m) },
                    onOpenHtml = { c, m -> onOpenHtmlState(c, m) },
                    onOpenFolder = { chatId, folderTitle ->
                        nav.navigate("folder/$chatId/${Uri.encode(folderTitle)}")
                    },
                    onOpenLocalVideo = { p -> onOpenLocalVideoState(p) },
                    onOpenLocalPdf = { p, t -> onOpenLocalPdfState(p, t) },
                    onOpenLocalText = { p, t -> onOpenLocalTextState(p, t) },
                    onOpenLocalHtml = { p, t -> onOpenLocalHtmlState(p, t) },
                    onPlayLocalAudio = { p, n -> onPlayLocalAudioState(p, n) },
                )
            }

            composable(
                "folder/{chatId}/{title}?filter={filter}&virtualPath={virtualPath}",
                arguments = listOf(
                    navArgument("chatId") { type = NavType.LongType },
                    navArgument("title") { type = NavType.StringType },
                    navArgument("filter") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                    navArgument("virtualPath") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                ),
            ) { entry ->
                val chatId = entry.arguments?.getLong("chatId") ?: return@composable
                val title = entry.arguments?.getString("title").orEmpty()
                val filterName = entry.arguments?.getString("filter").orEmpty()
                val initialFilter = runCatching { FileFilter.valueOf(filterName) }.getOrNull()
                val initialVirtualPath = entry.arguments?.getString("virtualPath").orEmpty()
                FolderScreen(
                    chatId = chatId,
                    title = title,
                    initialFilter = initialFilter,
                    initialVirtualPath = initialVirtualPath,
                    onOpenVideo = { c, m -> onOpenVideoState(c, m) },
                    onOpenLocalVideo = { p -> onOpenLocalVideoState(p) },
                    onOpenLocalPdf = { p, t -> onOpenLocalPdfState(p, t) },
                    onOpenLocalText = { p, t -> onOpenLocalTextState(p, t) },
                    onOpenLocalHtml = { p, t -> onOpenLocalHtmlState(p, t) },
                    onPlayLocalAudio = { p, n -> onPlayLocalAudioState(p, n) },
                    onOpenImage = { c, m -> onOpenImageState(c, m) },
                    onOpenPdf = { c, m -> onOpenPdfState(c, m) },
                    onOpenZip = { c, m -> onOpenZipState(c, m) },
                    onOpenText = { c, m -> onOpenTextState(c, m) },
                    onOpenHtml = { c, m -> onOpenHtmlState(c, m) },
                    onOpenTransfers = { navigateToTab(nav, Tab.TRANSFERS.route) },
                    onBack = { nav.popBackStack() },
                )
            }
        }
    }
    }
    }

    if (useNavRail && isTopLevelTab) {
        Row(
            modifier = Modifier.fillMaxSize(),
        ) {
            NavigationRail(
                containerColor = com.tgdrive.designsystem.components.TgGlass.surfaceColor,
                modifier = Modifier
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                Spacer(Modifier.height(12.dp))
                Tab.entries.forEach { tab ->
                    val isSelected = current == tab.route
                    val label = stringResource(tab.labelRes)
                    NavigationRailItem(
                        selected = isSelected,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            navigateToTab(nav, tab.route)
                        },
                        icon = {
                            TabBadgeIcon(
                                tab = tab,
                                selected = isSelected,
                                activeTransferCount = rootState.activeTransferCount,
                                tint = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        },
                        label = {
                            Text(
                                text = label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        alwaysShowLabel = true,
                        colors = NavigationRailItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    )
                }
            }
            VerticalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
            scaffoldContent(
                NavScaffoldArgs(
                    hostModifier = Modifier.weight(1f),
                    currentRoute = current,
                    isTopLevelTab = isTopLevelTab,
                    useNavRail = useNavRail,
                    activeTransferCount = rootState.activeTransferCount,
                ),
            )
        }
    } else {
        scaffoldContent(
            NavScaffoldArgs(
                hostModifier = Modifier.fillMaxSize(),
                currentRoute = current,
                isTopLevelTab = isTopLevelTab,
                useNavRail = useNavRail,
                activeTransferCount = rootState.activeTransferCount,
            ),
        )
    }
}

@Composable
private fun TabBadgeIcon(
    tab: Tab,
    selected: Boolean,
    activeTransferCount: Int,
    tint: Color,
) {
    if (tab == Tab.TRANSFERS && activeTransferCount > 0) {
        BadgedBox(
            badge = {
                Badge(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Text(
                        text = if (activeTransferCount > 99) "99+" else activeTransferCount.toString(),
                        style = TgTypography.Display.labelSmall.copy(fontFeatureSettings = "tnum"),
                    )
                }
            },
        ) {
            Icon(
                imageVector = tabIcon(tab, selected),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(21.dp),
            )
        }
    } else {
        Icon(
            imageVector = tabIcon(tab, selected),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(21.dp),
        )
    }
}

@Composable
private fun CompactBottomBar(
    currentRoute: String,
    activeTransferCount: Int,
    onSelectTab: (String) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        androidx.compose.material3.Surface(
            shape = TgShapes.Pill,
            color = com.tgdrive.designsystem.components.TgGlass.elevatedSurfaceColor,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                com.tgdrive.designsystem.components.TgGlass.borderBrush,
            ),
            shadowElevation = 10.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 62.dp)
                    .padding(horizontal = 6.dp, vertical = 5.dp)
                    .selectableGroup(),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tab.entries.forEach { tab ->
                    val isSelected = currentRoute == tab.route
                    val label = stringResource(tab.labelRes)
                    val iconTint = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    val labelColor = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .clip(TgShapes.Pill)
                            .background(
                                if (isSelected) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                } else {
                                    Color.Transparent
                                },
                            )
                            .selectable(
                                selected = isSelected,
                                role = Role.Tab,
                                onClick = { onSelectTab(tab.route) },
                            )
                            .padding(horizontal = 4.dp, vertical = 5.dp),
                    ) {
                        TabBadgeIcon(
                            tab = tab,
                            selected = isSelected,
                            activeTransferCount = activeTransferCount,
                            tint = iconTint,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = label,
                            style = TgTypography.Display.labelSmall,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = labelColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShareUploadSheet(
    count: Int,
    items: List<UploadFileItem> = emptyList(),
    folders: List<ShareTargetFolder>,
    inProgress: Boolean,
    message: String?,
    defaultWifiOnly: Boolean = false,
    hasSavedPassphrase: Boolean = false,
    onSavePassphrase: ((String) -> Unit)? = null,
    onConfirm: (
        targetChatId: Long?,
        packAsZip: Boolean,
        zipName: String?,
        zipPassword: String?,
        encryptFiles: Boolean,
        useSavedPassphrase: Boolean,
        compressionMode: ZipCompressionMode,
        wifiOnly: Boolean,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedChatId by remember {
        mutableLongStateOf(folders.firstOrNull()?.chatId ?: 0L)
    }
    LaunchedEffect(folders) {
        if (folders.isNotEmpty() && (selectedChatId == 0L || folders.none { it.chatId == selectedChatId })) {
            selectedChatId = folders.first().chatId
        }
    }
    var packAsZip by remember { mutableStateOf(false) }
    var zipName by remember { mutableStateOf("") }
    var compressionMode by remember { mutableStateOf(ZipCompressionMode.SMART) }
    val security = rememberUploadSecurityState(
        defaultWifiOnly = defaultWifiOnly,
        hasSavedPassphrase = hasSavedPassphrase,
    )
    val errEmptyPwd = stringResource(com.tgdrive.core.ui.R.string.upload_zip_error_empty_password)
    val errMismatch = stringResource(com.tgdrive.core.ui.R.string.upload_zip_error_mismatch)
    val errShort = stringResource(com.tgdrive.core.ui.R.string.upload_zip_error_short)
    val errSaveShort = stringResource(com.tgdrive.core.ui.R.string.upload_encrypt_error_passvault_short)

    fun submit() {
        if (inProgress) return
        if (!security.validate(errEmptyPwd, errMismatch, errShort, errSaveShort)) return
        val trimmedPass = security.effectiveCustomPassphrase()
        if (trimmedPass != null && security.saveAsPassVault) {
            onSavePassphrase?.invoke(trimmedPass)
        }
        onConfirm(
            selectedChatId.takeIf { it != 0L },
            packAsZip,
            zipName.trim().takeIf { it.isNotBlank() },
            trimmedPass,
            security.encrypt,
            security.encrypt && security.useSavedPassphrase,
            compressionMode,
            security.wifiOnly,
        )
    }

    ModalBottomSheet(
        onDismissRequest = { if (!inProgress) onDismiss() },
        sheetState = sheetState,
        shape = TgShapes.BottomSheet,
        containerColor = TgGlass.sheetContainerColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MidnightSheetHeader(
                title = if (count == 1) {
                    stringResource(R.string.share_upload_title_one)
                } else {
                    stringResource(R.string.share_upload_title_many, count)
                },
                icon = Icons.Filled.CloudUpload,
            )
            GlassPanel(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (items.isEmpty()) {
                        Text(
                            text = "Resolving files…",
                            style = TgTypography.Display.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        items.take(4).forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = item.displayName,
                                    style = TgTypography.Display.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                val sizeLabel = item.sizeBytes.takeIf { it > 0L }?.toHumanSize().orEmpty()
                                if (sizeLabel.isNotEmpty()) {
                                    Text(
                                        text = sizeLabel,
                                        style = TgTypography.Caption,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        if (items.size > 4) {
                            Text(
                                text = "+${items.size - 4} more",
                                style = TgTypography.Caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Text(
                stringResource(R.string.share_pick_destination),
                style = TgTypography.Display.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (folders.isEmpty()) {
                Text(
                    if (count == 1) {
                        stringResource(R.string.share_upload_body_one)
                    } else {
                        stringResource(R.string.share_upload_body_many, count)
                    },
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                GlassPanel(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .selectableGroup()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        folders.forEach { folder ->
                            val selected = selectedChatId == folder.chatId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(TgShapes.Large)
                                    .selectable(
                                        selected = selected,
                                        enabled = !inProgress,
                                        role = Role.RadioButton,
                                        onClick = { selectedChatId = folder.chatId },
                                    )
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = selected,
                                    enabled = !inProgress,
                                    onClick = null,
                                )
                                Text(
                                    text = folder.title,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(TgShapes.Large)
                    .toggleable(
                        value = packAsZip,
                        enabled = !inProgress,
                        role = Role.Checkbox,
                        onValueChange = { packAsZip = it },
                    )
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = packAsZip,
                    enabled = !inProgress,
                    onCheckedChange = null,
                )
                Text(
                    text = stringResource(R.string.share_pack_zip),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            if (packAsZip) {
                OutlinedTextField(
                    value = zipName,
                    onValueChange = { zipName = it },
                    label = { Text(stringResource(R.string.share_zip_name_label)) },
                    suffix = { Text(".zip") },
                    singleLine = true,
                    shape = TgShapes.Large,
                    keyboardOptions = KeyboardOptions(
                        imeAction = if (security.encrypt && !security.useSavedPassphrase) {
                            ImeAction.Next
                        } else {
                            ImeAction.Done
                        },
                    ),
                    enabled = !inProgress,
                    modifier = Modifier.fillMaxWidth(),
                )
                ZipCompressionModeRow(
                    selected = compressionMode,
                    onSelect = { compressionMode = it },
                    title = stringResource(R.string.share_zip_compression_mode),
                    enabled = !inProgress,
                )
            }

            UploadSecuritySection(
                state = security,
                hasSavedPassphrase = hasSavedPassphrase,
                canSavePassphrase = onSavePassphrase != null,
                encryptTitle = stringResource(R.string.share_encrypt_files),
                encryptSubtitle = null,
                enabled = !inProgress,
                onSubmit = ::submit,
            )

            if (inProgress) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(TgShapes.Pill),
                )
            }
            if (message != null) {
                Text(
                    message,
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onDismiss,
                    enabled = !inProgress,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.cancel))
                }
                Spacer(Modifier.width(8.dp))
                MidnightGradientButton(
                    text = stringResource(R.string.share_upload_action),
                    enabled = !inProgress,
                    loading = inProgress,
                    leadingIcon = Icons.Filled.CloudUpload,
                    onClick = ::submit,
                )
            }
        }
    }
}

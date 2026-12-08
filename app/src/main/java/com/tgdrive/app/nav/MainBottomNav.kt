package com.tgdrive.app.nav

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import com.tgdrive.app.R
import com.tgdrive.app.RootViewModel
import com.tgdrive.app.ShareTargetFolder
import com.tgdrive.core.datastore.FileFilter
import com.tgdrive.core.zip.ZipCompressionMode
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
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
    mainNav: NavHostController,
    onOpenVideo: (Long, Long) -> Unit,
    onOpenLocalVideo: (String) -> Unit = {},
    onOpenLocalPdf: (String, String) -> Unit = { _, _ -> },
    onOpenLocalText: (String, String) -> Unit = { _, _ -> },
    onPlayLocalAudio: (String, String) -> Unit = { _, _ -> },
    onOpenImage: (Long, Long) -> Unit = { _, _ -> },
    onOpenTimelineImage: (Long, Long, String?) -> Unit = { chatId, msgId, _ -> onOpenImage(chatId, msgId) },
    onOpenPdf: (Long, Long) -> Unit = { _, _ -> },
    onOpenZip: (Long) -> Unit = {},
    onOpenZipEntry: (Long, Long, String) -> Unit = { _, msgId, _ -> onOpenZip(msgId) },
    onOpenText: (Long, Long) -> Unit = { _, _ -> },
    onOpenHistory: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onOpenCacheSettings: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenTrash: () -> Unit = {},
    onOpenFreeUpSpace: () -> Unit = {},
    onOpenVault: () -> Unit = {},
    onOpenSmartRules: () -> Unit = {},
) {
    val nav = mainNav
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route ?: Tab.HOME.route
    val isTopLevelTab = Tab.entries.any { it.route == current }
    val useNavRail = LocalConfiguration.current.screenWidthDp >= 600
    val rootState by rootVm.state.collectAsStateWithLifecycle()

    androidx.compose.runtime.LaunchedEffect(rootState.pendingShortcutRoute) {
        val route = rootState.pendingShortcutRoute ?: return@LaunchedEffect
        rootVm.consumeShortcutRoute()
        when {
            route == "vault" -> onOpenVault()
            route == "downloads" -> onOpenDownloads()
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
            route == "scan" || route == "upload" -> {
                val savedTarget = rootState.shareFolders.firstOrNull { it.chatId != 0L }
                if (savedTarget != null) {
                    nav.navigate("folder/${savedTarget.chatId}/${Uri.encode(savedTarget.title)}")
                } else {
                    navigateToTab(nav, Tab.HOME.route)
                }
            }
        }
    }

    val haptic = LocalHapticFeedback.current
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
            containerColor = MaterialTheme.colorScheme.background,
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
                    onOpenVideo = onOpenVideo,
                    onOpenImage = onOpenImage,
                    onOpenPdf = onOpenPdf,
                    onOpenZip = onOpenZip,
                    onOpenText = onOpenText,
                    onOpenLocalVideo = onOpenLocalVideo,
                    onOpenLocalPdf = onOpenLocalPdf,
                    onOpenLocalText = onOpenLocalText,
                    onPlayLocalAudio = onPlayLocalAudio,
                    onOpenAnalytics = { nav.navigate("analytics") },
                    onOpenSearch = { nav.navigate("search") },
                    onOpenCategory = openCategory,
                    onOpenCategoryFolder = { chatId, title, filter ->
                        nav.navigate("folder/$chatId/${Uri.encode(title)}?filter=${filter.name}")
                    },
                    onOpenSettings = onOpenSettings,
                    onOpenTrash = onOpenTrash,
                    onOpenFreeUpSpace = onOpenFreeUpSpace,
                    onOpenVault = onOpenVault,
                    onOpenSmartRules = onOpenSmartRules,
                    onOpenSearchQuery = { q -> nav.navigate("search?q=${Uri.encode(q)}") },
                )
            }
            composable(Tab.PHOTOS.route) {
                PhotosTimelineScreen(
                    onOpenImage = onOpenImage,
                    onOpenVideo = onOpenVideo,
                    onOpenSearch = { nav.navigate("search") },
                    onOpenSettings = onOpenSettings,
                    onOpenTimelineImage = onOpenTimelineImage,
                    onOpenFreeUpSpace = onOpenFreeUpSpace,
                    onOpenAutoBackup = { navigateToTab(nav, Tab.BACKUP.route) },
                    onOpenSmartRules = onOpenSmartRules,
                )
            }
            composable(Tab.TRANSFERS.route) {
                DownloadListScreen(
                    showBack = false,
                    onBack = { nav.popBackStack() },
                    onOpenLocalVideo = onOpenLocalVideo,
                    onOpenLocalPdf = onOpenLocalPdf,
                    onOpenLocalText = onOpenLocalText,
                    onPlayLocalAudio = onPlayLocalAudio,
                )
            }
            composable(Tab.FOLDERS.route) {
                FoldersManagementScreen(
                    onOpenFolder = { chatId, title ->
                        nav.navigate("folder/$chatId/${Uri.encode(title)}")
                    },
                    onOpenTrash = onOpenTrash,
                )
            }
            composable(Tab.BACKUP.route) {
                AutoBackupScreen(
                    onOpenHistory = onOpenHistory,
                    onOpenFreeUpSpace = onOpenFreeUpSpace,
                    onOpenSmartRules = onOpenSmartRules,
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
                    onOpenVideo = onOpenVideo,
                    onOpenImage = onOpenImage,
                    onOpenPdf = onOpenPdf,
                    onOpenZip = onOpenZip,
                    onOpenText = onOpenText,
                    onOpenZipEntry = onOpenZipEntry,
                    onOpenLocalVideo = onOpenLocalVideo,
                    onOpenLocalPdf = onOpenLocalPdf,
                    onOpenLocalText = onOpenLocalText,
                    onPlayLocalAudio = onPlayLocalAudio,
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
                    onOpenVideo = onOpenVideo,
                    onOpenImage = onOpenImage,
                    onOpenPdf = onOpenPdf,
                    onOpenZip = onOpenZip,
                    onOpenText = onOpenText,
                    onOpenFolder = { chatId, folderTitle ->
                        nav.navigate("folder/$chatId/${Uri.encode(folderTitle)}")
                    },
                    onOpenLocalVideo = onOpenLocalVideo,
                    onOpenLocalPdf = onOpenLocalPdf,
                    onOpenLocalText = onOpenLocalText,
                    onPlayLocalAudio = onPlayLocalAudio,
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
                    onOpenVideo = onOpenVideo,
                    onOpenLocalVideo = onOpenLocalVideo,
                    onOpenLocalPdf = onOpenLocalPdf,
                    onOpenLocalText = onOpenLocalText,
                    onPlayLocalAudio = onPlayLocalAudio,
                    onOpenImage = onOpenImage,
                    onOpenPdf = onOpenPdf,
                    onOpenZip = onOpenZip,
                    onOpenText = onOpenText,
                    onOpenTransfers = { navigateToTab(nav, Tab.TRANSFERS.route) },
                    onBack = { nav.popBackStack() },
                )
            }
        }

        if (rootState.pendingShareUris.isNotEmpty()) {
            ShareUploadDialog(
                count = rootState.pendingShareUris.size,
                folders = rootState.shareFolders,
                inProgress = rootState.shareUploadInProgress,
                message = rootState.shareUploadMessage,
                defaultWifiOnly = rootState.manualUploadWifiOnly,
                hasSavedPassphrase = rootState.hasSavedPassphrase,
                onSavePassphrase = rootVm::saveVaultPassphrase,
                onConfirm = rootVm::confirmShareUpload,
                onDismiss = rootVm::cancelShareUpload,
            )
        }
    }
    }
    }

    if (useNavRail && isTopLevelTab) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            NavigationRail(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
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
                                    MaterialTheme.colorScheme.onPrimaryContainer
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
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    )
                }
            }
            VerticalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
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
                modifier = Modifier.size(22.dp),
            )
        }
    } else {
        Icon(
            imageVector = tabIcon(tab, selected),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun CompactBottomBar(
    currentRoute: String,
    activeTransferCount: Int,
    onSelectTab: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .navigationBarsPadding(),
    ) {
        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 68.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp)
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
                        .heightIn(min = 52.dp)
                        .clip(TgShapes.Large)
                        .selectable(
                            selected = isSelected,
                            role = Role.Tab,
                            onClick = { onSelectTab(tab.route) },
                        )
                        .padding(vertical = 4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    Color.Transparent
                                },
                            )
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        TabBadgeIcon(
                            tab = tab,
                            selected = isSelected,
                            activeTransferCount = activeTransferCount,
                            tint = iconTint,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = label,
                        style = TgTypography.Caption,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = labelColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ShareUploadDialog(
    count: Int,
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
    var selectedChatId by remember(folders) {
        mutableLongStateOf(folders.firstOrNull()?.chatId ?: 0L)
    }
    var packAsZip by remember { mutableStateOf(false) }
    var zipName by remember { mutableStateOf("") }
    var compressionMode by remember { mutableStateOf(ZipCompressionMode.SMART) }
    var encryptFiles by remember { mutableStateOf(false) }
    var useSavedPassphrase by remember(hasSavedPassphrase) { mutableStateOf(hasSavedPassphrase) }
    var saveAsPassVault by remember { mutableStateOf(false) }
    var zipPassword by remember { mutableStateOf("") }
    var revealZipPassword by remember { mutableStateOf(false) }
    var wifiOnly by remember(defaultWifiOnly) { mutableStateOf(defaultWifiOnly) }

    AlertDialog(
        onDismissRequest = { if (!inProgress) onDismiss() },
        shape = TgShapes.XXLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            Text(
                if (count == 1) {
                    stringResource(R.string.share_upload_title_one)
                } else {
                    stringResource(R.string.share_upload_title_many, count)
                },
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.share_pick_destination),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (folders.isEmpty()) {
                    Text(
                        if (count == 1) {
                            stringResource(R.string.share_upload_body_one)
                        } else {
                            stringResource(R.string.share_upload_body_many, count)
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Column(modifier = Modifier.selectableGroup()) {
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
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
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
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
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
                            imeAction = if (encryptFiles && !useSavedPassphrase) ImeAction.Next else ImeAction.Done,
                        ),
                        enabled = !inProgress,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = compressionMode == ZipCompressionMode.SMART,
                            onClick = { compressionMode = ZipCompressionMode.SMART },
                            label = { Text(stringResource(R.string.share_comp_smart)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                        FilterChip(
                            selected = compressionMode == ZipCompressionMode.STORE,
                            onClick = { compressionMode = ZipCompressionMode.STORE },
                            label = { Text(stringResource(R.string.share_comp_store)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                        FilterChip(
                            selected = compressionMode == ZipCompressionMode.DEFLATE,
                            onClick = { compressionMode = ZipCompressionMode.DEFLATE },
                            label = { Text(stringResource(R.string.share_comp_deflate)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(TgShapes.Large)
                        .toggleable(
                            value = encryptFiles,
                            enabled = !inProgress,
                            role = Role.Checkbox,
                            onValueChange = { encryptFiles = it },
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = encryptFiles,
                        enabled = !inProgress,
                        onCheckedChange = null,
                    )
                    Text(
                        text = stringResource(R.string.share_encrypt_files),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                if (encryptFiles) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = useSavedPassphrase,
                            enabled = hasSavedPassphrase,
                            onClick = { if (hasSavedPassphrase) useSavedPassphrase = true },
                            label = { Text(stringResource(R.string.share_encrypt_vault_key)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                        FilterChip(
                            selected = !useSavedPassphrase,
                            onClick = { useSavedPassphrase = false },
                            label = { Text(stringResource(R.string.share_encrypt_custom_password)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                    if (!useSavedPassphrase) {
                        OutlinedTextField(
                            value = zipPassword,
                            onValueChange = { zipPassword = it },
                            label = { Text(stringResource(R.string.share_zip_password_label)) },
                            supportingText = {
                                Text(stringResource(R.string.share_zip_password_helper))
                            },
                            singleLine = true,
                            shape = TgShapes.Large,
                            enabled = !inProgress,
                            visualTransformation = if (revealZipPassword) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = { revealZipPassword = !revealZipPassword },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        imageVector = if (revealZipPassword) {
                                            Icons.Filled.VisibilityOff
                                        } else {
                                            Icons.Filled.Visibility
                                        },
                                        contentDescription = stringResource(
                                            if (revealZipPassword) {
                                                R.string.share_zip_password_hide
                                            } else {
                                                R.string.share_zip_password_show
                                            },
                                        ),
                                    )
                                }
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done,
                                autoCorrectEnabled = false,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (!hasSavedPassphrase && onSavePassphrase != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(TgShapes.Large)
                                    .toggleable(
                                        value = saveAsPassVault,
                                        enabled = !inProgress && zipPassword.trim().length >= 8,
                                        role = Role.Checkbox,
                                        onValueChange = { saveAsPassVault = it },
                                    )
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = saveAsPassVault,
                                    enabled = !inProgress && zipPassword.trim().length >= 8,
                                    onCheckedChange = null,
                                )
                                Text(
                                    text = stringResource(R.string.share_save_as_passvault),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 6.dp),
                                )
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
                            value = wifiOnly,
                            enabled = !inProgress,
                            role = Role.Checkbox,
                            onValueChange = { wifiOnly = it },
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = wifiOnly,
                        enabled = !inProgress,
                        onCheckedChange = null,
                    )
                    Text(
                        text = stringResource(R.string.share_wifi_only),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                if (inProgress) {
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (message != null) {
                    Text(
                        message,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmedPass = zipPassword.takeIf { it.isNotBlank() }?.trim()
                    if (encryptFiles && !useSavedPassphrase && saveAsPassVault && trimmedPass != null && trimmedPass.length >= 8) {
                        onSavePassphrase?.invoke(trimmedPass)
                    }
                    onConfirm(
                        selectedChatId.takeIf { it != 0L },
                        packAsZip,
                        zipName.takeIf { it.isNotBlank() },
                        zipPassword.takeIf { it.isNotBlank() },
                        encryptFiles,
                        useSavedPassphrase,
                        compressionMode,
                        wifiOnly,
                    )
                },
                enabled = !inProgress && (
                    !encryptFiles ||
                        useSavedPassphrase ||
                        zipPassword.length >= 4 && (!saveAsPassVault || zipPassword.trim().length >= 8)
                    ),
            ) {
                Text(stringResource(R.string.share_upload_action))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !inProgress,
            ) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

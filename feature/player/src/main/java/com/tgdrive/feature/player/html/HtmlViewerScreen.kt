package com.tgdrive.feature.player.html

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.telegram.TelegramConnectionState
import com.tgdrive.core.ui.SecureWindowEffect
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import com.tgdrive.feature.player.R
import kotlinx.coroutines.launch

/**
 * In-app HTML viewer rendering web pages and linked components (CSS, JS, images, fonts, video)
 * directly from Telegram servers or `.zip` archives using an isolated `WebView`.
 */
@Composable
fun HtmlViewerScreen(
    onBack: () -> Unit,
    chatId: Long = 0L,
    messageId: Long = 0L,
    zipMessageId: Long = 0L,
    zipEntryPath: String = "",
    localZipPath: String? = null,
    initialLocalPath: String? = null,
    initialTitle: String? = null,
    onOpenChannelSource: (Long, Long) -> Unit = { _, _ -> },
    onOpenLocalSource: (String, String) -> Unit = { _, _ -> },
    vm: HtmlViewerViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val connectionState by vm.connectionState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    SecureWindowEffect(enabled = state.isSecureContent)

    LaunchedEffect(chatId, messageId, zipMessageId, zipEntryPath, localZipPath, initialLocalPath, initialTitle) {
        when {
            !initialLocalPath.isNullOrBlank() -> vm.loadLocalHtml(initialLocalPath, initialTitle)
            zipMessageId != 0L && zipEntryPath.isNotBlank() ->
                vm.loadZipHtml(chatId, zipMessageId, zipEntryPath, localZipPath)
            else -> vm.loadChannelHtml(chatId, messageId)
        }
    }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var canGoBackInPage by remember { mutableStateOf(false) }
    var pageTitle by remember { mutableStateOf<String?>(null) }
    var pageProgress by remember { mutableIntStateOf(0) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showFindBar by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var activeFindMatch by remember { mutableIntStateOf(0) }
    var totalFindMatches by remember { mutableIntStateOf(0) }
    var showMissingAssetsDialog by remember { mutableStateOf(false) }
    var zipPasswordInput by remember { mutableStateOf("") }

    BackHandler(enabled = showFindBar) {
        showFindBar = false
        findQuery = ""
        activeFindMatch = 0
        totalFindMatches = 0
        webViewRef?.clearMatches()
    }

    BackHandler(enabled = !showFindBar && canGoBackInPage) {
        webViewRef?.goBack()
    }

    val isSecureState by rememberUpdatedState(state.isSecureContent)

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                wv.stopLoading()
                if (isSecureState) {
                    runCatching { wv.clearCache(true) }
                }
                wv.destroy()
            }
            runCatching { WebStorage.getInstance().deleteAllData() }
            runCatching {
                CookieManager.getInstance().apply {
                    removeAllCookies(null)
                    flush()
                }
            }
            webViewRef = null
        }
    }

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val displayTitle = pageTitle?.takeIf { it.isNotBlank() }
        ?: state.title.ifBlank { initialTitle.orEmpty() }
        .ifBlank { stringResource(R.string.player_html_default_title) }

    val subtitleText = buildString {
        append(
            if (state.allowExternalNetwork) {
                stringResource(R.string.player_html_mode_external)
            } else {
                stringResource(R.string.player_html_mode_offline)
            },
        )
        if (state.blockedExternalCount > 0 && !state.allowExternalNetwork) {
            append(" · ")
            append(stringResource(R.string.player_html_blocked_count, state.blockedExternalCount))
        }
        if (state.missingAssetCount > 0) {
            append(" · ")
            append(stringResource(R.string.player_html_missing_count, state.missingAssetCount))
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = {
                            val wv = webViewRef
                            if (wv != null && wv.canGoBack()) {
                                wv.goBack()
                            } else {
                                onBack()
                            }
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.player_back),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        Text(
                            text = displayTitle,
                            style = TgTypography.Display.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = subtitleText,
                            style = TgTypography.Caption,
                            color = if (state.missingAssetCount > 0) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.then(
                                if (state.missingAssets.isNotEmpty()) {
                                    Modifier.clickable { showMissingAssetsDialog = true }
                                } else {
                                    Modifier
                                },
                            ),
                        )
                    }
                    if (state.entryUrl != null) {
                        IconButton(
                            onClick = {
                                scope.launch {
                                    when (val target = vm.resolveSourceTarget()) {
                                        is HtmlSourceViewTarget.ChannelFile ->
                                            onOpenChannelSource(target.chatId, target.messageId)
                                        is HtmlSourceViewTarget.LocalFile ->
                                            onOpenLocalSource(target.localPath, target.title)
                                        null -> Unit
                                    }
                                }
                            },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Filled.Code,
                                contentDescription = stringResource(R.string.player_html_view_source),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        IconButton(
                            onClick = { vm.triggerReload() },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = stringResource(R.string.player_html_reload),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Box {
                            IconButton(
                                onClick = { showOverflowMenu = true },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.MoreVert,
                                    contentDescription = stringResource(R.string.player_html_more),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            val shareTitle = stringResource(R.string.player_html_share)
                            val shareFailedMsg = stringResource(R.string.player_html_share_failed)
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_html_find_in_page)) },
                                    leadingIcon = {
                                        Icon(Icons.Filled.Search, contentDescription = null)
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        showFindBar = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_html_allow_external)) },
                                    leadingIcon = {
                                        Icon(Icons.Filled.Language, contentDescription = null)
                                    },
                                    trailingIcon = if (state.allowExternalNetwork) {
                                        { Icon(Icons.Filled.Check, contentDescription = null) }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        vm.toggleExternalNetwork()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_html_desktop_mode)) },
                                    leadingIcon = {
                                        Icon(Icons.Filled.DesktopWindows, contentDescription = null)
                                    },
                                    trailingIcon = if (state.desktopMode) {
                                        { Icon(Icons.Filled.Check, contentDescription = null) }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        vm.toggleDesktopMode()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_html_enable_js)) },
                                    trailingIcon = if (state.javaScriptEnabled) {
                                        { Icon(Icons.Filled.Check, contentDescription = null) }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        vm.toggleJavaScript()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(shareTitle) },
                                    leadingIcon = {
                                        Icon(Icons.Filled.Share, contentDescription = null)
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        scope.launch {
                                            val file = vm.prepareShareableHtmlFile()
                                            if (file == null) {
                                                Toast.makeText(context, shareFailedMsg, Toast.LENGTH_SHORT).show()
                                                return@launch
                                            }
                                            runCatching {
                                                val authority = "${context.packageName}.fileprovider"
                                                val uri = FileProvider.getUriForFile(context, authority, file)
                                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/html"
                                                    putExtra(Intent.EXTRA_STREAM, uri)
                                                    putExtra(Intent.EXTRA_SUBJECT, displayTitle)
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                context.startActivity(Intent.createChooser(sendIntent, shareTitle))
                                            }.onFailure {
                                                Toast.makeText(context, shareFailedMsg, Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_html_view_source)) },
                                    leadingIcon = {
                                        Icon(Icons.Filled.Code, contentDescription = null)
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        scope.launch {
                                            when (val target = vm.resolveSourceTarget()) {
                                                is HtmlSourceViewTarget.ChannelFile ->
                                                    onOpenChannelSource(target.chatId, target.messageId)
                                                is HtmlSourceViewTarget.LocalFile ->
                                                    onOpenLocalSource(target.localPath, target.title)
                                                null -> Unit
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
                val isOffline = connectionState == TelegramConnectionState.WAITING_FOR_NETWORK
                val isConnecting = connectionState == TelegramConnectionState.CONNECTING
                if (state.entryUrl != null && (isOffline || isConnecting)) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Filled.WifiOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(
                                    if (isOffline) {
                                        R.string.player_html_offline_banner
                                    } else {
                                        R.string.player_html_reconnecting_banner
                                    },
                                ),
                                style = TgTypography.Caption,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            TextButton(onClick = { vm.triggerReload() }) {
                                Text(stringResource(R.string.player_html_retry))
                            }
                        }
                    }
                }
                if (showFindBar) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OutlinedTextField(
                            value = findQuery,
                            onValueChange = { q ->
                                findQuery = q
                                if (q.isEmpty()) {
                                    activeFindMatch = 0
                                    totalFindMatches = 0
                                    webViewRef?.clearMatches()
                                } else {
                                    webViewRef?.findAllAsync(q)
                                }
                            },
                            placeholder = { Text(stringResource(R.string.player_html_find_hint)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { webViewRef?.findNext(true) }),
                            modifier = Modifier.weight(1f),
                        )
                        if (totalFindMatches > 0) {
                            Text(
                                text = stringResource(
                                    R.string.player_text_match_position,
                                    activeFindMatch + 1,
                                    totalFindMatches,
                                ),
                                style = TgTypography.Caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }
                        IconButton(
                            onClick = { webViewRef?.findNext(false) },
                            enabled = totalFindMatches > 0,
                        ) {
                            Icon(
                                Icons.Filled.KeyboardArrowUp,
                                contentDescription = stringResource(R.string.player_pdf_prev_match),
                            )
                        }
                        IconButton(
                            onClick = { webViewRef?.findNext(true) },
                            enabled = totalFindMatches > 0,
                        ) {
                            Icon(
                                Icons.Filled.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.player_pdf_next_match),
                            )
                        }
                        IconButton(
                            onClick = {
                                showFindBar = false
                                findQuery = ""
                                activeFindMatch = 0
                                totalFindMatches = 0
                                webViewRef?.clearMatches()
                            },
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.player_html_find_close),
                            )
                        }
                    }
                }
                if (pageProgress in 1..99) {
                    LinearProgressIndicator(
                        progress = { pageProgress / 100f },
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(bottom = navBottom),
            contentAlignment = Alignment.Center,
        ) {
            val url = state.entryUrl
            when {
                state.loading -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.player_html_loading),
                            style = TgTypography.Display.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                state.error != null -> {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(44.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = state.error.orEmpty(),
                            style = TgTypography.Display.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                url != null -> {
                    TelegramHtmlWebView(
                        entryUrl = url,
                        javaScriptEnabled = state.javaScriptEnabled,
                        desktopMode = state.desktopMode,
                        reloadGeneration = state.reloadGeneration,
                        onInterceptRequest = vm::interceptRequestBlocking,
                        onWebViewCreated = { webViewRef = it },
                        onNavigationChanged = { canGoBack -> canGoBackInPage = canGoBack },
                        onTitleReceived = { t -> pageTitle = t },
                        onProgressChanged = { p -> pageProgress = p },
                        onFindMatchesChanged = { active, total ->
                            activeFindMatch = active
                            totalFindMatches = total
                        },
                        onOpenExternalUrl = { externalUri ->
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, externalUri).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    },
                                )
                            }
                        },
                    )
                }
            }
        }
    }

    if (state.needsZipPassword) {
        AlertDialog(
            onDismissRequest = onBack,
            icon = { Icon(Icons.Filled.Lock, contentDescription = null) },
            title = { Text(stringResource(R.string.player_html_zip_password_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.player_html_zip_password_desc),
                        style = TgTypography.Display.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = zipPasswordInput,
                        onValueChange = { zipPasswordInput = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                val pwd = zipPasswordInput
                                zipPasswordInput = ""
                                vm.submitZipPassword(pwd)
                            },
                        ),
                        placeholder = { Text(stringResource(R.string.player_html_zip_password_hint)) },
                        shape = TgShapes.Large,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val pwdErr = state.zipPasswordError
                    if (!pwdErr.isNullOrBlank()) {
                        Text(
                            text = pwdErr,
                            style = TgTypography.Caption,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onBack) {
                        Text(stringResource(R.string.player_html_cancel))
                    }
                    if (state.hasSavedPassphrase) {
                        TextButton(
                            onClick = {
                                zipPasswordInput = ""
                                vm.unlockZipWithSavedPassphrase()
                            },
                        ) {
                            Text(stringResource(R.string.player_html_use_passvault))
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val pwd = zipPasswordInput
                        zipPasswordInput = ""
                        vm.submitZipPassword(pwd)
                    },
                    enabled = zipPasswordInput.isNotBlank(),
                ) {
                    Text(stringResource(R.string.player_html_unlock))
                }
            },
        )
    }

    if (showMissingAssetsDialog) {
        AlertDialog(
            onDismissRequest = { showMissingAssetsDialog = false },
            title = { Text(stringResource(R.string.player_html_missing_assets_title)) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.player_html_missing_assets_desc),
                        style = TgTypography.Display.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        state.missingAssets.forEach { asset ->
                            Text(
                                text = "• $asset",
                                style = TgTypography.Caption,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMissingAssetsDialog = false }) {
                    Text(stringResource(R.string.player_html_missing_assets_close))
                }
            },
        )
    }
}

private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun TelegramHtmlWebView(
    entryUrl: String,
    javaScriptEnabled: Boolean,
    desktopMode: Boolean,
    reloadGeneration: Int,
    onInterceptRequest: (String, String?) -> ResolvedHtmlResource?,
    onWebViewCreated: (WebView) -> Unit,
    onNavigationChanged: (Boolean) -> Unit,
    onTitleReceived: (String?) -> Unit,
    onProgressChanged: (Int) -> Unit,
    onFindMatchesChanged: (Int, Int) -> Unit,
    onOpenExternalUrl: (Uri) -> Unit,
) {
    val interceptState by rememberUpdatedState(onInterceptRequest)
    val navState by rememberUpdatedState(onNavigationChanged)
    val titleState by rememberUpdatedState(onTitleReceived)
    val progressState by rememberUpdatedState(onProgressChanged)
    val findMatchesState by rememberUpdatedState(onFindMatchesChanged)
    val externalState by rememberUpdatedState(onOpenExternalUrl)
    var loadedUrl by remember { mutableStateOf<String?>(null) }
    var appliedGeneration by remember { mutableIntStateOf(-1) }
    var defaultUserAgent by remember { mutableStateOf<String?>(null) }
    var appliedDesktopMode by remember { mutableStateOf(desktopMode) }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                defaultUserAgent = settings.userAgentString
                if (desktopMode) {
                    settings.userAgentString = DESKTOP_USER_AGENT
                }
                appliedDesktopMode = desktopMode
                settings.javaScriptEnabled = javaScriptEnabled
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                @Suppress("DEPRECATION")
                settings.allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                settings.allowUniversalAccessFromFileURLs = false
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.safeBrowsingEnabled = true

                setFindListener { activeOrdinal, numberOfMatches, _ ->
                    findMatchesState(activeOrdinal, numberOfMatches)
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onReceivedTitle(view: WebView?, title: String?) {
                        if (title != null && !title.startsWith("http", ignoreCase = true)) {
                            titleState(title)
                        }
                    }

                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        progressState(newProgress)
                    }
                }

                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest,
                    ): WebResourceResponse? {
                        val rangeHeader = request.requestHeaders["Range"] ?: request.requestHeaders["range"]
                        val res = interceptState(request.url.toString(), rangeHeader) ?: return null
                        return WebResourceResponse(
                            res.mimeType,
                            res.encoding,
                            res.statusCode,
                            res.reasonPhrase,
                            res.headers,
                            res.openStream(),
                        )
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest,
                    ): Boolean {
                        val uri = request.url ?: return true
                        if (uri.host.equals(HtmlResourceResolver.VIRTUAL_HOST, ignoreCase = true)) {
                            return false
                        }
                        val scheme = uri.scheme.orEmpty().lowercase()
                        if (scheme == "http" || scheme == "https" || scheme == "mailto" || scheme == "tel") {
                            externalState(uri)
                        }
                        return true
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        navState(view?.canGoBack() == true)
                    }
                }

                onWebViewCreated(this)
                loadedUrl = entryUrl
                appliedGeneration = reloadGeneration
                loadUrl(entryUrl)
            }
        },
        update = { webView ->
            if (webView.settings.javaScriptEnabled != javaScriptEnabled) {
                webView.settings.javaScriptEnabled = javaScriptEnabled
            }
            if (appliedDesktopMode != desktopMode) {
                appliedDesktopMode = desktopMode
                webView.settings.userAgentString = if (desktopMode) DESKTOP_USER_AGENT else defaultUserAgent
            }
            if (loadedUrl != entryUrl) {
                loadedUrl = entryUrl
                appliedGeneration = reloadGeneration
                webView.loadUrl(entryUrl)
            } else if (appliedGeneration != reloadGeneration) {
                appliedGeneration = reloadGeneration
                webView.reload()
            }
        },
    )
}

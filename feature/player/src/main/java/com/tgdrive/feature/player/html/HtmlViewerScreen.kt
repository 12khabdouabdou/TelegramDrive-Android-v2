package com.tgdrive.feature.player.html

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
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
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
    var zipPasswordInput by remember { mutableStateOf("") }

    BackHandler(enabled = canGoBackInPage) {
        webViewRef?.goBack()
    }

    val isSecureState by rememberUpdatedState(state.isSecureContent)

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                wv.stopLoading()
                if (isSecureState) {
                    runCatching { wv.clearCache(true) }
                    runCatching { WebStorage.getInstance().deleteAllData() }
                }
                wv.destroy()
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
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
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
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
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
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false },
                            ) {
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
                        reloadGeneration = state.reloadGeneration,
                        onInterceptRequest = vm::interceptRequestBlocking,
                        onWebViewCreated = { webViewRef = it },
                        onNavigationChanged = { canGoBack -> canGoBackInPage = canGoBack },
                        onTitleReceived = { t -> pageTitle = t },
                        onProgressChanged = { p -> pageProgress = p },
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
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun TelegramHtmlWebView(
    entryUrl: String,
    javaScriptEnabled: Boolean,
    reloadGeneration: Int,
    onInterceptRequest: (String, String?) -> ResolvedHtmlResource?,
    onWebViewCreated: (WebView) -> Unit,
    onNavigationChanged: (Boolean) -> Unit,
    onTitleReceived: (String?) -> Unit,
    onProgressChanged: (Int) -> Unit,
    onOpenExternalUrl: (Uri) -> Unit,
) {
    val interceptState by rememberUpdatedState(onInterceptRequest)
    val navState by rememberUpdatedState(onNavigationChanged)
    val titleState by rememberUpdatedState(onTitleReceived)
    val progressState by rememberUpdatedState(onProgressChanged)
    val externalState by rememberUpdatedState(onOpenExternalUrl)
    var loadedUrl by remember { mutableStateOf<String?>(null) }
    var appliedGeneration by remember { mutableIntStateOf(-1) }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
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

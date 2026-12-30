package com.tgdrive.app

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.app.nav.RootNavHost
import com.tgdrive.core.datastore.ThemeMode
import com.tgdrive.core.security.AccessLockManager
import com.tgdrive.core.security.BiometricHelper
import com.tgdrive.designsystem.animation.ConcentricPulse
import com.tgdrive.designsystem.components.ErrorBanner
import com.tgdrive.designsystem.components.MidnightBackdrop
import com.tgdrive.designsystem.components.MidnightGradientButton
import com.tgdrive.designsystem.components.MidnightStatusPill
import com.tgdrive.designsystem.components.OfflineBanner
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.theme.TelegramDriveTheme
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject lateinit var accessLockManager: AccessLockManager
    @Inject lateinit var biometricHelper: BiometricHelper
    @Inject lateinit var pipController: com.tgdrive.core.common.pip.PipController

    private var rootVmRef: RootViewModel? = null
    private var currentIntent by mutableStateOf<Intent?>(null)

    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        currentIntent = intent
        val rootVm = ViewModelProvider(this)[RootViewModel::class.java]
        rootVmRef = rootVm
        splashScreen.setKeepOnScreenCondition { rootVm.state.value.isInitializing }

        setContent {
            val state by rootVm.state.collectAsStateWithLifecycle()

            LaunchedEffect(currentIntent) {
                currentIntent?.let {
                    rootVm.handleAppIntent(it)
                    currentIntent = null
                    setIntent(Intent())
                }
            }

            val shouldSecureWindow = state.blockScreenshotsEverywhere || state.biometricRequired
            LaunchedEffect(shouldSecureWindow) {
                if (shouldSecureWindow) {
                    window.setFlags(
                        WindowManager.LayoutParams.FLAG_SECURE,
                        WindowManager.LayoutParams.FLAG_SECURE,
                    )
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    setRecentsScreenshotEnabled(!shouldSecureWindow)
                }
            }

            val darkTheme = when (state.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            val view = LocalView.current
            SideEffect {
                val controller = WindowInsetsControllerCompat(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }

            TelegramDriveTheme(darkTheme = darkTheme) {
                MidnightBackdrop(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                    ) {
                    var bannerHeightPx by remember { mutableIntStateOf(0) }
                    val statusBarTopPx = WindowInsets.statusBars.getTop(LocalDensity.current)
                    Box(modifier = Modifier.onSizeChanged { bannerHeightPx = it.height }) {
                        OfflineBanner(visible = !state.isOnline, queuedOps = state.queuedOfflineOps)
                    }
                    val consumedTopPx = if (bannerHeightPx > 0) {
                        bannerHeightPx.coerceAtMost(statusBarTopPx)
                    } else {
                        0
                    }
                    val contentModifier = Modifier
                        .weight(1f)
                        .consumeWindowInsets(WindowInsets(top = consumedTopPx))
                    val isBiometricLocked = state.biometricRequired && !state.biometricUnlocked
                    Box(modifier = contentModifier) {
                        Box(
                            modifier = if (isBiometricLocked) {
                                Modifier.fillMaxSize().clearAndSetSemantics {}
                            } else {
                                Modifier.fillMaxSize()
                            },
                        ) {
                            RootNavHost(state = state, rootVm = rootVm)
                        }

                        if (isBiometricLocked) {
                            BiometricGate(
                                onUnlock = { rootVm.onBiometricUnlocked() },
                            )
                        }
                    }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        currentIntent = intent
    }

    override fun onStop() {
        super.onStop()
        rootVmRef?.onAppBackgrounded()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (pipController.shouldEnterPip()) {
            pipController.enterPip(this)
        }
    }

    override fun onStart() {
        super.onStart()
        rootVmRef?.onAppForegrounded()
    }

    @Composable
    private fun BiometricGate(onUnlock: () -> Unit) {
        val scope = rememberCoroutineScope()
        var error by remember { mutableStateOf<String?>(null) }
        var retryTrigger by remember { mutableIntStateOf(0) }
        val hasAccessPassword = remember { accessLockManager.hasPassword() }
        var showPasswordFallback by remember { mutableStateOf(false) }
        var passwordInput by remember { mutableStateOf("") }
        var revealPassword by remember { mutableStateOf(false) }
        var verifyingPassword by remember { mutableStateOf(false) }
        val promptTitle = stringResource(R.string.biometric_prompt_title)
        val promptSubtitle = stringResource(R.string.biometric_prompt_subtitle)
        val unavailableMsg = stringResource(R.string.biometric_unavailable_recovery)
        val unavailableFallbackMsg = stringResource(R.string.biometric_locked_subtitle)
        val incorrectPasswordMsg = stringResource(R.string.biometric_password_incorrect)

        fun tryPasswordUnlock() {
            if (verifyingPassword || passwordInput.isEmpty()) return
            val candidate = passwordInput
            verifyingPassword = true
            scope.launch {
                val ok = withContext(Dispatchers.Default) {
                    accessLockManager.verifyPassword(candidate)
                }
                verifyingPassword = false
                if (ok) {
                    passwordInput = ""
                    error = null
                    onUnlock()
                } else {
                    val remMs = withContext(Dispatchers.IO) {
                        accessLockManager.lockoutRemainingMs()
                    }
                    error = if (remMs > 0L) {
                        val secs = ((remMs + 999L) / 1000L).coerceAtLeast(1L)
                        getString(R.string.biometric_password_locked_out, secs)
                    } else {
                        incorrectPasswordMsg
                    }
                }
            }
        }

        LaunchedEffect(retryTrigger) {
            try {
                when (biometricHelper.availability()) {
                    BiometricHelper.Availability.NO_HARDWARE,
                    BiometricHelper.Availability.NOT_ENROLLED,
                    BiometricHelper.Availability.UNAVAILABLE,
                    -> {
                        if (hasAccessPassword) {
                            showPasswordFallback = true
                            error = unavailableFallbackMsg
                        } else {
                            error = unavailableMsg
                        }
                        return@LaunchedEffect
                    }
                    BiometricHelper.Availability.AVAILABLE -> Unit
                }
                biometricHelper.authenticate(
                    activity = this@MainActivity,
                    title = promptTitle,
                    subtitle = promptSubtitle,
                    onSuccess = { onUnlock() },
                    onError = { msg -> error = msg },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                error = t.message
            }
        }

        BackHandler(enabled = true) {
            moveTaskToBack(true)
        }

        MidnightBackdrop(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent().changes.forEach { it.consume() }
                        }
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier
                        .widthIn(max = 420.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 32.dp),
                ) {
                    MidnightStatusPill(
                        text = stringResource(R.string.biometric_secure_badge),
                        tint = MaterialTheme.colorScheme.primary,
                        icon = Icons.Filled.Lock,
                    )
                    Box(contentAlignment = Alignment.Center) {
                        ConcentricPulse(
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                            maxRadius = 56.dp,
                            coreRadius = 0.dp,
                            rings = 2,
                            durationMs = 2200,
                        )
                        Surface(
                            modifier = Modifier.size(72.dp),
                            shape = TgShapes.XXLarge,
                            color = TgGlass.surfaceColor,
                            border = BorderStroke(
                                1.5.dp,
                                Brush.linearGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.72f),
                                    ),
                                ),
                            ),
                            shadowElevation = 12.dp,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Filled.Fingerprint,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(36.dp),
                                )
                            }
                        }
                    }
                    Text(
                        stringResource(R.string.biometric_locked_title),
                        style = TgTypography.Display.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        stringResource(R.string.biometric_locked_subtitle),
                        style = TgTypography.Display.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    ErrorBanner(error = error, onDismiss = { error = null })
                    if (showPasswordFallback && hasAccessPassword) {
                        Surface(
                            shape = TgShapes.XLarge,
                            color = TgGlass.surfaceColor,
                            border = BorderStroke(1.dp, TgGlass.borderBrush),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                OutlinedTextField(
                                    value = passwordInput,
                                    onValueChange = {
                                        passwordInput = it
                                        error = null
                                    },
                                    label = { Text(stringResource(R.string.biometric_password_label)) },
                                    singleLine = true,
                                    shape = TgShapes.Large,
                                    visualTransformation = if (revealPassword) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    trailingIcon = {
                                        IconButton(
                                            onClick = { revealPassword = !revealPassword },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(
                                                imageVector = if (revealPassword) {
                                                    Icons.Filled.VisibilityOff
                                                } else {
                                                    Icons.Filled.Visibility
                                                },
                                                contentDescription = stringResource(
                                                    if (revealPassword) {
                                                        R.string.biometric_password_hide
                                                    } else {
                                                        R.string.biometric_password_show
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
                                    keyboardActions = KeyboardActions(onDone = { tryPasswordUnlock() }),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                MidnightGradientButton(
                                    text = stringResource(R.string.biometric_unlock_with_password),
                                    onClick = { tryPasswordUnlock() },
                                    enabled = passwordInput.isNotEmpty(),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                error = null
                                retryTrigger++
                            },
                            shape = TgShapes.Large,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.retry))
                        }
                    } else {
                        Spacer(Modifier.height(4.dp))
                        MidnightGradientButton(
                            text = stringResource(R.string.retry),
                            onClick = {
                                error = null
                                retryTrigger++
                            },
                            leadingIcon = Icons.Filled.Fingerprint,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (hasAccessPassword) {
                            TextButton(
                                onClick = {
                                    error = null
                                    showPasswordFallback = true
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.biometric_use_password))
                            }
                        }
                    }
                }
            }
        }
    }
}

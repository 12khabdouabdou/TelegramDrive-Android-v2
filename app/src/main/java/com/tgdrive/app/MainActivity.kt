package com.tgdrive.app

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
import com.tgdrive.designsystem.components.OfflineBanner
import com.tgdrive.designsystem.theme.TelegramDriveTheme
import com.tgdrive.designsystem.theme.TgTypography
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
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
                currentIntent?.let { rootVm.handleAppIntent(it) }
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
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    OfflineBanner(visible = !state.isOnline, queuedOps = state.queuedOfflineOps)
                    val contentModifier = if (!state.isOnline) {
                        Modifier
                            .weight(1f)
                            .consumeWindowInsets(WindowInsets.statusBars.only(WindowInsetsSides.Top))
                    } else {
                        Modifier.weight(1f)
                    }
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
        var error by remember { mutableStateOf<String?>(null) }
        var retryTrigger by remember { mutableIntStateOf(0) }
        val hasAccessPassword = remember { accessLockManager.hasPassword() }
        var showPasswordFallback by remember { mutableStateOf(false) }
        var passwordInput by remember { mutableStateOf("") }
        val promptTitle = stringResource(R.string.biometric_prompt_title)
        val promptSubtitle = stringResource(R.string.biometric_prompt_subtitle)
        val unavailableMsg = stringResource(R.string.biometric_locked_subtitle)
        val incorrectPasswordMsg = stringResource(R.string.biometric_password_incorrect)

        fun tryPasswordUnlock() {
            if (accessLockManager.verifyPassword(passwordInput)) {
                passwordInput = ""
                error = null
                onUnlock()
            } else {
                error = incorrectPasswordMsg
            }
        }

        LaunchedEffect(retryTrigger) {
            try {
                when (biometricHelper.availability()) {
                    BiometricHelper.Availability.NO_HARDWARE,
                    BiometricHelper.Availability.NOT_ENROLLED,
                    -> {
                        if (!hasAccessPassword) {
                            onUnlock()
                        } else {
                            showPasswordFallback = true
                            error = unavailableMsg
                        }
                        return@LaunchedEffect
                    }
                    BiometricHelper.Availability.UNAVAILABLE -> {
                        if (hasAccessPassword) {
                            showPasswordFallback = true
                        }
                        error = unavailableMsg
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

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent().changes.forEach { it.consume() }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(32.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Fingerprint,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(36.dp),
                    )
                }
                Text(
                    stringResource(R.string.biometric_locked_title),
                    style = TgTypography.Display.headlineLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    stringResource(R.string.biometric_locked_subtitle),
                    style = TgTypography.Display.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error?.let {
                    Text(it, style = TgTypography.Display.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (showPasswordFallback && hasAccessPassword) {
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = {
                            passwordInput = it
                            error = null
                        },
                        label = { Text(stringResource(R.string.biometric_password_label)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { tryPasswordUnlock() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { tryPasswordUnlock() },
                        enabled = passwordInput.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.biometric_unlock_with_password))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    error = null
                    retryTrigger++
                }) {
                    Text(stringResource(R.string.retry))
                }
                if (hasAccessPassword && !showPasswordFallback) {
                    TextButton(onClick = {
                        error = null
                        showPasswordFallback = true
                    }) {
                        Text(stringResource(R.string.biometric_use_password))
                    }
                }
            }
        }
    }
}

package com.tgdrive.feature.auth

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.tgdrive.core.telegram.AuthCodeChannel
import com.tgdrive.designsystem.components.ErrorBanner
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography

internal fun authStepProgress(step: AuthStep): Pair<Int, Int> = when (step) {
    AuthStep.ApiCreds -> 1 to 4
    AuthStep.Phone, AuthStep.QrLogin -> 2 to 4
    AuthStep.Code, AuthStep.EmailAddress, AuthStep.EmailCode -> 3 to 4
    AuthStep.Password, AuthStep.Registration, AuthStep.Done -> 4 to 4
}

/**
 * Multi-step Telegram authentication flow (API Creds → Phone → OTP → 2FA Password → Registration → Done).
 * Supports light/dark MaterialTheme schemes, IME & window insets, inline dismissible errors,
 * step backtracking, password visibility toggle, and loading feedback.
 */
@Composable
private fun AuthState.resolvedError(): String? {
    val resId = errorRes
    return if (resId != null) {
        if (errorArgs.isNotEmpty()) {
            stringResource(resId, *errorArgs.toTypedArray())
        } else {
            stringResource(resId)
        }
    } else {
        error
    }
}

@Composable
fun AuthFlow(
    vm: AuthViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val canStepBack = state.step != AuthStep.ApiCreds &&
        state.step != AuthStep.Phone &&
        state.step != AuthStep.Done

    BackHandler(enabled = canStepBack && !state.loading) {
        vm.goBackStep()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top bar: Back action + segmented step indicator
            val (stepNum, stepTotal) = authStepProgress(state.step)
            val progressDesc = stringResource(R.string.auth_step_progress, stepNum, stepTotal)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.CenterStart) {
                    if (canStepBack) {
                        IconButton(
                            onClick = vm::goBackStep,
                            enabled = !state.loading,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.auth_back),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (state.step != AuthStep.Done) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 16.dp)
                            .semantics { contentDescription = progressDesc },
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (idx in 1..stepTotal) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(4.dp)
                                    .clip(TgShapes.Pill)
                                    .background(
                                        if (idx <= stepNum) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHighest
                                        },
                                    ),
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.size(48.dp))
            }

            Spacer(Modifier.height(20.dp))

            // Left-aligned header emblem + title block (matches Target Comp 1)
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.Start,
            ) {
                Surface(
                    modifier = Modifier.size(52.dp),
                    shape = TgShapes.XLarge,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Cloud,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                Text(
                    text = stringResource(R.string.auth_title),
                    style = TgTypography.Display.displayMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.auth_subtitle),
                    style = TgTypography.Display.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            Spacer(Modifier.height(24.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = TgShapes.XLarge,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    AnimatedContent(targetState = state.step, label = "auth_step") { currentStep ->
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            when (currentStep) {
                                AuthStep.ApiCreds -> ApiCredsForm(state = state, vm = vm)
                                AuthStep.Phone -> PhoneForm(state = state, vm = vm)
                                AuthStep.Code -> CodeForm(state = state, vm = vm)
                                AuthStep.QrLogin -> QrLoginForm(state = state, vm = vm)
                                AuthStep.EmailAddress -> EmailAddressForm(state = state, vm = vm)
                                AuthStep.EmailCode -> EmailCodeForm(state = state, vm = vm)
                                AuthStep.Password -> PasswordForm(state = state, vm = vm)
                                AuthStep.Registration -> RegistrationForm(state = state, vm = vm)
                                AuthStep.Done -> DoneScreen()
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.weight(1f, fill = false))
            Spacer(Modifier.height(24.dp))
            Text(
                text = stringResource(R.string.auth_e2ee_footer),
                style = TgTypography.Caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun AuthField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String = "",
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: (() -> Unit)? = null,
    isPassword: Boolean = false,
    revealPassword: Boolean = false,
    onToggleReveal: (() -> Unit)? = null,
    autoCorrectEnabled: Boolean = false,
    textStyle: androidx.compose.ui.text.TextStyle = TgTypography.Display.bodyLarge,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = if (placeholder.isNotEmpty()) {
            { Text(placeholder) }
        } else {
            null
        },
        textStyle = textStyle,
        singleLine = true,
        enabled = enabled,
        visualTransformation = if (isPassword && !revealPassword) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        trailingIcon = if (isPassword && onToggleReveal != null) {
            {
                IconButton(
                    onClick = onToggleReveal,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = if (revealPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = stringResource(
                            if (revealPassword) R.string.auth_password_hide else R.string.auth_password_show,
                        ),
                    )
                }
            }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = imeAction,
            autoCorrectEnabled = autoCorrectEnabled,
        ),
        keyboardActions = KeyboardActions(
            onDone = onImeAction?.let { fn -> { fn() } },
            onNext = onImeAction?.let { fn -> { fn() } },
        ),
        shape = TgShapes.Large,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
            focusedLabelColor = MaterialTheme.colorScheme.primary,
            unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun AuthButton(
    text: String,
    loading: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        shape = TgShapes.Large,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
            disabledContentColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.7f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = MaterialTheme.colorScheme.onPrimary,
                strokeWidth = 2.dp,
            )
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.auth_loading), fontWeight = FontWeight.SemiBold)
        } else {
            Text(text, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun ApiCredsForm(state: AuthState, vm: AuthViewModel) {
    val uriHandler = LocalUriHandler.current
    val hashFocus = remember { FocusRequester() }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.auth_api_help),
            style = TgTypography.Display.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
            onClick = { runCatching { uriHandler.openUri("https://my.telegram.org") } },
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.auth_api_open_portal))
        }
    }
    AuthField(
        value = state.apiId,
        onValueChange = vm::onApiIdChanged,
        label = stringResource(R.string.auth_api_id),
        keyboardType = KeyboardType.Number,
        imeAction = ImeAction.Next,
        onImeAction = { runCatching { hashFocus.requestFocus() } },
        textStyle = TgTypography.Mono,
        enabled = !state.loading,
    )
    AuthField(
        value = state.apiHash,
        onValueChange = vm::onApiHashChanged,
        label = stringResource(R.string.auth_api_hash),
        keyboardType = KeyboardType.Ascii,
        imeAction = ImeAction.Done,
        onImeAction = vm::submitApiCreds,
        textStyle = TgTypography.Mono,
        enabled = !state.loading,
        modifier = Modifier.focusRequester(hashFocus),
    )
    ErrorBanner(error = state.resolvedError(), onDismiss = vm::clearError)
    AuthButton(
        text = stringResource(R.string.auth_api_save),
        loading = state.loading,
        onClick = vm::submitApiCreds,
    )
}

@Composable
private fun ColumnScope.PhoneForm(state: AuthState, vm: AuthViewModel) {
    Text(
        text = stringResource(R.string.auth_welcome_back),
        style = TgTypography.Display.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.Bold,
    )
    AuthField(
        value = state.phone,
        onValueChange = vm::onPhoneChanged,
        label = stringResource(R.string.auth_phone_label),
        placeholder = stringResource(R.string.auth_phone_hint),
        keyboardType = KeyboardType.Phone,
        imeAction = ImeAction.Done,
        onImeAction = vm::submitPhone,
        textStyle = TgTypography.Tabular.copy(fontSize = 16.sp),
        enabled = !state.loading,
    )
    ErrorBanner(error = state.resolvedError(), onDismiss = vm::clearError)
    AuthButton(
        text = stringResource(R.string.auth_phone_continue),
        loading = state.loading,
        onClick = vm::submitPhone,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
        Text(
            text = stringResource(R.string.auth_or),
            style = TgTypography.Caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
    OutlinedButton(
        onClick = vm::startQrLogin,
        enabled = !state.loading,
        shape = TgShapes.Large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp),
    ) {
        Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.auth_qr_button),
            fontWeight = FontWeight.Medium,
        )
    }
    Text(
        text = stringResource(R.string.auth_qr_hint),
        style = TgTypography.Caption,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.align(Alignment.CenterHorizontally),
    )
    TextButton(
        onClick = vm::goToApiCreds,
        enabled = !state.loading,
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .heightIn(min = 48.dp),
    ) {
        Text(
            text = stringResource(R.string.auth_change_api_creds),
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun ColumnScope.CodeForm(state: AuthState, vm: AuthViewModel) {
    val displayPhone = state.codeInfo?.phoneNumber?.ifBlank { state.phone } ?: state.phone
    val deliveryText = when (state.codeInfo?.channel) {
        AuthCodeChannel.TELEGRAM_APP -> stringResource(R.string.auth_code_via_telegram_app, displayPhone)
        AuthCodeChannel.SMS, AuthCodeChannel.SMS_WORD, AuthCodeChannel.SMS_PHRASE ->
            stringResource(R.string.auth_code_via_sms, displayPhone)
        AuthCodeChannel.CALL, AuthCodeChannel.FLASH_CALL, AuthCodeChannel.MISSED_CALL ->
            stringResource(R.string.auth_code_via_call, displayPhone)
        AuthCodeChannel.FRAGMENT -> stringResource(R.string.auth_code_via_fragment, displayPhone)
        AuthCodeChannel.FIREBASE_ANDROID -> stringResource(R.string.auth_code_via_firebase, displayPhone)
        else -> stringResource(R.string.auth_code_via_unknown, displayPhone)
    }
    val resendLabel = when {
        state.resendWaitSeconds > 0 -> stringResource(R.string.auth_code_resend_wait, state.resendWaitSeconds)
        state.codeInfo?.nextChannel == AuthCodeChannel.SMS -> stringResource(R.string.auth_code_resend_sms)
        state.codeInfo?.nextChannel == AuthCodeChannel.CALL ||
            state.codeInfo?.nextChannel == AuthCodeChannel.FLASH_CALL ||
            state.codeInfo?.nextChannel == AuthCodeChannel.MISSED_CALL ->
            stringResource(R.string.auth_code_resend_call)
        else -> stringResource(R.string.auth_code_resend)
    }
    val canResend = state.resendWaitSeconds == 0 && state.cooldownSeconds == 0 && !state.loading

    Text(
        text = stringResource(R.string.auth_code_title),
        style = TgTypography.Display.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.Bold,
    )
    Text(
        text = deliveryText,
        style = TgTypography.Display.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    AuthField(
        value = state.code,
        onValueChange = vm::onCodeChanged,
        label = stringResource(R.string.auth_code_title),
        keyboardType = KeyboardType.Number,
        imeAction = ImeAction.Done,
        onImeAction = vm::submitCode,
        textStyle = TgTypography.Mono.copy(fontSize = 18.sp, letterSpacing = 4.sp),
        enabled = !state.loading && state.cooldownSeconds == 0,
    )
    if (state.attemptsRemaining < 3) {
        Text(
            text = stringResource(R.string.auth_code_attempts_remaining, state.attemptsRemaining),
            style = TgTypography.Caption.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (state.cooldownSeconds > 0) {
        Text(
            text = stringResource(R.string.auth_code_cooldown, state.cooldownSeconds),
            style = TgTypography.Caption.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.error,
        )
    }
    ErrorBanner(error = state.resolvedError(), onDismiss = vm::clearError)
    AuthButton(
        text = stringResource(R.string.auth_phone_continue),
        loading = state.loading,
        enabled = state.cooldownSeconds == 0,
        onClick = vm::submitCode,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        TextButton(
            onClick = vm::goToPhone,
            enabled = !state.loading,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(
                text = stringResource(R.string.auth_change_phone),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(
            onClick = vm::resendCode,
            enabled = canResend,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(
                text = resendLabel,
                style = TgTypography.Display.labelLarge.copy(fontFeatureSettings = "tnum"),
                color = if (canResend) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
    TextButton(
        onClick = vm::startQrLogin,
        enabled = !state.loading,
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .heightIn(min = 48.dp),
    ) {
        Text(
            text = stringResource(R.string.auth_code_no_code_qr),
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun ColumnScope.QrLoginForm(state: AuthState, vm: AuthViewModel) {
    val context = LocalContext.current
    var localNotice by remember(state.qrLink) { mutableStateOf<String?>(null) }
    var localInfo by remember(state.qrLink) { mutableStateOf<String?>(null) }
    val missingAppMsg = stringResource(R.string.auth_qr_no_telegram_app)
    val copiedMsg = stringResource(R.string.auth_qr_link_copied)
    val qrCodeDesc = stringResource(R.string.auth_qr_code_desc)

    val qrMatrix = remember(state.qrLink) {
        if (state.qrLink.isBlank()) {
            null
        } else {
            runCatching { QRCodeWriter().encode(state.qrLink, BarcodeFormat.QR_CODE, 0, 0) }.getOrNull()
        }
    }

    Text(
        text = stringResource(R.string.auth_qr_title),
        style = TgTypography.Display.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.Bold,
    )
    Text(
        text = stringResource(R.string.auth_qr_subtitle),
        style = TgTypography.Display.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Surface(
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .size(208.dp),
        shape = TgShapes.XLarge,
        color = if (qrMatrix != null) Color.White else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (qrMatrix != null) {
                Canvas(
                    modifier = Modifier
                        .size(180.dp)
                        .semantics { contentDescription = qrCodeDesc },
                ) {
                    val w = qrMatrix.width
                    val h = qrMatrix.height
                    val cellW = size.width / w
                    val cellH = size.height / h
                    for (y in 0 until h) {
                        for (x in 0 until w) {
                            if (qrMatrix.get(x, y)) {
                                drawRect(
                                    color = Color.Black,
                                    topLeft = Offset(x * cellW, y * cellH),
                                    size = Size(cellW + 0.5f, cellH + 0.5f),
                                )
                            }
                        }
                    }
                }
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
    localInfo?.let { info ->
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = TgShapes.Large,
            color = MaterialTheme.colorScheme.tertiaryContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = info,
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
    ErrorBanner(error = state.resolvedError() ?: localNotice, onDismiss = {
        localNotice = null
        vm.clearError()
    })
    AuthButton(
        text = stringResource(R.string.auth_qr_open_telegram),
        loading = state.loading,
        enabled = state.qrLink.isNotBlank(),
        onClick = {
            localNotice = null
            localInfo = null
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(state.qrLink))
                context.startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                localNotice = missingAppMsg
            } catch (t: Throwable) {
                localNotice = t.message ?: missingAppMsg
            }
        },
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        TextButton(
            onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("Telegram login link", state.qrLink).apply {
                    description.extras = PersistableBundle().apply {
                        val key = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            ClipDescription.EXTRA_IS_SENSITIVE
                        } else {
                            "android.content.extra.IS_SENSITIVE"
                        }
                        putBoolean(key, true)
                    }
                }
                cm.setPrimaryClip(clip)
                localNotice = null
                localInfo = copiedMsg
            },
            enabled = state.qrLink.isNotBlank(),
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(
                text = stringResource(R.string.auth_qr_copy_link),
                color = MaterialTheme.colorScheme.primary,
            )
        }
        TextButton(
            onClick = vm::goToPhone,
            enabled = !state.loading,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(
                text = stringResource(R.string.auth_qr_use_phone),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ColumnScope.EmailAddressForm(state: AuthState, vm: AuthViewModel) {
    Text(
        text = stringResource(R.string.auth_email_title),
        style = TgTypography.Display.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.Bold,
    )
    Text(
        text = stringResource(R.string.auth_email_subtitle),
        style = TgTypography.Display.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    AuthField(
        value = state.email,
        onValueChange = vm::onEmailChanged,
        label = stringResource(R.string.auth_email_label),
        keyboardType = KeyboardType.Email,
        imeAction = ImeAction.Done,
        onImeAction = vm::submitEmail,
        enabled = !state.loading,
    )
    ErrorBanner(error = state.resolvedError(), onDismiss = vm::clearError)
    AuthButton(
        text = stringResource(R.string.auth_phone_continue),
        loading = state.loading,
        onClick = vm::submitEmail,
    )
    TextButton(
        onClick = vm::goToPhone,
        enabled = !state.loading,
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .heightIn(min = 48.dp),
    ) {
        Text(
            text = stringResource(R.string.auth_change_phone),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ColumnScope.EmailCodeForm(state: AuthState, vm: AuthViewModel) {
    Text(
        text = stringResource(R.string.auth_email_code_title),
        style = TgTypography.Display.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.Bold,
    )
    Text(
        text = stringResource(R.string.auth_email_code_subtitle, state.emailPattern.ifBlank { state.email }),
        style = TgTypography.Display.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    AuthField(
        value = state.emailCode,
        onValueChange = vm::onEmailCodeChanged,
        label = stringResource(R.string.auth_code_title),
        keyboardType = KeyboardType.Number,
        imeAction = ImeAction.Done,
        onImeAction = vm::submitEmailCode,
        textStyle = TgTypography.Mono.copy(fontSize = 18.sp, letterSpacing = 4.sp),
        enabled = !state.loading,
    )
    ErrorBanner(error = state.resolvedError(), onDismiss = vm::clearError)
    AuthButton(
        text = stringResource(R.string.auth_phone_continue),
        loading = state.loading,
        onClick = vm::submitEmailCode,
    )
    TextButton(
        onClick = vm::goToPhone,
        enabled = !state.loading,
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .heightIn(min = 48.dp),
    ) {
        Text(
            text = stringResource(R.string.auth_change_phone),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ColumnScope.PasswordForm(state: AuthState, vm: AuthViewModel) {
    val context = LocalContext.current
    var reveal by remember { mutableStateOf(false) }

    DisposableEffect(context) {
        val window = context.findActivity()?.window
        val hadSecure = ((window?.attributes?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE) != 0
        if (!hadSecure) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (!hadSecure) {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    Text(
        text = stringResource(R.string.auth_password_title),
        style = TgTypography.Display.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.Bold,
    )
    Text(
        text = stringResource(R.string.auth_password_subtitle),
        style = TgTypography.Display.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    AuthField(
        value = state.password,
        onValueChange = vm::onPasswordChanged,
        label = stringResource(R.string.auth_password_label),
        keyboardType = KeyboardType.Password,
        imeAction = ImeAction.Done,
        onImeAction = vm::submitPassword,
        isPassword = true,
        revealPassword = reveal,
        onToggleReveal = { reveal = !reveal },
        enabled = !state.loading,
    )
    ErrorBanner(error = state.resolvedError(), onDismiss = vm::clearError)
    AuthButton(
        text = stringResource(R.string.auth_password_continue),
        loading = state.loading,
        onClick = vm::submitPassword,
    )
    TextButton(
        onClick = vm::goToPhone,
        enabled = !state.loading,
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .heightIn(min = 48.dp),
    ) {
        Text(
            text = stringResource(R.string.auth_change_phone),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ColumnScope.RegistrationForm(state: AuthState, vm: AuthViewModel) {
    Text(
        text = stringResource(R.string.auth_registration_title),
        style = TgTypography.Display.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.Bold,
    )
    Text(
        text = stringResource(R.string.auth_registration_subtitle),
        style = TgTypography.Display.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val lastNameFocus = remember { FocusRequester() }
    AuthField(
        value = state.firstName,
        onValueChange = vm::onFirstNameChanged,
        label = stringResource(R.string.auth_first_name),
        keyboardType = KeyboardType.Text,
        imeAction = ImeAction.Next,
        onImeAction = { runCatching { lastNameFocus.requestFocus() } },
        enabled = !state.loading,
    )
    AuthField(
        value = state.lastName,
        onValueChange = vm::onLastNameChanged,
        label = stringResource(R.string.auth_last_name),
        keyboardType = KeyboardType.Text,
        imeAction = ImeAction.Done,
        onImeAction = vm::submitRegistration,
        enabled = !state.loading,
        modifier = Modifier.focusRequester(lastNameFocus),
    )
    ErrorBanner(error = state.resolvedError(), onDismiss = vm::clearError)
    AuthButton(
        text = stringResource(R.string.auth_registration_submit),
        loading = state.loading,
        onClick = vm::submitRegistration,
    )
    TextButton(
        onClick = vm::goToPhone,
        enabled = !state.loading,
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .heightIn(min = 48.dp),
    ) {
        Text(
            text = stringResource(R.string.auth_change_phone),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DoneScreen() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.size(56.dp),
        )
        Text(
            text = stringResource(R.string.auth_done_title),
            style = TgTypography.Display.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(R.string.auth_done_subtitle),
            style = TgTypography.Display.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

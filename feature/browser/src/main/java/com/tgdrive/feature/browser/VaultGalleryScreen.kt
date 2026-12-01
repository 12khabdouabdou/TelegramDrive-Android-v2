package com.tgdrive.feature.browser

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.security.BackupCrypto

/**
 * RAM-only PassVault 2.0 media pager enforcing [WindowManager.LayoutParams.FLAG_SECURE].
 * Plaintext decrypted image bytes live strictly inside volatile memory and are wiped when paged away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultGalleryScreen(
    items: List<FileCacheEntity>,
    initialIndex: Int = 0,
    decryptToMemory: suspend (FileCacheEntity) -> ByteArray?,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    DisposableEffect(context) {
        val window = context.findVaultGalleryActivity()?.window
        val hadSecure = ((window?.attributes?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE) != 0
        if (!hadSecure) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            if (!hadSecure) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    val safeItems = items.ifEmpty { return }
    val pagerState = rememberPagerState(
        initialPage = initialIndex.coerceIn(0, safeItems.lastIndex),
        pageCount = { safeItems.size },
    )
    Scaffold(
        containerColor = Color.Black,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Black.copy(alpha = 0.72f),
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                ),
                title = {
                    val cur = safeItems.getOrNull(pagerState.currentPage)
                    Text(
                        text = BackupCrypto.stripEncryptedExtension(cur?.effectiveFileName ?: cur?.fileName.orEmpty()),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.Close, contentDescription = "Close Vault Gallery")
                    }
                },
            )
        },
    ) { padding ->
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) { page ->
            val entity = safeItems[page]
            var bitmap by remember(entity.chatId, entity.messageId) { mutableStateOf<Bitmap?>(null) }
            var loading by remember(entity.chatId, entity.messageId) { mutableStateOf(true) }

            DisposableEffect(entity.chatId, entity.messageId) {
                onDispose {
                    bitmap?.recycle()
                    bitmap = null
                }
            }

            LaunchedEffect(entity.chatId, entity.messageId) {
                loading = true
                val bytes = decryptToMemory(entity)
                if (bytes != null && bytes.isNotEmpty()) {
                    bitmap = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
                    bytes.fill(0)
                }
                loading = false
            }

            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    loading -> CircularProgressIndicator(color = Color.White)
                    bitmap != null -> {
                        val bmp = bitmap ?: return@Box
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = entity.fileName,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                        )
                    }
                    else -> Text(
                        text = "RAM preview unavailable — tap file in Vault to decrypt full item",
                        color = Color.White.copy(alpha = 0.75f),
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PassVault2SecuritySheet(
    recoveryWords: List<String>,
    shamirShares: List<String>,
    zkShareUrl: String?,
    statusMessage: String?,
    onGenerateRecoveryKit: () -> Unit,
    onRotatePassphraseInstant: (oldPass: String, newPass: String) -> Unit,
    onGenerateZkShareLink: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current
    var oldPass by remember { mutableStateOf("") }
    var newPass by remember { mutableStateOf("") }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Filled.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = "PassVault 2.0 Security (TGE3 Envelope)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (!statusMessage.isNullOrBlank()) {
                Text(
                    text = statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Button(onClick = onGenerateRecoveryKit, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Key, contentDescription = null)
                Spacer(Modifier.height(0.dp).padding(horizontal = 4.dp))
                Text("Generate 24-Word Kit & 2-of-3 Shamir Shares")
            }

            if (recoveryWords.isNotEmpty()) {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("24-Word Recovery Kit", fontWeight = FontWeight.Medium)
                            IconButton(
                                onClick = { clipboard.setText(AnnotatedString(recoveryWords.joinToString(" "))) },
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy 24 words")
                            }
                        }
                        Text(
                            text = recoveryWords.mapIndexed { idx, w -> "${idx + 1}.$w" }.joinToString("  "),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }

            if (shamirShares.isNotEmpty()) {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("2-of-3 Shamir Social Recovery Shares", fontWeight = FontWeight.Medium)
                        shamirShares.forEachIndexed { i, share ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Share ${i + 1}: $share",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                IconButton(onClick = { clipboard.setText(AnnotatedString(share)) }) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy share")
                                }
                            }
                        }
                    }
                }
            }

            Text("Instant Passphrase Rotation (Re-wraps VMK only)", style = MaterialTheme.typography.labelLarge)
            OutlinedTextField(
                value = oldPass,
                onValueChange = { oldPass = it },
                label = { Text("Current passphrase") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = newPass,
                onValueChange = { newPass = it },
                label = { Text("New passphrase (8+ chars)") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                onClick = { onRotatePassphraseInstant(oldPass, newPass) },
                enabled = oldPass.isNotBlank() && newPass.trim().length >= 8,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Rotate Passphrase Instantly")
            }

            OutlinedButton(onClick = onGenerateZkShareLink, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Link, contentDescription = null)
                Spacer(Modifier.padding(horizontal = 4.dp))
                Text("Create Zero-Knowledge #k= Share Link")
            }
            if (!zkShareUrl.isNullOrBlank()) {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = zkShareUrl,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        IconButton(onClick = { clipboard.setText(AnnotatedString(zkShareUrl)) }) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy #k= share link")
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

private tailrec fun Context.findVaultGalleryActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findVaultGalleryActivity()
    else -> null
}

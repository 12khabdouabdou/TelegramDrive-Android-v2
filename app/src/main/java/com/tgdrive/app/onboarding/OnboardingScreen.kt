package com.tgdrive.app.onboarding

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tgdrive.app.R
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.datastore.AppPreferences
import com.tgdrive.designsystem.components.MidnightBackdrop
import com.tgdrive.designsystem.components.MidnightGradientButton
import com.tgdrive.designsystem.components.MidnightStatusPill
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val preferences: AppPreferences,
    private val dispatchers: DispatchersProvider,
) : ViewModel() {
    fun complete(onDone: () -> Unit) {
        viewModelScope.launch(dispatchers.io) {
            try {
                preferences.update { it.copy(onboardingCompleted = true) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {}
            withContext(dispatchers.main) { onDone() }
        }
    }
}

private data class Slide(
    val icon: ImageVector,
    @StringRes val titleRes: Int,
    @StringRes val bodyRes: Int,
)

private val slides = listOf(
    Slide(
        Icons.Filled.Send,
        R.string.onboarding_slide1_title,
        R.string.onboarding_slide1_body,
    ),
    Slide(
        Icons.Filled.CloudUpload,
        R.string.onboarding_slide2_title,
        R.string.onboarding_slide2_body,
    ),
    Slide(
        Icons.Filled.Sync,
        R.string.onboarding_slide3_title,
        R.string.onboarding_slide3_body,
    ),
    Slide(
        Icons.Filled.Lock,
        R.string.onboarding_slide4_title,
        R.string.onboarding_slide4_body,
    ),
)

@Composable
fun OnboardingScreen(onDone: () -> Unit, vm: OnboardingViewModel = hiltViewModel()) {
    val pagerState = rememberPagerState(pageCount = { slides.size })
    val scope = rememberCoroutineScope()
    val isLast = pagerState.currentPage == slides.lastIndex
    var finishing by remember { mutableStateOf(false) }

    fun finishOnboarding() {
        if (finishing) return
        finishing = true
        vm.complete(onDone)
    }

    BackHandler(enabled = pagerState.currentPage > 0) {
        scope.launch {
            pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
        }
    }

    MidnightBackdrop(
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MidnightStatusPill(
                        text = stringResource(
                            R.string.onboarding_page_indicator_desc,
                            pagerState.currentPage + 1,
                            slides.size,
                        ),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    if (!isLast) {
                        TextButton(
                            onClick = ::finishOnboarding,
                            enabled = !finishing,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                stringResource(R.string.onboarding_skip),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) { page ->
                    val slide = slides[page]
                    val accent = if (page % 2 == 0) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.secondary
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Surface(
                            modifier = Modifier.size(116.dp),
                            shape = TgShapes.XXLarge,
                            color = TgGlass.surfaceColor,
                            border = BorderStroke(1.dp, TgGlass.borderBrush),
                            shadowElevation = 12.dp,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Surface(
                                    modifier = Modifier.size(68.dp),
                                    shape = TgShapes.XLarge,
                                    color = accent.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, accent.copy(alpha = 0.36f)),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            slide.icon,
                                            contentDescription = null,
                                            tint = accent,
                                            modifier = Modifier.size(34.dp),
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(36.dp))
                        Text(
                            stringResource(slide.titleRes),
                            style = TgTypography.Display.displayMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            stringResource(slide.bodyRes),
                            style = TgTypography.Display.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 12.dp),
                        )
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                ) {
                    val indicatorDesc = stringResource(
                        R.string.onboarding_page_indicator_desc,
                        pagerState.currentPage + 1,
                        slides.size,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.semantics { contentDescription = indicatorDesc },
                    ) {
                        slides.indices.forEach { idx ->
                            val isSelected = idx == pagerState.currentPage
                            val width by animateDpAsState(
                                targetValue = if (isSelected) 28.dp else 8.dp,
                                label = "indicatorWidth",
                            )
                            Box(
                                modifier = Modifier
                                    .height(6.dp)
                                    .width(width)
                                    .clip(TgShapes.Pill)
                                    .then(
                                        if (isSelected) {
                                            Modifier.background(TgGlass.primaryGradientBrush)
                                        } else {
                                            Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                        },
                                    ),
                            )
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                    MidnightGradientButton(
                        text = stringResource(
                            if (isLast) R.string.onboarding_get_started else R.string.onboarding_next,
                        ),
                        onClick = {
                            if (isLast) {
                                finishOnboarding()
                            } else {
                                scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                            }
                        },
                        enabled = !finishing,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

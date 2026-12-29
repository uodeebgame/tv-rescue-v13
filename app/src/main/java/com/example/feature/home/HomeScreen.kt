package com.example.feature.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.egyphs.tvrescue.R
import com.example.design.LiveStatusAnnouncer
import com.example.design.LocalLargeTextMode
import com.example.design.LocalReduceMotion
import com.example.design.TelemetryMonoFontFamily
import com.example.design.TvFeedbackBanner
import com.example.design.TvPrimaryActionButton
import com.example.design.TvRescueColors
import com.example.design.TvSecondaryActionButton
import com.example.design.TvStatusPill
import com.example.domain.action.HeadroomAnalyzer
import com.example.domain.model.CapabilityMode
import com.example.domain.model.PressureBand
import com.example.domain.model.RescueUiState
import com.example.domain.model.ThermalStatusBand

@Composable
fun HomeScreen(
    uiState: RescueUiState,
    onCleanNow: () -> Unit,
    onOpenDetails: () -> Unit,
    onOpenAccessibilitySetup: () -> Unit = {},
    onDismissFeedback: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val cleanFocusRequester = remember { FocusRequester() }
    val reduceMotion = LocalReduceMotion.current
    val largeText = LocalLargeTextMode.current

    LaunchedEffect(Unit) {
        runCatching { cleanFocusRequester.requestFocus() }
    }

    val snap = uiState.snapshot
    val memAvail = snap?.memoryAvailableBytes
    val memTotal = snap?.memoryTotalBytes
    val memUsed = if (memAvail != null && memTotal != null && memTotal > 0L) {
        (memTotal - memAvail).coerceAtLeast(0L)
    } else null
    val targetFraction = if (memUsed != null && memTotal != null && memTotal > 0L) {
        (memUsed.toFloat() / memTotal.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val animatedUsage by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 420, easing = FastOutSlowInEasing),
        label = "home_ram_usage_bar",
    )

    val barColor = when (uiState.memoryPressure) {
        PressureBand.CRITICAL -> TvRescueColors.recoveryCoral
        PressureBand.ELEVATED -> TvRescueColors.attentionAmber
        PressureBand.HEALTHY -> TvRescueColors.healthyMint
        PressureBand.UNAVAILABLE -> TvRescueColors.muted
    }

    val isCleaning = uiState.isRescueRunning || uiState.isRamCleaning || uiState.isCacheCleaning
    val result = uiState.result
    val delta = result?.delta ?: uiState.latestDelta
    val frozenBefore = uiState.quickCleanBeforeSnapshot ?: delta?.baselineSnapshot
    val beforeAvail = frozenBefore?.memoryAvailableBytes
    val beforeTotal = frozenBefore?.memoryTotalBytes
    val afterAvail = delta?.currentSnapshot?.memoryAvailableBytes
    val afterTotal = delta?.currentSnapshot?.memoryTotalBytes
    val hasBeforeAfter = beforeAvail != null && beforeTotal != null && beforeTotal > 0L &&
        afterAvail != null && afterTotal != null && afterTotal > 0L && result != null && !isCleaning

    val a11yEnabled = uiState.permissionsStatus.hasAccessibilityService
    val promptHighlighted = uiState.quickCleanA11yPromptActive && !a11yEnabled

    Box(modifier = modifier.fillMaxSize()) {
        // Subtle ambient brass glow behind the focal RAM readout
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width * 0.50f, size.height * 0.44f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0x28C9A45C),
                        Color(0x0E9B7530),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = size.minDimension * 0.62f,
                ),
                radius = size.minDimension * 0.62f,
                center = center,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LiveStatusAnnouncer(announcement = uiState.liveAnnouncement)

            // Quiet brand mark only — zero overflow menu, zero clutter
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(TvRescueColors.panelRaised)
                        .border(1.dp, TvRescueColors.brass.copy(alpha = 0.42f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_tv_rescue_logo_trans),
                        contentDescription = stringResource(R.string.brand_lockup_title),
                        modifier = Modifier.size(26.dp),
                        contentScale = ContentScale.Fit,
                    )
                }
                Text(
                    text = stringResource(R.string.brand_lockup_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = TvRescueColors.text,
                    fontWeight = FontWeight.Bold,
                )
            }

            if (uiState.feedbackText != null || uiState.feedbackMessageRes != null) {
                Spacer(modifier = Modifier.height(10.dp))
                TvFeedbackBanner(
                    message = uiState.feedbackText,
                    messageRes = uiState.feedbackMessageRes,
                    isError = uiState.feedbackIsError,
                    onDismiss = onDismissFeedback,
                )
            }

            Spacer(modifier = Modifier.weight(1f, fill = true))

            // Single centered core loop surface
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 1) RAM in use number + one thin usage bar
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.home_memory_in_use_label),
                        style = MaterialTheme.typography.titleMedium,
                        color = TvRescueColors.muted,
                        fontSize = if (largeText) 18.sp else 16.sp,
                        letterSpacing = 0.4.sp,
                    )

                    Text(
                        text = if (memUsed != null && memTotal != null && memTotal > 0L) {
                            stringResource(
                                R.string.home_memory_ratio,
                                HeadroomAnalyzer.formatBytes(memUsed),
                                HeadroomAnalyzer.formatBytes(memTotal),
                            )
                        } else {
                            stringResource(R.string.home_memory_unavailable)
                        },
                        style = MaterialTheme.typography.displayLarge,
                        fontFamily = TelemetryMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = if (largeText) 42.sp else 36.sp,
                        lineHeight = if (largeText) 48.sp else 42.sp,
                        color = TvRescueColors.text,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("home_ram_readout"),
                    )

                    // Thin usage bar
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 520.dp)
                            .height(10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(TvRescueColors.panelSoft)
                            .semantics {
                                progressBarRangeInfo = ProgressBarRangeInfo(animatedUsage, 0f..1f)
                            }
                            .testTag("home_ram_usage_bar"),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(animatedUsage.coerceIn(0f, 1f))
                                .height(10.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(barColor),
                        )
                    }
                }

                // 2) Primary action ("Clean now") + secondary affordance ("Details")
                // Positioned above progress and result cards so Details is never covered or pushed
                // below the fold after a clean run.
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvPrimaryActionButton(
                        label = stringResource(if (isCleaning) R.string.home_cleaning else R.string.home_clean_now),
                        icon = Icons.Rounded.CleaningServices,
                        onClick = { if (!isCleaning) onCleanNow() },
                        enabled = true,
                        testTag = "home_clean_now_button",
                        height = 52.dp,
                        modifier = Modifier
                            .widthIn(min = 200.dp)
                            .focusRequester(cleanFocusRequester),
                    )
                    TvSecondaryActionButton(
                        label = stringResource(R.string.home_details),
                        icon = Icons.Rounded.List,
                        onClick = onOpenDetails,
                        testTag = "home_details_button",
                        height = 52.dp,
                        accentColor = TvRescueColors.brassHighlight,
                    )
                }

                // Live force-stop queue progress while cleaning (never a dead screen)
                AnimatedVisibility(
                    visible = isCleaning && (uiState.quickCleanCurrentApp != null || uiState.quickCleanTotalCount > 0),
                    enter = fadeIn(tween(if (reduceMotion) 0 else 180)),
                    exit = fadeOut(tween(if (reduceMotion) 0 else 120)),
                ) {
                    val total = uiState.quickCleanTotalCount.coerceAtLeast(1)
                    val remaining = uiState.quickCleanRemainingCount.coerceIn(0, total)
                    val progressFrac = (uiState.ramCleanProgress ?: ((total - remaining).toFloat() / total.toFloat())).coerceIn(0f, 1f)
                    val animatedQueueProgress by animateFloatAsState(
                        targetValue = progressFrac,
                        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 280, easing = FastOutSlowInEasing),
                        label = "home_clean_progress_bar",
                    )

                    Column(
                        modifier = Modifier
                            .widthIn(max = 520.dp)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(TvRescueColors.panel)
                            .border(1.dp, TvRescueColors.brass.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 18.dp, vertical = 10.dp)
                            .testTag("home_clean_progress"),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = uiState.quickCleanCurrentApp?.let {
                                    stringResource(R.string.home_stopping_app, it)
                                } ?: stringResource(R.string.home_cleaning),
                                style = MaterialTheme.typography.titleMedium,
                                color = TvRescueColors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            TvStatusPill(
                                label = stringResource(R.string.home_apps_left, remaining),
                                accentColor = TvRescueColors.brassHighlight,
                                modifier = Modifier.testTag("home_clean_remaining_pill"),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(TvRescueColors.panelSoft)
                                .semantics {
                                    progressBarRangeInfo = ProgressBarRangeInfo(animatedQueueProgress, 0f..1f)
                                }
                                .testTag("home_clean_progress_bar"),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(animatedQueueProgress.coerceIn(0f, 1f))
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(TvRescueColors.brassHighlight),
                            )
                        }
                    }
                }

                // 3) Frozen Before -> Freshly Measured After result
                AnimatedVisibility(
                    visible = hasBeforeAfter,
                    enter = fadeIn(tween(if (reduceMotion) 0 else 220)),
                    exit = fadeOut(tween(if (reduceMotion) 0 else 140)),
                ) {
                    if (beforeAvail != null && beforeTotal != null && beforeTotal > 0L &&
                        afterAvail != null && afterTotal != null && afterTotal > 0L && result != null
                    ) {
                        val beforeUsed = (beforeTotal - beforeAvail).coerceAtLeast(0L)
                        val afterUsed = (afterTotal - afterAvail).coerceAtLeast(0L)
                        val freedBytes = beforeUsed - afterUsed
                        val stoppedCount = result?.processesSignaledCount ?: uiState.quickCleanStoppedCount
                        val skippedCount = if ((result?.skippedActions?.isNotEmpty() == true)) {
                            result.skippedActions.size
                        } else {
                            uiState.quickCleanSkippedCount
                        }

                        val badgeColor = when {
                            freedBytes > 0L -> TvRescueColors.healthyMint
                            freedBytes < 0L -> TvRescueColors.attentionAmber
                            else -> TvRescueColors.muted
                        }
                        val deltaLabel = when {
                            freedBytes > 0L -> stringResource(R.string.home_freed, HeadroomAnalyzer.formatBytes(freedBytes))
                            freedBytes == 0L -> stringResource(R.string.home_no_change)
                            else -> stringResource(R.string.home_used_more, HeadroomAnalyzer.formatBytes(-freedBytes))
                        }

                        val countLabel = when {
                            stoppedCount > 0 && skippedCount > 0 ->
                                stringResource(R.string.home_stopped_partial, stoppedCount, skippedCount)
                            stoppedCount > 0 ->
                                stringResource(R.string.home_stopped_count, stoppedCount)
                            skippedCount > 0 ->
                                stringResource(R.string.home_skipped_count, skippedCount)
                            else -> null
                        }

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(TvRescueColors.panel)
                                .border(
                                    BorderStroke(
                                        1.dp,
                                        if (freedBytes > 0L) TvRescueColors.healthyMint.copy(alpha = 0.45f) else TvRescueColors.line,
                                    ),
                                    RoundedCornerShape(16.dp),
                                )
                                .padding(horizontal = 22.dp, vertical = 10.dp)
                                .testTag("home_result_card"),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = HeadroomAnalyzer.formatBytes(beforeUsed),
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontFamily = TelemetryMonoFontFamily,
                                    color = TvRescueColors.muted,
                                    fontSize = if (largeText) 22.sp else 19.sp,
                                    modifier = Modifier.testTag("home_result_before"),
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                    contentDescription = null,
                                    tint = badgeColor,
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = HeadroomAnalyzer.formatBytes(afterUsed),
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontFamily = TelemetryMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = if (freedBytes > 0L) TvRescueColors.healthyMint else TvRescueColors.text,
                                    fontSize = if (largeText) 22.sp else 19.sp,
                                    modifier = Modifier.testTag("home_result_after"),
                                )
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TvStatusPill(
                                    label = deltaLabel,
                                    accentColor = badgeColor,
                                    leadingIcon = if (freedBytes > 0L) Icons.Rounded.CheckCircle else null,
                                    modifier = Modifier.testTag("home_result_delta"),
                                )
                                if (countLabel != null) {
                                    TvStatusPill(
                                        label = countLabel,
                                        accentColor = if (stoppedCount > 0) TvRescueColors.brassHighlight else TvRescueColors.attentionAmber,
                                        modifier = Modifier.testTag("home_result_counts"),
                                    )
                                }
                                if (uiState.quickCleanAlreadyStoppedCount > 0) {
                                    TvStatusPill(
                                        label = stringResource(
                                            R.string.home_already_stopped_count,
                                            uiState.quickCleanAlreadyStoppedCount,
                                        ),
                                        accentColor = TvRescueColors.muted,
                                        modifier = Modifier.testTag("home_result_already_stopped"),
                                    )
                                }
                            }

                            if (uiState.quickCleanCandidateCount > 0 || result != null) {
                                Text(
                                    text = stringResource(
                                        R.string.home_queue_summary,
                                        uiState.quickCleanCandidateCount.coerceAtLeast(uiState.quickCleanTotalCount),
                                        stoppedCount,
                                        uiState.quickCleanAlreadyStoppedCount,
                                        skippedCount,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = TelemetryMonoFontFamily,
                                    color = TvRescueColors.muted,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.testTag("home_result_queue_summary"),
                                )
                            }

                            if (stoppedCount > 0 && freedBytes <= 0L) {
                                Text(
                                    text = stringResource(R.string.home_stopped_no_drop),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TvRescueColors.attentionAmber,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.testTag("home_result_no_drop_note"),
                                )
                            }

                            if (uiState.quickCleanSkippedDetails.isNotEmpty()) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier.testTag("home_result_skip_reasons"),
                                ) {
                                    uiState.quickCleanSkippedDetails.take(4).forEach { line ->
                                        Text(
                                            text = line,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontFamily = TelemetryMonoFontFamily,
                                            color = TvRescueColors.attentionAmber,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // One-step Accessibility prompt whenever the service is off, with one-line reason
                if (!a11yEnabled) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (promptHighlighted) {
                                    TvRescueColors.attentionAmber.copy(alpha = 0.14f)
                                } else {
                                    TvRescueColors.panel.copy(alpha = 0.9f)
                                },
                            )
                            .border(
                                width = if (promptHighlighted) 2.dp else 1.dp,
                                color = if (promptHighlighted) {
                                    TvRescueColors.attentionAmber
                                } else {
                                    TvRescueColors.attentionAmber.copy(alpha = 0.42f)
                                },
                                shape = RoundedCornerShape(14.dp),
                            )
                            .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
                            .testTag("home_accessibility_strip"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AccessibilityNew,
                            contentDescription = null,
                            tint = TvRescueColors.attentionAmber,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.home_a11y_short_reason),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TvRescueColors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TvSecondaryActionButton(
                            label = stringResource(R.string.home_a11y_turn_on),
                            icon = null,
                            onClick = onOpenAccessibilitySetup,
                            testTag = "home_accessibility_button",
                            height = 48.dp,
                            accentColor = TvRescueColors.attentionAmber,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f, fill = true))
        }
    }
}

@Composable
fun formatRatioOrUnavailable(avail: Long?, total: Long?): String {
    if (avail == null || total == null || total <= 0L) {
        return stringResource(R.string.not_available_on_tv)
    }
    return stringResource(
        R.string.health_headroom_format,
        HeadroomAnalyzer.formatBytes(avail),
        HeadroomAnalyzer.formatBytes(total),
    )
}

fun computeUsedOrFreeRatio(avail: Long?, total: Long?): Float {
    if (avail == null || total == null || total <= 0L) return 0f
    return (avail.toFloat() / total.toFloat()).coerceIn(0f, 1f)
}

fun pressureColor(band: PressureBand): Color = when (band) {
    PressureBand.HEALTHY -> TvRescueColors.healthyMint
    PressureBand.ELEVATED -> TvRescueColors.attentionAmber
    PressureBand.CRITICAL -> TvRescueColors.recoveryCoral
    PressureBand.UNAVAILABLE -> TvRescueColors.muted
}

fun pressureIcon(band: PressureBand): ImageVector = when (band) {
    PressureBand.HEALTHY -> Icons.Rounded.CheckCircle
    PressureBand.ELEVATED -> Icons.Rounded.WarningAmber
    PressureBand.CRITICAL -> Icons.Rounded.ErrorOutline
    PressureBand.UNAVAILABLE -> Icons.Rounded.Block
}

@Composable
fun pressureLabel(band: PressureBand): String = when (band) {
    PressureBand.HEALTHY -> stringResource(R.string.pressure_healthy)
    PressureBand.ELEVATED -> stringResource(R.string.pressure_elevated)
    PressureBand.CRITICAL -> stringResource(R.string.pressure_critical)
    PressureBand.UNAVAILABLE -> stringResource(R.string.pressure_unavailable)
}

fun thermalColor(band: ThermalStatusBand): Color = when (band) {
    ThermalStatusBand.COOL -> TvRescueColors.healthyMint
    ThermalStatusBand.LIGHT -> TvRescueColors.brassHighlight
    ThermalStatusBand.MODERATE -> TvRescueColors.attentionAmber
    ThermalStatusBand.SEVERE, ThermalStatusBand.CRITICAL -> TvRescueColors.recoveryCoral
    ThermalStatusBand.UNAVAILABLE -> TvRescueColors.muted
}

@Composable
fun thermalLabel(band: ThermalStatusBand): String = when (band) {
    ThermalStatusBand.COOL -> stringResource(R.string.thermal_cool)
    ThermalStatusBand.LIGHT -> stringResource(R.string.thermal_light)
    ThermalStatusBand.MODERATE -> stringResource(R.string.thermal_moderate)
    ThermalStatusBand.SEVERE -> stringResource(R.string.thermal_severe)
    ThermalStatusBand.CRITICAL -> stringResource(R.string.thermal_critical)
    ThermalStatusBand.UNAVAILABLE -> stringResource(R.string.thermal_unavailable)
}

@Composable
fun capabilityLabel(mode: CapabilityMode?): String = when (mode) {
    CapabilityMode.SYSTEM_STORAGE_AVAILABLE -> stringResource(R.string.cap_system_storage)
    CapabilityMode.MANAGED_DEVICE -> stringResource(R.string.cap_managed_device)
    CapabilityMode.STANDARD_TV, null -> stringResource(R.string.cap_standard_tv)
}

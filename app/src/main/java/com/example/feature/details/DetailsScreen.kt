package com.example.feature.details

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.egyphs.tvrescue.R
import com.example.design.TelemetryMonoFontFamily
import com.example.design.TvFocusableCard
import com.example.design.TvRescueColors
import com.example.design.TvStatusPill
import com.example.domain.model.QuickCleanAppOutcomeStatus
import com.example.domain.model.RescueUiState

private data class DetailsRowItem(
    val testTag: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Color,
    val badge: String? = null,
    val onClick: () -> Unit,
)

@Composable
fun DetailsScreen(
    uiState: RescueUiState,
    onOpenApps: () -> Unit,
    onOpenStorage: () -> Unit,
    onOpenDeepScan: () -> Unit,
    onOpenNetwork: () -> Unit,
    onOpenTweaks: () -> Unit,
    onOpenBloatware: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenRestart: () -> Unit,
    onOpenAccessibilitySetup: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val firstRowFocus = remember { FocusRequester() }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(Unit) {
        runCatching { firstRowFocus.requestFocus() }
    }

    val a11yEnabled = uiState.permissionsStatus.hasAccessibilityService
    val rows = listOf(
        DetailsRowItem(
            testTag = "details_row_apps",
            title = stringResource(R.string.nav_apps),
            subtitle = stringResource(R.string.details_row_apps_sub),
            icon = Icons.Rounded.Apps,
            accent = TvRescueColors.brassHighlight,
            onClick = onOpenApps,
        ),
        DetailsRowItem(
            testTag = "details_row_storage",
            title = stringResource(R.string.nav_storage),
            subtitle = stringResource(R.string.details_row_storage_sub),
            icon = Icons.Rounded.Storage,
            accent = TvRescueColors.brass,
            onClick = onOpenStorage,
        ),
        DetailsRowItem(
            testTag = "details_row_audit",
            title = stringResource(R.string.details_row_audit_title),
            subtitle = stringResource(R.string.details_row_audit_sub),
            icon = Icons.Rounded.HealthAndSafety,
            accent = TvRescueColors.supportBlue,
            onClick = onOpenDeepScan,
        ),
        DetailsRowItem(
            testTag = "details_row_network",
            title = stringResource(R.string.nav_network),
            subtitle = stringResource(R.string.details_row_network_sub),
            icon = Icons.Rounded.NetworkCheck,
            accent = TvRescueColors.supportBlue,
            onClick = onOpenNetwork,
        ),
        DetailsRowItem(
            testTag = "details_row_tweaks",
            title = stringResource(R.string.details_row_tweaks_title),
            subtitle = stringResource(R.string.details_row_tweaks_sub),
            icon = Icons.Rounded.Tune,
            accent = TvRescueColors.brass,
            onClick = onOpenTweaks,
        ),
        DetailsRowItem(
            testTag = "details_row_bloatware",
            title = stringResource(R.string.details_row_bloatware_title),
            subtitle = stringResource(R.string.details_row_bloatware_sub),
            icon = Icons.Rounded.Shield,
            accent = TvRescueColors.muted,
            onClick = onOpenBloatware,
        ),
        DetailsRowItem(
            testTag = "details_row_history",
            title = stringResource(R.string.nav_history),
            subtitle = stringResource(R.string.details_row_history_sub),
            icon = Icons.Rounded.History,
            accent = TvRescueColors.muted,
            onClick = onOpenHistory,
        ),
        DetailsRowItem(
            testTag = "details_row_restart",
            title = stringResource(R.string.nav_restart),
            subtitle = stringResource(R.string.details_row_restart_sub),
            icon = Icons.Rounded.RestartAlt,
            accent = TvRescueColors.attentionAmber,
            onClick = onOpenRestart,
        ),
        DetailsRowItem(
            testTag = "details_row_accessibility",
            title = stringResource(R.string.nav_accessibility_setup),
            subtitle = stringResource(if (a11yEnabled) R.string.details_row_a11y_on else R.string.details_row_a11y_off),
            icon = Icons.Rounded.AccessibilityNew,
            accent = if (a11yEnabled) TvRescueColors.healthyMint else TvRescueColors.attentionAmber,
            badge = stringResource(if (a11yEnabled) R.string.perm_granted else R.string.home_a11y_turn_on),
            onClick = onOpenAccessibilitySetup,
        ),
        DetailsRowItem(
            testTag = "details_row_settings",
            title = stringResource(R.string.nav_settings),
            subtitle = stringResource(R.string.details_row_settings_sub),
            icon = Icons.Rounded.Settings,
            accent = TvRescueColors.muted,
            onClick = onOpenSettings,
        ),
    )

    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .widthIn(max = 780.dp)
                .testTag("details_list"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 56.dp),
        ) {
            item(key = "details_clean_diagnostics") {
                val candidateCount = uiState.quickCleanCandidateCount.coerceAtLeast(uiState.quickCleanTotalCount)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(TvRescueColors.panel)
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .testTag("details_clean_diagnostics"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.details_last_clean_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = TvRescueColors.text,
                    )
                    Text(
                        text = stringResource(
                            R.string.home_queue_summary,
                            candidateCount,
                            uiState.quickCleanStoppedCount,
                            uiState.quickCleanAlreadyStoppedCount,
                            uiState.quickCleanSkippedCount,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = TelemetryMonoFontFamily,
                        color = TvRescueColors.brassHighlight,
                        modifier = Modifier.testTag("details_queue_summary"),
                    )
                    if (uiState.quickCleanAppDiagnostics.isEmpty() && uiState.quickCleanExcludedDiagnostics.isEmpty()) {
                        Text(
                            text = stringResource(R.string.details_last_clean_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TvRescueColors.muted,
                        )
                    } else {
                        uiState.quickCleanAppDiagnostics.forEach { diag ->
                            val (statusLabel, accent) = when (diag.status) {
                                QuickCleanAppOutcomeStatus.STOPPED ->
                                    stringResource(R.string.details_diag_status_stopped) to TvRescueColors.healthyMint
                                QuickCleanAppOutcomeStatus.ALREADY_STOPPED ->
                                    stringResource(R.string.details_diag_status_already_stopped) to TvRescueColors.muted
                                QuickCleanAppOutcomeStatus.SKIPPED ->
                                    stringResource(R.string.details_diag_status_skipped) to TvRescueColors.attentionAmber
                                QuickCleanAppOutcomeStatus.EXCLUDED ->
                                    stringResource(R.string.details_diag_status_excluded) to TvRescueColors.muted
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("details_diag_item_${diag.packageName}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = diag.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TvRescueColors.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = diag.reasonCode,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = TelemetryMonoFontFamily,
                                        color = accent,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                TvStatusPill(
                                    label = statusLabel,
                                    accentColor = accent,
                                )
                            }
                        }
                        if (uiState.quickCleanExcludedDiagnostics.isNotEmpty()) {
                            Text(
                                text = stringResource(
                                    R.string.details_excluded_before_queue_title,
                                    uiState.quickCleanExcludedDiagnostics.size,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = TvRescueColors.muted,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                            uiState.quickCleanExcludedDiagnostics.forEach { diag ->
                                Text(
                                    text = "${diag.label} - ${diag.reasonCode}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = TelemetryMonoFontFamily,
                                    color = TvRescueColors.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("details_excluded_item_${diag.packageName}"),
                                )
                            }
                        }
                    }
                }
            }
            itemsIndexed(rows, key = { _, item -> item.testTag }) { index, item ->
                TvFocusableCard(
                    onClick = item.onClick,
                    testTag = item.testTag,
                    accentColor = item.accent,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (index == 0) Modifier.focusRequester(firstRowFocus) else Modifier)
                        .onFocusChanged { focusState ->
                            if (focusState.isFocused) {
                                val listIndex = index + 1 // Offset by details_clean_diagnostics header item
                                val visible = listState.layoutInfo.visibleItemsInfo
                                val isFullyVisible = visible.any {
                                    it.index == listIndex &&
                                        it.offset >= 0 &&
                                        it.offset + it.size <= listState.layoutInfo.viewportEndOffset
                                }
                                if (!isFullyVisible) {
                                    scope.launch { listState.animateScrollToItem(listIndex) }
                                }
                            }
                        },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(TvRescueColors.panelRaised),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = null,
                                tint = item.accent,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = TvRescueColors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = item.subtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TvRescueColors.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (item.badge != null) {
                            TvStatusPill(
                                label = item.badge,
                                accentColor = item.accent,
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = TvRescueColors.muted,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }
}

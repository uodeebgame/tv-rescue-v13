package com.example.feature.apps

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.SettingsApplications
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.egyphs.tvrescue.R
import com.example.design.GuidedCloseQueueCard
import com.example.design.TvFeedbackBanner
import com.example.design.TvPrimaryActionButton
import com.example.design.TvRescueColors
import com.example.design.TvSecondaryActionButton
import com.example.design.TvStaticPanel
import com.example.design.TvStatusPill
import com.example.domain.model.AppActivityStatus
import com.example.domain.model.AppCandidate
import com.example.domain.model.AppCategory
import com.example.domain.model.AppFilter
import com.example.domain.model.MaintenanceActionType
import com.example.domain.model.RescueUiState
import kotlinx.coroutines.launch

@Composable
fun AppsScreen(
    uiState: RescueUiState,
    onSelectFilter: (AppFilter) -> Unit,
    onSelectApp: (AppCandidate) -> Unit,
    onOpenAppControls: (String) -> Unit,
    onOpenAllAppsSettings: () -> Unit,
    onCloseBackgroundAppsNow: () -> Unit = {},
    onStartCloseAppsQueue: () -> Unit = {},
    onLaunchCurrentQueueApp: () -> Unit = {},
    onSkipCurrentQueueApp: () -> Unit = {},
    onFinishCloseAppsQueue: () -> Unit = {},
    onRefreshTelemetry: () -> Unit,
    onDismissFeedback: () -> Unit,
    loadAppIcon: suspend (String) -> ImageBitmap?,
    onGrantUsageAccess: () -> Unit = {},
    onToggleAppProtected: (AppCandidate) -> Unit = {},
    onToggleAppAllowed: (String, Boolean) -> Unit = { _, _ -> },
    onRequestMaintenanceAction: (AppCandidate, MaintenanceActionType) -> Unit = { _, _ -> },
    onDismissActionFailure: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val hasUsageStatsAccess = uiState.permissionsStatus.hasUsageStatsAccess
    val nonProtectedApps = remember(uiState.candidateApps) {
        uiState.candidateApps.filter { !it.isProtected }
    }
    val filteredApps = remember(nonProtectedApps, uiState.appFilter, hasUsageStatsAccess) {
        when (uiState.appFilter) {
            AppFilter.ALL -> nonProtectedApps
            AppFilter.ACTIVE -> {
                val liveActive = nonProtectedApps.filter { it.isLikelyActive }
                if (liveActive.isNotEmpty() || hasUsageStatsAccess) {
                    liveActive
                } else {
                    nonProtectedApps.filter { it.isNotForceStopped }
                }
            }
            AppFilter.STREAMING -> nonProtectedApps.filter { it.category == AppCategory.STREAMING }
            AppFilter.GAMES -> nonProtectedApps.filter { it.category == AppCategory.GAME }
            AppFilter.RECENTLY_UPDATED -> nonProtectedApps.sortedByDescending { it.lastUpdateTimeMillis }
        }
    }

    val initialFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { initialFocusRequester.requestFocus() }
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var focusedPackage by remember { mutableStateOf<String?>(null) }
    val expandedPackage = focusedPackage
        ?: uiState.selectedApp?.packageName?.takeIf { pkg -> filteredApps.any { it.packageName == pkg } }
        ?: filteredApps.firstOrNull()?.packageName

    Column(
        modifier = modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (uiState.feedbackMessageRes != null || uiState.feedbackText != null) {
            TvFeedbackBanner(
                message = uiState.feedbackText,
                messageRes = uiState.feedbackMessageRes,
                isError = uiState.feedbackIsError,
                onDismiss = onDismissFeedback,
            )
        }

        // Clean Header: Title + Direct Top Actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.apps_screen_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = TvRescueColors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.apps_screen_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvRescueColors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!uiState.closeAppsQueue.isActive) {
                val queueCount = if (uiState.activeUserAppsCount > 0) {
                    uiState.activeUserAppsCount
                } else if (!hasUsageStatsAccess) {
                    uiState.unstoppedUserAppsCount
                } else {
                    0
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvPrimaryActionButton(
                        label = stringResource(R.string.apps_close_bg_now),
                        icon = Icons.Rounded.PowerSettingsNew,
                        onClick = onCloseBackgroundAppsNow,
                        testTag = "apps_close_bg_now_button",
                        height = 48.dp,
                    )
                    if (queueCount > 0) {
                        TvSecondaryActionButton(
                            label = stringResource(R.string.force_stop_remaining_cta, queueCount),
                            icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                            onClick = onStartCloseAppsQueue,
                            testTag = "apps_start_close_queue_button",
                            height = 48.dp,
                            accentColor = TvRescueColors.attentionAmber,
                        )
                    }
                }
            }
        }

        // Compact Category Filter Chips
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(AppFilter.entries) { filter ->
                val selected = uiState.appFilter == filter
                TvSecondaryActionButton(
                    label = filterLabel(filter),
                    icon = if (selected) Icons.Rounded.Check else null,
                    onClick = { onSelectFilter(filter) },
                    testTag = "app_filter_${filter.name.lowercase()}",
                    height = 48.dp,
                    accentColor = if (selected) TvRescueColors.brassHighlight else TvRescueColors.brass,
                    selected = selected,
                    modifier = if (filter == AppFilter.ALL) {
                        Modifier.focusRequester(initialFocusRequester)
                    } else {
                        Modifier
                    },
                )
            }
        }

        // Usage Access state on every filter
        if (!hasUsageStatsAccess) {
            TvStaticPanel(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("apps_usage_access_banner"),
                accentBorder = TvRescueColors.supportBlue.copy(alpha = 0.55f),
                backgroundColor = TvRescueColors.panelRaised,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.apps_usage_access_banner_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = TvRescueColors.supportBlue,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.apps_usage_access_banner_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TvRescueColors.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TvSecondaryActionButton(
                        label = stringResource(R.string.apps_usage_access_cta),
                        icon = Icons.AutoMirrored.Rounded.OpenInNew,
                        onClick = onGrantUsageAccess,
                        testTag = "apps_grant_usage_access_button",
                        height = 48.dp,
                        accentColor = TvRescueColors.supportBlue,
                    )
                }
            }
        } else {
            TvStatusPill(
                label = stringResource(R.string.apps_usage_access_granted),
                accentColor = TvRescueColors.healthyMint,
                leadingIcon = Icons.Rounded.Check,
                modifier = Modifier.testTag("apps_usage_access_granted_pill"),
            )
        }

        val failPkg = uiState.lastActionFailurePackage
        if (failPkg != null) {
            TvStaticPanel(
                modifier = Modifier.fillMaxWidth(),
                backgroundColor = TvRescueColors.panelRaised,
                accentBorder = TvRescueColors.recoveryCoral.copy(alpha = 0.55f),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = listOfNotNull(
                            uiState.lastActionFailureLabel ?: failPkg,
                            uiState.lastActionFailureNote?.takeIf { it.isNotBlank() },
                        ).joinToString(" - "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TvRescueColors.recoveryCoral,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvSecondaryActionButton(
                            label = stringResource(R.string.action_open_it_yourself_cta),
                            icon = Icons.AutoMirrored.Rounded.OpenInNew,
                            onClick = { onOpenAppControls(failPkg) },
                            testTag = "apps_open_it_yourself_button",
                            height = 48.dp,
                            accentColor = TvRescueColors.brassHighlight,
                        )
                        TvSecondaryActionButton(
                            label = stringResource(R.string.done_cta),
                            icon = Icons.Rounded.Close,
                            onClick = onDismissActionFailure,
                            testTag = "apps_dismiss_failure_button",
                            height = 48.dp,
                            accentColor = TvRescueColors.muted,
                        )
                    }
                }
            }
        }

        // ONE surface only: guided queue OR single scrollable list with inline row actions (no duplicate panel)
        if (uiState.closeAppsQueue.isActive) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.TopCenter,
            ) {
                GuidedCloseQueueCard(
                    queueState = uiState.closeAppsQueue,
                    onLaunchCurrentApp = onLaunchCurrentQueueApp,
                    onSkipCurrentApp = onSkipCurrentQueueApp,
                    onFinishQueue = onFinishCloseAppsQueue,
                    modifier = Modifier.widthIn(max = 760.dp),
                )
            }
        } else if (filteredApps.isEmpty()) {
            TvStaticPanel(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                backgroundColor = TvRescueColors.panel,
                contentPadding = PaddingValues(24.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(TvRescueColors.panelRaised),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Apps,
                            contentDescription = null,
                            tint = TvRescueColors.brassHighlight,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(
                            if (uiState.appFilter == AppFilter.ACTIVE) R.string.apps_empty_active_title else R.string.apps_empty_title
                        ),
                        style = MaterialTheme.typography.titleLarge,
                        color = TvRescueColors.text,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(
                            if (uiState.appFilter == AppFilter.ACTIVE) R.string.apps_empty_active_body else R.string.apps_empty_body
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TvRescueColors.muted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(max = 420.dp),
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    if (uiState.appFilter != AppFilter.ALL) {
                        TvPrimaryActionButton(
                            label = stringResource(R.string.apps_show_all_cta),
                            icon = Icons.Rounded.Apps,
                            onClick = { onSelectFilter(AppFilter.ALL) },
                            testTag = "apps_show_all_filter_button",
                            height = 48.dp,
                        )
                    } else if (uiState.permissionsStatus.canOpenAllAppsSettings) {
                        TvPrimaryActionButton(
                            label = stringResource(R.string.open_all_apps_settings),
                            icon = Icons.Rounded.SettingsApplications,
                            onClick = onOpenAllAppsSettings,
                            testTag = "open_all_apps_empty_button",
                            height = 48.dp,
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("apps_candidate_list"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 48.dp),
            ) {
                itemsIndexed(filteredApps, key = { _, app -> app.packageName }) { index, app ->
                    val isExpanded = expandedPackage == app.packageName
                    AppInlineRow(
                        app = app,
                        expanded = isExpanded,
                        isActionRunning = uiState.isAccessibilityActionRunning,
                        loadAppIcon = loadAppIcon,
                        onFocus = {
                            focusedPackage = app.packageName
                            onSelectApp(app)
                            val visible = listState.layoutInfo.visibleItemsInfo
                            val isFullyVisible = visible.any {
                                it.index == index &&
                                    it.offset >= 0 &&
                                    it.offset + it.size <= listState.layoutInfo.viewportEndOffset
                            }
                            if (!isFullyVisible) {
                                scope.launch { listState.animateScrollToItem(index) }
                            }
                        },
                        onSelect = {
                            focusedPackage = app.packageName
                            onSelectApp(app)
                        },
                        onStop = { onRequestMaintenanceAction(app, MaintenanceActionType.FORCE_STOP) },
                        onClearCache = { onRequestMaintenanceAction(app, MaintenanceActionType.CLEAR_CACHE) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AppInlineRow(
    app: AppCandidate,
    expanded: Boolean,
    isActionRunning: Boolean,
    loadAppIcon: suspend (String) -> ImageBitmap?,
    onFocus: () -> Unit,
    onSelect: () -> Unit,
    onStop: () -> Unit,
    onClearCache: () -> Unit,
) {
    val iconBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = app.packageName) {
        value = loadAppIcon(app.packageName)
    }
    val (statusLabel, statusAccent) = statusPillSpec(app)
    var rowFocused by remember { mutableStateOf(false) }

    val borderColor = when {
        rowFocused -> TvRescueColors.brassHighlight
        expanded -> TvRescueColors.brass.copy(alpha = 0.65f)
        else -> TvRescueColors.line
    }
    val bgColor = when {
        rowFocused -> TvRescueColors.panelRaised
        expanded -> TvRescueColors.panelSoft
        else -> TvRescueColors.panel
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .border(BorderStroke(if (rowFocused) 2.5.dp else 1.dp, borderColor), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("app_candidate_${app.packageName}"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Simple label + status row (focusable header)
        Surface(
            onClick = onSelect,
            interactionSource = remember { MutableInteractionSource() },
            shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(10.dp)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = bgColor,
                contentColor = TvRescueColors.text,
                focusedContainerColor = TvRescueColors.panelRaised,
                focusedContentColor = TvRescueColors.text,
            ),
            border = ClickableSurfaceDefaults.border(
                focusedBorder = Border(BorderStroke(2.dp, TvRescueColors.brassHighlight)),
            ),
            modifier = Modifier
                .fillMaxWidth()
                .focusable()
                .onFocusChanged { state ->
                    rowFocused = state.hasFocus
                    if (state.isFocused) onFocus()
                },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(TvRescueColors.panelSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    if (iconBitmap != null) {
                        Image(
                            bitmap = iconBitmap!!,
                            contentDescription = app.label,
                            modifier = Modifier.size(30.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Apps,
                            contentDescription = app.label,
                            tint = TvRescueColors.brass,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (expanded) FontWeight.Bold else FontWeight.SemiBold,
                    color = TvRescueColors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                if (app.isProtected) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = stringResource(R.string.apps_protected_badge),
                        tint = TvRescueColors.healthyMint,
                        modifier = Modifier
                            .size(16.dp)
                            .testTag("app_protected_badge_${app.packageName}"),
                    )
                }

                TvStatusPill(
                    label = statusLabel,
                    accentColor = statusAccent,
                )
            }
        }

        // Two inline actions shown only on the focused/selected row — never a duplicate app copy
        AnimatedVisibility(visible = expanded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 50.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvPrimaryActionButton(
                    label = stringResource(R.string.apps_inline_stop),
                    icon = Icons.Rounded.StopCircle,
                    onClick = onStop,
                    enabled = !isActionRunning,
                    testTag = "apps_action_force_stop_button",
                    height = 48.dp,
                )
                TvSecondaryActionButton(
                    label = stringResource(R.string.apps_inline_clear_cache),
                    icon = Icons.Rounded.CleaningServices,
                    onClick = onClearCache,
                    enabled = !isActionRunning,
                    testTag = "apps_action_clear_cache_button",
                    height = 48.dp,
                    accentColor = TvRescueColors.brassHighlight,
                )
            }
        }
    }
}

@Composable
private fun statusPillSpec(app: AppCandidate) = when (app.activityStatus) {
    AppActivityStatus.LIVE_PROCESS ->
        stringResource(R.string.apps_status_live) to TvRescueColors.recoveryCoral
    AppActivityStatus.USAGE_ACTIVE ->
        stringResource(R.string.apps_status_usage_active) to TvRescueColors.attentionAmber
    AppActivityStatus.USAGE_RECENT ->
        stringResource(R.string.apps_status_recent) to TvRescueColors.supportBlue
    AppActivityStatus.UNSTOPPED ->
        stringResource(R.string.apps_status_unstopped) to TvRescueColors.brassHighlight
    AppActivityStatus.FORCE_STOPPED ->
        stringResource(R.string.apps_status_force_stopped) to TvRescueColors.healthyMint
}

@Composable
private fun filterLabel(filter: AppFilter): String = when (filter) {
    AppFilter.ALL -> stringResource(R.string.filter_all_apps)
    AppFilter.ACTIVE -> stringResource(R.string.filter_active_apps)
    AppFilter.STREAMING -> stringResource(R.string.filter_streaming)
    AppFilter.GAMES -> stringResource(R.string.filter_games)
    AppFilter.RECENTLY_UPDATED -> stringResource(R.string.filter_recent)
}

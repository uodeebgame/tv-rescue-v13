package com.example.feature.history

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.egyphs.tvrescue.R
import com.example.design.TvPrimaryActionButton
import com.example.design.TvRescueColors
import com.example.design.TvSecondaryActionButton
import com.example.design.TvStaticPanel
import com.example.design.TvStatusPill
import com.example.domain.action.HeadroomAnalyzer
import com.example.domain.model.MaintenanceActionResult
import com.example.domain.model.MaintenanceActionType
import com.example.domain.model.RescueUiState
import com.example.domain.model.UserSymptom
import com.example.feature.home.capabilityLabel
import com.example.feature.rescue.outcomeHeadline
import java.text.DateFormat
import java.util.Date

@Composable
fun HistoryScreen(
    uiState: RescueUiState,
    onClearHistory: () -> Unit,
    onClearActionHistory: () -> Unit = {},
    onOpenApps: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val hasAny = uiState.actionLog.isNotEmpty() || uiState.history.isNotEmpty()
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(hasAny) {
        runCatching { primaryFocus.requestFocus() }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
            ) {
                Text(
                    text = stringResource(R.string.history_screen_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = TvRescueColors.text,
                )
                Text(
                    text = stringResource(R.string.history_screen_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvRescueColors.muted,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (uiState.actionLog.isNotEmpty()) {
                    TvSecondaryActionButton(
                        label = stringResource(R.string.history_actions_clear_cta),
                        icon = Icons.Rounded.DeleteSweep,
                        onClick = onClearActionHistory,
                        testTag = "clear_action_history_button",
                        accentColor = TvRescueColors.attentionAmber,
                        height = 48.dp,
                        modifier = Modifier.focusRequester(primaryFocus),
                    )
                }
                if (uiState.history.isNotEmpty()) {
                    TvSecondaryActionButton(
                        label = stringResource(R.string.history_clear_cta),
                        icon = Icons.Rounded.DeleteSweep,
                        onClick = onClearHistory,
                        testTag = "clear_history_button",
                        accentColor = TvRescueColors.recoveryCoral,
                        height = 48.dp,
                        modifier = if (uiState.actionLog.isEmpty()) Modifier.focusRequester(primaryFocus) else Modifier,
                    )
                }
            }
        }

        if (!hasAny) {
            TvStaticPanel(
                modifier = Modifier.fillMaxSize(),
                backgroundColor = TvRescueColors.panel,
                contentPadding = PaddingValues(28.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(TvRescueColors.panelRaised),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = null,
                            tint = TvRescueColors.brassHighlight,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = stringResource(R.string.history_actions_empty_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = TvRescueColors.text,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.history_actions_empty_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TvRescueColors.muted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(max = 520.dp),
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    TvPrimaryActionButton(
                        label = stringResource(R.string.history_empty_open_apps_cta),
                        icon = Icons.Rounded.Apps,
                        onClick = onOpenApps,
                        testTag = "history_empty_open_apps_button",
                        height = 48.dp,
                        modifier = Modifier.focusRequester(primaryFocus),
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (uiState.actionLog.isNotEmpty()) {
                    item(key = "header_actions") {
                        Text(
                            text = stringResource(R.string.history_actions_header),
                            style = MaterialTheme.typography.labelMedium,
                            color = TvRescueColors.brassHighlight,
                        )
                    }
                    items(uiState.actionLog, key = { "act_${it.id}" }) { log ->
                        val dateLabel = remember(log.timestampMillis) {
                            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                                .format(Date(log.timestampMillis))
                        }
                        val actionLabel = when (log.actionType) {
                            MaintenanceActionType.FORCE_STOP -> stringResource(R.string.history_action_force_stop)
                            MaintenanceActionType.CLEAR_CACHE -> stringResource(R.string.history_action_clear_cache)
                        }
                        val (resultLabel, resultColor, resultIcon) = when (log.result) {
                            MaintenanceActionResult.DONE_CONFIRMED -> Triple(
                                stringResource(R.string.history_result_done),
                                TvRescueColors.healthyMint,
                                Icons.Rounded.CheckCircle,
                            )
                            MaintenanceActionResult.FAILED -> Triple(
                                stringResource(R.string.history_result_failed),
                                TvRescueColors.recoveryCoral,
                                Icons.Rounded.ErrorOutline,
                            )
                            MaintenanceActionResult.NOT_SUPPORTED -> Triple(
                                stringResource(R.string.history_result_not_supported),
                                TvRescueColors.attentionAmber,
                                Icons.Rounded.Info,
                            )
                        }
                        TvStaticPanel(
                            modifier = Modifier.fillMaxWidth(),
                            backgroundColor = TvRescueColors.panel,
                            contentPadding = PaddingValues(16.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = log.appLabel,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TvRescueColors.text,
                                    )
                                    Text(
                                        text = "$actionLabel · $dateLabel",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TvRescueColors.muted,
                                    )
                                }
                                TvStatusPill(
                                    label = resultLabel,
                                    accentColor = resultColor,
                                    leadingIcon = resultIcon,
                                )
                            }
                        }
                    }
                }

                if (uiState.history.isNotEmpty()) {
                    item(key = "header_rescues") {
                        Text(
                            text = stringResource(R.string.history_rescues_header),
                            style = MaterialTheme.typography.labelMedium,
                            color = TvRescueColors.muted,
                            modifier = Modifier.padding(top = if (uiState.actionLog.isNotEmpty()) 6.dp else 0.dp),
                        )
                    }
                    items(uiState.history, key = { "run_${it.id}" }) { run ->
                        val dateLabel = remember(run.timestampMillis) {
                            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                                .format(Date(run.timestampMillis))
                        }
                        TvStaticPanel(
                            modifier = Modifier.fillMaxWidth(),
                            backgroundColor = TvRescueColors.panel,
                            contentPadding = PaddingValues(16.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = outcomeHeadline(run.outcomeType),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = TvRescueColors.text,
                                    )
                                    Text(
                                        text = "${symptomLabel(run.symptom)} · $dateLabel · ${stringResource(R.string.history_legacy_note)}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TvRescueColors.muted,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TvStatusPill(
                                        label = stringResource(
                                            R.string.cleaned_bytes_result,
                                            HeadroomAnalyzer.formatBytes(run.cleanedBytes),
                                        ),
                                        accentColor = TvRescueColors.healthyMint,
                                    )
                                    TvStatusPill(
                                        label = capabilityLabel(run.capabilityMode),
                                        accentColor = TvRescueColors.brass,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun symptomLabel(symptom: UserSymptom): String = when (symptom) {
    UserSymptom.SLOW_TV -> stringResource(R.string.symptom_slow_tv)
    UserSymptom.FROZEN_APP -> stringResource(R.string.symptom_frozen_app)
    UserSymptom.UNRESPONSIVE_TV -> stringResource(R.string.symptom_unresponsive_tv)
}

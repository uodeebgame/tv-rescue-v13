package com.example.feature.setup

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.egyphs.tvrescue.R
import com.example.design.TvFeedbackBanner
import com.example.design.TvPrimaryActionButton
import com.example.design.TvRescueColors
import com.example.design.TvSecondaryActionButton
import com.example.design.TvStaticPanel
import com.example.design.TvStatusPill
import com.example.domain.model.RescueUiState

@Composable
fun AccessibilitySetupScreen(
    uiState: RescueUiState,
    onOpenAccessibilitySettings: () -> Unit,
    onRecheckStatus: () -> Unit,
    onDone: () -> Unit,
    onDismissFeedback: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isEnabled = uiState.permissionsStatus.hasAccessibilityService
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { primaryFocus.requestFocus() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (uiState.feedbackMessageRes != null || uiState.feedbackText != null) {
            TvFeedbackBanner(
                message = uiState.feedbackText,
                messageRes = uiState.feedbackMessageRes,
                isError = uiState.feedbackIsError,
                onDismiss = onDismissFeedback,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 820.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AccessibilityNew,
                        contentDescription = null,
                        tint = if (isEnabled) TvRescueColors.healthyMint else TvRescueColors.brassHighlight,
                        modifier = Modifier.size(34.dp),
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.a11y_setup_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = TvRescueColors.text,
                        )
                        Text(
                            text = stringResource(R.string.a11y_setup_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TvRescueColors.muted,
                        )
                    }
                }
                TvStatusPill(
                    label = stringResource(if (isEnabled) R.string.perm_granted else R.string.perm_optional),
                    accentColor = if (isEnabled) TvRescueColors.healthyMint else TvRescueColors.attentionAmber,
                    leadingIcon = if (isEnabled) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                )
            }

            TvStaticPanel(
                modifier = Modifier.fillMaxWidth(),
                backgroundColor = TvRescueColors.panel,
                accentBorder = if (isEnabled) {
                    TvRescueColors.healthyMint.copy(alpha = 0.5f)
                } else {
                    TvRescueColors.brass.copy(alpha = 0.4f)
                },
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.a11y_setup_step_1),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TvRescueColors.text,
                    )
                    Text(
                        text = stringResource(R.string.a11y_setup_step_2),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TvRescueColors.text,
                    )
                    Text(
                        text = stringResource(R.string.a11y_setup_step_3),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TvRescueColors.text,
                    )

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = stringResource(
                            if (isEnabled) R.string.a11y_setup_status_ready else R.string.a11y_setup_status_retry
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isEnabled) TvRescueColors.healthyMint else TvRescueColors.attentionAmber,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (isEnabled) {
                    TvPrimaryActionButton(
                        label = stringResource(R.string.done_cta),
                        icon = Icons.Rounded.CheckCircle,
                        onClick = onDone,
                        testTag = "a11y_setup_done_button",
                        height = 50.dp,
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(primaryFocus),
                    )
                } else {
                    TvPrimaryActionButton(
                        label = stringResource(R.string.a11y_setup_open_settings_cta),
                        icon = Icons.AutoMirrored.Rounded.OpenInNew,
                        onClick = onOpenAccessibilitySettings,
                        testTag = "a11y_setup_open_settings_button",
                        height = 50.dp,
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(primaryFocus),
                    )
                    TvSecondaryActionButton(
                        label = stringResource(R.string.a11y_setup_recheck_cta),
                        icon = Icons.Rounded.Refresh,
                        onClick = onRecheckStatus,
                        testTag = "a11y_setup_recheck_button",
                        height = 50.dp,
                        accentColor = TvRescueColors.supportBlue,
                    )
                    TvSecondaryActionButton(
                        label = stringResource(R.string.a11y_disclosure_decline_cta),
                        icon = Icons.Rounded.Close,
                        onClick = onDone,
                        testTag = "a11y_setup_not_now_button",
                        height = 50.dp,
                        accentColor = TvRescueColors.muted,
                    )
                }
            }
        }
    }
}

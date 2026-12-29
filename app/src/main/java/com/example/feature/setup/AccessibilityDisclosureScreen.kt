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
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.egyphs.tvrescue.R
import com.example.design.TvPrimaryActionButton
import com.example.design.TvRescueColors
import com.example.design.TvSecondaryActionButton
import com.example.design.TvStaticPanel

@Composable
fun AccessibilityDisclosureScreen(
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val acceptFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { acceptFocusRequester.requestFocus() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 820.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AccessibilityNew,
                    contentDescription = null,
                    tint = TvRescueColors.brassHighlight,
                    modifier = Modifier.size(30.dp),
                )
                Column {
                    Text(
                        text = stringResource(R.string.a11y_disclosure_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = TvRescueColors.text,
                    )
                    Text(
                        text = stringResource(R.string.a11y_disclosure_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TvRescueColors.muted,
                    )
                }
            }

            TvStaticPanel(
                modifier = Modifier.fillMaxWidth(),
                backgroundColor = TvRescueColors.panel,
                accentBorder = TvRescueColors.brass.copy(alpha = 0.4f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    DisclosureBullet(
                        icon = Icons.Rounded.CheckCircle,
                        tint = TvRescueColors.healthyMint,
                        text = stringResource(R.string.a11y_disclosure_bullet_what),
                    )
                    DisclosureBullet(
                        icon = Icons.Rounded.Visibility,
                        tint = TvRescueColors.supportBlue,
                        text = stringResource(R.string.a11y_disclosure_bullet_reads),
                    )
                    DisclosureBullet(
                        icon = Icons.Rounded.Shield,
                        tint = TvRescueColors.brassHighlight,
                        text = stringResource(R.string.a11y_disclosure_bullet_not_do),
                    )
                    DisclosureBullet(
                        icon = Icons.Rounded.Info,
                        tint = TvRescueColors.attentionAmber,
                        text = stringResource(R.string.a11y_disclosure_bullet_no_promise),
                    )
                    DisclosureBullet(
                        icon = Icons.Rounded.AccessibilityNew,
                        tint = TvRescueColors.healthyMint,
                        text = stringResource(R.string.a11y_disclosure_bullet_control),
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TvPrimaryActionButton(
                    label = stringResource(R.string.a11y_disclosure_accept_cta),
                    icon = Icons.Rounded.CheckCircle,
                    onClick = onAccept,
                    testTag = "a11y_disclosure_accept_button",
                    height = 50.dp,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(acceptFocusRequester),
                )
                TvSecondaryActionButton(
                    label = stringResource(R.string.a11y_disclosure_decline_cta),
                    icon = Icons.Rounded.Close,
                    onClick = onDecline,
                    testTag = "a11y_disclosure_decline_button",
                    height = 50.dp,
                    accentColor = TvRescueColors.muted,
                    modifier = Modifier.weight(0.7f),
                )
            }
        }
    }
}

@Composable
private fun DisclosureBullet(
    icon: ImageVector,
    tint: Color,
    text: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = TvRescueColors.text,
            modifier = Modifier.weight(1f),
        )
    }
}

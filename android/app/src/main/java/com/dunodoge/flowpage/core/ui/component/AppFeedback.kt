package com.dunodoge.flowpage.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.core.ui.theme.containerFor
import com.dunodoge.flowpage.core.ui.theme.contentFor

/**
 * Non-blocking feedback banner. It is announced politely to screen readers and carries an optional
 * inline action (e.g. "重试"). Because it lives inside content, it never hides the local content it
 * annotates — that is what keeps offline / recoverable errors non-blocking (task 5.3).
 */
@Composable
fun FeedbackBanner(
    kind: FeedbackKind,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val feedback = AppTheme.feedback
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(AppTheme.shapes.medium)
            .background(feedback.containerFor(kind))
            .padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.md)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        Text(
            text = message,
            modifier = Modifier.weight(1f),
            style = AppTheme.typography.bodyMedium,
            color = feedback.contentFor(kind),
        )
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) {
                Text(
                    text = actionLabel,
                    style = AppTheme.typography.labelLarge,
                    color = feedback.contentFor(kind),
                )
            }
        }
    }
}

@Composable
fun LoadingState(
    modifier: Modifier = Modifier,
    message: String = "正在加载…",
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(AppTheme.spacing.xl),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = AppTheme.colors.actionPrimary)
        Text(
            text = message,
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
            textAlign = TextAlign.Center,
        )
    }
}
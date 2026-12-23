package com.dunodoge.flowpage.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dunodoge.flowpage.core.model.ReaderTheme
import com.dunodoge.flowpage.core.model.ReadingSettings
import com.dunodoge.flowpage.core.ui.component.AppBottomSheet
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import kotlin.math.roundToInt

/**
 * Reading-settings sheet (task 7.6 / R07): text size, line spacing and the article theme.
 *
 * Every change is reported immediately through [onReadingChange]; the caller persists it and the
 * settings flow re-emits, so the article previews the new look without re-opening. Values stay inside the
 * supported ranges from [ReadingSettings] — the sheet never produces an invalid preference.
 */
@Composable
fun ReaderSettingsSheet(
    reading: ReadingSettings,
    onReadingChange: (ReadingSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    AppBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // Scrollable so a 200% system font cannot clip the lower controls (R25).
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.sm)
                .testTag("reader.settingsSheet"),
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
        ) {
            Text(
                text = "阅读设置",
                style = AppTheme.typography.titleMedium,
                color = AppTheme.colors.contentPrimary,
            )

            StepperRow(
                label = "字号",
                value = percentLabel(reading.fontScale),
                canDecrease = reading.fontScale > ReadingSettings.MIN_FONT_SCALE + EPSILON,
                canIncrease = reading.fontScale < ReadingSettings.MAX_FONT_SCALE - EPSILON,
                onDecrease = {
                    onReadingChange(
                        reading.copy(fontScale = reading.fontScale - ReadingSettings.FONT_SCALE_STEP),
                    )
                },
                onIncrease = {
                    onReadingChange(
                        reading.copy(fontScale = reading.fontScale + ReadingSettings.FONT_SCALE_STEP),
                    )
                },
                decreaseTag = "reader.font.decrease",
                increaseTag = "reader.font.increase",
                decreaseDescription = "减小字号",
                increaseDescription = "增大字号",
            )

            StepperRow(
                label = "行距",
                value = percentLabel(reading.lineSpacing),
                canDecrease = reading.lineSpacing > ReadingSettings.MIN_LINE_SPACING + EPSILON,
                canIncrease = reading.lineSpacing < ReadingSettings.MAX_LINE_SPACING - EPSILON,
                onDecrease = {
                    onReadingChange(
                        reading.copy(lineSpacing = reading.lineSpacing - ReadingSettings.LINE_SPACING_STEP),
                    )
                },
                onIncrease = {
                    onReadingChange(
                        reading.copy(lineSpacing = reading.lineSpacing + ReadingSettings.LINE_SPACING_STEP),
                    )
                },
                decreaseTag = "reader.line.decrease",
                increaseTag = "reader.line.increase",
                decreaseDescription = "减小行距",
                increaseDescription = "增大行距",
            )

            Text(
                text = "阅读主题",
                style = AppTheme.typography.labelLarge,
                color = AppTheme.colors.contentSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm)) {
                ReaderTheme.entries.forEach { theme ->
                    val selected = reading.theme == theme
                    AppTextButton(
                        text = if (selected) "✓ ${themeLabel(theme)}" else themeLabel(theme),
                        onClick = { onReadingChange(reading.copy(theme = theme)) },
                        modifier = Modifier
                            .testTag("reader.theme.${theme.name}")
                            .semantics { this.selected = selected },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun StepperRow(
    label: String,
    value: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    decreaseTag: String,
    increaseTag: String,
    decreaseDescription: String,
    increaseDescription: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        Text(
            text = label,
            style = AppTheme.typography.labelLarge,
            color = AppTheme.colors.contentSecondary,
            modifier = Modifier.weight(1f),
        )
        AppTextButton(
            text = "A−",
            onClick = onDecrease,
            enabled = canDecrease,
            modifier = Modifier
                .testTag(decreaseTag)
                .semantics { contentDescription = decreaseDescription },
        )
        Text(
            text = value,
            style = AppTheme.typography.labelLarge,
            color = AppTheme.colors.contentPrimary,
        )
        AppTextButton(
            text = "A+",
            onClick = onIncrease,
            enabled = canIncrease,
            modifier = Modifier
                .testTag(increaseTag)
                .semantics { contentDescription = increaseDescription },
        )
    }
}

private fun percentLabel(scale: Float): String = "${(scale * 100).roundToInt()}%"

private fun themeLabel(theme: ReaderTheme): String = when (theme) {
    ReaderTheme.LIGHT -> "浅色"
    ReaderTheme.SEPIA -> "米色"
    ReaderTheme.DARK -> "深色"
}

private const val EPSILON = 0.001f
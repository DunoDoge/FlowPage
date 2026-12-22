package com.dunodoge.flowpage.core.ui.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dunodoge.flowpage.core.ui.theme.AppTheme

/**
 * Shared action buttons (design D03/D05). All of them guarantee the 48dp minimum touch height and use
 * the semantic type scale, so the same primary / secondary meaning renders identically everywhere.
 * Material's Button/OutlinedButton already expose the [androidx.compose.ui.semantics.Role.Button]
 * role to accessibility services.
 */
@Composable
fun AppPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = AppTheme.shapes.small,
        contentPadding = PaddingValues(
            horizontal = AppTheme.spacing.lg,
            vertical = AppTheme.spacing.md,
        ),
    ) {
        Text(text = text, style = AppTheme.typography.labelLarge)
    }
}

@Composable
fun AppSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = AppTheme.shapes.small,
        contentPadding = PaddingValues(
            horizontal = AppTheme.spacing.lg,
            vertical = AppTheme.spacing.md,
        ),
    ) {
        Text(text = text, style = AppTheme.typography.labelLarge)
    }
}

@Composable
fun AppTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    TextButton(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 48.dp)) {
        Text(text = text, style = AppTheme.typography.labelLarge)
    }
}
/**
 * Compact dark ("ink") action button: a solid ink fill with reversed label text. Used by the home header's
 * 收笺 entry (product IA) — a small dark button, distinct from the green primary full-width action.
 */
@Composable
fun AppInkButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 44.dp),
        shape = AppTheme.shapes.small,
        colors = ButtonDefaults.buttonColors(
            containerColor = AppTheme.colors.contentPrimary,
            contentColor = AppTheme.colors.surface,
            disabledContainerColor = AppTheme.colors.contentMuted,
            disabledContentColor = AppTheme.colors.surface,
        ),
        contentPadding = PaddingValues(
            horizontal = AppTheme.spacing.lg,
            vertical = AppTheme.spacing.sm,
        ),
    ) {
        Text(text = text, style = AppTheme.typography.labelLarge)
    }
}
package com.dunodoge.flowpage.core.ui.component

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dunodoge.flowpage.core.ui.theme.AppTheme

/**
 * Reusable overlay (layer) components (design D03/D05). System back first closes the nearest overlay:
 * callers show these from screen state and register a matching `BackHandler` for the visible overlay,
 * so the return order is 弹层 → 详情 → 导航历史 → 系统退出 without skipping a layer.
 */
@Composable
fun AppAlertDialog(
    title: String,
    body: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dismissLabel: String? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = { Text(text = title, style = AppTheme.typography.titleMedium) },
        text = { Text(text = body, style = AppTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(text = confirmLabel) }
        },
        dismissButton = dismissLabel?.let { label ->
            { TextButton(onClick = onDismiss) { Text(text = label) } }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppBottomSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        // ModalBottomSheet's default shape does not read the Material scale, so pin the product's
        // 12dp top-only corners here; every screen's sheet flows through this single wrapper.
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        containerColor = AppTheme.colors.surfaceAlt,
        content = content,
    )
}
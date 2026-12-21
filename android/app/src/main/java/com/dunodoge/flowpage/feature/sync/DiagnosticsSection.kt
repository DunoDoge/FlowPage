package com.dunodoge.flowpage.feature.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.model.SyncDiagnostic

/** Pure, unit-testable rendering of one diagnostic row (four allowed fields only). */
fun diagnosticLine(entry: SyncDiagnostic): String =
    "结果 ${entry.result.name} · 耗时 ${entry.durationMillis}ms · " +
        "错误 ${entry.errorCategory?.name ?: "无"} · 请求 ${entry.requestCount}"

/**
 * Offline diagnostics section (design 13.3): shows result / duration / error category / request count,
 * offers a confirmed clear, and exposes an accessible count. It performs no network/upload action.
 */
@Composable
fun DiagnosticsSection(
    entries: List<SyncDiagnostic>,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirming by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(AppTheme.spacing.lg)
            .semantics { contentDescription = "诊断共 ${entries.size} 条，离线可查看" },
    ) {
        Text("诊断（最近 ${entries.size} 条）")
        entries.forEach { entry -> Text(diagnosticLine(entry)) }
        Button(onClick = { confirming = true }) { Text("清除诊断") }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("清除诊断") },
            text = { Text("仅删除本地诊断记录，不影响本地数据、同步队列与冲突。") },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onClear()
                }) { Text("确认") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("取消") } },
        )
    }
}
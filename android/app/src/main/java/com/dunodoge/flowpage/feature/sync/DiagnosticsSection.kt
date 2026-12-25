package com.dunodoge.flowpage.feature.sync

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.BuildConfig
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.model.SyncDiagnostic
import com.dunodoge.flowpage.core.transfer.SafExportTarget
import com.dunodoge.flowpage.core.ui.component.AppSecondaryButton
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.feature.shell.FeatureDependencies
import kotlinx.coroutines.launch

/** Pure, unit-testable rendering of one diagnostic row (the four allowed fields only). */
fun diagnosticLine(entry: SyncDiagnostic): String =
    "结果 ${entry.result.name} · 耗时 ${entry.durationMillis}ms · " +
        "错误 ${entry.errorCategory?.name ?: "无"} · 请求 ${entry.requestCount}"

/** Default SAF file name for the exported diagnostic report. */
const val DIAGNOSTIC_EXPORT_FILE_NAME: String = "flowpage-diagnostics.json"

/**
 * Wires the offline diagnostics section into the sync page (task 11.6 / B1). Rendered only when the
 * composition root supplies a real [com.dunodoge.flowpage.core.contracts.DiagnosticsRepository].
 */
@Composable
fun DiagnosticsRoute(dependencies: FeatureDependencies) {
    val repository = dependencies.diagnosticsRepository ?: return
    val viewModel: DiagnosticsViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                DiagnosticsViewModel(diagnosticsRepository = repository, appVersion = BuildConfig.VERSION_NAME)
            }
        },
    )
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val exporting by viewModel.exporting.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    DiagnosticsSection(
        entries = entries,
        exporting = exporting,
        message = message,
        onExport = { target -> scope.launch { viewModel.export(target) } },
        onClear = { scope.launch { viewModel.clearDiagnostics() } },
    )
}

/**
 * Offline diagnostics section: shows the four-field records, a confirmed clear, and a user-triggered SAF
 * export. With no records it shows the empty state and disables export (no empty success report). The
 * export picker is launched via ACTION_CREATE_DOCUMENT; a null result (user cancelled) is reported back
 * as a cancellation, never success.
 */
@Composable
fun DiagnosticsSection(
    entries: List<SyncDiagnostic>,
    exporting: Boolean,
    message: String?,
    onExport: (SafTarget?) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirming by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) onExport(null) else onExport(SafExportTarget(context, uri))
    }
    val hasEntries = entries.isNotEmpty()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(AppTheme.spacing.lg)
            .semantics { contentDescription = "诊断共 ${entries.size} 条，离线可查看" },
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        Text("诊断（最近 ${entries.size} 条）")
        if (hasEntries) {
            entries.forEach { entry -> Text(diagnosticLine(entry)) }
        } else {
            Text("暂无诊断记录", color = AppTheme.colors.contentMuted)
        }
        if (message != null) {
            FeedbackBanner(kind = FeedbackKind.INFO, message = message)
        }
        AppSecondaryButton(
            text = "导出诊断",
            onClick = { exportLauncher.launch(DIAGNOSTIC_EXPORT_FILE_NAME) },
            enabled = hasEntries && !exporting,
        )
        AppSecondaryButton(
            text = "清除诊断",
            onClick = { confirming = true },
            enabled = hasEntries,
        )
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
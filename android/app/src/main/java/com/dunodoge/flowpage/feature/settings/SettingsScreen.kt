package com.dunodoge.flowpage.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.ui.component.AppPrimaryButton
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.feature.shell.FeatureDependencies
import com.dunodoge.flowpage.feature.transfer.ImportLaunch
import com.dunodoge.flowpage.feature.transfer.ImportSheetHost
import com.dunodoge.flowpage.feature.transfer.ExportSheetHost
import kotlinx.coroutines.launch

@Composable
fun SettingsRoute(
    dependencies: FeatureDependencies,
    initialImport: ImportLaunch? = null,
    onImportConsumed: () -> Unit = {},
) {
    val viewModel: SettingsViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                SettingsViewModel(createSavedStateHandle(), dependencies.settingsRepository, dependencies.localData)
            }
        },
    )
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snapshotIssues by viewModel.snapshotIssues.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var showImportSheet by remember { mutableStateOf(false) }
    var importInitialUri by remember { mutableStateOf<String?>(null) }
    var importSession by remember { mutableIntStateOf(0) }
    var showExportSheet by remember { mutableStateOf(false) }
    var exportSession by remember { mutableIntStateOf(0) }

    // A system-opened file (open-with / file share) switches to this Settings pane; open the import sheet
    // with the delivered uri and consume it once so a later in-app import starts from an empty picker.
    LaunchedEffect(initialImport?.token) {
        if (initialImport != null) {
            importSession += 1
            importInitialUri = initialImport.uriString
            showImportSheet = true
            onImportConsumed()
        }
    }

    SettingsScreen(
        settings = settings,
        message = message,
        snapshotIssues = snapshotIssues,
        onDarkThemeChange = { enabled -> scope.launch { viewModel.setDarkTheme(enabled) } },
        onSortChange = { order -> scope.launch { viewModel.setSort(order) } },
        onLoadImagesChange = { enabled -> scope.launch { viewModel.setLoadImages(enabled) } },
        onRecheckSnapshot = { id -> scope.launch { viewModel.recheckSnapshot(id) } },
        onClearCache = { scope.launch { viewModel.clearCache() } },
        onOpenImport = {
            importSession += 1
            importInitialUri = null
            showImportSheet = true
        },
        onOpenExport = {
            exportSession += 1
            showExportSheet = true
        },
    )

    if (showImportSheet) {
        ImportSheetHost(
            dependencies = dependencies,
            initialUri = importInitialUri,
            sessionKey = importSession,
            onDismiss = {
                showImportSheet = false
                importInitialUri = null
            },
        )
    }

    if (showExportSheet) {
        ExportSheetHost(
            dependencies = dependencies,
            sessionKey = exportSession,
            onDismiss = { showExportSheet = false },
        )
    }
}

@Composable
fun SettingsScreen(
    settings: LocalSettings?,
    message: String?,
    snapshotIssues: List<SnapshotIssue>,
    onDarkThemeChange: (Boolean) -> Unit,
    onSortChange: (SortOrder) -> Unit,
    onLoadImagesChange: (Boolean) -> Unit,
    onRecheckSnapshot: (BookmarkId) -> Unit,
    onClearCache: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenImport: (() -> Unit)? = null,
    onOpenExport: (() -> Unit)? = null,
) {
    var showClearCacheConfirm by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            // Bottom inset (88dp) so the final row can scroll clear of the floating tab bar at large
            // font scales (200%); the pill overlaps the last line without it.
            .padding(start = AppTheme.spacing.lg, top = AppTheme.spacing.lg, end = AppTheme.spacing.lg, bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Text(
            text = "设置",
            style = AppTheme.typography.titleLarge,
            color = AppTheme.colors.contentPrimary,
        )
        if (message != null) {
            FeedbackBanner(kind = FeedbackKind.ERROR, message = message)
        }

        SwitchRow(
            label = "深色主题",
            checked = settings?.display?.darkTheme == true,
            onCheckedChange = onDarkThemeChange,
        )

        if (onOpenImport != null) {
            AppPrimaryButton(onClick = onOpenImport, text = "导入书签文件（HTML/JSON）")
            Text(
                text = "从浏览器导出的书签 HTML 或流笺 JSON 文件导入；确认前不会写入任何内容。",
                style = AppTheme.typography.labelSmall,
                color = AppTheme.colors.contentMuted,
            )
        }

        if (onOpenExport != null) {
            AppPrimaryButton(onClick = onOpenExport, text = "导出书签（HTML/JSON）")
            Text(
                text = "导出当前收藏到浏览器书签 HTML 或流笺 JSON；仅在你选择的文件写入。",
                style = AppTheme.typography.labelSmall,
                color = AppTheme.colors.contentMuted,
            )
        }

        Text(
            text = "排序",
            style = AppTheme.typography.labelLarge,
            color = AppTheme.colors.contentSecondary,
        )
        SortOrder.values().forEach { order ->
            SortOptionRow(
                label = sortOrderLabel(order),
                selected = settings?.sort?.order == order,
                onSelect = { onSortChange(order) },
            )
        }

        SwitchRow(
            label = "阅读时加载图片",
            checked = settings?.reading?.loadImages ?: true,
            onCheckedChange = onLoadImagesChange,
        )

        if (snapshotIssues.isNotEmpty()) {
            Text(
                text = "快照问题",
                style = AppTheme.typography.labelLarge,
                color = AppTheme.colors.contentSecondary,
            )
            snapshotIssues.forEach { issue ->
                SnapshotIssueRow(issue = issue, onRecheck = { onRecheckSnapshot(issue.bookmarkId) })
            }
        }

        Button(onClick = { showClearCacheConfirm = true }) {
            Text("清理缓存")
        }
        Text(
            text = "清理缓存只删除未被引用的临时/孤儿快照文件；收藏、设置、快照、阅读位置与墓碑都会保留。",
            style = AppTheme.typography.labelSmall,
            color = AppTheme.colors.contentMuted,
        )
        Text(
            text = "正文快照同步默认关闭，需在连接设置中逐项授权。",
            style = AppTheme.typography.labelSmall,
            color = AppTheme.colors.contentMuted,
        )
        Text(
            text = "v1.0.0 · 本地优先",
            style = AppTheme.typography.labelSmall,
            color = AppTheme.colors.contentMuted,
        )
    }

    if (showClearCacheConfirm) {
        AlertDialog(
            onDismissRequest = { showClearCacheConfirm = false },
            title = { Text("清理缓存") },
            text = {
                Text("将删除未被引用的临时/孤儿快照文件。收藏、设置、快照、阅读位置与墓碑都会保留。")
            },
            confirmButton = {
                TextButton(onClick = {
                    showClearCacheConfirm = false
                    onClearCache()
                }) { Text("清理") }
            },
            dismissButton = {
                TextButton(onClick = { showClearCacheConfirm = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun SnapshotIssueRow(issue: SnapshotIssue, onRecheck: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = AppTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = issue.title.ifBlank { "（无标题）" },
                style = AppTheme.typography.bodyMedium,
                color = AppTheme.colors.contentPrimary,
            )
            Text(
                text = "快照${issue.statusLabel}",
                style = AppTheme.typography.labelSmall,
                color = AppTheme.colors.contentMuted,
            )
        }
        TextButton(onClick = onRecheck) {
            Text("重新获取")
        }
    }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = AppTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentPrimary,
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SortOptionRow(
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = AppTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(
            text = label,
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentPrimary,
        )
    }
}

private fun sortOrderLabel(order: SortOrder): String = when (order) {
    SortOrder.LATEST -> "最新"
    SortOrder.EARLIEST -> "最早"
    SortOrder.TITLE -> "标题 A–Z"
    SortOrder.DOMAIN -> "域名"
}
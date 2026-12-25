package com.dunodoge.flowpage.feature.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.core.contracts.SyncCounts
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncUiState
import com.dunodoge.flowpage.core.model.SyncResultKind
import com.dunodoge.flowpage.core.ui.component.AppPrimaryButton
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.component.LoadingState
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.feature.shell.FeatureDependencies
import kotlinx.coroutines.launch

@Composable
fun SyncRoute(dependencies: FeatureDependencies) {
    val viewModel: SyncViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                SyncViewModel(
                    savedStateHandle = createSavedStateHandle(),
                    engine = dependencies.syncEngine,
                    statusStore = dependencies.syncStatusStore,
                    connectionStore = dependencies.syncConnectionStore,
                )
            }
        },
    )
    val engineState by viewModel.engineState.collectAsStateWithLifecycle()
    val lastResult by viewModel.lastResult.collectAsStateWithLifecycle()
    val running by viewModel.running.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()
    val connectionLabel by viewModel.connectionLabel.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    SyncScreen(
        engineState = engineState,
        lastResult = lastResult,
        running = running,
        message = message,
        onSync = { scope.launch { viewModel.sync() } },
        connectionLabel = connectionLabel,
        // Last-sync time/kind/counts come from the persisted store so a restart shows the real attempt.
        recentCompletedAtEpochMillis = syncStatus.lastCompletedAtEpochMillis,
        lastResultKind = syncStatus.lastResultKind,
        persistedCounts = syncStatus.recordedCountsOrNull(),
        hasLocalError = syncHasLocalError(lastResult, syncStatus),
        extraContent = if (dependencies.syncConnectionStore != null) {
            { SyncSetupRoute(dependencies) }
        } else {
            null
        },
        diagnosticsContent = if (dependencies.diagnosticsRepository != null) {
            { DiagnosticsRoute(dependencies) }
        } else {
            null
        },
    )
}

@Composable
fun SyncScreen(
    engineState: SyncUiState,
    lastResult: SyncRunResult?,
    running: Boolean,
    message: String?,
    onSync: () -> Unit,
    modifier: Modifier = Modifier,
    connectionLabel: String? = null,
    recentCompletedAtEpochMillis: Long? = null,
    lastResultKind: SyncResultKind? = null,
    persistedCounts: SyncCounts? = null,
    hasLocalError: Boolean = false,
    extraContent: (@Composable () -> Unit)? = null,
    diagnosticsContent: (@Composable () -> Unit)? = null,
) {
    val inProgress = running || engineState == SyncUiState.SYNCING
    // Current-session result wins for instant feedback; after a restart lastResult is null and the
    // persisted counts are shown instead, so the page never contradicts the stored time with "尚未同步".
    val displayCounts = lastResult?.toCounts() ?: persistedCounts
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(AppTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        Text(
            text = "同步",
            style = AppTheme.typography.titleLarge,
            color = AppTheme.colors.contentPrimary,
        )
        SyncInfoRow(
            tag = "sync_connection",
            label = "连接",
            value = connectionLabel?.takeIf { it.isNotBlank() } ?: "未连接",
        )
        SyncInfoRow(
            tag = "sync_recent",
            label = "最近同步",
            value = recentSyncLabel(recentCompletedAtEpochMillis).removePrefix("最近同步："),
        )
        SyncInfoRow(
            tag = "sync_last_result",
            label = "最近结果",
            value = syncResultKindLabel(lastResultKind),
        )
        Text(
            text = syncStateLabel(engineState),
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
        )
        Row(
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("sync_counts"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = syncCountsSummary(displayCounts),
                style = AppTheme.typography.labelSmall,
                color = AppTheme.colors.contentMuted,
            )
        }
        if (hasLocalError) {
            FeedbackBanner(kind = FeedbackKind.ERROR, message = LOCAL_WRITE_ERROR_NOTICE)
        }
        if (message != null) {
            FeedbackBanner(kind = FeedbackKind.ERROR, message = message)
        }
        AppPrimaryButton(
            text = "立即同步",
            onClick = onSync,
            enabled = !inProgress,
        )
        if (running) {
            LoadingState(message = "正在同步…")
        }
        extraContent?.invoke()
        diagnosticsContent?.invoke()
    }
}

/** A fixed-height, test-taggable label/value row (test tags require a definite-size container). */
@Composable
private fun SyncInfoRow(tag: String, label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        Text(
            text = "$label：",
            style = AppTheme.typography.labelSmall,
            color = AppTheme.colors.contentMuted,
        )
        Text(
            text = value,
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
        )
    }
}
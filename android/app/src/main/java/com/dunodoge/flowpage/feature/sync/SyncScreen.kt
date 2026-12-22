package com.dunodoge.flowpage.feature.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncUiState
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
                SyncViewModel(createSavedStateHandle(), dependencies.syncEngine)
            }
        },
    )
    val engineState by viewModel.engineState.collectAsStateWithLifecycle()
    val lastResult by viewModel.lastResult.collectAsStateWithLifecycle()
    val running by viewModel.running.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    SyncScreen(
        engineState = engineState,
        lastResult = lastResult,
        running = running,
        message = message,
        onSync = { scope.launch { viewModel.sync() } },
        extraContent = if (dependencies.syncConnectionStore != null) {
            { SyncSetupRoute(dependencies) }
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
    extraContent: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(AppTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        Text(
            text = "同步",
            style = AppTheme.typography.titleLarge,
            color = AppTheme.colors.contentPrimary,
        )
        Text(
            text = syncStateLabel(engineState),
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
        )
        Text(
            text = syncCountsSummary(lastResult),
            style = AppTheme.typography.labelSmall,
            color = AppTheme.colors.contentMuted,
        )
        if (message != null) {
            FeedbackBanner(kind = FeedbackKind.ERROR, message = message)
        }
        AppPrimaryButton(
            text = "立即同步",
            onClick = onSync,
            enabled = !running,
        )
        if (running) {
            LoadingState(message = "正在同步…")
        }
        extraContent?.invoke()
    }
}
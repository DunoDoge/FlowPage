package com.dunodoge.flowpage.feature.reader.external

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.feature.shell.FeatureDependencies

/** Builds the shared external-content ViewModel for the current reader route (task 8.5). */
@Composable
fun rememberExternalContentViewModel(dependencies: FeatureDependencies): ExternalContentViewModel =
    viewModel(
        key = "external-content",
        factory = viewModelFactory {
            initializer {
                ExternalContentViewModel(
                    navigator = dependencies.externalNavigator,
                    schemeLauncher = dependencies.schemeLauncher,
                    mediaSession = dependencies.mediaSessionController,
                )
            }
        },
    )

/**
 * Renders the external layer and owns its lifecycle (task 8.3 / R20 / R21).
 *
 * ON_STOP and leaving composition both call [ExternalContentViewModel.onStop], which releases the single
 * media session and closes the layer — so nothing keeps playing in the background and only an explicit tap
 * re-opens playback. The reader underneath stays composed, so its anchor is preserved.
 */
@Composable
fun ExternalContentRoute(
    dependencies: FeatureDependencies,
    viewModel: ExternalContentViewModel,
    onClose: () -> Unit,
) {
    val layer by viewModel.layer.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val webFailed by viewModel.webFailed.collectAsStateWithLifecycle()
    val schemeConfirm by viewModel.schemeConfirm.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) viewModel.onStop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.closeLayer()
        }
    }

    ExternalContentScreen(
        layer = layer,
        message = message,
        webFailed = webFailed,
        schemeConfirm = schemeConfirm,
        onClose = {
            viewModel.closeLayer()
            onClose()
        },
        onWebError = viewModel::onWebLoadError,
        onOpenInBrowser = viewModel::openCurrentInBrowser,
        onConfirmScheme = viewModel::confirmScheme,
        onCancelScheme = viewModel::cancelScheme,
        onDismissMessage = viewModel::dismissMessage,
        onAttachPlayer = viewModel::attachPlayer,
    )
}
package com.dunodoge.flowpage.feature.sync

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.feature.shell.FeatureDependencies
import kotlinx.coroutines.launch

/**
 * Wires the sync-setup surface into the sync destination (task 9.2/9.3/9.4 + 16.1 end-to-end wiring).
 * Rendered only when the composition root supplies a real [SyncConnectionStore]; in-memory UI tests
 * that omit it keep the plain sync page. The application password lives only in local composition
 * state while being typed and is cleared immediately after a verify attempt, so it is never retained
 * by the ViewModel, persisted, or logged (only a credential alias is stored).
 */
@Composable
fun SyncSetupRoute(dependencies: FeatureDependencies) {
    val store = dependencies.syncConnectionStore ?: return
    val viewModel: SyncSetupViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                SyncSetupViewModel(store, dependencies.settingsRepository)
            }
        },
    )
    val connections by viewModel.connections.collectAsStateWithLifecycle()
    val verifying by viewModel.verifying.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var endpoint by remember { mutableStateOf("") }
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var snapshotEnabled by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { viewModel.refresh() }

    SyncSetupSection(
        endpoint = endpoint,
        account = account,
        password = password,
        verifying = verifying,
        status = status,
        connections = connections,
        snapshotEnabled = snapshotEnabled,
        onEndpointChange = { endpoint = it },
        onAccountChange = { account = it },
        onPasswordChange = { password = it },
        onVerify = {
            val submitted = password
            scope.launch {
                viewModel.verify(endpoint, account, submitted)
                password = ""
            }
        },
        onSnapshotToggle = { enabled ->
            snapshotEnabled = enabled
            connections.firstOrNull()?.let { connection ->
                scope.launch { viewModel.setSnapshotSyncEnabled(connection.id, enabled) }
            }
        },
    )
}
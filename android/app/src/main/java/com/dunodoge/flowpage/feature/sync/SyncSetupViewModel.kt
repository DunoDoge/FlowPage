package com.dunodoge.flowpage.feature.sync

import androidx.lifecycle.ViewModel
import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.contracts.SettingsRepository
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.SyncConnection
import com.dunodoge.flowpage.core.sync.SyncConnectionStore
import com.dunodoge.flowpage.core.sync.VerificationStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * ViewModel for the sync setup/configuration screen (task 9.2/9.3/9.4). The application password is
 * only held transiently as a [CredentialMaterial] during verification and never stored in VM state,
 * logs or the persisted connection (only an alias is persisted).
 */
class SyncSetupViewModel(
    private val connectionStore: SyncConnectionStore,
    private val settings: SettingsRepository,
) : ViewModel() {

    private val connectionsState = MutableStateFlow<List<SyncConnection>>(emptyList())
    val connections: StateFlow<List<SyncConnection>> = connectionsState.asStateFlow()

    private val verifyingState = MutableStateFlow(false)
    val verifying: StateFlow<Boolean> = verifyingState.asStateFlow()

    private val statusState = MutableStateFlow<VerificationStatus?>(null)
    val status: StateFlow<VerificationStatus?> = statusState.asStateFlow()

    suspend fun refresh() {
        connectionsState.value = connectionStore.list()
    }

    /** Verifies + saves the connection. On failure the UI must NOT show connected nor trigger upload. */
    suspend fun verify(endpoint: String, account: String, password: String): VerificationStatus {
        verifyingState.value = true
        return try {
            val outcome = connectionStore.verifyAndSave(endpoint, account, CredentialMaterial.of(password))
            statusState.value = outcome.status
            if (outcome.status == VerificationStatus.SUCCESS) {
                connectionsState.value = connectionStore.list()
            }
            outcome.status
        } finally {
            verifyingState.value = false
        }
    }

    suspend fun setMetadataAuthorized(connectionId: ConnectionId, enabled: Boolean) {
        settings.setMetadataSyncAuthorized(connectionId, enabled)
    }

    suspend fun setSnapshotSyncEnabled(connectionId: ConnectionId, enabled: Boolean) {
        settings.setSnapshotSyncEnabled(connectionId, enabled)
    }

    suspend fun remove(connectionId: ConnectionId) {
        connectionStore.remove(connectionId)
        connectionsState.value = connectionStore.list()
    }
}
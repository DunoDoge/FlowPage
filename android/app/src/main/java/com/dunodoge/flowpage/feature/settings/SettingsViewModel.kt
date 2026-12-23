package com.dunodoge.flowpage.feature.settings

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SettingsRepository
import com.dunodoge.flowpage.core.library.LocalDataModule
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.ConnectionSyncSettings
import com.dunodoge.flowpage.core.model.DisplaySettings
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.model.ReaderTheme
import com.dunodoge.flowpage.core.model.ReadingSettings
import com.dunodoge.flowpage.core.model.SnapshotStatus
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.SortSettings
import com.dunodoge.flowpage.core.model.SyncConnection
import com.dunodoge.flowpage.core.sync.SyncConnectionStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A bookmark whose snapshot is missing/corrupt, prepared for display in the settings list. */
data class SnapshotIssue(
    val bookmarkId: BookmarkId,
    val title: String,
    val statusLabel: String,
)

/**
 * A verified sync connection plus its two local-only sync switches. Metadata authorization and snapshot
 * opt-in are exposed separately so the screen can render two independent controls; neither is ever
 * derived from the other.
 */
data class ConnectionSyncConfig(
    val connectionId: ConnectionId,
    val label: String,
    val metadataSyncAuthorized: Boolean,
    val snapshotSyncEnabled: Boolean,
)

/**
 * UDF ViewModel for the settings destination (design D02 / D21 / tasks 6.3, 8.3, 11.1). Device
 * preferences are persisted only through [SettingsRepository] (single writer): display, sort, reading
 * (font scale / line spacing / theme / load-images) and per-connection sync switches all apply
 * immediately and survive restarts, and none of them is ever placed on the wire. Snapshot status and
 * cache maintenance are optional: when [localData] is null (in-memory UI tests) those actions are hidden.
 * [syncConnectionStore] is likewise optional: when it is null (or there is no verified connection) the
 * per-connection sync section is hidden instead of showing placeholder controls.
 */
class SettingsViewModel(
    @Suppress("UNUSED_PARAMETER") savedStateHandle: SavedStateHandle,
    private val repository: SettingsRepository,
    private val localData: LocalDataModule?,
    private val syncConnectionStore: SyncConnectionStore? = null,
) : ViewModel() {

    val settings: StateFlow<LocalSettings?> = repository.settings
        .map<LocalSettings, LocalSettings?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val messageState = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = messageState.asStateFlow()

    private val connections = MutableStateFlow<List<SyncConnection>>(emptyList())

    /**
     * Verified connections with their per-connection sync switches, combined with the persisted local
     * settings so a change re-emits. Empty when [syncConnectionStore] is null or no connection exists.
     */
    val connectionConfigs: StateFlow<List<ConnectionSyncConfig>> =
        combine(connections, repository.settings) { conns, current ->
            conns.map { connection ->
                val perConnection = current.connections[connection.id] ?: ConnectionSyncSettings()
                ConnectionSyncConfig(
                    connectionId = connection.id,
                    label = connection.label(),
                    metadataSyncAuthorized = perConnection.metadataSyncAuthorized,
                    snapshotSyncEnabled = perConnection.snapshotSyncEnabled,
                )
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val snapshotIssues: StateFlow<List<SnapshotIssue>> =
        (localData?.maintenance?.observeSnapshotProblems() ?: flowOf(emptyList()))
            .map { problems ->
                problems.map { problem ->
                    SnapshotIssue(
                        bookmarkId = problem.bookmarkId,
                        title = problem.title.ifBlank { problem.url },
                        statusLabel = snapshotStatusLabel(problem.status),
                    )
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        syncConnectionStore?.let { store ->
            viewModelScope.launch {
                connections.value = runCatching { store.list() }.getOrDefault(emptyList())
            }
        }
    }

    suspend fun setDarkTheme(dark: Boolean?) {
        apply(repository.updateDisplay(DisplaySettings(darkTheme = dark)))
    }

    suspend fun setSort(order: SortOrder) {
        apply(repository.updateSorting(SortSettings(order = order)))
    }

    /** Reading font size (clamped to the supported range) with every other reading field preserved. */
    suspend fun setFontScale(scale: Float) = updateReading { it.copy(fontScale = scale) }

    /** Reading line spacing (clamped to the supported range) with every other reading field preserved. */
    suspend fun setLineSpacing(spacing: Float) = updateReading { it.copy(lineSpacing = spacing) }

    /** In-article reading theme; independent of the app display theme. */
    suspend fun setReaderTheme(theme: ReaderTheme) = updateReading { it.copy(theme = theme) }

    /** Whether the reader loads images; independent of the per-connection snapshot sync switch. */
    suspend fun setLoadImages(enabled: Boolean) = updateReading { it.copy(loadImages = enabled) }

    /** Per-connection metadata sync authorization (local-only, never synced). */
    suspend fun setMetadataSyncAuthorized(connectionId: ConnectionId, enabled: Boolean) {
        apply(repository.setMetadataSyncAuthorized(connectionId, enabled))
    }

    /** Per-connection snapshot sync opt-in; independent of the load-images reader switch. */
    suspend fun setSnapshotSyncEnabled(connectionId: ConnectionId, enabled: Boolean) {
        apply(repository.setSnapshotSyncEnabled(connectionId, enabled))
    }

    suspend fun recheckSnapshot(bookmarkId: BookmarkId) {
        val service = localData ?: return
        messageState.value = when (val result = service.maintenance.recheckSnapshot(bookmarkId)) {
            is AppResult.Success -> "已重新检查快照状态"
            is AppResult.Failure -> result.error.userMessage
        }
    }

    suspend fun clearCache() {
        val service = localData ?: return
        messageState.value = when (val result = service.maintenance.clearCache()) {
            is AppResult.Success ->
                "缓存已清理（移除 ${result.value.removedOrphanFiles} 个孤儿文件）；收藏、设置、快照、位置与墓碑均保留"
            is AppResult.Failure -> result.error.userMessage
        }
    }

    /**
     * Reads the latest persisted reading settings before applying [transform] so changing one field
     * never resets the others (a partial [ReadingSettings] would fall back to defaults). A fresh read
     * also avoids depending on the UI having subscribed to [settings] yet.
     */
    private suspend fun updateReading(transform: (ReadingSettings) -> ReadingSettings) {
        val current = repository.settings.first().reading
        apply(repository.updateReading(transform(current).clamped()))
    }

    private fun apply(result: AppResult<Unit>) {
        messageState.value = (result as? AppResult.Failure)?.error?.userMessage
    }

    private fun snapshotStatusLabel(status: SnapshotStatus): String = when (status) {
        SnapshotStatus.AVAILABLE -> "可用"
        SnapshotStatus.MISSING -> "缺失"
        SnapshotStatus.CORRUPT -> "损坏"
    }
}

/** A connection's human-readable label: its endpoint, falling back to the account then the raw id. */
private fun SyncConnection.label(): String =
    endpoint.ifBlank { account }.ifBlank { id.value }
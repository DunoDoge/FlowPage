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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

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
 *
 * [connectionSource] is an OBSERVABLE registry of connections (production: `SyncConnectionStore
 * .observeConnections()`), so the per-connection sync section follows live add/remove instead of a
 * one-shot snapshot. Only verified connections are surfaced; when [connectionSource] is null (in-memory
 * UI tests) or there is no verified connection the section is hidden (no placeholder). Per-connection
 * writes are guarded against orphan ids so a switch for a removed connection can never persist.
 */
class SettingsViewModel(
    @Suppress("UNUSED_PARAMETER") savedStateHandle: SavedStateHandle,
    private val repository: SettingsRepository,
    private val localData: LocalDataModule?,
    private val connectionSource: Flow<List<SyncConnection>>? = null,
) : ViewModel() {

    val settings: StateFlow<LocalSettings?> = repository.settings
        .map<LocalSettings, LocalSettings?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val messageState = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = messageState.asStateFlow()

    /** Live verified connections (filtered from [connectionSource]); null source yields an empty flow. */
    private val verifiedConnections: Flow<List<SyncConnection>> =
        (connectionSource ?: flowOf(emptyList()))
            .map { connections -> connections.filter { it.verifiedAt != null } }

    /**
     * Verified connections with their per-connection sync switches, combined with the persisted local
     * settings so either a connection change or a setting change re-emits. Empty when there is no
     * verified connection (or no source), so the screen hides the whole section.
     */
    val connectionConfigs: StateFlow<List<ConnectionSyncConfig>> =
        combine(verifiedConnections, repository.settings) { connections, current ->
            connections.map { connection ->
                val perConnection = current.connections[connection.id] ?: ConnectionSyncSettings()
                ConnectionSyncConfig(
                    connectionId = connection.id,
                    label = connection.label(),
                    metadataSyncAuthorized = perConnection.metadataSyncAuthorized,
                    snapshotSyncEnabled = perConnection.snapshotSyncEnabled,
                )
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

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

    /**
     * Step the font size by one notch from the LATEST persisted value (absolute, not a value captured at
     * composition time), so rapid consecutive taps accumulate instead of collapsing onto one step.
     */
    suspend fun increaseFontScale() =
        updateReading { it.copy(fontScale = it.fontScale + ReadingSettings.FONT_SCALE_STEP) }

    suspend fun decreaseFontScale() =
        updateReading { it.copy(fontScale = it.fontScale - ReadingSettings.FONT_SCALE_STEP) }

    /** Step the line spacing from the latest persisted value so rapid taps do not lose a step. */
    suspend fun increaseLineSpacing() =
        updateReading { it.copy(lineSpacing = it.lineSpacing + ReadingSettings.LINE_SPACING_STEP) }

    suspend fun decreaseLineSpacing() =
        updateReading { it.copy(lineSpacing = it.lineSpacing - ReadingSettings.LINE_SPACING_STEP) }

    /** In-article reading theme; independent of the app display theme. */
    suspend fun setReaderTheme(theme: ReaderTheme) = updateReading { it.copy(theme = theme) }

    /** Whether the reader loads images; independent of the per-connection snapshot sync switch. */
    suspend fun setLoadImages(enabled: Boolean) = updateReading { it.copy(loadImages = enabled) }

    /** Per-connection metadata sync authorization (local-only, never synced). */
    suspend fun setMetadataSyncAuthorized(connectionId: ConnectionId, enabled: Boolean) {
        if (!isKnownConnection(connectionId)) return
        apply(repository.setMetadataSyncAuthorized(connectionId, enabled))
    }

    /** Per-connection snapshot sync opt-in; independent of the load-images reader switch. */
    suspend fun setSnapshotSyncEnabled(connectionId: ConnectionId, enabled: Boolean) {
        if (!isKnownConnection(connectionId)) return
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
                "已清理图片缓存 ${result.value.removedImages} 项、临时文件 ${result.value.removedTempFiles} 项；" +
                    "收藏、正文快照、阅读位置与设置均保留，未保留的图片需联网重新获取"
            is AppResult.Failure -> result.error.userMessage
        }
    }

    /**
     * Reads the latest persisted reading settings before applying [transform] so changing one field
     * never resets the others (a partial [ReadingSettings] would fall back to defaults) and stepping is
     * computed from the persisted value, not a stale composition snapshot.
     */
    private suspend fun updateReading(transform: (ReadingSettings) -> ReadingSettings) {
        val current = repository.settings.first().reading
        apply(repository.updateReading(transform(current).clamped()))
    }

    /**
     * Whether [connectionId] may be written. When no observable source is wired (in-memory tests) the
     * guard is skipped; otherwise the id must still be a verified connection, so a switch left over from
     * a removed connection can never persist an orphan entry.
     */
    private suspend fun isKnownConnection(connectionId: ConnectionId): Boolean {
        if (connectionSource == null) return true
        return verifiedConnections.first().any { it.id == connectionId }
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
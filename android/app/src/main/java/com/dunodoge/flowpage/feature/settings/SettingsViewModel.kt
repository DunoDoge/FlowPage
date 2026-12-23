package com.dunodoge.flowpage.feature.settings

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SettingsRepository
import com.dunodoge.flowpage.core.library.LocalDataModule
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.DisplaySettings
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.model.ReadingSettings
import com.dunodoge.flowpage.core.model.SnapshotStatus
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.SortSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * UDF ViewModel for the settings destination (design D02 / tasks 6.3, 8.3). Device preferences are
 * persisted only through [SettingsRepository] (single writer). Snapshot status and cache maintenance
 * are optional: when [localData] is null (in-memory UI tests) those actions are hidden.
 */
class SettingsViewModel(
    @Suppress("UNUSED_PARAMETER") savedStateHandle: SavedStateHandle,
    private val repository: SettingsRepository,
    private val localData: LocalDataModule?,
) : ViewModel() {

    val settings: StateFlow<LocalSettings?> = repository.settings
        .map<LocalSettings, LocalSettings?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val messageState = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = messageState.asStateFlow()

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

    suspend fun setLoadImages(enabled: Boolean) {
        // Preserve the other reading preferences (font scale / line spacing / theme) when only the
        // image switch changes; a partial ReadingSettings would otherwise reset them to defaults.
        val current = settings.value?.reading ?: ReadingSettings()
        apply(repository.updateReading(current.copy(loadImages = enabled)))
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

    private fun apply(result: AppResult<Unit>) {
        messageState.value = (result as? AppResult.Failure)?.error?.userMessage
    }

    private fun snapshotStatusLabel(status: SnapshotStatus): String = when (status) {
        SnapshotStatus.AVAILABLE -> "可用"
        SnapshotStatus.MISSING -> "缺失"
        SnapshotStatus.CORRUPT -> "损坏"
    }
}
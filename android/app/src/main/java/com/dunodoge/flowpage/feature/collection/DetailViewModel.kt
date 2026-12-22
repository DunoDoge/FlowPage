package com.dunodoge.flowpage.feature.collection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkTagReader
import com.dunodoge.flowpage.core.contracts.DetailEdit
import com.dunodoge.flowpage.core.contracts.DetailWriteRepository
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.OperationId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import java.util.UUID

/**
 * Detail-domain ViewModel (task 6.5 / design D12 / L21 / L22 / L23 / L26 / L27).
 *
 * The selected bookmark is observed through [DetailWriteRepository.observeBookmark] with a per-selection
 * [Selection.generation]. `flatMapLatest` cancels the previous object's observation when the selection or
 * its generation changes, and an explicit id+generation `filter` drops any emission that no longer matches
 * the current selection, so a delayed result for an old object can never overwrite a newer one (L27).
 *
 * Lifecycle: a selection that is soft-deleted, purged, or missing (which also covers a synced tombstone,
 * since it removes the row) maps to [DetailState.Unavailable] and closes the ordinary entry (L26). Ordinary
 * star/read/archive changes keep [DetailState.Available] and only update the object in place (L23/L26).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailViewModel(
    private val repository: DetailWriteRepository,
    /**
     * Reads the selected bookmark's CURRENT tag names so the detail editor can prefill them (task 6.8 B1 /
     * L19 / L21). Derived from [repository] when it also supports [BookmarkTagReader] (the Room store does);
     * a repository without it yields an empty prefill, which only affects the new tag input, never a write.
     */
    private val tagReader: BookmarkTagReader? = repository as? BookmarkTagReader,
) : ViewModel() {

    private data class Selection(val id: BookmarkId?, val generation: Long)

    private val selection = MutableStateFlow(Selection(null, 0L))

    val detail: StateFlow<DetailState> = selection
        .flatMapLatest { sel ->
            val id = sel.id
            if (id == null) {
                flowOf(DetailState.Unavailable)
            } else {
                repository.observeBookmark(id)
                    .map { bookmark -> sel to bookmark }
                    .filter { (observed, _) -> observed == selection.value }
                    .map { (observed, bookmark) -> toState(observed.generation, bookmark, tagNamesFor(bookmark)) }
                    .onStart { emit(DetailState.Loading(sel.generation)) }
                    .catch { emit(DetailState.Unavailable) }
            }
        }
        // Eager: resolve the current selection as soon as it changes, independent of when a UI collector
        // attaches, so a selection's state is always consistent when read (and deterministic in tests).
        .stateIn(viewModelScope, SharingStarted.Eagerly, DetailState.Unavailable)

    /** Selects a new object and advances the generation so any in-flight observation is discarded (L27). */
    fun selectBookmark(id: BookmarkId) {
        selection.value = Selection(id, selection.value.generation + 1)
    }

    /** Explicit refresh of the current selection: re-issues the observation under a new generation. */
    fun refresh() {
        val current = selection.value
        if (current.id != null) selection.value = current.copy(generation = current.generation + 1)
    }

    fun clearSelection() {
        selection.value = Selection(null, selection.value.generation + 1)
    }

    /**
     * Commits a full detail edit against the current selection. Failure leaves the stored object unchanged
     * (the caller keeps the user's uncommitted input); success re-emits through the observation above.
     */
    suspend fun updateDetail(edit: DetailEdit): AppResult<Bookmark> {
        val id = selection.value.id
            ?: return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UPDATE_BOOKMARK))
        return repository.updateDetail(id, edit, newOperationId())
    }

    suspend fun setRead(read: Boolean): AppResult<Unit> = withSelection { repository.setReadState(it, read) }

    suspend fun setStar(starred: Boolean): AppResult<Unit> = withSelection { repository.setStarred(it, starred) }

    suspend fun setArchive(archived: Boolean): AppResult<Unit> = withSelection { repository.setArchived(it, archived) }

    private suspend fun withSelection(action: suspend (BookmarkId) -> AppResult<Unit>): AppResult<Unit> {
        val id = selection.value.id
            ?: return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UPDATE_BOOKMARK))
        return action(id)
    }

    private fun toState(generation: Long, bookmark: Bookmark?, tagNames: List<String>): DetailState = when {
        bookmark == null -> DetailState.Unavailable
        bookmark.deletedAt != null -> DetailState.Unavailable
        else -> DetailState.Available(bookmark, generation, tagNames)
    }

    /** Current tag names for a usable bookmark (empty for absent/deleted); used to prefill the editor. */
    private suspend fun tagNamesFor(bookmark: Bookmark?): List<String> {
        if (bookmark == null || bookmark.deletedAt != null) return emptyList()
        val reader = tagReader ?: return emptyList()
        return runCatching { reader.tagNamesOf(bookmark.id) }.getOrDefault(emptyList())
    }

    private fun newOperationId(): OperationId = OperationId(UUID.randomUUID().toString())
}
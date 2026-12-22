package com.dunodoge.flowpage.feature.collection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CreateFolderCommand
import com.dunodoge.flowpage.core.contracts.DeletionGroupMember
import com.dunodoge.flowpage.core.contracts.DeletionGroupSummary
import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.contracts.MoveFolderCommand
import com.dunodoge.flowpage.core.contracts.OrganizerRepository
import com.dunodoge.flowpage.core.contracts.RenameFolderCommand
import com.dunodoge.flowpage.core.contracts.RestoreCommand
import com.dunodoge.flowpage.core.contracts.TagCount
import com.dunodoge.flowpage.core.library.TagFilterMigrationBus
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.DeletionGroupId
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.TagId
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Organizer ViewModel (task 6.7 / L16-L20 / L28 / L31): folder tree, tag management and the recycle bin.
 *
 * Read surfaces come from [OrganizerRepository] (observeFolders / observeTagCounts / observeDeletionGroups).
 * Writes delegate to the same repository, and illegal folder moves/renames surface the repository's stable
 * error message with zero relation change (L17). A tag merge emits the returned `filterMigration` on the
 * shared [TagFilterMigrationBus] so the collection's active tag filter follows the retargeted tag (L20).
 * When [repository] is null the organizer is unavailable and its entry is hidden (L31).
 */
class OrganizerViewModel(
    private val repository: OrganizerRepository?,
    private val migrationBus: TagFilterMigrationBus = TagFilterMigrationBus.shared,
) : ViewModel() {

    val organizerAvailable: Boolean = repository != null

    val folders: StateFlow<List<FolderNode>> = (repository?.observeFolders() ?: flowOf(emptyList()))
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val tags: StateFlow<List<TagCount>> = (repository?.observeTagCounts() ?: flowOf(emptyList()))
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val trashGroups: StateFlow<List<DeletionGroupSummary>> =
        (repository?.observeDeletionGroups() ?: flowOf(emptyList()))
            .catch { emit(emptyList()) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _message = MutableStateFlow<CollectionMessage?>(null)
    val message: StateFlow<CollectionMessage?> = _message.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val expanded = MutableStateFlow<Set<FolderId>>(emptySet())
    val expandedFolders: StateFlow<Set<FolderId>> = expanded.asStateFlow()

    private val _deletePrompt = MutableStateFlow<DeleteFolderPrompt?>(null)
    val deletePrompt: StateFlow<DeleteFolderPrompt?> = _deletePrompt.asStateFlow()

    private val _restoreConflict = MutableStateFlow<RestoreConflictPrompt?>(null)
    val restoreConflict: StateFlow<RestoreConflictPrompt?> = _restoreConflict.asStateFlow()

    private val _purgePrompt = MutableStateFlow<PurgeGroupPrompt?>(null)
    val purgePrompt: StateFlow<PurgeGroupPrompt?> = _purgePrompt.asStateFlow()

    private val _emptyTrashPrompt = MutableStateFlow(false)
    val emptyTrashPrompt: StateFlow<Boolean> = _emptyTrashPrompt.asStateFlow()

    // Expanded trash groups (for single-item restore) and their loaded bookmarks (task 6.7 / L18).
    private val expandedGroupsState = MutableStateFlow<Set<DeletionGroupId>>(emptySet())
    val expandedGroups: StateFlow<Set<DeletionGroupId>> = expandedGroupsState.asStateFlow()

    val groupMembers: StateFlow<Map<DeletionGroupId, List<DeletionGroupMember>>> =
        expandedGroupsState.flatMapLatest { ids ->
            val repo = repository
            if (ids.isEmpty() || repo == null) {
                flowOf(emptyMap())
            } else {
                val flows = ids.map { gid -> repo.observeDeletionGroupMembers(gid).map { members -> gid to members } }
                combine(flows) { pairs -> pairs.toMap() }
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Folders filtered by the current expansion state: a node shows only when all its ancestors are open. */
    val visibleFolders: StateFlow<List<FolderNode>> =
        combine(folders, expanded) { all, open -> filterVisible(all, open) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private fun filterVisible(all: List<FolderNode>, open: Set<FolderId>): List<FolderNode> {
        val parentOf = all.associate { it.folder.id to it.folder.parentId }
        fun isVisible(id: FolderId): Boolean {
            var parent = parentOf[id]
            val seen = HashSet<FolderId>()
            while (parent != null && seen.add(parent)) {
                if (parent !in open) return false
                parent = parentOf[parent]
            }
            return true
        }
        return all.filter { isVisible(it.folder.id) }
    }

    fun toggleFolder(id: FolderId) {
        expanded.value = if (id in expanded.value) expanded.value - id else expanded.value + id
    }

    // ---- Folder writes (L16 / L17) ---------------------------------------------------------------

    fun createFolder(name: String, parentId: FolderId?) {
        if (name.isBlank()) {
            _message.value = CollectionMessage("请输入文件夹名称。", FeedbackKind.ERROR)
            return
        }
        val repo = repository ?: return
        runWrite("文件夹已新建") { repo.createFolder(CreateFolderCommand(name.trim(), parentId), newOp()) }
    }

    fun renameFolder(id: FolderId, name: String) {
        if (name.isBlank()) {
            _message.value = CollectionMessage("请输入文件夹名称。", FeedbackKind.ERROR)
            return
        }
        val repo = repository ?: return
        runWrite("文件夹已改名") { repo.renameFolder(RenameFolderCommand(id, name.trim()), newOp()) }
    }

    fun moveFolder(id: FolderId, newParentId: FolderId?) {
        val repo = repository ?: return
        runWrite("文件夹已移动") { repo.moveFolder(MoveFolderCommand(id, newParentId), newOp()) }
    }

    /** Opens the delete confirm for [id] (shows the folder name + subtree count); the delete runs on confirm. */
    fun requestDeleteFolder(id: FolderId) {
        val node = folders.value.firstOrNull { it.folder.id == id } ?: return
        _deletePrompt.value = DeleteFolderPrompt(id, node.folder.name, node.subtreeBookmarkCount)
    }

    fun confirmDeleteFolder() {
        val prompt = _deletePrompt.value ?: return
        _deletePrompt.value = null
        val repo = repository ?: return
        runWrite("已移入回收站") { repo.deleteFolderTree(prompt.folderId, newOp()) }
    }

    fun dismissDeleteFolder() {
        _deletePrompt.value = null
    }

    /**
     * Deletes a folder subtree directly (the library sidebar already confirmed with the subtree count),
     * sharing the same write path as [confirmDeleteFolder] so the tombstone/group semantics are unchanged.
     */
    fun deleteFolder(id: FolderId) {
        val repo = repository ?: return
        runWrite("已移入回收站") { repo.deleteFolderTree(id, newOp()) }
    }

    // ---- Tag writes (L19 / L20) ------------------------------------------------------------------

    fun createTag(name: String) {
        if (name.isBlank()) {
            _message.value = CollectionMessage("请输入标签名称。", FeedbackKind.ERROR)
            return
        }
        val repo = repository ?: return
        runWrite("标签已新建") { repo.createTag(name.trim(), newOp()) }
    }

    fun renameTag(id: TagId, name: String) {
        if (name.isBlank()) {
            _message.value = CollectionMessage("请输入标签名称。", FeedbackKind.ERROR)
            return
        }
        val repo = repository ?: return
        runWrite("标签已改名") { repo.renameTag(id, name.trim(), newOp()) }
    }

    fun mergeTag(source: TagId, target: TagId) {
        if (source == target) {
            _message.value = CollectionMessage("不能合并到自身。", FeedbackKind.ERROR)
            return
        }
        val repo = repository ?: return
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            try {
                when (val result = repo.mergeTag(source, target, newOp())) {
                    is AppResult.Success -> {
                        // L20: retarget any active tag filter that pointed at the merged-away source.
                        result.value.filterMigration?.let { migrationBus.emit(it) }
                        _message.value = CollectionMessage("标签已合并", FeedbackKind.SUCCESS)
                    }
                    is AppResult.Failure ->
                        _message.value = CollectionMessage(result.error.userMessage, FeedbackKind.ERROR)
                }
            } finally {
                _busy.value = false
            }
        }
    }

    fun deleteTag(id: TagId) {
        val repo = repository ?: return
        runWrite("标签已删除") { repo.deleteTag(id, newOp()) }
    }

    // ---- Recycle bin (L18 / L25) -----------------------------------------------------------------

    fun restoreGroup(groupId: DeletionGroupId) {
        val repo = repository ?: return
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            try {
                applyRestore(repo, groupId)
            } finally {
                _busy.value = false
            }
        }
    }

    fun expandGroup(groupId: DeletionGroupId) {
        expandedGroupsState.value = expandedGroupsState.value + groupId
    }

    fun toggleGroup(groupId: DeletionGroupId) {
        expandedGroupsState.value = if (groupId in expandedGroupsState.value) {
            expandedGroupsState.value - groupId
        } else {
            expandedGroupsState.value + groupId
        }
    }

    /** Single-item restore: brings back this bookmark plus its still-trashed same-group ancestors (L18). */
    fun restoreSingle(groupId: DeletionGroupId, bookmarkId: BookmarkId) {
        val repo = repository ?: return
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            try {
                applyRestore(repo, groupId, setOf(bookmarkId))
            } finally {
                _busy.value = false
            }
        }
    }

    private suspend fun applyRestore(
        repo: OrganizerRepository,
        groupId: DeletionGroupId,
        bookmarkIds: Set<BookmarkId> = emptySet(),
    ) {
        when (val result = repo.restoreDeletionGroup(RestoreCommand(groupId, bookmarkIds = bookmarkIds))) {
            is AppResult.Success -> {
                if (result.value.conflicts.isNotEmpty()) {
                    _restoreConflict.value = RestoreConflictPrompt(groupId, result.value.conflicts)
                } else {
                    _restoreConflict.value = null
                    _message.value = CollectionMessage("已恢复", FeedbackKind.SUCCESS)
                }
            }
            is AppResult.Failure ->
                _message.value = CollectionMessage(result.error.userMessage, FeedbackKind.ERROR)
        }
    }

    fun dismissRestoreConflict() {
        _restoreConflict.value = null
    }

    /** Resolves a restore conflict by renaming one trashed folder, then retrying the restore (D11). */
    fun renameConflictAndRetry(groupId: DeletionGroupId, folderId: FolderId, newName: String) {
        if (newName.isBlank()) {
            _message.value = CollectionMessage("请输入新的文件夹名称。", FeedbackKind.ERROR)
            return
        }
        val repo = repository ?: return
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            try {
                when (val result = repo.renameFolder(RenameFolderCommand(folderId, newName.trim()), newOp())) {
                    is AppResult.Success -> applyRestore(repo, groupId)
                    is AppResult.Failure ->
                        _message.value = CollectionMessage(result.error.userMessage, FeedbackKind.ERROR)
                }
            } finally {
                _busy.value = false
            }
        }
    }

    fun requestPurgeGroup(groupId: DeletionGroupId, label: String, count: Int) {
        _purgePrompt.value = PurgeGroupPrompt(groupId, label, count)
    }

    fun confirmPurgeGroup() {
        val prompt = _purgePrompt.value ?: return
        _purgePrompt.value = null
        val repo = repository ?: return
        runCount("已彻底删除") { repo.purgeDeletionGroup(prompt.groupId, newOp()) }
    }

    fun dismissPurgeGroup() {
        _purgePrompt.value = null
    }

    fun requestEmptyTrash() {
        _emptyTrashPrompt.value = true
    }

    fun confirmEmptyTrash() {
        _emptyTrashPrompt.value = false
        val repo = repository ?: return
        runCount("已清空回收站") { repo.emptyTrash(newOp()) }
    }

    fun dismissEmptyTrash() {
        _emptyTrashPrompt.value = false
    }

    // ---- Helpers ---------------------------------------------------------------------------------

    private fun runWrite(successText: String, action: suspend () -> AppResult<*>) {
        val repo = repository ?: return
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            try {
                _message.value = when (val result = action()) {
                    is AppResult.Success -> CollectionMessage(successText, FeedbackKind.SUCCESS)
                    is AppResult.Failure -> CollectionMessage(result.error.userMessage, FeedbackKind.ERROR)
                }
            } finally {
                _busy.value = false
            }
        }
    }

    private fun runCount(successPrefix: String, action: suspend () -> AppResult<Int>) {
        val repo = repository ?: return
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            try {
                _message.value = when (val result = action()) {
                    is AppResult.Success -> CollectionMessage("$successPrefix ${result.value} 项", FeedbackKind.SUCCESS)
                    is AppResult.Failure -> CollectionMessage(result.error.userMessage, FeedbackKind.ERROR)
                }
            } finally {
                _busy.value = false
            }
        }
    }

    private fun newOp(): OperationId = OperationId(UUID.randomUUID().toString())
}
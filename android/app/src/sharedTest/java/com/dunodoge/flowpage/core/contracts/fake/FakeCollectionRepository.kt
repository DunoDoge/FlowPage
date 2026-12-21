package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BatchAction
import com.dunodoge.flowpage.core.contracts.BatchBookmarkCommand
import com.dunodoge.flowpage.core.contracts.BatchItemResult
import com.dunodoge.flowpage.core.contracts.BatchItemStatus
import com.dunodoge.flowpage.core.contracts.BatchOperationReport
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.BookmarkMetadataChange
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.CollectionRepository
import com.dunodoge.flowpage.core.contracts.CreateFolderCommand
import com.dunodoge.flowpage.core.contracts.DeletePreview
import com.dunodoge.flowpage.core.contracts.ExistingBookmarkLocation
import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.contracts.LibraryCounts
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.MoveFolderCommand
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.RenameFolderCommand
import com.dunodoge.flowpage.core.contracts.RestoreCommand
import com.dunodoge.flowpage.core.contracts.RestoreOutcome
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.TagCount
import com.dunodoge.flowpage.core.contracts.TagFilterMigration
import com.dunodoge.flowpage.core.contracts.TagMergeOutcome
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BatchId
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.DeletionGroupId
import com.dunodoge.flowpage.core.model.Folder
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.ReadState
import com.dunodoge.flowpage.core.model.Retention
import com.dunodoge.flowpage.core.model.Tag
import com.dunodoge.flowpage.core.model.TagId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * Production-semantics [CollectionRepository] fake. Every read/write delegates to ONE
 * [FakeLibraryRepository] instance — modelling "the business extension delegates to the same write
 * coordinator, not a second store". Batch execution re-reads facts per item (missing => SKIPPED),
 * keeps one result per selected id (conservation), and a replay of the same batchId returns the cached
 * report without re-applying (idempotent).
 */
class FakeCollectionRepository(
    val inner: FakeLibraryRepository = FakeLibraryRepository(),
) : CollectionRepository {

    /** Test hook: the next batch write for this id reports FAILED (single-shot). */
    var failItemId: BookmarkId? = null

    private val batchReports = HashMap<BatchId, AppResult<BatchOperationReport>>()

    // ---- LibraryRepository (delegated to the single inner store) --------------------------------

    override fun observeBookmarks(query: LibraryQuery): Flow<List<BookmarkSummary>> =
        inner.observeBookmarks(query)

    override fun observeBookmark(id: BookmarkId): Flow<Bookmark?> = inner.observeBookmark(id)

    override fun observeFolders(): Flow<List<FolderNode>> = inner.observeFolders()

    override fun observeTagCounts(): Flow<List<TagCount>> = inner.observeTagCounts()

    override fun observeCounts(): Flow<LibraryCounts> = inner.observeCounts()

    override suspend fun findExistingBookmark(rawUrl: String): AppResult<Bookmark?> =
        inner.findExistingBookmark(rawUrl)

    override suspend fun locateBookmark(rawUrl: String): AppResult<ExistingBookmarkLocation?> =
        inner.locateBookmark(rawUrl)

    override suspend fun saveBookmark(draft: BookmarkDraft, operationId: OperationId): AppResult<SaveBookmarkOutcome> =
        inner.saveBookmark(draft, operationId)

    override suspend fun updateBookmark(
        id: BookmarkId,
        change: BookmarkMetadataChange,
        operationId: OperationId,
    ): AppResult<Bookmark> = inner.updateBookmark(id, change, operationId)

    override suspend fun moveBookmark(
        id: BookmarkId,
        targetFolderId: FolderId?,
        operationId: OperationId,
    ): AppResult<Unit> = inner.moveBookmark(id, targetFolderId, operationId)

    override suspend fun replaceTags(id: BookmarkId, tagNames: List<String>, operationId: OperationId): AppResult<Unit> =
        inner.replaceTags(id, tagNames, operationId)

    override suspend fun softDeleteBookmark(id: BookmarkId, operationId: OperationId): AppResult<Unit> =
        inner.softDeleteBookmark(id, operationId)

    override suspend fun restoreBookmark(id: BookmarkId, operationId: OperationId): AppResult<Unit> =
        inner.restoreBookmark(id, operationId)

    override suspend fun purgeBookmark(id: BookmarkId, operationId: OperationId): AppResult<Unit> =
        inner.purgeBookmark(id, operationId)

    override suspend fun createFolder(command: CreateFolderCommand, operationId: OperationId): AppResult<Folder> =
        inner.createFolder(command, operationId)

    override suspend fun renameFolder(command: RenameFolderCommand, operationId: OperationId): AppResult<Folder> =
        inner.renameFolder(command, operationId)

    override suspend fun moveFolder(command: MoveFolderCommand, operationId: OperationId): AppResult<Folder> =
        inner.moveFolder(command, operationId)

    override suspend fun softDeleteFolder(id: FolderId, operationId: OperationId): AppResult<Unit> =
        inner.softDeleteFolder(id, operationId)

    override suspend fun restoreFolder(id: FolderId, operationId: OperationId): AppResult<Unit> =
        inner.restoreFolder(id, operationId)

    // ---- Collection reads ----------------------------------------------------------------------

    override fun observeLibrary(query: LibraryQuery): Flow<List<BookmarkSummary>> {
        val baseFilter = if (query.filter == LibraryFilter.TRASH) LibraryFilter.TRASH else LibraryFilter.ALL
        return inner.observeBookmarks(LibraryQuery(filter = baseFilter, search = null, sort = query.sort))
            .map { rows -> rows.filter { matches(it, query) } }
    }

    override fun observeCounts(query: LibraryQuery): Flow<LibraryCounts> =
        combine(inner.observeCounts(), observeLibrary(query)) { base, rows ->
            LibraryCounts(
                bookmarkCount = rows.count { it.deletedAt == null },
                folderCount = base.folderCount,
                tagCount = base.tagCount,
                trashedCount = rows.count { it.deletedAt != null },
            )
        }

    // ---- Batch management ----------------------------------------------------------------------

    override suspend fun executeBatch(command: BatchBookmarkCommand): AppResult<BatchOperationReport> {
        batchReports[command.batchId]?.let { return it }
        val results = command.selectedIds.map { id -> runBatchItem(id, command) }
        val outcome = AppResult.Success(BatchOperationReport(command.batchId, results))
        batchReports[command.batchId] = outcome
        return outcome
    }

    private suspend fun runBatchItem(id: BookmarkId, command: BatchBookmarkCommand): BatchItemResult {
        val current = inner.peekBookmark(id)
        val operationId = OperationId("batch:${command.batchId.value}:${id.value}:${command.action.name}")
        return when {
            current == null -> BatchItemResult(id.value, id, BatchItemStatus.SKIPPED)
            current.deletedAt != null && command.action != BatchAction.DELETE ->
                BatchItemResult(id.value, id, BatchItemStatus.SKIPPED)
            id == failItemId -> {
                failItemId = null
                BatchItemResult(id.value, id, BatchItemStatus.FAILED, AppErrorCode.LOCAL_WRITE_FAILED)
            }
            else -> applyAction(id, command, operationId)
        }
    }

    private suspend fun applyAction(
        id: BookmarkId,
        command: BatchBookmarkCommand,
        operationId: OperationId,
    ): BatchItemResult {
        val result: AppResult<*> = when (command.action) {
            BatchAction.MOVE -> inner.moveBookmark(id, command.targetFolderId, operationId)
            BatchAction.DELETE -> inner.softDeleteBookmark(id, operationId)
            else -> {
                val transform = stateTransform(command.action)
                if (transform != null && inner.mutateBookmark(id, transform) != null) {
                    AppResult.Success(Unit)
                } else {
                    AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UPDATE_BOOKMARK))
                }
            }
        }
        return when (result) {
            is AppResult.Success -> BatchItemResult(id.value, id, BatchItemStatus.APPLIED)
            is AppResult.Failure -> BatchItemResult(id.value, id, BatchItemStatus.FAILED, result.error.code)
        }
    }

    private fun stateTransform(action: BatchAction): ((Bookmark) -> Bookmark)? = when (action) {
        BatchAction.MARK_READ -> { b -> b.copy(readState = ReadState.READ) }
        BatchAction.MARK_UNREAD -> { b -> b.copy(readState = ReadState.UNREAD) }
        BatchAction.STAR -> { b -> b.copy(starred = true) }
        BatchAction.UNSTAR -> { b -> b.copy(starred = false) }
        BatchAction.ARCHIVE -> { b -> b.copy(archived = true) }
        BatchAction.UNARCHIVE -> { b -> b.copy(archived = false) }
        else -> null
    }

    // ---- Folder delete / restore ---------------------------------------------------------------

    override suspend fun deleteFolderTree(id: FolderId, operationId: OperationId): AppResult<DeletePreview> {
        val folders = inner.snapshotFolders()
        folders.firstOrNull { it.id == id }
            ?: return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SOFT_DELETE_FOLDER))
        val subtree = collectSubtree(folders, id)
        val subtreeIds = subtree.map { it.id }.toSet()
        val members = inner.snapshotBookmarks().filter { it.folderId in subtreeIds && it.deletedAt == null }
        val groupId = DeletionGroupId("group:${id.value}:${operationId.value}")
        val now = System.currentTimeMillis()
        members.forEach { member ->
            inner.mutateBookmark(member.id) { it.copy(deletedAt = now, purgeAfter = now + Retention.SOFT_DELETE_RETENTION_MILLIS, deletionGroupId = groupId.value, deletedDirectly = false) }
        }
        subtree.forEach { folder ->
            inner.mutateFolder(folder.id) { it.copy(deletedAt = now, purgeAfter = now + Retention.SOFT_DELETE_RETENTION_MILLIS) }
        }
        return AppResult.Success(
            DeletePreview(
                deletionGroupId = groupId,
                rootFolderIds = setOf(id),
                subtreeFolderIds = subtreeIds,
                memberBookmarkIds = members.map { it.id }.toSet(),
                affectedCount = members.size,
            ),
        )
    }

    override suspend fun restoreDeletionGroup(command: RestoreCommand): AppResult<RestoreOutcome> {
        val groupValue = command.deletionGroupId.value
        val targets = inner.snapshotBookmarks().filter {
            it.deletionGroupId == groupValue && (command.bookmarkIds.isEmpty() || it.id in command.bookmarkIds)
        }
        targets.forEach { bookmark ->
            inner.mutateBookmark(bookmark.id) { it.copy(deletedAt = null, purgeAfter = null, deletionGroupId = null, deletedDirectly = false) }
        }
        val restoredFolders = LinkedHashSet<FolderId>()
        command.folderIds.forEach { folderId ->
            if (inner.mutateFolder(folderId) { it.copy(deletedAt = null, purgeAfter = null) } != null) {
                restoredFolders += folderId
            }
        }
        return AppResult.Success(
            RestoreOutcome(
                restoredBookmarkIds = targets.map { it.id }.toSet(),
                restoredFolderIds = restoredFolders,
                conflicts = emptyList(),
            ),
        )
    }

    // ---- Tag management ------------------------------------------------------------------------

    override suspend fun renameTag(tagId: TagId, newName: String, operationId: OperationId): AppResult<Tag> =
        inner.renameTagEntity(tagId, newName)
            ?.let { AppResult.Success(it) }
            ?: AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.REPLACE_TAGS))

    override suspend fun mergeTag(source: TagId, target: TagId, operationId: OperationId): AppResult<TagMergeOutcome> {
        val tags = inner.snapshotTags()
        if (tags.none { it.id == source } || tags.none { it.id == target }) {
            return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.REPLACE_TAGS))
        }
        val affected = inner.mergeTagEntities(source, target)
        return AppResult.Success(
            TagMergeOutcome(
                sourceTagId = source,
                targetTagId = target,
                mergedBookmarkCount = affected,
                filterMigration = TagFilterMigration(from = source, to = target),
            ),
        )
    }

    override suspend fun deleteTag(tagId: TagId, operationId: OperationId): AppResult<Unit> =
        if (inner.deleteTagEntity(tagId)) {
            AppResult.Success(Unit)
        } else {
            AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.REPLACE_TAGS))
        }

    // ---- Helpers -------------------------------------------------------------------------------

    private fun matches(row: BookmarkSummary, query: LibraryQuery): Boolean {
        if (!matchesSmartView(row, query.filter)) return false
        if (query.folderId != null && row.folderId != query.folderId) return false
        if (query.tagId != null && !inner.snapshotTagIds(row.id).contains(query.tagId)) return false
        val search = query.search?.takeIf { it.isNotBlank() } ?: return true
        return row.title.contains(search, ignoreCase = true) ||
            row.url.value.contains(search, ignoreCase = true) ||
            (row.summary?.contains(search, ignoreCase = true) ?: false)
    }

    private fun matchesSmartView(row: BookmarkSummary, view: LibraryFilter): Boolean = when (view) {
        LibraryFilter.ALL -> row.deletedAt == null && !row.archived
        LibraryFilter.UNREAD -> row.deletedAt == null && !row.archived && row.readState == ReadState.UNREAD
        LibraryFilter.STARRED -> row.deletedAt == null && !row.archived && row.starred
        LibraryFilter.ARCHIVED -> row.deletedAt == null && row.archived
        LibraryFilter.TRASH -> row.deletedAt != null
    }

    private fun collectSubtree(folders: List<Folder>, root: FolderId): List<Folder> {
        val byParent = folders.groupBy { it.parentId }
        val result = ArrayList<Folder>()
        val queue = ArrayDeque<FolderId>()
        queue.add(root)
        val visited = HashSet<FolderId>()
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            folders.firstOrNull { it.id == current }?.let { result += it }
            byParent[current].orEmpty().forEach { child -> queue.add(child.id) }
        }
        return result
    }
}
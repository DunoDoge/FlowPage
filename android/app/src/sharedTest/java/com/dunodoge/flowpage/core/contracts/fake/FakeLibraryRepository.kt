package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.BookmarkMetadataChange
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.BatchBookmarkCommand
import com.dunodoge.flowpage.core.contracts.BatchItemResult
import com.dunodoge.flowpage.core.contracts.BatchItemStatus
import com.dunodoge.flowpage.core.contracts.BatchOperationReport
import com.dunodoge.flowpage.core.contracts.BatchWriteRepository
import com.dunodoge.flowpage.core.contracts.CreateFolderCommand
import com.dunodoge.flowpage.core.contracts.DeletePreview
import com.dunodoge.flowpage.core.contracts.DeletionGroupMember
import com.dunodoge.flowpage.core.contracts.DeletionGroupSummary
import com.dunodoge.flowpage.core.contracts.DetailEdit
import com.dunodoge.flowpage.core.contracts.OrganizerRepository
import com.dunodoge.flowpage.core.contracts.DetailWriteRepository
import com.dunodoge.flowpage.core.contracts.ExistingBookmarkLocation
import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.contracts.LibraryCounts
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery

import com.dunodoge.flowpage.core.contracts.MoveFolderCommand
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.RenameFolderCommand
import com.dunodoge.flowpage.core.contracts.RestoreCommand
import com.dunodoge.flowpage.core.contracts.RestoreConflict
import com.dunodoge.flowpage.core.contracts.RestoreConflictKind
import com.dunodoge.flowpage.core.contracts.RestoreOutcome
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.TagCount
import com.dunodoge.flowpage.core.contracts.TagFilterMigration
import com.dunodoge.flowpage.core.contracts.TagMergeOutcome
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.DeletionGroupId
import com.dunodoge.flowpage.core.model.Folder
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.ReadState
import com.dunodoge.flowpage.core.model.Retention
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.Tag
import com.dunodoge.flowpage.core.model.TagId
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * In-memory production-semantics fake for [DetailWriteRepository]. It honours the same postconditions as
 * the real implementation: writes commit then bump a revision that all Flow queries observe, writes
 * are idempotent by operationId, and it can be told to fail ([failNext]) so tests never get a
 * "always success" stand-in.
 */
class FakeLibraryRepository : DetailWriteRepository, BatchWriteRepository, OrganizerRepository {

    private val bookmarks = LinkedHashMap<BookmarkId, Bookmark>()
    private val folders = LinkedHashMap<FolderId, Folder>()
    private val tags = LinkedHashMap<TagId, Tag>()
    private val bookmarkTags = HashMap<BookmarkId, MutableSet<TagId>>()
    private val receipts = HashMap<OperationId, AppResult<*>>()
    private val revision = MutableStateFlow(0L)
    private var seq = 0L
    private val writer = WriterId("local-fake")

    /** Set to make the next write return this failure (simulates error paths). */
    var failNext: AppError? = null

    /**
     * Set to make the next save of this exact (already normalized) rawUrl fail once, WITHOUT caching a
     * failure receipt — so a retry under the same operationId re-executes and can succeed (models the
     * real coordinator, which rolls a failed item's transaction back and keeps no receipt).
     */
    var failForUrlOnce: String? = null

    /**
     * Count of committed writes (each would enqueue one outbox record in production). Used by intake
     * contract tests to prove "zero outbox before confirmation"; seeding does not increment it.
     */
    var outboxWrites: Int = 0
        private set

    private fun consumeFailure(): AppError? {
        val failure = failNext
        failNext = null
        return failure
    }

    private fun touch() {
        revision.value += 1
        outboxWrites += 1
    }

    @Suppress("UNCHECKED_CAST")
    private inline fun <T> idempotent(operationId: OperationId, apply: () -> AppResult<T>): AppResult<T> {
        receipts[operationId]?.let { return it as AppResult<T> }
        val result = apply()
        receipts[operationId] = result
        return result
    }

    private fun folderPathOf(folderId: FolderId?): List<Folder> {
        val path = ArrayList<Folder>()
        var current = folderId
        while (current != null) {
            val folder = folders[current] ?: break
            path.add(0, folder)
            current = folder.parentId
        }
        return path
    }

    private fun nameKeyOf(name: String): String = NameKey.of(name)

    private fun ensureTag(name: String): TagId {
        val key = nameKeyOf(name)
        tags.values.firstOrNull { it.nameKey == key }?.let { return it.id }
        val id = TagId("tag-${++seq}")
        tags[id] = Tag(id, name, key, rev = 1, modifiedAt = ++seq, writerId = writer)
        return id
    }

    private fun depthOf(folder: Folder): Int {
        var depth = 0
        var parent = folder.parentId
        while (parent != null) {
            depth += 1
            parent = folders[parent]?.parentId
        }
        return depth
    }

    private fun sortedFor(order: SortOrder, list: List<Bookmark>): List<Bookmark> = when (order) {
        SortOrder.LATEST -> list.sortedByDescending { it.modifiedAt }
        SortOrder.EARLIEST -> list.sortedBy { it.modifiedAt }
        SortOrder.TITLE -> list.sortedBy { it.title.lowercase() }
        SortOrder.DOMAIN -> list.sortedBy { it.url.value.substringAfter("://").substringBefore('/') }
    }

    private fun isInSubtree(node: FolderId?, ancestor: FolderId): Boolean {
        var current = node
        while (current != null) {
            if (current == ancestor) return true
            current = folders[current]?.parentId
        }
        return false
    }

    override fun observeBookmarks(query: LibraryQuery): Flow<List<BookmarkSummary>> = revision.map {
        val wantTrash = query.filter == LibraryFilter.TRASH
        val matched = bookmarks.values.filter { bookmark ->
            (if (wantTrash) bookmark.deletedAt != null else bookmark.deletedAt == null) &&
                (query.search.isNullOrBlank() ||
                    bookmark.title.contains(query.search, ignoreCase = true) ||
                    bookmark.url.value.contains(query.search, ignoreCase = true))
        }
        sortedFor(query.sort, matched).map {
            BookmarkSummary(
                id = it.id,
                url = it.url,
                title = it.title,
                folderId = it.folderId,
                deletedAt = it.deletedAt,
                readState = it.readState,
                starred = it.starred,
                archived = it.archived,
                summary = it.summary,
                titleInitial = it.titleInitial,
            )
        }
    }

    override fun observeBookmark(id: BookmarkId): Flow<Bookmark?> = revision.map { bookmarks[id] }

    override fun observeFolders(): Flow<List<FolderNode>> = revision.map {
        val active = bookmarks.values.filter { it.deletedAt == null && it.folderId != null }
        val directCounts = active.groupingBy { it.folderId!! }.eachCount()
        folders.values.sortedBy { it.nameKey }.map { folder ->
            val subtreeCount = liveSubtree(folder.id).sumOf { directCounts[it.id] ?: 0 }
            FolderNode(folder, depthOf(folder), subtreeBookmarkCount = subtreeCount)
        }
    }

    override fun observeTagCounts(): Flow<List<TagCount>> = revision.map {
        tags.values.map { tag -> TagCount(tag, bookmarkTags.values.count { it.contains(tag.id) }) }
    }

    override fun observeDeletionGroups(): Flow<List<DeletionGroupSummary>> = revision.map {
        buildDeletionGroupSummaries()
    }

    override fun observeDeletionGroupMembers(groupId: DeletionGroupId): Flow<List<DeletionGroupMember>> =
        revision.map {
            bookmarks.values
                .filter { it.deletionGroupId == groupId.value && it.deletedAt != null }
                .sortedWith(compareBy({ it.title }, { it.id.value }))
                .map { DeletionGroupMember(it.id, it.title) }
        }

    private fun buildDeletionGroupSummaries(): List<DeletionGroupSummary> {
        val groupFolders = folders.values
            .filter { it.deletedAt != null && it.deletionGroupId != null }
            .groupBy { it.deletionGroupId!! }
        val bookmarkCounts = bookmarks.values
            .filter { it.deletedAt != null && it.deletionGroupId != null }
            .groupingBy { it.deletionGroupId!! }
            .eachCount()
        val groupIds = (groupFolders.keys + bookmarkCounts.keys).toSortedSet()
        return groupIds.map { gid ->
            val groupFolderList = groupFolders[gid].orEmpty()
            val memberIds = groupFolderList.map { it.id }.toSet()
            val root = groupFolderList.firstOrNull { it.parentId == null || it.parentId !in memberIds }
            DeletionGroupSummary(
                groupId = DeletionGroupId(gid),
                rootFolderName = root?.name,
                folderCount = groupFolderList.size,
                bookmarkCount = bookmarkCounts[gid] ?: 0,
            )
        }
    }

    override fun observeCounts(): Flow<LibraryCounts> = revision.map {
        LibraryCounts(
            bookmarkCount = bookmarks.values.count { it.deletedAt == null },
            folderCount = folders.size,
            tagCount = tags.size,
            trashedCount = bookmarks.values.count { it.deletedAt != null },
        )
    }

    override suspend fun findExistingBookmark(rawUrl: String): AppResult<Bookmark?> {
        val url = runCatching { NormalizedUrl.requireValid(rawUrl) }.getOrNull()
            ?: return AppResult.Success(null)
        return AppResult.Success(bookmarks.values.firstOrNull { it.url == url && it.deletedAt == null })
    }

    override suspend fun locateBookmark(rawUrl: String): AppResult<ExistingBookmarkLocation?> {
        val url = runCatching { NormalizedUrl.requireValid(rawUrl) }.getOrNull()
            ?: return AppResult.Success(null)
        val found = bookmarks.values.firstOrNull { it.url == url } ?: return AppResult.Success(null)
        return AppResult.Success(
            ExistingBookmarkLocation(
                bookmarkId = found.id,
                folderPath = folderPathOf(found.folderId),
                inTrash = found.deletedAt != null,
            ),
        )
    }

    override suspend fun saveBookmark(draft: BookmarkDraft, operationId: OperationId): AppResult<SaveBookmarkOutcome> {
        // Targeted single-shot failure that is NOT cached as a receipt, so a retry under the same
        // operationId re-executes (the real coordinator keeps no receipt for a rolled-back item).
        if (failForUrlOnce != null && failForUrlOnce == draft.rawUrl) {
            failForUrlOnce = null
            return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SAVE_BOOKMARK))
        }
        return idempotent(operationId) {
            consumeFailure()?.let { return@idempotent AppResult.Failure(it) }
            val url = runCatching { NormalizedUrl.requireValid(draft.rawUrl) }.getOrElse {
                return@idempotent AppResult.Failure(
                    AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SAVE_BOOKMARK),
                )
            }
            val existing = bookmarks.values.firstOrNull { it.url == url && it.deletedAt == null }
            if (existing != null) {
                AppResult.Success(SaveBookmarkOutcome.Existing(existing.id, folderPathOf(existing.folderId)))
            } else {
                // A trashed bookmark still occupies the (unique-indexed) URL: report it as existing
                // with its last folder rather than creating a duplicate (task 4.3).
                val trashed = bookmarks.values.firstOrNull { it.url == url && it.deletedAt != null }
                if (trashed != null) {
                    return@idempotent AppResult.Success(
                        SaveBookmarkOutcome.Existing(trashed.id, folderPathOf(trashed.folderId)),
                    )
                }
                val id = BookmarkId("bm-${++seq}")
                val bookmark = Bookmark(
                    id = id,
                    url = url,
                    title = draft.title,
                    folderId = draft.folderId,
                    rev = 1,
                    modifiedAt = ++seq,
                    writerId = writer,
                    deletedAt = null,
                    purgeAfter = null,
                )
                bookmarks[id] = bookmark
                if (draft.tagNames.isNotEmpty()) {
                    bookmarkTags[id] = draft.tagNames.map { ensureTag(it) }.toMutableSet()
                }
                touch()
                AppResult.Success(SaveBookmarkOutcome.Created(bookmark))
            }
        }
    }

    override suspend fun updateBookmark(
        id: BookmarkId,
        change: BookmarkMetadataChange,
        operationId: OperationId,
    ): AppResult<Bookmark> = idempotent(operationId) {
        consumeFailure()?.let { return@idempotent AppResult.Failure(it) }
        val current = bookmarks[id]
            ?: return@idempotent AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UPDATE_BOOKMARK))
        val updated = current.copy(title = change.title, rev = current.rev + 1, modifiedAt = ++seq)
        bookmarks[id] = updated
        touch()
        AppResult.Success(updated)
    }

    override suspend fun moveBookmark(
        id: BookmarkId,
        targetFolderId: FolderId?,
        operationId: OperationId,
    ): AppResult<Unit> = idempotent(operationId) {
        consumeFailure()?.let { return@idempotent AppResult.Failure(it) }
        val current = bookmarks[id]
            ?: return@idempotent AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.MOVE_BOOKMARK))
        bookmarks[id] = current.copy(folderId = targetFolderId, rev = current.rev + 1, modifiedAt = ++seq)
        touch()
        AppResult.Success(Unit)
    }

    override suspend fun replaceTags(
        id: BookmarkId,
        tagNames: List<String>,
        operationId: OperationId,
    ): AppResult<Unit> = idempotent(operationId) {
        consumeFailure()?.let { return@idempotent AppResult.Failure(it) }
        if (!bookmarks.containsKey(id)) {
            return@idempotent AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.REPLACE_TAGS))
        }
        bookmarkTags[id] = tagNames.map { ensureTag(it) }.toMutableSet()
        touch()
        AppResult.Success(Unit)
    }

    override suspend fun softDeleteBookmark(id: BookmarkId, operationId: OperationId): AppResult<Unit> =
        idempotent(operationId) {
            consumeFailure()?.let { return@idempotent AppResult.Failure(it) }
            val current = bookmarks[id]
                ?: return@idempotent AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SOFT_DELETE_BOOKMARK))
            val now = ++seq
            bookmarks[id] = current.copy(
                deletedAt = now,
                purgeAfter = now + Retention.SOFT_DELETE_RETENTION_MILLIS,
                rev = current.rev + 1,
                modifiedAt = now,
            )
            touch()
            AppResult.Success(Unit)
        }

    override suspend fun restoreBookmark(id: BookmarkId, operationId: OperationId): AppResult<Unit> =
        idempotent(operationId) {
            consumeFailure()?.let { return@idempotent AppResult.Failure(it) }
            val current = bookmarks[id]
                ?: return@idempotent AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.RESTORE_BOOKMARK))
            val parent = current.folderId
            val restoredFolder =
                if (parent != null && (folders[parent] == null || folders[parent]?.deletedAt != null)) null else parent
            bookmarks[id] = current.copy(
                folderId = restoredFolder,
                deletedAt = null,
                purgeAfter = null,
                rev = current.rev + 1,
                modifiedAt = ++seq,
            )
            touch()
            AppResult.Success(Unit)
        }

    override suspend fun purgeBookmark(id: BookmarkId, operationId: OperationId): AppResult<Unit> =
        idempotent(operationId) {
            consumeFailure()?.let { return@idempotent AppResult.Failure(it) }
            bookmarks.remove(id)
            bookmarkTags.remove(id)
            touch()
            AppResult.Success(Unit)
        }

    override suspend fun updateDetail(
        id: BookmarkId,
        edit: DetailEdit,
        operationId: OperationId,
    ): AppResult<Bookmark> = idempotent(operationId) {
        consumeFailure()?.let { return@idempotent AppResult.Failure(it) }
        val current = bookmarks[id]
            ?: return@idempotent AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UPDATE_BOOKMARK))
        val titleChanged = edit.title != current.title
        val folderChanged = edit.folderId != current.folderId
        val currentKeys = (bookmarkTags[id] ?: emptySet()).mapNotNull { tags[it]?.nameKey }.toSet()
        val desiredKeys = edit.tagNames.map { NameKey.of(it) }.filter { it.isNotEmpty() }.toSet()
        val tagsChanged = currentKeys != desiredKeys
        val versionBumped = titleChanged || folderChanged || tagsChanged
        val updated = current.copy(
            title = edit.title,
            note = edit.note,
            folderId = edit.folderId,
            rev = if (versionBumped) current.rev + 1 else current.rev,
            modifiedAt = if (versionBumped) ++seq else current.modifiedAt,
        )
        bookmarks[id] = updated
        if (tagsChanged) {
            bookmarkTags[id] = edit.tagNames.filter { it.isNotBlank() }.map { ensureTag(it) }.toMutableSet()
        }
        if (versionBumped) touch() else revision.value += 1
        AppResult.Success(updated)
    }

    override suspend fun setReadState(id: BookmarkId, read: Boolean): AppResult<Unit> =
        mutateBusinessState(id) { it.copy(readState = if (read) ReadState.READ else ReadState.UNREAD) }

    override suspend fun setStarred(id: BookmarkId, starred: Boolean): AppResult<Unit> =
        mutateBusinessState(id) { it.copy(starred = starred) }

    override suspend fun setArchived(id: BookmarkId, archived: Boolean): AppResult<Unit> =
        mutateBusinessState(id) { it.copy(archived = archived) }

    private fun mutateBusinessState(id: BookmarkId, transform: (Bookmark) -> Bookmark): AppResult<Unit> {
        val current = bookmarks[id]
            ?: return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UPDATE_BOOKMARK))
        bookmarks[id] = transform(current)
        revision.value += 1
        return AppResult.Success(Unit)
    }

    /**
     * Controllable batch result for tests (task 6.6): when [batchOutcome] is null every selected id is
     * reported APPLIED; a test can install a custom report to exercise partial SKIPPED/FAILED mapping.
     */
    var batchOutcome: ((BatchBookmarkCommand) -> AppResult<BatchOperationReport>)? = null

    override suspend fun executeBatch(command: BatchBookmarkCommand): AppResult<BatchOperationReport> {
        val custom = batchOutcome
        if (custom != null) return custom(command)
        val items = command.selectedIds.map { BatchItemResult(it.value, it, BatchItemStatus.APPLIED) }
        return AppResult.Success(BatchOperationReport(command.batchId, items))
    }

    override suspend fun createFolder(command: CreateFolderCommand, operationId: OperationId): AppResult<Folder> =
        idempotent(operationId) {
            consumeFailure()?.let { return@idempotent AppResult.Failure(it) }
            val nameKey = NameKey.of(command.name)
            val clash = folders.values.any { it.parentId == command.parentId && it.nameKey == nameKey }
            if (clash) {
                return@idempotent AppResult.Failure(
                    AppError(AppErrorCode.FOLDER_NAME_CONFLICT, OperationKind.CREATE_FOLDER),
                )
            }
            val id = FolderId("folder-${++seq}")
            val folder = Folder(
                id = id,
                parentId = command.parentId,
                name = command.name,
                nameKey = nameKey,
                rev = 1,
                modifiedAt = ++seq,
                writerId = writer,
                deletedAt = null,
                purgeAfter = null,
            )
            folders[id] = folder
            touch()
            AppResult.Success(folder)
        }

    override suspend fun renameFolder(command: RenameFolderCommand, operationId: OperationId): AppResult<Folder> =
        idempotent(operationId) {
            consumeFailure()?.let { return@idempotent AppResult.Failure(it) }
            val current = folders[command.folderId]
                ?: return@idempotent AppResult.Failure(AppError(AppErrorCode.FOLDER_NAME_CONFLICT, OperationKind.RENAME_FOLDER))
            val nameKey = nameKeyOf(command.newName)
            val clash = folders.values.any {
                it.id != current.id && it.parentId == current.parentId && it.nameKey == nameKey
            }
            if (clash) {
                return@idempotent AppResult.Failure(AppError(AppErrorCode.FOLDER_NAME_CONFLICT, OperationKind.RENAME_FOLDER))
            }
            val updated = current.copy(name = command.newName, nameKey = nameKey, rev = current.rev + 1, modifiedAt = ++seq)
            folders[current.id] = updated
            touch()
            AppResult.Success(updated)
        }

    override suspend fun moveFolder(command: MoveFolderCommand, operationId: OperationId): AppResult<Folder> =
        idempotent(operationId) {
            consumeFailure()?.let { return@idempotent AppResult.Failure(it) }
            val current = folders[command.folderId]
                ?: return@idempotent AppResult.Failure(AppError(AppErrorCode.FOLDER_CYCLE, OperationKind.MOVE_FOLDER))
            if (command.newParentId != null && isInSubtree(command.newParentId, command.folderId)) {
                return@idempotent AppResult.Failure(AppError(AppErrorCode.FOLDER_CYCLE, OperationKind.MOVE_FOLDER))
            }
            val updated = current.copy(parentId = command.newParentId, rev = current.rev + 1, modifiedAt = ++seq)
            folders[current.id] = updated
            touch()
            AppResult.Success(updated)
        }

    override suspend fun softDeleteFolder(id: FolderId, operationId: OperationId): AppResult<Unit> =
        idempotent(operationId) {
            consumeFailure()?.let { return@idempotent AppResult.Failure(it) }
            if (deleteFolderTreeInternal(id) == null) {
                return@idempotent AppResult.Failure(
                    AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SOFT_DELETE_FOLDER),
                )
            }
            AppResult.Success(Unit)
        }

    override suspend fun restoreFolder(id: FolderId, operationId: OperationId): AppResult<Unit> =
        idempotent(operationId) {
            consumeFailure()?.let { return@idempotent AppResult.Failure(it) }
            val current = folders[id]
                ?: return@idempotent AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.RESTORE_FOLDER))
            if (current.deletedAt == null) {
                return@idempotent AppResult.Success(Unit) // already live
            }
            val groupId = current.deletionGroupId
            val outcome = if (groupId != null) {
                restoreGroupInternal(groupId, emptySet(), emptySet())
            } else {
                restoreSingleFolderInternal(current)
            }
            if (outcome.conflicts.isNotEmpty()) {
                return@idempotent AppResult.Failure(AppError(AppErrorCode.FOLDER_NAME_CONFLICT, OperationKind.RESTORE_FOLDER))
            }
            AppResult.Success(Unit)
        }

    // ---- OrganizerRepository write surface (task 6.7 / L18 / L19) --------------------------------

    override suspend fun deleteFolderTree(id: FolderId, operationId: OperationId): AppResult<DeletePreview> =
        deleteFolderTreeInternal(id)?.let { AppResult.Success(it) }
            ?: AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SOFT_DELETE_FOLDER))

    override suspend fun restoreDeletionGroup(command: RestoreCommand): AppResult<RestoreOutcome> =
        AppResult.Success(
            restoreGroupInternal(
                groupId = command.deletionGroupId.value,
                bookmarkIds = command.bookmarkIds,
                folderIds = command.folderIds,
            ),
        )

    override suspend fun purgeDeletionGroup(groupId: DeletionGroupId, operationId: OperationId): AppResult<Int> =
        AppResult.Success(purgeGroupInternal(groupId.value))

    override suspend fun emptyTrash(operationId: OperationId): AppResult<Int> =
        AppResult.Success(emptyTrashInternal())

    override suspend fun createTag(name: String, operationId: OperationId): AppResult<Tag> =
        if (name.isBlank()) {
            AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.CREATE_TAG))
        } else {
            AppResult.Success(ensureTagEntity(name))
        }

    override suspend fun renameTag(tagId: TagId, newName: String, operationId: OperationId): AppResult<Tag> =
        renameTagEntity(tagId, newName)?.let { AppResult.Success(it) }
            ?: AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.REPLACE_TAGS))

    override suspend fun mergeTag(source: TagId, target: TagId, operationId: OperationId): AppResult<TagMergeOutcome> {
        val tags = snapshotTags()
        if (tags.none { it.id == source } || tags.none { it.id == target }) {
            return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.REPLACE_TAGS))
        }
        val affected = mergeTagEntities(source, target)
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
        if (deleteTagEntity(tagId)) {
            AppResult.Success(Unit)
        } else {
            AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.REPLACE_TAGS))
        }

    // ---- Deletion-group helpers (D11) — one implementation reused by the collection fake ----------

    /** Live subtree (root + live descendants) rooted at [rootId], breadth-first, cycle-guarded. */
    private fun liveSubtree(rootId: FolderId): List<Folder> {
        val result = ArrayList<Folder>()
        val visited = HashSet<FolderId>()
        val queue = ArrayDeque<FolderId>()
        queue.add(rootId)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            val folder = folders[current] ?: continue
            if (folder.deletedAt != null) continue
            result += folder
            folders.values.filter { it.parentId == current && it.deletedAt == null }.forEach { queue.add(it.id) }
        }
        return result
    }

    /** Soft-deletes the whole subtree + members as one delete group; returns the preview or null when the root is gone. */
    fun deleteFolderTreeInternal(id: FolderId): DeletePreview? {
        folders[id]?.takeIf { it.deletedAt == null } ?: return null
        val subtree = liveSubtree(id)
        val subtreeIds = subtree.map { it.id }.toSet()
        val members = bookmarks.values.filter { it.folderId in subtreeIds && it.deletedAt == null }
        val groupId = DeletionGroupId("group-${++seq}")
        val now = ++seq
        val purgeAfter = now + Retention.SOFT_DELETE_RETENTION_MILLIS
        subtree.forEach { folder ->
            folders[folder.id] = folder.copy(
                deletedAt = now,
                purgeAfter = purgeAfter,
                deletionGroupId = groupId.value,
                deletedDirectly = folder.id == id,
                // D11: a trashed folder frees its same-parent name slot so a fresh folder may reuse the name.
                nameKey = "\u0000trash:${folder.id.value}",
                rev = folder.rev + 1,
                modifiedAt = now,
            )
        }
        members.forEach { member ->
            bookmarks[member.id] = member.copy(
                deletedAt = now,
                purgeAfter = purgeAfter,
                deletionGroupId = groupId.value,
                deletedDirectly = false,
                rev = member.rev + 1,
                modifiedAt = now,
            )
        }
        touch()
        return DeletePreview(groupId, setOf(id), subtreeIds, members.map { it.id }.toSet(), members.size)
    }

    /** Restores a group whole or narrowed to selected members; conflicts abort with zero change. */
    fun restoreGroupInternal(
        groupId: String,
        bookmarkIds: Set<BookmarkId>,
        folderIds: Set<FolderId>,
    ): RestoreOutcome {
        val groupFolders = folders.values.filter { it.deletionGroupId == groupId && it.deletedAt != null }
        val groupBookmarks = bookmarks.values.filter { it.deletionGroupId == groupId && it.deletedAt != null }
        val bookmarksToRestore = if (bookmarkIds.isEmpty()) groupBookmarks else groupBookmarks.filter { it.id in bookmarkIds }
        val foldersToRestore: Map<FolderId, Folder> = when {
            folderIds.isNotEmpty() -> groupFolders.filter { it.id in folderIds }.associateBy { it.id }
            bookmarkIds.isEmpty() -> groupFolders.associateBy { it.id }
            else -> {
                val needed = LinkedHashSet<FolderId>()
                for (bookmark in bookmarksToRestore) {
                    var current = bookmark.folderId
                    val visited = HashSet<FolderId>()
                    while (current != null && visited.add(current)) {
                        val folder = folders[current] ?: break
                        if (folder.deletedAt == null) break
                        if (folder.deletionGroupId != groupId) break
                        needed += folder.id
                        current = folder.parentId
                    }
                }
                groupFolders.filter { it.id in needed }.associateBy { it.id }
            }
        }
        if (foldersToRestore.isEmpty() && bookmarksToRestore.isEmpty()) {
            return RestoreOutcome(emptySet(), emptySet(), emptyList())
        }
        val liveIds = folders.values.filter { it.deletedAt == null }.map { it.id }.toSet()
        val liveOrRestoring = liveIds + foldersToRestore.keys
        val conflicts = ArrayList<RestoreConflict>()
        val plannedParent = HashMap<FolderId, FolderId?>()
        for (folder in foldersToRestore.values) {
            val parent = if (folder.parentId == null || folder.parentId in liveOrRestoring) folder.parentId else null
            plannedParent[folder.id] = parent
            val nameKey = NameKey.of(folder.name)
            val clash = folders.values.any {
                it.id != folder.id && it.deletedAt == null && it.parentId == parent && it.nameKey == nameKey
            }
            if (clash) conflicts += RestoreConflict(RestoreConflictKind.FOLDER_NAME_CONFLICT, folder.id.value, folder.name)
        }
        if (conflicts.isNotEmpty()) return RestoreOutcome(emptySet(), emptySet(), conflicts)
        val now = ++seq
        for (folder in foldersToRestore.values) {
            folders[folder.id] = folder.copy(
                parentId = plannedParent.getValue(folder.id),
                nameKey = NameKey.of(folder.name),
                deletedAt = null,
                purgeAfter = null,
                deletionGroupId = null,
                deletedDirectly = false,
                rev = folder.rev + 1,
                modifiedAt = now,
            )
        }
        val liveAfter = liveIds + foldersToRestore.keys
        val restored = LinkedHashSet<BookmarkId>()
        for (bookmark in bookmarksToRestore) {
            val effectiveFolder = if (bookmark.folderId != null && bookmark.folderId in liveAfter) bookmark.folderId else null
            bookmarks[bookmark.id] = bookmark.copy(
                folderId = effectiveFolder,
                deletedAt = null,
                purgeAfter = null,
                deletionGroupId = null,
                deletedDirectly = false,
                rev = bookmark.rev + 1,
                modifiedAt = now,
            )
            restored += bookmark.id
        }
        touch()
        return RestoreOutcome(restored, foldersToRestore.keys, emptyList())
    }

    /** Legacy single-folder restore (no group): keep parent when usable, else root; report a live-sibling clash. */
    private fun restoreSingleFolderInternal(current: Folder): RestoreOutcome {
        val liveIds = folders.values.filter { it.deletedAt == null }.map { it.id }.toSet()
        val parent = if (current.parentId == null || current.parentId in liveIds) current.parentId else null
        val nameKey = NameKey.of(current.name)
        val clash = folders.values.any {
            it.id != current.id && it.deletedAt == null && it.parentId == parent && it.nameKey == nameKey
        }
        if (clash) {
            return RestoreOutcome(
                emptySet(),
                emptySet(),
                listOf(RestoreConflict(RestoreConflictKind.FOLDER_NAME_CONFLICT, current.id.value, current.name)),
            )
        }
        folders[current.id] = current.copy(
            parentId = parent,
            nameKey = nameKey,
            deletedAt = null,
            purgeAfter = null,
            deletionGroupId = null,
            deletedDirectly = false,
            rev = current.rev + 1,
            modifiedAt = ++seq,
        )
        touch()
        return RestoreOutcome(emptySet(), setOf(current.id), emptyList())
    }

    /** Permanently deletes a whole delete group from the fake store; returns rows removed. */
    fun purgeGroupInternal(groupId: String): Int {
        val members = bookmarks.values.filter { it.deletionGroupId == groupId }
        val groupFolders = folders.values.filter { it.deletionGroupId == groupId }
        members.forEach { bookmarks.remove(it.id); bookmarkTags.remove(it.id) }
        groupFolders.forEach { folders.remove(it.id) }
        if (members.isNotEmpty() || groupFolders.isNotEmpty()) touch()
        return members.size + groupFolders.size
    }

    /** Permanently deletes every trashed row from the fake store; returns rows removed. */
    fun emptyTrashInternal(): Int {
        val members = bookmarks.values.filter { it.deletedAt != null }
        val trashedFolders = folders.values.filter { it.deletedAt != null }
        members.forEach { bookmarks.remove(it.id); bookmarkTags.remove(it.id) }
        trashedFolders.forEach { folders.remove(it.id) }
        if (members.isNotEmpty() || trashedFolders.isNotEmpty()) touch()
        return members.size + trashedFolders.size
    }

    /** Test helper: current committed bookmark count (including soft-deleted). */
    fun committedBookmarkCount(): Int = bookmarks.size

    /** Test helper: direct snapshot of a bookmark, bypassing Flow. */
    fun peekBookmark(id: BookmarkId): Bookmark? = bookmarks[id]

    /** Test helper: all committed bookmarks (any state), for query fakes/tests. */
    fun snapshotBookmarks(): List<Bookmark> = bookmarks.values.toList()

    /** Test helper: live tag ids attached to a bookmark. */
    fun snapshotTagIds(bookmarkId: BookmarkId): Set<TagId> = bookmarkTags[bookmarkId]?.toSet() ?: emptySet()

    /** Test helper: creates/reuses a tag and attaches it to a bookmark without touching its fields. */
    fun seedTagAssociation(bookmarkId: BookmarkId, tagName: String) {
        val tagId = ensureTag(tagName)
        bookmarkTags.getOrPut(bookmarkId) { mutableSetOf() }.add(tagId)
    }

    /**
     * Test helper: inserts a bookmark directly (bypassing the save path) so collections tests can
     * seed business state (readState/starred/archived) that the foundation save API does not expose.
     * Seeding is not a committed user write, so it does not increment [outboxWrites].
     */
    fun seedBookmark(bookmark: Bookmark) {
        bookmarks[bookmark.id] = bookmark
        revision.value += 1
    }

    /**
     * Test helper: applies a guarded title write used by capture. Returns the updated bookmark only
     * when [expectedVersion] still equals the current version; otherwise returns null and writes
     * nothing (models the D06 "late result never overwrites a newer edit" guard at the fake layer).
     */
    fun applyGuardedTitle(id: BookmarkId, title: String, expectedVersion: VersionStamp): Bookmark? {
        val current = bookmarks[id] ?: return null
        if (current.version != expectedVersion) return null
        val updated = current.copy(title = title, rev = current.rev + 1, modifiedAt = ++seq)
        bookmarks[id] = updated
        touch()
        return updated
    }

    /**
     * Test helper: mutates a bookmark through a transform, bumping rev/modifiedAt as a real write.
     * Returns the updated bookmark, or null if it is absent. Used by the collection batch fake.
     */
    fun mutateBookmark(id: BookmarkId, transform: (Bookmark) -> Bookmark): Bookmark? {
        val current = bookmarks[id] ?: return null
        val updated = transform(current).copy(rev = current.rev + 1, modifiedAt = ++seq)
        bookmarks[id] = updated
        touch()
        return updated
    }

    /** Test helper: all folders (any state). */
    fun snapshotFolders(): List<Folder> = folders.values.toList()

    /** Test helper: mutates a folder through a transform, bumping rev/modifiedAt. */
    fun mutateFolder(id: FolderId, transform: (Folder) -> Folder): Folder? {
        val current = folders[id] ?: return null
        val updated = transform(current).copy(rev = current.rev + 1, modifiedAt = ++seq)
        folders[id] = updated
        touch()
        return updated
    }

    /** Test helper: all tags. */
    fun snapshotTags(): List<Tag> = tags.values.toList()

    /** Test helper: find a tag id by nameKey. */
    fun tagIdForName(name: String): TagId? = tags.values.firstOrNull { it.nameKey == NameKey.of(name) }?.id

    /** Test helper: find-or-create a tag by name (trimmed) and return the full [Tag] object. */
    fun ensureTagEntity(name: String): Tag {
        val id = ensureTag(name.trim())
        return tags.getValue(id)
    }

    /** Test helper: rename a tag in place. */
    fun renameTagEntity(id: TagId, newName: String): Tag? {
        val current = tags[id] ?: return null
        val updated = current.copy(name = newName, nameKey = NameKey.of(newName), rev = current.rev + 1, modifiedAt = ++seq)
        tags[id] = updated
        touch()
        return updated
    }

    /** Test helper: merge [source] into [target], returning the number of affected bookmarks. */
    fun mergeTagEntities(source: TagId, target: TagId): Int {
        var affected = 0
        bookmarkTags.forEach { (_, set) ->
            if (set.remove(source)) {
                set.add(target)
                affected += 1
            }
        }
        tags.remove(source)
        touch()
        return affected
    }

    /** Test helper: delete a tag and its associations only (bookmarks untouched). */
    fun deleteTagEntity(id: TagId): Boolean {
        val removed = tags.remove(id) != null
        bookmarkTags.values.forEach { it.remove(id) }
        if (removed) touch()
        return removed
    }
}
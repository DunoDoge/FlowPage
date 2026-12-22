package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.model.BatchId
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.DeletionGroupId
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.Tag
import com.dunodoge.flowpage.core.model.TagId
import kotlinx.coroutines.flow.Flow

/**
 * Library management contracts — frozen by collection task 3.4 (design 3.4 / D07–D11).
 *
 * `CollectionRepository` is the business extension of the foundation [LibraryRepository]; it is NOT a
 * second storage. Every write it adds delegates to the SAME write coordinator that backs the base
 * repository (single transaction/outbox/idempotency path). Reads are built on the extended
 * [LibraryQuery] (smart view + folder + tag + keyword + sort + generation).
 *
 * NOTE ON PAGING: the foundation froze `core/contracts` as pure Kotlin with no Paging dependency.
 * `observeLibrary` therefore returns `Flow<List<BookmarkSummary>>`; the keyset PagingSource is layered
 * above in the feature module (task 5.4). This deliberately deviates from the design sketch's
 * `PagingData` return type to preserve the frozen contracts-purity boundary.
 */

/**
 * Keyset page cursor (design 4.2 / D08). Encodes the complete sort tie-break (sort field value +
 * bookmarkId) plus the generation it was produced for, so a page from an old generation/filter can
 * never be appended to a new one.
 */
data class SortCursor(
    val sort: SortOrder,
    val primaryKey: String,
    val bookmarkId: BookmarkId,
    val queryGeneration: Long,
    val descending: Boolean,
)

/** Closed set of batch management actions (design D10). */
enum class BatchAction {
    MOVE,
    MARK_READ,
    MARK_UNREAD,
    STAR,
    UNSTAR,
    ARCHIVE,
    UNARCHIVE,
    DELETE,
}

/**
 * Batch management command. Selection is stored as IDs only (never full objects), so a stale object
 * can never be written; the latest facts are re-read per item at execution time (D08).
 */
data class BatchBookmarkCommand(
    val batchId: BatchId,
    val selectedIds: Set<BookmarkId>,
    val action: BatchAction,
    val targetFolderId: FolderId? = null,
)

/** Per-item batch status. Closed enum covering both save and management partial-success semantics. */
enum class BatchItemStatus {
    /** A new row was created (intake save). */
    NEW,

    /** An equivalent row already existed (intake save). */
    EXISTING,

    /** The item was invalid and never written. */
    INVALID,

    /** The item failed locally; not reported as success. */
    FAILED,

    /** The target vanished / no longer matches; skipped without error. */
    SKIPPED,

    /** A management action was applied successfully. */
    APPLIED,
}

/** One per-item result inside a [BatchOperationReport]. `itemKey` keeps order/identity for invalid items. */
data class BatchItemResult(
    val itemKey: String,
    val bookmarkId: BookmarkId?,
    val status: BatchItemStatus,
    val error: com.dunodoge.flowpage.core.model.AppErrorCode? = null,
)

/**
 * Batch report (design D10). `items.size` always equals the number of input items (conservation);
 * the NEW/EXISTING/INVALID/FAILED/SKIPPED/APPLIED counts are derived from the per-item results so a
 * caller can never observe "all success" while some items failed.
 */
data class BatchOperationReport(
    val batchId: BatchId,
    val items: List<BatchItemResult>,
) {
    fun count(status: BatchItemStatus): Int = items.count { it.status == status }

    val created: Int get() = count(BatchItemStatus.NEW)
    val existing: Int get() = count(BatchItemStatus.EXISTING)
    val invalid: Int get() = count(BatchItemStatus.INVALID)
    val failed: Int get() = count(BatchItemStatus.FAILED)
    val skipped: Int get() = count(BatchItemStatus.SKIPPED)
    val applied: Int get() = count(BatchItemStatus.APPLIED)

    /** True when every input item produced exactly one result (no item silently dropped or duplicated). */
    fun conserves(inputCount: Int): Boolean = items.size == inputCount

    /** IDs whose management action applied — these stay in the selection set. */
    val appliedIds: Set<BookmarkId>
        get() = items.filter { it.status == BatchItemStatus.APPLIED }.mapNotNull { it.bookmarkId }.toSet()

    /**
     * IDs that vanished (or were trashed) and were skipped. The batch UI removes these from the
     * selection so a later action can never target a gone object (design D10 selection convergence).
     */
    val vanishedIds: Set<BookmarkId>
        get() = items.filter { it.status == BatchItemStatus.SKIPPED }.mapNotNull { it.bookmarkId }.toSet()

    /** IDs whose item failed — neither applied nor silently considered done. */
    val failedIds: Set<BookmarkId>
        get() = items.filter { it.status == BatchItemStatus.FAILED }.mapNotNull { it.bookmarkId }.toSet()

    /** Selection after convergence: every vanished id is removed; applied/failed ids are retained. */
    fun convergeSelection(selected: Set<BookmarkId>): Set<BookmarkId> = selected - vanishedIds
}

/** Preview of a folder-tree deletion (design D11): what a group delete would recycle. */
data class DeletePreview(
    val deletionGroupId: DeletionGroupId,
    val rootFolderIds: Set<FolderId>,
    val subtreeFolderIds: Set<FolderId>,
    val memberBookmarkIds: Set<BookmarkId>,
    val affectedCount: Int,
)

/** Request to restore a deletion group, optionally narrowed to specific members (single-item restore). */
data class RestoreCommand(
    val deletionGroupId: DeletionGroupId,
    val bookmarkIds: Set<BookmarkId> = emptySet(),
    val folderIds: Set<FolderId> = emptySet(),
)

/** A restore name conflict that must be resolved explicitly (never silently moved to root, D11). */
data class RestoreConflict(
    val kind: RestoreConflictKind,
    val entityId: String,
    val name: String,
)

enum class RestoreConflictKind {
    FOLDER_NAME_CONFLICT,
}

/** Outcome of [CollectionRepository.restoreDeletionGroup]. Conflicts are reported, not applied. */
data class RestoreOutcome(
    val restoredBookmarkIds: Set<BookmarkId>,
    val restoredFolderIds: Set<FolderId>,
    val conflicts: List<RestoreConflict>,
)

/**
 * Outcome of [CollectionRepository.mergeTag]. `filterMigration` tells callers how to move the current
 * tag filter: when the active filter equals the source tag it must migrate to the target; otherwise
 * `null` (unrelated filter unchanged). Bookmarks are never deleted by the merge.
 */
data class TagMergeOutcome(
    val sourceTagId: TagId,
    val targetTagId: TagId,
    val mergedBookmarkCount: Int,
    val filterMigration: TagFilterMigration?,
)

/** A tag-filter migration directive emitted by a merge/rename of the currently-filtering tag (D11). */
data class TagFilterMigration(
    val from: TagId,
    val to: TagId,
)

/**
 * Pure reducer that migrates an active [LibraryQuery] when a tag it filters on is renamed/merged
 * (design D11 / L20). If the query's tag is the source it moves to the target and bumps the
 * generation; unrelated filters are returned unchanged.
 */
object LibraryQueryReducer {

    fun onTagMerged(query: LibraryQuery, sourceTagId: TagId, targetTagId: TagId): LibraryQuery =
        if (query.tagId == sourceTagId) {
            query.copy(tagId = targetTagId, queryGeneration = query.queryGeneration + 1)
        } else {
            query
        }

    // ---- Condition editing (task 5.1 / L05 / L06) ----------------------------------------------
    // Every mutator is a pure transition that bumps [LibraryQuery.queryGeneration] only when the
    // condition actually changes, so stale results are invalidated without needless reloads.

    /**
     * Selects a smart view. The closed [LibraryFilter] enum makes the smart views mutually exclusive
     * by construction: whatever unread/starred/archived/trash dimension was active is replaced here,
     * never co-active (L05 "互斥状态清除"). Folder/tag/keyword conditions are preserved so the view
     * still composes with the current conditions (L06).
     */
    fun withSmartView(query: LibraryQuery, view: LibraryFilter): LibraryQuery =
        if (query.filter == view) {
            query
        } else {
            query.copy(filter = view, queryGeneration = query.queryGeneration + 1)
        }

    fun withFolder(query: LibraryQuery, folderId: FolderId?): LibraryQuery =
        if (query.folderId == folderId) {
            query
        } else {
            query.copy(folderId = folderId, queryGeneration = query.queryGeneration + 1)
        }

    fun withTag(query: LibraryQuery, tagId: TagId?): LibraryQuery =
        if (query.tagId == tagId) {
            query
        } else {
            query.copy(tagId = tagId, queryGeneration = query.queryGeneration + 1)
        }

    /** Blank/whitespace keyword means "no keyword" and restores the un-searched list. */
    fun withSearch(query: LibraryQuery, search: String?): LibraryQuery {
        val normalized = search?.takeIf { it.isNotBlank() }
        return if (query.search == normalized) {
            query
        } else {
            query.copy(search = normalized, queryGeneration = query.queryGeneration + 1)
        }
    }

    /**
     * Changes the sort order (task 5.2). Sort is not a filter, but switching it must rebuild the result
     * set / Paging generation so stale pages produced under the old order are discarded (design D07).
     */
    fun withSort(query: LibraryQuery, order: SortOrder): LibraryQuery =
        if (query.sort == order) query else query.copy(sort = order, queryGeneration = query.queryGeneration + 1)

    // --- Per-condition clearing (explicit chip dismissals) --------------------------------------
    fun clearFolder(query: LibraryQuery): LibraryQuery = withFolder(query, null)

    fun clearTag(query: LibraryQuery): LibraryQuery = withTag(query, null)

    fun clearSearch(query: LibraryQuery): LibraryQuery = withSearch(query, null)

    /**
     * Clears every condition at once, returning to the unfiltered "all" view. Sort preference is kept
     * (it is not a filter), and the generation is bumped once so any in-flight result is discarded.
     */
    fun clearAll(query: LibraryQuery): LibraryQuery {
        val cleared = query.copy(
            filter = LibraryFilter.ALL,
            folderId = null,
            tagId = null,
            search = null,
        )
        return if (cleared == query) query else cleared.copy(queryGeneration = query.queryGeneration + 1)
    }
}

/**
 * Business extension of the local library (design 3.4). All writes delegate to the same write
 * coordinator as the foundation repository.
 */
interface CollectionRepository : LibraryRepository {

    /** Emits the current list for [query]; the PagingSource is layered above (see file comment). */
    fun observeLibrary(query: LibraryQuery): Flow<List<BookmarkSummary>>

    /** Emits aggregate counts scoped to [query] (the bookmark/trash counts reflect the query result). */
    fun observeCounts(query: LibraryQuery): Flow<LibraryCounts>

    /**
     * Applies a batch management action with partial-success semantics: each item commits/rolls back in
     * its own transaction and the returned report conserves the input (APPLIED + FAILED + SKIPPED).
     * See [BatchOperationReport].
     */
    suspend fun executeBatch(command: BatchBookmarkCommand): AppResult<BatchOperationReport>

    /** Previews the recycle scope of a folder-tree deletion (D11). */
    suspend fun deleteFolderTree(id: FolderId, operationId: OperationId): AppResult<DeletePreview>

    /** Restores a deletion group (whole tree or selected members); reports conflicts without applying. */
    suspend fun restoreDeletionGroup(command: RestoreCommand): AppResult<RestoreOutcome>

    /**
     * Permanently deletes an entire deletion group (design D11 / L25): writes a tombstone per entity,
     * deletes local rows and records a PurgeJournal row for crash-safe file/index compensation. Returns
     * the number of rows purged. Idempotent by [operationId]; a replayed call returns no new deletion.
     */
    suspend fun purgeDeletionGroup(groupId: DeletionGroupId, operationId: OperationId): AppResult<Int>

    /**
     * Empties the recycle bin: permanently deletes every trashed bookmark/folder with tombstone +
     * PurgeJournal semantics (design D11 / L25). Returns the number of rows purged.
     */
    suspend fun emptyTrash(operationId: OperationId): AppResult<Int>

    /**
     * Creates a tag, or returns the existing tag whose `nameKey` matches (equal names reuse a tag).
     * Idempotent by [operationId]. A blank name fails with `LOCAL_WRITE_FAILED` and writes nothing.
     */
    suspend fun createTag(name: String, operationId: OperationId): AppResult<Tag>

    /** Renames a tag; delegates to the write coordinator; returns the updated tag. */
    suspend fun renameTag(tagId: TagId, newName: String, operationId: OperationId): AppResult<Tag>

    /** Merges [source] into [target]; returns the migration directive for the current filter (D11). */
    suspend fun mergeTag(source: TagId, target: TagId, operationId: OperationId): AppResult<TagMergeOutcome>

    /** Deletes a tag and its associations only (never deletes bookmarks). */
    suspend fun deleteTag(tagId: TagId, operationId: OperationId): AppResult<Unit>
}
/**
 * Full-field detail edit (task 6.5 / L21). Title, note, folder and tag set are submitted together so the
 * detail, list, filters and counts commit in ONE consistent step. [note] is LOCAL-ONLY (B-04); a pure
 * note change never bumps the version or enqueues sync.
 */
data class DetailEdit(
    val title: String,
    val note: String?,
    val folderId: FolderId?,
    val tagNames: List<String>,
)

/**
 * Additive detail-write surface (task 6.5 / L21 / L22 / L23 / L26). Kept separate from
 * [LibraryRepository] so existing fakes/implementers are unaffected; the production repository and the
 * production-semantics fake both implement it. All writes delegate to the same write coordinator.
 */
interface DetailWriteRepository : LibraryRepository {

    /** One consistent commit of title + note + folder + tags; failure leaves the stored object unchanged. */
    suspend fun updateDetail(id: BookmarkId, edit: DetailEdit, operationId: OperationId): AppResult<Bookmark>

    /** Explicit read/unread (L22). LOCAL-ONLY: does not bump rev/modifiedAt or enqueue sync. */
    suspend fun setReadState(id: BookmarkId, read: Boolean): AppResult<Unit>

    /** Explicit star/unstar (L23). LOCAL-ONLY: does not bump rev/modifiedAt or enqueue sync. */
    suspend fun setStarred(id: BookmarkId, starred: Boolean): AppResult<Unit>

    /** Explicit archive/unarchive (L23). LOCAL-ONLY: does not bump rev/modifiedAt or enqueue sync. */
    suspend fun setArchived(id: BookmarkId, archived: Boolean): AppResult<Unit>
}

/**
 * Narrow additive read surface for a bookmark's current tag names (task 6.8 B1 / L19 / L21). The detail
 * screen prefills its tag editor from this so saving a title/note change alone never wipes the existing
 * tag set. Declared separately from the write contracts so unrelated fakes need not implement it; the
 * Room-backed repository implements it. Read-only; no schema change.
 */
interface BookmarkTagReader {
    suspend fun tagNamesOf(bookmarkId: BookmarkId): List<String>
}
/**
 * Narrow batch-write surface (task 6.6 / L14 / L15). Exposes ONLY the batch command so the collection
 * ViewModel depends on the minimum it needs and can hide the batch entry when it is absent (L31).
 * The production repository and the production-semantics fake both implement it; the single
 * [BatchWriteCoordinator] still owns the per-item transaction/report semantics.
 */
interface BatchWriteRepository {
    suspend fun executeBatch(command: BatchBookmarkCommand): AppResult<BatchOperationReport>
}
/**
 * Narrow organizer surface (task 6.7 / L16-L19). Bundles the recycle-bin read ([observeDeletionGroups]),
 * folder-tree deletes/restores/purges and tag commands consumed by the Organizer screens (phase 2). Extends
 * [LibraryRepository] so `observeFolders`/`observeTagCounts` are shared; the production Room repository and
 * the production-semantics fake implement it. Kept separate from the collection/batch/detail extras so a
 * consumer depends only on what it needs.
 */
interface OrganizerRepository : LibraryRepository {

    /** Trashed deletion groups with their folder/bookmark counts and top-most folder name (D11). */
    fun observeDeletionGroups(): Flow<List<DeletionGroupSummary>>

    /** Trashed member bookmarks of one delete group, for single-item restore (task 6.7 / L18). */
    fun observeDeletionGroupMembers(groupId: DeletionGroupId): Flow<List<DeletionGroupMember>>

    /** Preview + soft-delete an entire folder subtree into one delete group (D11). */
    suspend fun deleteFolderTree(id: FolderId, operationId: OperationId): AppResult<DeletePreview>

    /** Restores a delete group (whole tree or a narrowed member set); conflicts apply nothing. */
    suspend fun restoreDeletionGroup(command: RestoreCommand): AppResult<RestoreOutcome>

    /** Permanently purges one delete group (tombstone + journal); returns rows purged. */
    suspend fun purgeDeletionGroup(groupId: DeletionGroupId, operationId: OperationId): AppResult<Int>

    /** Permanently purges every trashed row; returns rows purged. */
    suspend fun emptyTrash(operationId: OperationId): AppResult<Int>

    suspend fun createTag(name: String, operationId: OperationId): AppResult<Tag>

    suspend fun renameTag(tagId: TagId, newName: String, operationId: OperationId): AppResult<Tag>

    suspend fun mergeTag(source: TagId, target: TagId, operationId: OperationId): AppResult<TagMergeOutcome>

    suspend fun deleteTag(tagId: TagId, operationId: OperationId): AppResult<Unit>
}
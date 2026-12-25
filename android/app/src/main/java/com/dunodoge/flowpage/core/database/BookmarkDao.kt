package com.dunodoge.flowpage.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery

import kotlinx.coroutines.flow.Flow

/** Projection row for [BookmarkDao.observeTrashedGroupBookmarkCounts] (task 6.7 / L18). */
data class DeletionGroupBookmarkCount(
    val groupId: String,
    val bookmarkCount: Int,
)

/** Projection row for [BookmarkDao.observeDeletionGroupMembers] (task 6.7 / L18 single-item restore). */
data class DeletionGroupMemberRow(
    val bookmarkId: String,
    val title: String,
)

/**
 * Internal data-access surface for bookmarks. Not exposed to pages: UI depends on
 * `core/contracts`; only the write/read coordination layer (7.x) consumes these DAOs.
 *
 * This is an abstract class (not an interface) so [update] can restrict the columns it writes to the
 * foundation/authorized set only. The collection business columns added in schema v2 (summary/note/
 * readState/starred/archived/title keys/deletion group) are LOCAL-ONLY (B-04); a full-row `@Update`
 * would let a foundation edit or a remote apply wipe that local state. Callers keep passing a full
 * [BookmarkEntity] (usually `current.copy(...)`); only the foundation columns are persisted here, so a
 * remote apply never clobbers local-only business state.
 *
 * Derived ordering keys ([BookmarkEntity.titleInitial]/[titleSortKey]/[domainSortKey]) are written by
 * dedicated partial updates, NEVER by [update] (docs/collection-schema.md §3.1): [updateSortKeys] for the
 * idempotent backfill and a title edit, and [updateCaptureColumns] for capture enrichment (task 5.2).
 */
@Dao
internal abstract class BookmarkDao {

    @Query("SELECT * FROM bookmarks WHERE deletedAt IS NULL ORDER BY modifiedAt DESC, id ASC")
    abstract fun observeActive(): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE deletedAt IS NOT NULL ORDER BY modifiedAt DESC, id ASC")
    abstract fun observeTrashed(): Flow<List<BookmarkEntity>>

    /**
     * Every bookmark row, active and trashed, for the collection query engine (task 5.1). The engine
     * applies the smart-view / folder / tag / keyword conditions in one place so the range rules are
     * unit-tested once and shared; rows are still read straight from Room (the single fact source).
     */
    @Query("SELECT * FROM bookmarks ORDER BY modifiedAt DESC, id ASC")
    abstract fun observeAll(): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE id = :id")
    abstract fun observeById(id: String): Flow<BookmarkEntity?>

    @Query("SELECT * FROM bookmarks WHERE url = :url AND deletedAt IS NULL LIMIT 1")
    abstract suspend fun findActiveByUrl(url: String): BookmarkEntity?

    /**
     * Any-state lookup by normalized URL (task 4.3). The `url` unique index spans active and trashed
     * rows, so a trashed row still occupies the URL: confirmation must detect it (report the existing
     * trash location) instead of attempting an insert that would violate the unique index.
     */
    @Query("SELECT * FROM bookmarks WHERE url = :url LIMIT 1")
    abstract suspend fun findByUrl(url: String): BookmarkEntity?

    /** Batch any-state lookup by normalized URL (§12.2 I17): one indexed IN query for many URLs. */
    @Query("SELECT * FROM bookmarks WHERE url IN (:urls)")
    abstract suspend fun findByUrls(urls: List<String>): List<BookmarkEntity>

    @Query("SELECT * FROM bookmarks WHERE id = :id")
    abstract suspend fun findById(id: String): BookmarkEntity?

    @Query("SELECT COUNT(*) FROM bookmarks WHERE deletedAt IS NULL")
    abstract fun observeActiveCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM bookmarks WHERE deletedAt IS NOT NULL")
    abstract fun observeTrashedCount(): Flow<Int>

    /** Per-delete-group count of trashed member bookmarks (task 6.7 / L18 recycle-bin aggregation). */
    @Query(
        "SELECT deletionGroupId AS groupId, COUNT(*) AS bookmarkCount FROM bookmarks " +
            "WHERE deletedAt IS NOT NULL AND deletionGroupId IS NOT NULL GROUP BY deletionGroupId",
    )
    abstract fun observeTrashedGroupBookmarkCounts(): Flow<List<DeletionGroupBookmarkCount>>

    /** Trashed member bookmarks of one delete group (id+title), for single-item restore (task 6.7 / L18). */
    @Query(
        "SELECT id AS bookmarkId, title FROM bookmarks " +
            "WHERE deletionGroupId = :groupId AND deletedAt IS NOT NULL ORDER BY title ASC, id ASC",
    )
    abstract fun observeDeletionGroupMembers(groupId: String): Flow<List<DeletionGroupMemberRow>>

    /**
     * Paging support: a stable, ordered window over active bookmarks. The Paging `PagingSource` /
     * `Pager` is layered above in the library module (7.x); the DAO only exposes the ordered window.
     */
    @Query(
        "SELECT * FROM bookmarks WHERE deletedAt IS NULL ORDER BY modifiedAt DESC, id ASC LIMIT :limit OFFSET :offset",
    )
    abstract suspend fun activePage(limit: Int, offset: Int): List<BookmarkEntity>

    /**
     * Keyset pagination surface (task 5.4). The SQL is built by the pagination layer
     * (`core/library/paging/LibraryPagingSql`) — one indexed ordered page per call, never a full load.
     * `@RawQuery` is required because the smart-view/folder/tag/keyword filter set and the keyset
     * boundary are composed dynamically; the generated statement still hits the v4 sort indexes.
     */
    @RawQuery
    abstract suspend fun rawPage(query: SupportSQLiteQuery): List<BookmarkEntity>

    /** First row for a title-group jump (`ORDER BY ... LIMIT 1`), always at most one result. */
    @RawQuery
    abstract suspend fun rawFirst(query: SupportSQLiteQuery): BookmarkEntity?

    /** B-06: when a folder is soft-deleted, its members move to root (folderId = null); not cascade-deleted. */
    @Query("UPDATE bookmarks SET folderId = NULL, rev = rev + 1, modifiedAt = :now WHERE folderId = :folderId")
    abstract suspend fun detachFromFolder(folderId: String, now: Long)

    /** Live (not trashed) bookmarks filed directly in any of [folderIds] — the members of a delete subtree. */
    @Query("SELECT * FROM bookmarks WHERE deletedAt IS NULL AND folderId IN (:folderIds)")
    abstract suspend fun liveInFolders(folderIds: List<String>): List<BookmarkEntity>

    /** All trashed bookmarks that belong to one delete group (D11 group restore/purge). */
    @Query("SELECT * FROM bookmarks WHERE deletionGroupId = :groupId")
    abstract suspend fun byDeletionGroup(groupId: String): List<BookmarkEntity>

    /** Every soft-deleted bookmark (any retention age), for "empty recycle bin" (task 6.3 / L25). */
    @Query("SELECT * FROM bookmarks WHERE deletedAt IS NOT NULL")
    abstract suspend fun trashedAll(): List<BookmarkEntity>

    /**
     * Soft-delete bookmarks into a recycle-bin group (D11). Writes the deletion columns that the
     * foundation [update] deliberately leaves untouched, so a plain foundation update can never move an
     * entity between delete groups. `deletedDirectly` marks direct user deletes vs. cascade members.
     */
    @Query(
        "UPDATE bookmarks SET deletedAt = :deletedAt, purgeAfter = :purgeAfter, " +
            "deletionGroupId = :deletionGroupId, deletedDirectly = :deletedDirectly, " +
            "rev = :rev, modifiedAt = :modifiedAt WHERE id = :id",
    )
    abstract suspend fun updateDeletionState(
        id: String,
        deletedAt: Long,
        purgeAfter: Long,
        deletionGroupId: String,
        deletedDirectly: Boolean,
        rev: Long,
        modifiedAt: Long,
    )

    /**
     * Restores a bookmark out of the recycle bin: clears the deletion columns and re-files it under
     * [folderId] (the caller has already resolved the folder; `null` = root). Tag/star/archive/read
     * state is intentionally untouched so restore preserves them (D11).
     */
    @Query(
        "UPDATE bookmarks SET folderId = :folderId, deletedAt = NULL, purgeAfter = NULL, " +
            "deletionGroupId = NULL, deletedDirectly = 0, rev = :rev, modifiedAt = :modifiedAt WHERE id = :id",
    )
    abstract suspend fun restoreDeletionState(
        id: String,
        folderId: String?,
        rev: Long,
        modifiedAt: Long,
    )

    /** Expired soft-deleted rows eligible for permanent purge (30-day retention boundary). */
    @Query("SELECT * FROM bookmarks WHERE deletedAt IS NOT NULL AND purgeAfter IS NOT NULL AND purgeAfter <= :now")
    abstract suspend fun expired(now: Long): List<BookmarkEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insert(entity: BookmarkEntity)

    /**
     * Persists the foundation/authorized columns of [entity] (by primary key) while leaving the
     * local-only collection columns untouched. See the class doc for why this is not a full `@Update`.
     */
    suspend fun update(entity: BookmarkEntity) {
        updateFoundationColumns(
            id = entity.id,
            url = entity.url,
            title = entity.title,
            folderId = entity.folderId,
            rev = entity.rev,
            modifiedAt = entity.modifiedAt,
            writerId = entity.writerId,
            deletedAt = entity.deletedAt,
            purgeAfter = entity.purgeAfter,
        )
    }

    @Query(
        "UPDATE bookmarks SET url = :url, title = :title, folderId = :folderId, rev = :rev, " +
            "modifiedAt = :modifiedAt, writerId = :writerId, deletedAt = :deletedAt, purgeAfter = :purgeAfter " +
            "WHERE id = :id",
    )
    abstract suspend fun updateFoundationColumns(
        id: String,
        url: String,
        title: String,
        folderId: String?,
        rev: Long,
        modifiedAt: Long,
        writerId: String,
        deletedAt: Long?,
        purgeAfter: Long?,
    )

    /**
     * Post-commit capture enrichment (task 4.5): writes the fallback-aware title (foundation/sync column)
     * and the local-only [summary] together, plus the recomputed ordering keys for the (possibly new)
     * title. Callers pass a version-bumped [rev]/[modifiedAt] only when the title changed; a summary-only
     * update keeps the current version. Other columns (url/folder/deleted) are intentionally untouched so
     * a capture can never mutate identity or existence.
     */
    @Query(
        "UPDATE bookmarks SET title = :title, summary = :summary, rev = :rev, modifiedAt = :modifiedAt, " +
            "titleInitial = :titleInitial, titleSortKey = :titleSortKey, domainSortKey = :domainSortKey " +
            "WHERE id = :id",
    )
    abstract suspend fun updateCaptureColumns(
        id: String,
        title: String,
        summary: String?,
        rev: Long,
        modifiedAt: Long,
        titleInitial: String,
        titleSortKey: String,
        domainSortKey: String,
    )

    /**
     * Writes the local-only business state columns (readState/starred/archived) for one bookmark
     * (task 6.1 batch mark-read/star/archive). These are LOCAL-ONLY (B-04): they never enter the
     * remote payload, so this deliberately does NOT touch `rev`, `modifiedAt` or enqueue sync — a
     * business-state change must never look like a synced version bump. Callers pass all three current
     * values (only the targeted dimension changed) so a partial update never resets the others.
     */
    @Query(
        "UPDATE bookmarks SET readState = :readState, starred = :starred, archived = :archived WHERE id = :id",
    )
    abstract suspend fun updateBusinessState(
        id: String,
        readState: ReadState,
        starred: Boolean,
        archived: Boolean,
    )

    /**
     * Writes only the local-only `note` column (task 6.5 detail edit). The note is LOCAL-ONLY (B-04): it
     * never enters the remote payload, so this deliberately does NOT touch `rev`, `modifiedAt` or enqueue
     * sync — a pure note change must never look like a synced version bump.
     */
    @Query("UPDATE bookmarks SET note = :note WHERE id = :id")
    abstract suspend fun updateNote(id: String, note: String?)

    /**
     * Writes only the derived ordering keys (task 5.2): the idempotent backfill and a title edit use this.
     * Neither the version nor the modification time changes in the backfill case; a title edit calls this
     * right after [update] in the same transaction. Sort keys are derived data, so this never bumps `rev`
     * on its own and never enqueues sync.
     */
    @Query(
        "UPDATE bookmarks SET titleInitial = :titleInitial, titleSortKey = :titleSortKey, " +
            "domainSortKey = :domainSortKey WHERE id = :id",
    )
    abstract suspend fun updateSortKeys(
        id: String,
        titleInitial: String,
        titleSortKey: String,
        domainSortKey: String,
    )

    /**
     * Idempotent sort-key backfill candidates: rows whose derived keys are still empty (freshly migrated v2
     * data or rows imported before the keys existed). Trashed rows are included so the TRASH view sorts
     * correctly too. Rows already keyed are excluded, so re-running after a successful pass yields nothing.
     */
    @Query("SELECT id, title, url FROM bookmarks WHERE titleSortKey = '' OR domainSortKey = '' ORDER BY id ASC")
    abstract suspend fun findSortKeyBackfillCandidates(): List<SortKeyBackfillCandidate>

    @Query("DELETE FROM bookmarks WHERE id = :id")
    abstract suspend fun deleteById(id: String)
}
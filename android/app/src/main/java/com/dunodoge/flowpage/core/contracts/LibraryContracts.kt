package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.DeletionGroupId
import com.dunodoge.flowpage.core.model.Folder
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.ReadState
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.Tag
import com.dunodoge.flowpage.core.model.TagId
import kotlinx.coroutines.flow.Flow

/**
 * Read/write contract for the local library (design 2.2 / 2.3).
 *
 * Postconditions (binding on every implementation, incl. fakes/tests):
 * - A successful `suspend` write means the change is already committed to the local transaction
 *   (Room in production); every open [Flow]-backed query observes the same fact afterwards.
 * - Writes are idempotent by [OperationId]: replaying the same operationId returns the first result
 *   without re-applying the change or bumping the version again.
 * - Failures surface only as [AppResult.Failure] carrying a stable [AppError]; raw exceptions or
 *   transport text never escape.
 * - Field scope is limited to the B-04 authorized metadata; business state (read/starred/archived)
 *   is out of scope for the foundation.
 *
 * List query returns a stable list flow; pagination (Paging) is layered above without changing these
 * authorization/identity semantics.
 */
interface LibraryRepository {

    /** Emits the current result of [query] and re-emits after every committed change. */
    fun observeBookmarks(query: LibraryQuery): Flow<List<BookmarkSummary>>

    /** Emits the bookmark, or null when it does not exist (including after a committed delete). */
    fun observeBookmark(id: BookmarkId): Flow<Bookmark?>

    /** Emits the flattened folder tree (depth-ordered) and re-emits after folder changes. */
    fun observeFolders(): Flow<List<FolderNode>>

    /** Emits tags with their live bookmark counts. */
    fun observeTagCounts(): Flow<List<TagCount>>

    /** Emits aggregate counts (bookmarks, folders, tags, trash). */
    fun observeCounts(): Flow<LibraryCounts>

    /**
     * Looks up an existing non-deleted bookmark for the same normalized URL.
     * Postcondition: returns the bookmark or null; does not mutate state.
     */
    suspend fun findExistingBookmark(rawUrl: String): AppResult<Bookmark?>

    /**
     * Looks up an existing bookmark for the same normalized URL — ACTIVE or in the recycle bin — and
     * reports its current location (folder path, or trash). Read-only, never mutates state.
     *
     * ADDITIVE (collection task 4.3): this is a source-compatible default so existing implementers
     * still compile; implementations that can distinguish the trash override it to report [inTrash].
     * Preview duplicate detection uses this and MUST re-read facts at confirmation rather than
     * trusting a cached preview (design D04: the unique index is the final defence).
     */
    suspend fun locateBookmark(rawUrl: String): AppResult<ExistingBookmarkLocation?> {
        val existing = findExistingBookmark(rawUrl)
        return when (existing) {
            is AppResult.Success -> AppResult.Success(
                existing.value?.let { ExistingBookmarkLocation(it.id, folderPath = emptyList(), inTrash = false) },
            )

            is AppResult.Failure -> AppResult.Failure(existing.error)
        }
    }

    /**
     * Batch form of [locateBookmark] (§12.2 I17 perf). Resolves the current location for every URL in
     * ONE pass so a 1000-item intake preview no longer issues ~900 per-item queries. Keys are the exact
     * [NormalizedUrl] instances passed in; a URL with no matching bookmark (active or trashed) is absent
     * from the map. Read-only, never mutates state.
     *
     * ADDITIVE source-compatible default: iterates [locateBookmark] so fakes/older implementers stay
     * behaviourally identical; [com.dunodoge.flowpage.core.library.RoomLibraryRepository] overrides it
     * with a single `WHERE url IN (...)` query (chunked) plus one folder preload.
     */
    suspend fun locateBookmarks(
        urls: List<NormalizedUrl>,
    ): AppResult<Map<NormalizedUrl, ExistingBookmarkLocation>> {
        val located = LinkedHashMap<NormalizedUrl, ExistingBookmarkLocation>(urls.size)
        for (url in urls) {
            when (val one = locateBookmark(url.value)) {
                is AppResult.Success -> one.value?.let { located[url] = it }
                is AppResult.Failure -> return one
            }
        }
        return AppResult.Success(located)
    }

    /**
     * Saves a new bookmark. Postcondition: on [AppResult.Success] the bookmark is committed and
     * observable; if an equivalent (same normalized URL) bookmark already exists it returns
     * [SaveBookmarkOutcome.Existing] with its location and creates nothing. Replaying the same
     * [operationId] returns the first outcome.
     */
    suspend fun saveBookmark(draft: BookmarkDraft, operationId: OperationId): AppResult<SaveBookmarkOutcome>

    /** Updates authorized metadata (title). Postcondition: committed + observable; idempotent by operationId. */
    suspend fun updateBookmark(
        id: BookmarkId,
        change: BookmarkMetadataChange,
        operationId: OperationId,
    ): AppResult<Bookmark>

    /** Moves a bookmark to [targetFolderId] (null = root). Postcondition: committed + observable; idempotent. */
    suspend fun moveBookmark(
        id: BookmarkId,
        targetFolderId: FolderId?,
        operationId: OperationId,
    ): AppResult<Unit>

    /** Replaces the bookmark's tag set. Postcondition: committed + observable; idempotent. */
    suspend fun replaceTags(id: BookmarkId, tagNames: List<String>, operationId: OperationId): AppResult<Unit>

    /** Soft-deletes (recoverable). Postcondition: committed + observable; idempotent. */
    suspend fun softDeleteBookmark(id: BookmarkId, operationId: OperationId): AppResult<Unit>

    /**
     * Restores a soft-deleted bookmark. Postcondition: committed + observable; if the bookmark's folder
     * is missing or invalid the bookmark falls back to root (folderId = null) (B-06); idempotent.
     */
    suspend fun restoreBookmark(id: BookmarkId, operationId: OperationId): AppResult<Unit>

    /** Permanently purges (writes tombstone in production). Postcondition: committed; idempotent. */
    suspend fun purgeBookmark(id: BookmarkId, operationId: OperationId): AppResult<Unit>

    /**
     * Postcondition: on success the folder is committed + observable; a same-parent [NameKey] collision
     * returns FOLDER_NAME_CONFLICT; idempotent by operationId.
     */
    suspend fun createFolder(command: CreateFolderCommand, operationId: OperationId): AppResult<Folder>

    /** Postcondition: committed + observable; same-parent name conflict returns FOLDER_NAME_CONFLICT. */
    suspend fun renameFolder(command: RenameFolderCommand, operationId: OperationId): AppResult<Folder>

    /** Postcondition: committed + observable; moving into self/subtree returns FOLDER_CYCLE. */
    suspend fun moveFolder(command: MoveFolderCommand, operationId: OperationId): AppResult<Folder>

    /**
     * Postcondition: committed; members are NOT cascade-deleted and their bookmarks move to root
     * (folderId = null) so they stay visible (B-06); idempotent.
     */
    suspend fun softDeleteFolder(id: FolderId, operationId: OperationId): AppResult<Unit>

    /** Postcondition: committed; invalid restored parent falls back to root (B-06). */
    suspend fun restoreFolder(id: FolderId, operationId: OperationId): AppResult<Unit>
}

/** Query for [LibraryRepository.observeBookmarks]. Business-state filters are added by the collection change. */
data class LibraryQuery(
    val filter: LibraryFilter = LibraryFilter.ALL,
    val search: String? = null,
    val sort: SortOrder = SortOrder.LATEST,
    val folderId: FolderId? = null,
    val tagId: TagId? = null,
    val queryGeneration: Long = 0,
) {
    /** design 4.2 names this the `smartView`; it is the same closed [LibraryFilter] set. */
    val smartView: LibraryFilter get() = filter

    /** design 4.2 names the keyword `searchText`; it is the same value as [search]. */
    val searchText: String? get() = search

    /** Folder + tag + keyword + smart view compose on one result set; null filters are inactive. */
    val hasActiveConditions: Boolean
        get() = filter != LibraryFilter.ALL || folderId != null || tagId != null || !search.isNullOrBlank()
}

/**
 * Closed smart-view set (design 4.2 `smartView`). ADDITIVE extension of the foundation enum:
 * [ALL] / [TRASH] keep their exact prior meaning; [UNREAD] / [STARRED] / [ARCHIVED] add the
 * remaining smart views. The default active views (ALL/UNREAD/STARRED) exclude archived and trashed
 * bookmarks; ARCHIVED/TRASH only show their own scope (design D07).
 */
enum class LibraryFilter {
    ALL,
    UNREAD,
    STARRED,
    ARCHIVED,
    TRASH,
}

/** Row projection for the bookmark list. */
data class BookmarkSummary(
    val id: BookmarkId,
    val url: NormalizedUrl,
    val title: String,
    val folderId: FolderId?,
    val deletedAt: Long?,
    // Business-state columns surfaced for smart views / status rendering (LOCAL-ONLY, additive).
    val readState: ReadState = ReadState.UNREAD,
    val starred: Boolean = false,
    val archived: Boolean = false,
    val summary: String? = null,
    val titleInitial: String = "",
    /** ICU4J-folded host sort key (schema v3, task 5.2); always populated for UI grouping/ordering. */
    val domainSortKey: String = "",
    /**
     * True when the active keyword matched this bookmark's indexed BODY (not just metadata) (task 5.3 /
     * L11). The row always carries this marker so the UI can show a distinct "body hit" badge even when
     * [bodySnippet] could not be produced.
     */
    val bodyHit: Boolean = false,
    /**
     * Context snippet around the body match, or null when no snippet is available. When null the UI
     * falls back to [summary] while still honoring [bodyHit] — a failed snippet never drops the hit.
     */
    val bodySnippet: String? = null,
)

/** A folder in the flattened tree with its depth from the root. */
data class FolderNode(
    val folder: Folder,
    val depth: Int,
    /**
     * Live bookmark count over this folder's WHOLE subtree (self + every descendant), so a parent's
     * number includes its children's (design L16). Defaults to 0 so existing builders/consumers that
     * only need structure stay source-compatible.
     */
    val subtreeBookmarkCount: Int = 0,
)

/** A tag with its live usage count. */
data class TagCount(
    val tag: Tag,
    val count: Int,
)

/**
 * One recycle-bin deletion group (design D11 / task 6.7 / L18), aggregated from trashed rows carrying a
 * `deletionGroupId`. [rootFolderName] is the display name of the group's top-most folder (its parent is
 * not part of the same group), or null for a bookmark-only group (e.g. a batch bookmark delete).
 */
data class DeletionGroupSummary(
    val groupId: DeletionGroupId,
    val rootFolderName: String?,
    val folderCount: Int,
    val bookmarkCount: Int,
)

/**
 * One trashed member bookmark of a delete group (design D11 / task 6.7 / L18), read for single-item
 * restore. [title] is the display title; [isFolder] is reserved for a future folder-member extension.
 */
data class DeletionGroupMember(
    val bookmarkId: BookmarkId,
    val title: String,
    val isFolder: Boolean = false,
)

/** Aggregate counts for the library. */
data class LibraryCounts(
    val bookmarkCount: Int,
    val folderCount: Int,
    val tagCount: Int,
    val trashedCount: Int,
)

/**
 * Live per-smart-view counts (design D07 / L05). Each number is computed from the same folder/tag/
 * keyword conditions with only the smart-view dimension swapped, so a sidebar badge always matches the
 * rows the view would show. ADDITIVE (task 5.1): never persisted, never estimated.
 */
data class LibraryViewCounts(
    val all: Int,
    val unread: Int,
    val starred: Int,
    val archived: Int,
    val trash: Int,
)

/** Input for saving a bookmark; [rawUrl] is normalized by the repository through the single entry point. */
data class BookmarkDraft(
    val rawUrl: String,
    val title: String,
    val folderId: FolderId? = null,
    val tagNames: List<String> = emptyList(),
)

/** Authorized metadata changes for [LibraryRepository.updateBookmark] (B-04: title only; folder via move). */
data class BookmarkMetadataChange(
    val title: String,
)

/** Result of [LibraryRepository.saveBookmark]. Failure is expressed via [AppResult.Failure]. */
sealed interface SaveBookmarkOutcome {

    data class Created(val bookmark: Bookmark) : SaveBookmarkOutcome

    data class Existing(val bookmarkId: BookmarkId, val folderPath: List<Folder>) : SaveBookmarkOutcome
}

/**
 * Current location of an already-existing bookmark for a normalized URL (task 4.3). [folderPath] is
 * empty for a root-level bookmark; [inTrash] is true when the only match is soft-deleted (recycle bin),
 * in which case [folderPath] is the bookmark's last folder (or empty at root). Real production storage
 * keeps a single row per normalized URL (unique index), so a trash match is still an "existing" fact —
 * confirming must NOT create a second row.
 */
data class ExistingBookmarkLocation(
    val bookmarkId: BookmarkId,
    val folderPath: List<Folder>,
    val inTrash: Boolean,
)

data class CreateFolderCommand(val name: String, val parentId: FolderId?)

data class RenameFolderCommand(val folderId: FolderId, val newName: String)

data class MoveFolderCommand(val folderId: FolderId, val newParentId: FolderId?)
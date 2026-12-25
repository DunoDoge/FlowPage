package com.dunodoge.flowpage.core.library

import android.content.Context
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BatchBookmarkCommand
import com.dunodoge.flowpage.core.contracts.BatchOperationReport
import com.dunodoge.flowpage.core.contracts.BatchWriteRepository
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.BookmarkMetadataChange
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.BookmarkTagReader
import com.dunodoge.flowpage.core.contracts.CreateFolderCommand
import com.dunodoge.flowpage.core.contracts.DeletePreview
import com.dunodoge.flowpage.core.contracts.DeletionGroupMember
import com.dunodoge.flowpage.core.contracts.DeletionGroupSummary
import com.dunodoge.flowpage.core.contracts.ExistingBookmarkLocation
import com.dunodoge.flowpage.core.contracts.OrganizerRepository
import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.contracts.LibraryCounts

import com.dunodoge.flowpage.core.contracts.DetailEdit
import com.dunodoge.flowpage.core.contracts.DetailWriteRepository
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.LibraryViewCounts
import com.dunodoge.flowpage.core.contracts.MoveFolderCommand
import com.dunodoge.flowpage.core.contracts.RenameFolderCommand
import com.dunodoge.flowpage.core.contracts.RestoreCommand
import com.dunodoge.flowpage.core.contracts.RestoreOutcome
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.TagCount
import com.dunodoge.flowpage.core.contracts.TagMergeOutcome
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.DeletionGroupBookmarkCount
import com.dunodoge.flowpage.core.database.DeletionGroupMemberRow
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.database.toModel
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.DeletionGroupId
import com.dunodoge.flowpage.core.model.Folder
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.ReadState as ModelReadState
import com.dunodoge.flowpage.core.model.Tag
import com.dunodoge.flowpage.core.model.TagId
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.text.LinkNormalizer
import com.dunodoge.flowpage.core.text.SqlLike
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import com.dunodoge.flowpage.core.contracts.SortCursor
import com.dunodoge.flowpage.core.library.paging.KeysetLibraryPagingSource
import com.dunodoge.flowpage.core.library.paging.RoomKeysetPageStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

/**
 * Room-backed [DetailWriteRepository] (design D10 / task 7.2–7.4). Reads come straight from the DAO
 * flows (offline by construction); writes delegate to [LibraryWriteCoordinator] for transaction +
 * operationId idempotency. Pages depend only on this contract, never on a DAO.
 */
class RoomLibraryRepository internal constructor(
    private val database: FlowPageDatabase,
    private val coordinator: LibraryWriteCoordinator,
) : DetailWriteRepository, LibraryPagingFeed, BatchWriteRepository, OrganizerRepository, BookmarkTagReader {

    private val pagingStore: RoomKeysetPageStore by lazy { RoomKeysetPageStore(database) }

    /** Batch management orchestration (task 6.1 / L14 / L15): each item commits/rolls back in its own transaction. */
    private val batchCoordinator = BatchWriteCoordinator(RoomBatchItemExecutor(database, coordinator))

    // region Reads

    override fun observeBookmarks(query: LibraryQuery): Flow<List<BookmarkSummary>> = observeLibrary(query)

    /**
     * Full [LibraryQuery] result (design D07 / task 5.1): smart view + folder + tag + keyword combined
     * as an intersection, filtered solely from the committed rows/tag links. ADDITIVE read that the
     * future `CollectionRepository.observeLibrary` delegates to; it is the same result [observeBookmarks]
     * returns so both entry points always agree.
     */
    fun observeLibrary(query: LibraryQuery): Flow<List<BookmarkSummary>> =
        observeQuerySnapshot().map { snapshot ->
            val keyword = query.search?.trim().orEmpty()
            val bodyHitIds = bodyHitIdsFor(keyword)
            val bodies = bodyTextsFor(bodyHitIds)
            val matched = LibraryQueryEngine.select(snapshot.rows, snapshot.tagIdsOf, query, bodyHitIds)
            sortBookmarks(matched, query.sort).map { it.toSummary(keyword, bodyHitIds, bodies) }
        }

    /**
     * Query-scoped counts (mirrors `CollectionRepository.observeCounts(query)`): bookmark/trash counts
     * reflect the rows [observeLibrary] returns, while folder/tag totals come from the aggregate facts.
     */
    override fun observeLibraryCounts(query: LibraryQuery): Flow<LibraryCounts> =
        combine(observeQuerySnapshot(), observeCounts()) { snapshot, aggregate ->
            val keyword = query.search?.trim().orEmpty()
            val bodyHitIds = bodyHitIdsFor(keyword)
            val matched = LibraryQueryEngine.select(snapshot.rows, snapshot.tagIdsOf, query, bodyHitIds)
            LibraryCounts(
                bookmarkCount = matched.count { it.deletedAt == null },
                folderCount = aggregate.folderCount,
                tagCount = aggregate.tagCount,
                trashedCount = matched.count { it.deletedAt != null },
            )
        }

    /**
     * Live per-smart-view counts for the current folder/tag/keyword conditions (L05): the sidebar shows
     * all five badges from real facts, so a badge can never disagree with the rows its view would show.
     */
    override fun observeViewCounts(query: LibraryQuery): Flow<LibraryViewCounts> =
        observeQuerySnapshot().map { snapshot ->
            val keyword = query.search?.trim().orEmpty()
            val bodyHitIds = bodyHitIdsFor(keyword)
            LibraryQueryEngine.viewCounts(snapshot.rows, snapshot.tagIdsOf, query, bodyHitIds)
        }

    /**
     * Continuous keyset pagination for [query] (design D08 / task 5.4). Each page is one indexed keyset
     * SELECT (never a full-library load); Room's [androidx.room.InvalidationTracker] invalidates the
     * source on any committed bookmark/tag/body change so the loaded window reloads with a real
     * `LoadState` update — no polling and no fabricated progress.
     */
    fun libraryPaging(query: LibraryQuery): Flow<PagingData<BookmarkSummary>> =
        pagingFlow(query, startCursor = null, inclusive = false)

    /**
     * Keyset pagination over the same total order but seeded to start a fresh Pager *at* [startCursor]
     * (inclusive) — used for title A–Z/`#` group jumps so the first page lands on the group's first row
     * instead of scanning past earlier groups.
     */
    override fun libraryPagingStartingAt(
        query: LibraryQuery,
        startCursor: SortCursor,
    ): Flow<PagingData<BookmarkSummary>> = pagingFlow(query, startCursor, inclusive = true)

    /**
     * Reactive variant: a change from [queryFlow] cancels the previous Pager via `flatMapLatest`, so
     * pages/appends produced for an older condition set are discarded and can never overwrite the new
     * condition (L27).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun libraryPaging(queryFlow: Flow<LibraryQuery>): Flow<PagingData<BookmarkSummary>> =
        queryFlow.flatMapLatest { libraryPaging(it) }

    /** First TITLE-group row cursor for a group jump (`A`–`Z` or `#`); null when the group is empty. */
    override suspend fun firstCursorOfTitleGroup(query: LibraryQuery, initial: String): SortCursor? =
        pagingStore.firstCursorOfTitleGroup(query, initial)

    private fun pagingFlow(
        query: LibraryQuery,
        startCursor: SortCursor?,
        inclusive: Boolean,
    ): Flow<PagingData<BookmarkSummary>> = channelFlow {
        // Paging REQUIRES the source factory to return a FRESH instance on every invocation (it calls
        // the factory again whenever it regenerates the source); returning one cached instance throws
        // "An instance of PagingSource was re-used when Pager expected to create a new". We therefore
        // build a new KeysetLibraryPagingSource inside the factory and invalidate whatever instance is
        // currently active on a table change.
        var active: KeysetLibraryPagingSource? = null
        val invalidator = launch {
            database.invalidationTracker
                .createFlow(*PAGING_TABLES)
                .collect { active?.invalidate() }
        }
        try {
            Pager(PagingConfig(pageSize = PAGING_PAGE_SIZE, enablePlaceholders = false)) {
                KeysetLibraryPagingSource(pagingStore, query, startCursor, inclusive).also { active = it }
            }.flow.collect { send(it) }
        } finally {
            invalidator.cancel()
        }
    }

    /**
     * Bookmark ids whose indexed BODY contains [keyword] (task 5.3 / L10). Runs the escaped `LIKE` over
     * `bookmark_body_index.searchText` (already `Locale.ROOT`-lowercased, so the keyword is folded to
     * match) — media/URL text never enters that index, so media words cannot match here. Blank keyword
     * returns no body hits, leaving metadata-only search unaffected.
     */
    private suspend fun bodyHitIdsFor(keyword: String): Set<String> {
        if (keyword.isEmpty()) return emptySet()
        val pattern = SqlLike.containsPattern(keyword.lowercase(Locale.ROOT))
        return database.bookmarkBodyIndexDao().searchBookmarkIds(pattern).toSet()
    }

    /** Original-case body text for the given body-hit ids only (for snippets); empty when none matched. */
    private suspend fun bodyTextsFor(bodyHitIds: Set<String>): Map<String, String> {
        if (bodyHitIds.isEmpty()) return emptyMap()
        return database.bookmarkBodyIndexDao().bodyTextsFor(bodyHitIds.toList())
            .associate { it.bookmarkId to it.bodyText }
    }

    /** The committed bookmarks (active + trashed) plus their tag links, read straight from Room. */
    private data class QuerySnapshot(
        val rows: List<BookmarkEntity>,
        val tagIdsOf: Map<String, Set<String>>,
    )

    /**
     * Combines the bookmark rows, tag links and the body-index stamps. The lightweight body-index flow is
     * included purely as a change TRIGGER: when a foreground backfill adds/updates index rows the search
     * re-emits and body results converge (L12) — without it, an index change alone would not refresh.
     */
    private fun observeQuerySnapshot(): Flow<QuerySnapshot> = combine(
        database.bookmarkDao().observeAll(),
        database.bookmarkTagDao().observeAllLinks(),
        database.bookmarkBodyIndexDao().observeStamps(),
    ) { rows, links, _ ->
        QuerySnapshot(
            rows = rows,
            tagIdsOf = links.groupBy({ it.bookmarkId }, { it.tagId }).mapValues { it.value.toSet() },
        )
    }

    override fun observeBookmark(id: BookmarkId): Flow<Bookmark?> =
        database.bookmarkDao().observeById(id.value).map { it?.toModel() }

    override fun observeFolders(): Flow<List<FolderNode>> =
        combine(
            database.folderDao().observeAll(),
            database.bookmarkDao().observeAll(),
        ) { entities, bookmarks ->
            // Direct membership counts feed the tree's whole-subtree numbers; deleted bookmarks are not
            // counted, and listing/filtering by a folder still shows only its OWN bookmarks (L16/L17).
            val directCounts = bookmarks.asSequence()
                .filter { it.deletedAt == null && it.folderId != null }
                .groupingBy { it.folderId!! }
                .eachCount()
            buildFolderTree(entities.filter { it.deletedAt == null }, directCounts)
        }

    override fun observeTagCounts(): Flow<List<TagCount>> =
        database.tagDao().observeTagCounts().map { rows ->
            rows.map { row ->
                TagCount(
                    tag = Tag(
                        id = TagId(row.id),
                        name = row.name,
                        nameKey = row.nameKey,
                        rev = row.rev,
                        modifiedAt = row.modifiedAt,
                        writerId = WriterId(row.writerId),
                    ),
                    count = row.count,
                )
            }
        }

    override suspend fun tagNamesOf(bookmarkId: BookmarkId): List<String> =
        database.bookmarkTagDao().tagIdsOf(bookmarkId.value)
            .mapNotNull { database.tagDao().findById(it)?.name }

    override fun observeDeletionGroups(): Flow<List<DeletionGroupSummary>> =
        combine(
            database.folderDao().observeTrashedGroupFolders(),
            database.bookmarkDao().observeTrashedGroupBookmarkCounts(),
        ) { folders, counts -> buildDeletionGroupSummaries(folders, counts) }

    /**
     * Aggregates trashed rows by delete group (D11/L18). The root name is the top-most folder whose parent
     * is not part of the same group (root or an already-missing/other-group parent); a bookmark-only group
     * (batch bookmark delete) has no folder and reports a null root name.
     */
    private fun buildDeletionGroupSummaries(
        folders: List<FolderEntity>,
        counts: List<DeletionGroupBookmarkCount>,
    ): List<DeletionGroupSummary> {
        val countByGroup = counts.associate { it.groupId to it.bookmarkCount }
        val foldersByGroup = folders.filter { it.deletionGroupId != null }.groupBy { it.deletionGroupId!! }
        val groupIds = (foldersByGroup.keys + countByGroup.keys).toSortedSet()
        return groupIds.map { gid ->
            val groupFolders = foldersByGroup[gid].orEmpty()
            val memberIds = groupFolders.map { it.id }.toSet()
            val root = groupFolders.firstOrNull { it.parentKey == ROOT_PARENT_KEY || it.parentKey !in memberIds }
            DeletionGroupSummary(
                groupId = DeletionGroupId(gid),
                rootFolderName = root?.name,
                folderCount = groupFolders.size,
                bookmarkCount = countByGroup[gid] ?: 0,
            )
        }
    }

    override fun observeDeletionGroupMembers(groupId: DeletionGroupId): Flow<List<DeletionGroupMember>> =
        database.bookmarkDao().observeDeletionGroupMembers(groupId.value).map { rows ->
            rows.map { row: DeletionGroupMemberRow -> DeletionGroupMember(BookmarkId(row.bookmarkId), row.title) }
        }

    override fun observeCounts(): Flow<LibraryCounts> = combine(
        database.bookmarkDao().observeActiveCount(),
        database.bookmarkDao().observeTrashedCount(),
        database.folderDao().observeActiveCount(),
        database.tagDao().observeCount(),
    ) { bookmarks, trash, folders, tags ->
        LibraryCounts(
            bookmarkCount = bookmarks,
            folderCount = folders,
            tagCount = tags,
            trashedCount = trash,
        )
    }

    override suspend fun findExistingBookmark(rawUrl: String): AppResult<Bookmark?> {
        val normalized = when (val result = LinkNormalizer.normalize(rawUrl)) {
            is AppResult.Success -> result.value
            is AppResult.Failure -> return AppResult.Success(null)
        }
        return AppResult.Success(database.bookmarkDao().findActiveByUrl(normalized.value)?.toModel())
    }

    override suspend fun locateBookmark(rawUrl: String): AppResult<ExistingBookmarkLocation?> {
        val normalized = when (val result = LinkNormalizer.normalize(rawUrl)) {
            is AppResult.Success -> result.value
            is AppResult.Failure -> return AppResult.Success(null)
        }
        val entity = database.bookmarkDao().findByUrl(normalized.value)
            ?: return AppResult.Success(null)
        return AppResult.Success(
            ExistingBookmarkLocation(
                bookmarkId = BookmarkId(entity.id),
                folderPath = folderPathOf(entity.folderId),
                inTrash = entity.deletedAt != null,
            ),
        )
    }

    /**
     * Batched [locateBookmark] (§12.2 I17 perf): the caller passes already-normalized URLs, so this does
     * NOT re-parse them (the per-item `LinkNormalizer` cost is the thing being removed). One chunked
     * `WHERE url IN (...)` query + one folder preload replace ~900 per-item lookups; folder paths are
     * built in memory. Semantics (active-or-trash match, folder path, inTrash) match [locateBookmark].
     */
    override suspend fun locateBookmarks(
        urls: List<NormalizedUrl>,
    ): AppResult<Map<NormalizedUrl, ExistingBookmarkLocation>> {
        if (urls.isEmpty()) return AppResult.Success(emptyMap())
        val distinctValues = urls.mapTo(LinkedHashSet()) { it.value }
        val entities = ArrayList<BookmarkEntity>(distinctValues.size)
        for (chunk in distinctValues.chunked(IN_QUERY_CHUNK)) {
            entities += database.bookmarkDao().findByUrls(chunk)
        }
        val byUrl = entities.associateBy { it.url }
        if (byUrl.isEmpty()) return AppResult.Success(emptyMap()) // no matches → skip the folder prefetch
        // The folder table is small and bounded (user folder count << bookmark count), so one full
        // prefetch per preview costs O(#folders) — far below the ~900 per-item ancestor queries it
        // replaces. Paths are then folded in memory with no further DB round-trips.
        val folderById = database.folderDao().allFolders().associate { it.id to it.toModel() }
        val located = LinkedHashMap<NormalizedUrl, ExistingBookmarkLocation>(urls.size)
        for (url in urls) {
            val entity = byUrl[url.value] ?: continue
            located[url] = ExistingBookmarkLocation(
                bookmarkId = BookmarkId(entity.id),
                folderPath = folderPathInMemory(entity.folderId, folderById),
                inTrash = entity.deletedAt != null,
            )
        }
        return AppResult.Success(located)
    }

    /** Root-to-leaf path from a preloaded folder map (no DB round-trips). Cycle-guarded. */
    private fun folderPathInMemory(folderId: String?, folderById: Map<String, Folder>): List<Folder> {
        val path = ArrayDeque<Folder>()
        val visited = HashSet<String>()
        var current = folderId
        while (current != null && visited.add(current)) {
            val folder = folderById[current] ?: break
            path.addFirst(folder)
            current = folder.parentId?.value
        }
        return path.toList()
    }

    // endregion

    // region Writes (delegate to coordinator)

    override suspend fun saveBookmark(draft: BookmarkDraft, operationId: OperationId): AppResult<SaveBookmarkOutcome> =
        coordinator.saveBookmark(draft, operationId)

    override suspend fun updateBookmark(
        id: BookmarkId,
        change: BookmarkMetadataChange,
        operationId: OperationId,
    ): AppResult<Bookmark> = coordinator.updateBookmark(id, change, operationId)

    override suspend fun moveBookmark(
        id: BookmarkId,
        targetFolderId: FolderId?,
        operationId: OperationId,
    ): AppResult<Unit> = coordinator.moveBookmark(id, targetFolderId, operationId)

    override suspend fun replaceTags(
        id: BookmarkId,
        tagNames: List<String>,
        operationId: OperationId,
    ): AppResult<Unit> = coordinator.replaceTags(id, tagNames, operationId)

    override suspend fun softDeleteBookmark(id: BookmarkId, operationId: OperationId): AppResult<Unit> =
        coordinator.softDeleteBookmark(id, operationId)

    override suspend fun restoreBookmark(id: BookmarkId, operationId: OperationId): AppResult<Unit> =
        coordinator.restoreBookmark(id, operationId)

    override suspend fun purgeBookmark(id: BookmarkId, operationId: OperationId): AppResult<Unit> =
        coordinator.purgeBookmark(id, operationId)

    override suspend fun createFolder(command: CreateFolderCommand, operationId: OperationId): AppResult<Folder> =
        coordinator.createFolder(command, operationId)

    override suspend fun renameFolder(command: RenameFolderCommand, operationId: OperationId): AppResult<Folder> =
        coordinator.renameFolder(command, operationId)

    override suspend fun moveFolder(command: MoveFolderCommand, operationId: OperationId): AppResult<Folder> =
        coordinator.moveFolder(command, operationId)

    override suspend fun softDeleteFolder(id: FolderId, operationId: OperationId): AppResult<Unit> =
        coordinator.softDeleteFolder(id, operationId)

    override suspend fun restoreFolder(id: FolderId, operationId: OperationId): AppResult<Unit> =
        coordinator.restoreFolder(id, operationId)

    // region Deletion group (task 6.3 / D11 / L18 / L24 / L25)

    /** Deletes a folder's whole subtree into one recycle-bin group (D11); see [LibraryWriteCoordinator]. */
    override suspend fun deleteFolderTree(id: FolderId, operationId: OperationId): AppResult<DeletePreview> =
        coordinator.deleteFolderTree(id, operationId)

    /** Restores a delete group whole, or narrowed to selected members (single-item restore). */
    override suspend fun restoreDeletionGroup(command: RestoreCommand): AppResult<RestoreOutcome> =
        coordinator.restoreDeletionGroup(command)

    /** Permanently deletes an entire delete group (tombstones + PurgeJournal). Returns rows purged. */
    override suspend fun purgeDeletionGroup(groupId: DeletionGroupId, operationId: OperationId): AppResult<Int> =
        coordinator.purgeDeletionGroup(groupId, operationId)

    /** Permanently deletes every trashed row (empty recycle bin; tombstones + PurgeJournal). Returns rows purged. */
    override suspend fun emptyTrash(operationId: OperationId): AppResult<Int> =
        coordinator.emptyTrash(operationId)

    // endregion

    /**
     * Batch management entry point (task 6.1 / L14 / L15). Applies a batch of MOVE / read / star /
     * archive / delete actions with per-item SAVEPOINT semantics; returns a report that conserves the
     * input count. The production `CollectionRepository` (tasks 6.2+) will delegate its `executeBatch`
     * here once the remaining management commands land.
     */
    override suspend fun executeBatch(command: BatchBookmarkCommand): AppResult<BatchOperationReport> =
        batchCoordinator.execute(command)

    // endregion

    // region Tags (task 6.4 / L19 / L20)

    /** Creates a tag or reuses the one whose normalized name matches; idempotent by [operationId]. */
    override suspend fun createTag(name: String, operationId: OperationId): AppResult<Tag> =
        coordinator.createTag(name, operationId)

    /** Renames a tag; a name clash with another tag returns `TAG_NAME_CONFLICT` with zero changes. */
    override suspend fun renameTag(tagId: TagId, newName: String, operationId: OperationId): AppResult<Tag> =
        coordinator.renameTag(tagId, newName, operationId)

    /** Merges [source] into [target], migrating associations and the active filter directive. */
    override suspend fun mergeTag(source: TagId, target: TagId, operationId: OperationId): AppResult<TagMergeOutcome> =
        coordinator.mergeTag(source, target, operationId)

    /** Deletes a tag and its associations only; affected bookmarks are never removed. */
    override suspend fun deleteTag(tagId: TagId, operationId: OperationId): AppResult<Unit> =
        coordinator.deleteTag(tagId, operationId)

    // endregion

    // region Detail edit + single-item business state (task 6.5 / L21 / L22 / L23 / L26)

    /** One consistent commit of title + note + folder + tags; delegates to [LibraryWriteCoordinator]. */
    override suspend fun updateDetail(id: BookmarkId, edit: DetailEdit, operationId: OperationId): AppResult<Bookmark> =
        coordinator.updateDetail(id, edit, operationId)

    /** Explicit read/unread; LOCAL-ONLY, no version bump / sync intent (L22). */
    override suspend fun setReadState(id: BookmarkId, read: Boolean): AppResult<Unit> =
        coordinator.setReadState(id, read)

    /** Explicit star/unstar; LOCAL-ONLY, no version bump / sync intent (L23). */
    override suspend fun setStarred(id: BookmarkId, starred: Boolean): AppResult<Unit> =
        coordinator.setStarred(id, starred)

    /** Explicit archive/unarchive; LOCAL-ONLY, no version bump / sync intent (L23). */
    override suspend fun setArchived(id: BookmarkId, archived: Boolean): AppResult<Unit> =
        coordinator.setArchived(id, archived)

    // endregion

    // region Mapping

    private fun BookmarkEntity.toSummary(
        keyword: String,
        bodyHitIds: Set<String>,
        bodies: Map<String, String>,
    ): BookmarkSummary {
        val bodyMatch = LibrarySearch.bodyMatch(
            isBodyHit = id in bodyHitIds,
            bodyText = bodies[id],
            keyword = keyword,
        )
        return BookmarkSummary(
            id = BookmarkId(id),
            url = NormalizedUrl.requireValid(url),
            title = title,
            folderId = folderId?.let(::FolderId),
            deletedAt = deletedAt,
            readState = ModelReadState.valueOf(readState.name),
            starred = starred,
            archived = archived,
            summary = summary,
            titleInitial = titleInitial,
            domainSortKey = domainSortKey,
            bodyHit = bodyMatch.hit,
            bodySnippet = bodyMatch.snippet,
        )
    }

    /** Root-to-leaf folder path for a bookmark's folderId (empty at root). Cycle-guarded. */
    private suspend fun folderPathOf(folderId: String?): List<Folder> {
        val path = ArrayDeque<Folder>()
        val visited = HashSet<String>()
        var current = folderId
        while (current != null && visited.add(current)) {
            val folder = database.folderDao().findById(current)?.toModel() ?: break
            path.addFirst(folder)
            current = folder.parentId?.value
        }
        return path.toList()
    }

    // endregion

    companion object {
        /** One indexed keyset page per load; small enough to keep first paint well under budget. */
        private const val PAGING_PAGE_SIZE = 50

        /** Keep each `WHERE url IN (...)` under SQLite's bound-variable limit. */
        private const val IN_QUERY_CHUNK = 500

        /** Tables whose committed changes must invalidate the active PagingSource (reload the window). */
        private val PAGING_TABLES = arrayOf("bookmarks", "bookmark_tags", "bookmark_body_index")

        /** Production factory. DataStore/Room wiring lives in the composition root; this builds the DB + repo. */
        fun create(
            context: Context,
            writerId: WriterId = WriterId(UUID.randomUUID().toString()),
            clock: () -> Long = { System.currentTimeMillis() },
            idGenerator: () -> String = { UUID.randomUUID().toString() },
            authorizedConnections: suspend () -> List<ConnectionId> = { emptyList() },
        ): RoomLibraryRepository {
            val database = FlowPageDatabase.create(context)
            val coordinator = LibraryWriteCoordinator(
                database = database,
                writerId = writerId,
                clock = clock,
                idGenerator = idGenerator,
                authorizedConnections = authorizedConnections,
            )
            return RoomLibraryRepository(database, coordinator)
        }
    }
}
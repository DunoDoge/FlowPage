package com.dunodoge.flowpage.core.library

import android.content.Context
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.BookmarkMetadataChange
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.CreateFolderCommand
import com.dunodoge.flowpage.core.contracts.ExistingBookmarkLocation
import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.contracts.LibraryCounts

import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.LibraryRepository
import com.dunodoge.flowpage.core.contracts.LibraryViewCounts
import com.dunodoge.flowpage.core.contracts.MoveFolderCommand
import com.dunodoge.flowpage.core.contracts.RenameFolderCommand
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.TagCount
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.toModel
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.Folder
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.ReadState as ModelReadState
import com.dunodoge.flowpage.core.model.Tag
import com.dunodoge.flowpage.core.model.TagId
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.text.LinkNormalizer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * Room-backed [LibraryRepository] (design D10 / task 7.2–7.4). Reads come straight from the DAO
 * flows (offline by construction); writes delegate to [LibraryWriteCoordinator] for transaction +
 * operationId idempotency. Pages depend only on this contract, never on a DAO.
 */
class RoomLibraryRepository internal constructor(
    private val database: FlowPageDatabase,
    private val coordinator: LibraryWriteCoordinator,
) : LibraryRepository {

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
            val matched = LibraryQueryEngine.select(snapshot.rows, snapshot.tagIdsOf, query)
            sortBookmarks(matched, query.sort).map { it.toSummary() }
        }

    /**
     * Query-scoped counts (mirrors `CollectionRepository.observeCounts(query)`): bookmark/trash counts
     * reflect the rows [observeLibrary] returns, while folder/tag totals come from the aggregate facts.
     */
    fun observeLibraryCounts(query: LibraryQuery): Flow<LibraryCounts> =
        combine(observeQuerySnapshot(), observeCounts()) { snapshot, aggregate ->
            val matched = LibraryQueryEngine.select(snapshot.rows, snapshot.tagIdsOf, query)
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
    fun observeViewCounts(query: LibraryQuery): Flow<LibraryViewCounts> =
        observeQuerySnapshot().map { snapshot ->
            LibraryQueryEngine.viewCounts(snapshot.rows, snapshot.tagIdsOf, query)
        }

    /** The committed bookmarks (active + trashed) plus their tag links, read straight from Room. */
    private data class QuerySnapshot(
        val rows: List<BookmarkEntity>,
        val tagIdsOf: Map<String, Set<String>>,
    )

    private fun observeQuerySnapshot(): Flow<QuerySnapshot> = combine(
        database.bookmarkDao().observeAll(),
        database.bookmarkTagDao().observeAllLinks(),
    ) { rows, links ->
        QuerySnapshot(
            rows = rows,
            tagIdsOf = links.groupBy({ it.bookmarkId }, { it.tagId }).mapValues { it.value.toSet() },
        )
    }

    override fun observeBookmark(id: BookmarkId): Flow<Bookmark?> =
        database.bookmarkDao().observeById(id.value).map { it?.toModel() }

    override fun observeFolders(): Flow<List<FolderNode>> =
        database.folderDao().observeAll().map { entities ->
            buildFolderTree(entities.filter { it.deletedAt == null })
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

    // endregion

    // region Mapping

    private fun BookmarkEntity.toSummary(): BookmarkSummary = BookmarkSummary(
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
    )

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
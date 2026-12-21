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
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.LibraryRepository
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

    override fun observeBookmarks(query: LibraryQuery): Flow<List<BookmarkSummary>> {
        val source = if (query.filter == LibraryFilter.TRASH) {
            database.bookmarkDao().observeTrashed()
        } else {
            database.bookmarkDao().observeActive()
        }
        val search = query.search?.takeIf { it.isNotBlank() }
        return source.map { entities ->
            val filtered = if (search == null) {
                entities
            } else {
                entities.filter {
                    it.title.contains(search, ignoreCase = true) || it.url.contains(search, ignoreCase = true)
                }
            }
            sortBookmarks(filtered, query.sort).map { it.toSummary() }
        }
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
package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SnapshotStore
import com.dunodoge.flowpage.core.contracts.SnapshotWrite
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.toModel
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId

/**
 * Room-backed [CaptureBookmarkStore] (design D06 / task 4.5). Reads the raw bookmark entity so the
 * local-only `summary` column is visible (the domain [com.dunodoge.flowpage.core.model.Bookmark] mapper
 * deliberately omits business columns), and delegates every guarded write to the single
 * [LibraryWriteCoordinator] so capture stays on the one write/outbox path (no second DAO/network route).
 */
internal class RoomCaptureBookmarkStore private constructor(
    private val database: FlowPageDatabase,
    private val coordinator: LibraryWriteCoordinator,
) : CaptureBookmarkStore {

    override suspend fun current(bookmarkId: BookmarkId): AppResult<CaptureBookmarkSnapshot?> {
        val entity = database.bookmarkDao().findById(bookmarkId.value)
        return AppResult.Success(
            entity?.let {
                CaptureBookmarkSnapshot(
                    id = bookmarkId,
                    url = NormalizedUrl.requireValid(it.url),
                    title = it.title,
                    summary = it.summary,
                    version = it.toModel().version,
                    deleted = it.deletedAt != null,
                )
            },
        )
    }

    override suspend fun applyMetadata(
        bookmarkId: BookmarkId,
        expectedVersion: VersionStamp,
        title: String?,
        summary: String?,
    ): AppResult<CaptureApplyOutcome> =
        coordinator.applyCaptureMetadata(bookmarkId, expectedVersion, title, summary)

    override suspend fun applyArticle(
        bookmarkId: BookmarkId,
        expectedVersion: VersionStamp,
        snapshot: SnapshotWrite,
        bodyText: String,
        title: String?,
    ): AppResult<CaptureApplyOutcome> =
        coordinator.applyCaptureArticle(bookmarkId, expectedVersion, snapshot, bodyText, title)

    companion object {
        /** Builds a capture store sharing the caller's database + snapshot store through one coordinator. */
        fun create(
            database: FlowPageDatabase,
            writerId: WriterId,
            clock: () -> Long = { System.currentTimeMillis() },
            idGenerator: () -> String = { java.util.UUID.randomUUID().toString() },
            snapshotStore: SnapshotStore? = null,
            authorizedConnections: suspend () -> List<ConnectionId> = { emptyList() },
        ): RoomCaptureBookmarkStore {
            val coordinator = LibraryWriteCoordinator(
                database = database,
                writerId = writerId,
                clock = clock,
                idGenerator = idGenerator,
                authorizedConnections = authorizedConnections,
                snapshotStore = snapshotStore,
            )
            return RoomCaptureBookmarkStore(database, coordinator)
        }
    }
}
package com.dunodoge.flowpage.core.library

import android.content.Context
import com.dunodoge.flowpage.core.contracts.LibraryRepository
import com.dunodoge.flowpage.core.contracts.SnapshotStore
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.database.BookmarkSortKeyBackfill
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.files.RoomSnapshotStore
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.WriterId
import java.util.UUID

/**
 * Composition-time assembly of the local data stack sharing ONE Room database and files directory:
 * library repository (with snapshot-aware purge), snapshot store, reading positions and maintenance.
 * Constructed once in the composition root; UI/tests receive these through dependency injection.
 */
class LocalDataModule private constructor(
    val database: FlowPageDatabase,
    val libraryRepository: LibraryRepository,
    val snapshotStore: SnapshotStore,
    val roomSnapshotStore: RoomSnapshotStore,
    val readingPositions: ReadingPositionRepository,
    val maintenance: LocalDataMaintenance,
) {

    /** Startup/shutdown compensation for interrupted permanent purges. Returns rows reconciled. */
    suspend fun reconcilePurgeJournalOnStart(): Int = maintenance.reconcilePurgeJournal().getOrNull() ?: 0

    /**
     * Foreground idempotent backfill of the derived ordering keys (task 5.2). Rows whose title/domain sort
     * keys are still empty (freshly migrated v2 data) get them computed via ICU4J; re-running yields zero
     * writes. Never blocks the first frame — callers launch it from a background scope.
     */
    suspend fun backfillDerivedSortKeys(): Int = BookmarkSortKeyBackfill(database).runOnce()

    companion object {
        fun create(
            context: Context,
            writerId: WriterId = WriterId(UUID.randomUUID().toString()),
            clock: () -> Long = { System.currentTimeMillis() },
            idGenerator: () -> String = { UUID.randomUUID().toString() },
            authorizedConnections: suspend () -> List<ConnectionId> = { emptyList() },
        ): LocalDataModule {
            val applicationContext = context.applicationContext
            val database = FlowPageDatabase.create(applicationContext)
            val snapshotStore = RoomSnapshotStore(database.articleSnapshotMetaDao(), applicationContext.filesDir, clock)
            val coordinator = LibraryWriteCoordinator(
                database = database,
                writerId = writerId,
                clock = clock,
                idGenerator = idGenerator,
                authorizedConnections = authorizedConnections,
                snapshotStore = snapshotStore,
            )
            val repository = RoomLibraryRepository(database, coordinator)
            val readingPositions = ReadingPositionRepository(database.readingPositionDao(), clock)
            val maintenance = LocalDataMaintenance(database, snapshotStore)
            return LocalDataModule(
                database = database,
                libraryRepository = repository,
                snapshotStore = snapshotStore,
                roomSnapshotStore = snapshotStore,
                readingPositions = readingPositions,
                maintenance = maintenance,
            )
        }
    }
}
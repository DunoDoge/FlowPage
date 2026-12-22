package com.dunodoge.flowpage.core.library

import android.content.Context
import com.dunodoge.flowpage.core.contracts.BatchWriteRepository
import com.dunodoge.flowpage.core.contracts.LibraryRepository
import com.dunodoge.flowpage.core.contracts.OrganizerRepository
import com.dunodoge.flowpage.core.contracts.SnapshotStore
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.database.BookmarkSortKeyBackfill
import com.dunodoge.flowpage.core.database.BodyIndexBackfill
import com.dunodoge.flowpage.core.database.BodyIndexBackfillReport
import com.dunodoge.flowpage.core.database.BodyTextProvider
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.files.RoomSnapshotStore
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.CoroutineScope
import java.util.UUID

/**
 * Composition-time assembly of the local data stack sharing ONE Room database and files directory:
 * library repository (with snapshot-aware purge), snapshot store, reading positions and maintenance.
 * Constructed once in the composition root; UI/tests receive these through dependency injection.
 */
class LocalDataModule private constructor(
    val database: FlowPageDatabase,
    val libraryRepository: LibraryRepository,
    val libraryFeed: LibraryPagingFeed,
    val batchRepository: BatchWriteRepository,
    val organizerRepository: OrganizerRepository,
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

    /**
     * Foreground body-index backfill wiring point (task 5.3 / design D09 / L12): runs one idempotent pass
     * that indexes active bookmarks whose snapshot is available but whose body index is missing or stale.
     * The [provider] that turns a snapshot into text-only body content is supplied by the reader/snapshot
     * stack (7.x); this module owns only the schedule/run plumbing so metadata search stays available while
     * the body index fills in. Re-running yields zero writes; a single failed item never blocks the others.
     */
    suspend fun backfillBodyIndex(provider: BodyTextProvider): BodyIndexBackfillReport =
        BodyIndexBackfill(database, provider).runOnce()

    /** Fire-and-forget variant for the composition root to launch from a background scope after first paint. */
    fun scheduleBodyIndexBackfill(scope: CoroutineScope, provider: BodyTextProvider) {
        BodyIndexBackfill(database, provider).schedule(scope)
    }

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
                libraryFeed = repository,
                batchRepository = repository,
                organizerRepository = repository,
                snapshotStore = snapshotStore,
                roomSnapshotStore = snapshotStore,
                readingPositions = readingPositions,
                maintenance = maintenance,
            )
        }
    }
}
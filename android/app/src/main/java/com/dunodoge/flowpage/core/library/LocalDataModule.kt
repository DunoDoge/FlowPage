package com.dunodoge.flowpage.core.library

import android.content.Context
import com.dunodoge.flowpage.core.contracts.BatchWriteRepository
import com.dunodoge.flowpage.core.contracts.LibraryRepository
import com.dunodoge.flowpage.core.contracts.OrganizerRepository
import com.dunodoge.flowpage.core.contracts.ReaderRepository
import com.dunodoge.flowpage.core.contracts.SnapshotStore
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.database.ArticleSnapshotMetaDao
import com.dunodoge.flowpage.core.database.BookmarkDao
import com.dunodoge.flowpage.core.database.BookmarkSortKeyBackfill
import com.dunodoge.flowpage.core.database.BodyIndexBackfill
import com.dunodoge.flowpage.core.database.BodyIndexBackfillReport
import com.dunodoge.flowpage.core.database.BodyTextProvider
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.files.RoomSnapshotStore
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.SnapshotStatus
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.reader.BookmarkReadStatus
import com.dunodoge.flowpage.core.reader.BookmarkReaderSource
import com.dunodoge.flowpage.core.reader.BookmarkVersionSource
import com.dunodoge.flowpage.core.reader.DefaultReaderRepository
import com.dunodoge.flowpage.core.reader.FileSnapshotParser
import com.dunodoge.flowpage.core.reader.PositionReader
import com.dunodoge.flowpage.core.reader.PositionWriter
import com.dunodoge.flowpage.core.reader.ReaderCapabilitySource
import com.dunodoge.flowpage.core.reader.SnapshotMetaStatus
import com.dunodoge.flowpage.core.reader.SnapshotReaderSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * Composition-time assembly of the local data stack sharing ONE Room database and files directory:
 * library repository (with snapshot-aware purge), snapshot store, reading positions, reader repository
 * (plus its body-fetch capability and version ports) and maintenance. Constructed once in the
 * composition root; UI/tests receive these through DI.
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
    val readerRepository: ReaderRepository,
    /** Current version of a live bookmark for reader body fetch (task 7.3 / R02). */
    val bookmarkVersionSource: BookmarkVersionSource,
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
            /**
             * Body-fetch capability of the reader (task 7.3 / R27). The default answers false so a stack
             * assembled without a verified extraction provider offers OPEN_ORIGINAL only — never a fetch
             * action it cannot honour.
             */
            readerCapabilities: ReaderCapabilitySource = ReaderCapabilitySource { false },
        ): LocalDataModule {
            val applicationContext = context.applicationContext
            val database = FlowPageDatabase.create(applicationContext)
            val filesDir = applicationContext.filesDir
            val snapshotStore = RoomSnapshotStore(database.articleSnapshotMetaDao(), filesDir, clock)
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
            // FileSnapshotParser rootDir MUST equal filesDir: RoomSnapshotStore writes relative
            // "snapshots/<id>.txt" paths under it, and the parser reads the same paths back.
            val snapshotParser = FileSnapshotParser(filesDir)
            val readerRepository = DefaultReaderRepository(
                bookmarkSource = RoomBookmarkReaderSource(database.bookmarkDao()),
                capabilities = readerCapabilities,
                snapshotSource = RoomSnapshotReaderSource(database.articleSnapshotMetaDao(), snapshotStore),
                parser = snapshotParser,
                positionReader = PositionReader { id -> readingPositions.get(id) },
                positionWriter = PositionWriter { position -> readingPositions.savePosition(position) },
            )
            val maintenance = LocalDataMaintenance(database, snapshotStore, applicationContext.cacheDir)
            return LocalDataModule(
                database = database,
                libraryRepository = repository,
                libraryFeed = repository,
                batchRepository = repository,
                organizerRepository = repository,
                snapshotStore = snapshotStore,
                roomSnapshotStore = snapshotStore,
                readingPositions = readingPositions,
                readerRepository = readerRepository,
                bookmarkVersionSource = RoomBookmarkVersionSource(database.bookmarkDao()),
                maintenance = maintenance,
            )
        }
    }
}

/** Room adapter: bookmark existence/deletion from the single bookmarks table. */
private class RoomBookmarkReaderSource(
    private val dao: BookmarkDao,
) : BookmarkReaderSource {

    override fun observeStatus(bookmarkId: BookmarkId) =
        dao.observeById(bookmarkId.value).map { entity ->
            entity?.let { BookmarkReadStatus(deleted = it.deletedAt != null, url = it.url) }
        }
}

/** Room adapter: current version of a live bookmark; null when the row is missing or soft-deleted. */
private class RoomBookmarkVersionSource(
    private val dao: BookmarkDao,
) : BookmarkVersionSource {

    override suspend fun currentVersion(bookmarkId: BookmarkId): VersionStamp? =
        dao.findById(bookmarkId.value)
            ?.takeIf { it.deletedAt == null }
            ?.let { VersionStamp(modifiedAt = it.modifiedAt, rev = it.rev, writerId = WriterId(it.writerId)) }
}

/** Room adapter: snapshot metadata state + a fresh, re-verifying open through the snapshot store. */
private class RoomSnapshotReaderSource(
    private val dao: ArticleSnapshotMetaDao,
    private val store: SnapshotStore,
) : SnapshotReaderSource {

    override fun observeMeta(bookmarkId: BookmarkId) =
        dao.observeByBookmark(bookmarkId.value).map { entity ->
            when (entity?.status) {
                null -> SnapshotMetaStatus.ABSENT
                SnapshotStatus.MISSING -> SnapshotMetaStatus.MISSING
                SnapshotStatus.CORRUPT -> SnapshotMetaStatus.CORRUPT
                SnapshotStatus.AVAILABLE -> SnapshotMetaStatus.AVAILABLE
            }
        }

    override suspend fun open(bookmarkId: BookmarkId) = store.open(bookmarkId)
}
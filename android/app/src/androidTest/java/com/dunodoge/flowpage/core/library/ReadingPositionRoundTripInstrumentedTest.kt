package com.dunodoge.flowpage.core.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.contracts.SnapshotWrite
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.files.RoomSnapshotStore
import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.LocatorType
import com.dunodoge.flowpage.core.model.ReadingPosition
import com.dunodoge.flowpage.core.model.SnapshotDocument
import com.dunodoge.flowpage.core.model.SnapshotStatus
import com.dunodoge.flowpage.core.reader.BookmarkReadStatus
import com.dunodoge.flowpage.core.reader.BookmarkReaderSource
import com.dunodoge.flowpage.core.reader.DefaultReaderRepository
import com.dunodoge.flowpage.core.reader.FileSnapshotParser
import com.dunodoge.flowpage.core.reader.PositionReader
import com.dunodoge.flowpage.core.reader.PositionWriter
import com.dunodoge.flowpage.core.reader.ReaderCapabilitySource
import com.dunodoge.flowpage.core.reader.SnapshotMetaStatus
import com.dunodoge.flowpage.core.reader.SnapshotReaderSource
import com.dunodoge.flowpage.core.reader.SnapshotWireWriter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * Reader 7.2 device test: real in-memory Room + [RoomSnapshotStore] + [FileSnapshotParser] +
 * [DefaultReaderRepository] together. Covers structured-snapshot read-back, full-anchor per-bookmark
 * position round-trip, Content/Gone observation, and the R10 no-outbox whitelist assertion.
 */
@RunWith(AndroidJUnit4::class)
class ReadingPositionRoundTripInstrumentedTest {

    private lateinit var database: FlowPageDatabase
    private lateinit var root: File
    private lateinit var store: RoomSnapshotStore
    private lateinit var parser: FileSnapshotParser
    private lateinit var positions: ReadingPositionRepository
    private lateinit var reader: DefaultReaderRepository
    private var now = 1_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        root = File(context.cacheDir, "reader-7.2-${UUID.randomUUID()}").apply { mkdirs() }
        store = RoomSnapshotStore(database.articleSnapshotMetaDao(), root, { now++ })
        parser = FileSnapshotParser(root)
        positions = ReadingPositionRepository(database.readingPositionDao(), { now++ })
        reader = DefaultReaderRepository(
            bookmarkSource = object : BookmarkReaderSource {
                override fun observeStatus(bookmarkId: BookmarkId) =
                    database.bookmarkDao().observeById(bookmarkId.value).map { entity ->
                        entity?.let { BookmarkReadStatus(deleted = it.deletedAt != null, url = it.url) }
                    }
            },
            snapshotSource = object : SnapshotReaderSource {
                override fun observeMeta(bookmarkId: BookmarkId) =
                    database.articleSnapshotMetaDao().observeByBookmark(bookmarkId.value).map { entity ->
                        when (entity?.status) {
                            null -> SnapshotMetaStatus.ABSENT
                            SnapshotStatus.MISSING -> SnapshotMetaStatus.MISSING
                            SnapshotStatus.CORRUPT -> SnapshotMetaStatus.CORRUPT
                            SnapshotStatus.AVAILABLE -> SnapshotMetaStatus.AVAILABLE
                        }
                    }

                override suspend fun open(bookmarkId: BookmarkId) = store.open(bookmarkId)
            },
            capabilities = ReaderCapabilitySource { false },
            parser = parser,
            positionReader = PositionReader { id -> positions.get(id) },
            positionWriter = PositionWriter { position -> positions.savePosition(position) },
        )
    }

    @After
    fun tearDown() {
        database.close()
        root.deleteRecursively()
    }

    private suspend fun seedBookmark(id: String) {
        database.bookmarkDao().insert(
            BookmarkEntity(
                id = id,
                url = "https://example.com/$id",
                title = id,
                folderId = null,
                rev = 1L,
                modifiedAt = now,
                writerId = "test-writer",
                deletedAt = null,
                purgeAfter = null,
            ),
        )
    }

    private suspend fun writeStructuredSnapshot(id: String, body: String): SnapshotDocument {
        seedBookmark(id)
        val bookmarkId = BookmarkId(id)
        val bytes = SnapshotWireWriter.write(bookmarkId, "Title $id", body)
        store.write(SnapshotWrite(bookmarkId, SnapshotDocument.CURRENT_SCHEMA_VERSION, bytes))
        val handle = store.open(bookmarkId).getOrNull()!!
        return (parser.parse(handle) as AppResult.Success<SnapshotDocument>).value
    }

    @Test
    fun structuredSnapshotRoundTripsThroughParser() = runBlocking {
        val document = writeStructuredSnapshot("bm-read", "Alpha.\n\nBeta.\n\nGamma.")

        val paragraphs = document.blocks.filterIsInstance<ArticleBlock.Paragraph>()
        assertEquals(listOf("Alpha.", "Beta.", "Gamma."), paragraphs.map { it.content.text })
        assertEquals(listOf("p1", "p2", "p3"), paragraphs.map { it.blockKey })
    }

    @Test
    fun twoBookmarksKeepIndependentFullyAnchoredPositions() = runBlocking {
        val first = writeStructuredSnapshot("bm-a", "one\n\ntwo\n\nthree")
        val second = writeStructuredSnapshot("bm-b", "x\n\ny\n\nz")

        val positionA = ReadingPosition(
            bookmarkId = BookmarkId("bm-a"),
            locatorType = LocatorType.UNSPECIFIED,
            locatorValue = "",
            updatedAt = 111L,
            snapshotHash = first.contentHash,
            blockKey = "p2",
            blockOrdinal = 1,
            textOffset = 2,
        )
        val positionB = ReadingPosition(
            bookmarkId = BookmarkId("bm-b"),
            locatorType = LocatorType.UNSPECIFIED,
            locatorValue = "",
            updatedAt = 222L,
            snapshotHash = second.contentHash,
            blockKey = "p1",
            blockOrdinal = 0,
            textOffset = 1,
        )

        assertTrue(positions.savePosition(positionA) is AppResult.Success)
        assertTrue(positions.savePosition(positionB) is AppResult.Success)

        // Every anchor field must survive the Room round-trip, per bookmark, independently.
        assertEquals(positionA, positions.get(BookmarkId("bm-a")))
        assertEquals(positionB, positions.get(BookmarkId("bm-b")))
    }

    @Test
    fun observeReaderReturnsContentWithStoredAnchorThenGoneAfterSoftDelete() = runBlocking {
        val document = writeStructuredSnapshot("bm-live", "hello\n\nworld")
        val stored = ReadingPosition(
            bookmarkId = BookmarkId("bm-live"),
            locatorType = LocatorType.UNSPECIFIED,
            locatorValue = "",
            updatedAt = 333L,
            snapshotHash = document.contentHash,
            blockKey = "p2",
            blockOrdinal = 1,
            textOffset = 3,
        )
        positions.savePosition(stored)

        val content = reader.observeReader(BookmarkId("bm-live")).first()
        assertTrue("expected Content but was $content", content is ReaderState.Content)
        assertEquals(document, (content as ReaderState.Content).document)
        assertEquals(stored, content.position)

        val current = database.bookmarkDao().findById("bm-live")!!
        database.bookmarkDao().update(current.copy(deletedAt = now, purgeAfter = now + 1000))

        val gone = reader.observeReader(BookmarkId("bm-live")).first()
        assertTrue("deleted bookmark must observe as Gone but was $gone", gone is ReaderState.Gone)
    }

    @Test
    fun savingPositionWritesNoOutboxAndNoRemotePayload() = runBlocking {
        writeStructuredSnapshot("bm-quiet", "body")
        val outboxBefore = database.outboxDao().all().size

        positions.savePosition(
            ReadingPosition(
                bookmarkId = BookmarkId("bm-quiet"),
                locatorType = LocatorType.UNSPECIFIED,
                locatorValue = "",
                updatedAt = 444L,
                snapshotHash = "hash",
                blockKey = "p1",
                blockOrdinal = 0,
                textOffset = 1,
            ),
        )

        // R10: a local position save must not enqueue any sync/outbox row (no remote payload carries it).
        assertEquals(outboxBefore, database.outboxDao().all().size)
        assertEquals(0, database.outboxDao().all().size)
    }
}
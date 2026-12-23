package com.dunodoge.flowpage.core.reader

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ReaderAction
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.contracts.SnapshotHandle
import com.dunodoge.flowpage.core.contracts.SnapshotParser
import com.dunodoge.flowpage.core.contracts.SnapshotUnavailableReason
import com.dunodoge.flowpage.core.contracts.fake.FakeSnapshotParser
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.LocatorType
import com.dunodoge.flowpage.core.model.ReadingPosition
import com.dunodoge.flowpage.core.model.SnapshotDocument
import com.dunodoge.flowpage.core.model.SnapshotId
import com.dunodoge.flowpage.core.model.TextContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reader 7.2 / matrix R05 + R08 + R10 + R11: [DefaultReaderRepository] state matrix, per-bookmark
 * monotonic generation, local-only position save, and local snapshot retry.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DefaultReaderRepositoryTest {

    private val bookmark = BookmarkId("b1")
    private val bookmarkUrl = "https://example.com/article"

    private class FakeBookmarkSource(private val flow: MutableStateFlow<BookmarkReadStatus?>) : BookmarkReaderSource {
        override fun observeStatus(bookmarkId: BookmarkId): Flow<BookmarkReadStatus?> = flow
    }

    private class FakeSnapshotSource(
        private val meta: MutableStateFlow<SnapshotMetaStatus>,
        var openResult: AppResult<SnapshotHandle>,
    ) : SnapshotReaderSource {
        override fun observeMeta(bookmarkId: BookmarkId): Flow<SnapshotMetaStatus> = meta
        override suspend fun open(bookmarkId: BookmarkId): AppResult<SnapshotHandle> = openResult
    }

    private fun handle() = SnapshotHandle(bookmark, "snapshots/b1.txt", 1, "hash", 10L)

    private fun document(): SnapshotDocument = SnapshotDocument(
        schemaVersion = SnapshotDocument.CURRENT_SCHEMA_VERSION,
        snapshotId = SnapshotId("snap-1"),
        bookmarkId = bookmark,
        contentHash = "hash",
        title = "T",
        blocks = listOf(ArticleBlock.Paragraph("p1", TextContent("body"))),
    )

    private class RecordingWriter : PositionWriter {
        val saved = ArrayList<ReadingPosition>()
        override suspend fun save(position: ReadingPosition): AppResult<Unit> {
            saved.add(position)
            return AppResult.Success(Unit)
        }
    }

    private fun repository(
        bookmarkFlow: MutableStateFlow<BookmarkReadStatus?> =
            MutableStateFlow(BookmarkReadStatus(deleted = false, url = bookmarkUrl)),
        capabilities: ReaderCapabilitySource = ReaderCapabilitySource { false },
        metaFlow: MutableStateFlow<SnapshotMetaStatus> = MutableStateFlow(SnapshotMetaStatus.ABSENT),
        openResult: AppResult<SnapshotHandle> = AppResult.Failure(AppError(AppErrorCode.SNAPSHOT_MISSING)),
        parser: FakeSnapshotParser = FakeSnapshotParser(),
        position: ReadingPosition? = null,
        writer: RecordingWriter = RecordingWriter(),
    ): DefaultReaderRepository = DefaultReaderRepository(
        bookmarkSource = FakeBookmarkSource(bookmarkFlow),
        capabilities = capabilities,
        snapshotSource = FakeSnapshotSource(metaFlow, openResult),
        parser = parser,
        positionReader = PositionReader { position },
        positionWriter = writer,
    )

    @Test
    fun missingBookmarkIsGone() = runTest {
        val state = repository(bookmarkFlow = MutableStateFlow(null)).observeReader(bookmark).first()

        assertTrue(state is ReaderState.Gone)
        assertEquals(bookmark, state.bookmarkId)
    }

    @Test
    fun softDeletedBookmarkIsGone() = runTest {
        val state = repository(bookmarkFlow = MutableStateFlow(BookmarkReadStatus(deleted = true, url = bookmarkUrl)))
            .observeReader(bookmark).first()

        assertTrue(state is ReaderState.Gone)
    }

    @Test
    fun absentOrMissingMetaIsNoSnapshotWithOriginalAction() = runTest {
        for (meta in listOf(SnapshotMetaStatus.ABSENT, SnapshotMetaStatus.MISSING)) {
            val state = repository(metaFlow = MutableStateFlow(meta)).observeReader(bookmark).first()
            assertTrue("expected NoSnapshot for $meta", state is ReaderState.NoSnapshot)
            assertEquals(setOf(ReaderAction.OPEN_ORIGINAL), (state as ReaderState.NoSnapshot).availableActions)
        }
    }

    @Test
    fun corruptMetaIsUnavailableCorrupt() = runTest {
        val state = repository(metaFlow = MutableStateFlow(SnapshotMetaStatus.CORRUPT))
            .observeReader(bookmark).first()

        assertEquals(
            SnapshotUnavailableReason.CORRUPT,
            (state as ReaderState.Unavailable).reason,
        )
    }

    @Test
    fun parseUnsupportedSchemaIsUnavailableUnsupported() = runTest {
        val parser = FakeSnapshotParser(AppResult.Failure(AppError(AppErrorCode.UNSUPPORTED_SCHEMA)))
        val state = repository(
            metaFlow = MutableStateFlow(SnapshotMetaStatus.AVAILABLE),
            openResult = AppResult.Success(handle()),
            parser = parser,
        ).observeReader(bookmark).first()

        assertEquals(
            SnapshotUnavailableReason.UNSUPPORTED_SCHEMA,
            (state as ReaderState.Unavailable).reason,
        )
    }

    @Test
    fun parseCorruptIsUnavailableCorrupt() = runTest {
        val parser = FakeSnapshotParser(AppResult.Failure(AppError(AppErrorCode.SNAPSHOT_CORRUPT)))
        val state = repository(
            metaFlow = MutableStateFlow(SnapshotMetaStatus.AVAILABLE),
            openResult = AppResult.Success(handle()),
            parser = parser,
        ).observeReader(bookmark).first()

        assertEquals(SnapshotUnavailableReason.CORRUPT, (state as ReaderState.Unavailable).reason)
    }

    @Test
    fun openMissingDowngradesToNoSnapshot() = runTest {
        val state = repository(
            metaFlow = MutableStateFlow(SnapshotMetaStatus.AVAILABLE),
            openResult = AppResult.Failure(AppError(AppErrorCode.SNAPSHOT_MISSING)),
            parser = FakeSnapshotParser(AppResult.Success(document())),
        ).observeReader(bookmark).first()

        assertTrue(state is ReaderState.NoSnapshot)
    }

    @Test
    fun availableSnapshotParsesToContentWithRawStoredPosition() = runTest {
        val stored = ReadingPosition(
            bookmarkId = bookmark,
            locatorType = LocatorType.UNSPECIFIED,
            locatorValue = "",
            updatedAt = 42L,
            snapshotHash = "hash",
            blockKey = "p1",
            blockOrdinal = 0,
            textOffset = 3,
        )
        val state = repository(
            metaFlow = MutableStateFlow(SnapshotMetaStatus.AVAILABLE),
            openResult = AppResult.Success(handle()),
            parser = FakeSnapshotParser(AppResult.Success(document())),
            position = stored,
        ).observeReader(bookmark).first()

        val content = state as ReaderState.Content
        assertEquals(document(), content.document)
        assertEquals("repository must pass the raw anchored position through untouched", stored, content.position)
    }

    @Test
    fun generationIncreasesOnEveryEmission() = runTest {
        val repo = repository(
            metaFlow = MutableStateFlow(SnapshotMetaStatus.AVAILABLE),
            openResult = AppResult.Success(handle()),
            parser = FakeSnapshotParser(AppResult.Success(document())),
        )

        val first = repo.observeReader(bookmark).first()
        val second = repo.observeReader(bookmark).first()

        assertTrue("each emission must carry a newer generation", second.generation > first.generation)
    }

    @Test
    fun savePositionDelegatesToLocalWriterWithoutRemoteChannel() = runTest {
        val writer = RecordingWriter()
        val repo = repository(writer = writer)
        val position = ReadingPosition(
            bookmarkId = bookmark,
            locatorType = LocatorType.UNSPECIFIED,
            locatorValue = "",
            updatedAt = 7L,
            snapshotHash = "hash",
            blockKey = "p1",
            blockOrdinal = 0,
            textOffset = 2,
        )

        val result = repo.savePosition(position)

        assertTrue(result is AppResult.Success)
        assertEquals(listOf(position), writer.saved)
    }

    @Test
    fun retrySnapshotReopensAndParsesLocally() = runTest {
        val parser = FakeSnapshotParser(AppResult.Success(document()))
        val repo = repository(
            metaFlow = MutableStateFlow(SnapshotMetaStatus.AVAILABLE),
            openResult = AppResult.Success(handle()),
            parser = parser,
        )

        assertTrue(repo.retrySnapshot(bookmark) is AppResult.Success)
        assertEquals(1, parser.calls)

        parser.result = AppResult.Failure(AppError(AppErrorCode.SNAPSHOT_CORRUPT))
        val failed = repo.retrySnapshot(bookmark)
        assertTrue(failed is AppResult.Failure)
        assertEquals(AppErrorCode.SNAPSHOT_CORRUPT, (failed as AppResult.Failure).error.code)
    }

    @Test
    fun obsoleteParseDoesNotSurfaceAfterNewerState() = runTest {
        // R05: while an in-flight parse for the previous state is still suspended, a newer upstream state
        // (AVAILABLE → CORRUPT) must cancel that parse; the stale Content must never be emitted.
        val meta = MutableStateFlow(SnapshotMetaStatus.AVAILABLE)
        val gate = CompletableDeferred<Unit>()
        val slowParser = object : SnapshotParser {
            override suspend fun parse(handle: SnapshotHandle): AppResult<SnapshotDocument> {
                gate.await()
                return AppResult.Success(document())
            }
        }
        val repo = DefaultReaderRepository(
            bookmarkSource = FakeBookmarkSource(
                MutableStateFlow(BookmarkReadStatus(deleted = false, url = bookmarkUrl)),
            ),
            capabilities = ReaderCapabilitySource { false },
            snapshotSource = FakeSnapshotSource(meta, AppResult.Success(handle())),
            parser = slowParser,
            positionReader = PositionReader { null },
            positionWriter = RecordingWriter(),
        )
        val received = ArrayList<ReaderState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repo.observeReader(bookmark).collect { received.add(it) }
        }
        runCurrent()
        // The AVAILABLE parse is now blocked on the gate; switch to CORRUPT so flatMapLatest cancels it.
        meta.value = SnapshotMetaStatus.CORRUPT
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertTrue(
            "the newer CORRUPT state must be observed, got $received",
            received.any { it is ReaderState.Unavailable },
        )
        assertFalse(
            "a cancelled stale parse must never surface Content, got $received",
            received.any { it is ReaderState.Content },
        )
    }

    @Test
    fun noSnapshotOffersFetchOnlyWhenAProviderCoversTheHost() = runTest {
        val asked = ArrayList<String>()
        val repo = repository(
            capabilities = ReaderCapabilitySource { url ->
                asked.add(url)
                url == bookmarkUrl
            },
        )

        val state = repo.observeReader(bookmark).first() as ReaderState.NoSnapshot

        assertEquals(setOf(ReaderAction.OPEN_ORIGINAL, ReaderAction.FETCH_SNAPSHOT), state.availableActions)
        assertEquals("the capability question must use the bookmark's own URL", listOf(bookmarkUrl), asked)
    }

    @Test
    fun unregisteredHostKeepsNoSnapshotOriginalOnly() = runTest {
        val state = repository(capabilities = ReaderCapabilitySource { url -> url != bookmarkUrl })
            .observeReader(bookmark).first() as ReaderState.NoSnapshot

        assertEquals(
            "an unregistered/unverified host must not offer FETCH_SNAPSHOT (R27)",
            setOf(ReaderAction.OPEN_ORIGINAL),
            state.availableActions,
        )
    }
}
package com.dunodoge.flowpage.feature.reader

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CaptureKind
import com.dunodoge.flowpage.core.contracts.CaptureOutcome
import com.dunodoge.flowpage.core.contracts.CaptureUseCase
import com.dunodoge.flowpage.core.contracts.ReaderAction
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.contracts.SnapshotUnavailableReason
import com.dunodoge.flowpage.core.contracts.fake.FakeReaderRepository
import com.dunodoge.flowpage.core.contracts.fake.FakeSettingsRepository
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ImageContent
import com.dunodoge.flowpage.core.model.ImageId
import com.dunodoge.flowpage.core.model.LocatorType
import com.dunodoge.flowpage.core.model.ReaderTheme
import com.dunodoge.flowpage.core.model.ReadingPosition
import com.dunodoge.flowpage.core.model.ReadingSettings
import com.dunodoge.flowpage.core.model.SnapshotDocument
import com.dunodoge.flowpage.core.model.SnapshotId
import com.dunodoge.flowpage.core.model.TextContent
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.reader.ArticleFetchUseCase
import com.dunodoge.flowpage.core.reader.BookmarkVersionSource
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * JVM tests for [ReaderViewModel] (tasks 7.4 / 7.5, design D12, matrix R02/R03/R05/R17).
 *
 * Verifies that the ViewModel exposes the repository state verbatim (Content document + raw position,
 * NoSnapshot actions, distinct Unavailable reasons, Gone), drops a strictly older generation so a stale
 * result cannot overwrite a newer state (R05), and turns fetch/retry results into honest messages instead
 * of fabricated success (R02/R03).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderViewModelTest {

    private val bookmark = BookmarkId("b1")

    private lateinit var reader: FakeReaderRepository
    private lateinit var settings: FakeSettingsRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        reader = FakeReaderRepository()
        settings = FakeSettingsRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun document(title: String = "文章标题"): SnapshotDocument = SnapshotDocument(
        schemaVersion = SnapshotDocument.CURRENT_SCHEMA_VERSION,
        snapshotId = SnapshotId("snap-1"),
        bookmarkId = bookmark,
        contentHash = "hash",
        title = title,
        blocks = listOf(ArticleBlock.Paragraph("p1", TextContent("正文"))),
    )

    private fun content(generation: Long, position: ReadingPosition? = null): ReaderState =
        ReaderState.Content(bookmark, generation, document(), position)

    private fun noSnapshot(generation: Long, actions: Set<ReaderAction>): ReaderState =
        ReaderState.NoSnapshot(bookmark, generation, actions)

    private fun articleFetch(outcome: AppResult<CaptureOutcome> = AppResult.Success(CaptureOutcome.Pending)) =
        ArticleFetchUseCase(
            versionSource = BookmarkVersionSource { VersionStamp(1L, 1L, WriterId("w")) },
            capture = object : CaptureUseCase {
                override suspend fun capture(
                    bookmarkId: BookmarkId,
                    expectedVersion: VersionStamp,
                    kind: CaptureKind,
                ): AppResult<CaptureOutcome> = outcome
            },
        )

    private fun viewModel(
        fetch: ArticleFetchUseCase = articleFetch(),
        clock: () -> Long = { 1_000L },
    ) = ReaderViewModel(bookmark, reader, fetch, settings, clock)

    private fun twoParagraphDocument(): SnapshotDocument = document().copy(
        blocks = listOf(
            ArticleBlock.Paragraph("p1", TextContent("第一段")),
            ArticleBlock.Paragraph("p2", TextContent("第二段正文")),
        ),
    )

    private fun storedPosition(
        snapshotHash: String?,
        blockKey: String?,
        blockOrdinal: Int = 0,
        textOffset: Int = 0,
    ) = ReadingPosition(
        bookmarkId = bookmark,
        locatorType = LocatorType.UNSPECIFIED,
        locatorValue = "",
        updatedAt = 1L,
        snapshotHash = snapshotHash,
        blockKey = blockKey,
        blockOrdinal = blockOrdinal,
        textOffset = textOffset,
    )

    @Test
    fun contentStateCarriesDocumentAndRawPosition() = runTest {
        val position = ReadingPosition(
            bookmarkId = bookmark,
            locatorType = LocatorType.UNSPECIFIED,
            locatorValue = "",
            updatedAt = 3L,
            snapshotHash = "hash",
            blockKey = "p1",
            blockOrdinal = 0,
            textOffset = 1,
        )
        reader.seed(content(1, position))

        val state = viewModel().state.value

        val content = state as ReaderState.Content
        assertEquals(document(), content.document)
        assertEquals("the raw anchored position must pass through for 7.6 restore", position, content.position)
    }

    @Test
    fun noSnapshotActionsArePassedThroughUnchanged() = runTest {
        reader.seed(noSnapshot(1, setOf(ReaderAction.OPEN_ORIGINAL, ReaderAction.FETCH_SNAPSHOT)))

        val both = viewModel().state.value as ReaderState.NoSnapshot
        assertEquals(setOf(ReaderAction.OPEN_ORIGINAL, ReaderAction.FETCH_SNAPSHOT), both.availableActions)

        // R27: when the data layer offers no fetch, the ViewModel must not add one.
        reader.seed(noSnapshot(2, setOf(ReaderAction.OPEN_ORIGINAL)))
        val originalOnly = viewModel().state.value as ReaderState.NoSnapshot
        assertEquals(setOf(ReaderAction.OPEN_ORIGINAL), originalOnly.availableActions)
    }

    @Test
    fun unavailableReasonsStayDistinct() = runTest {
        reader.seed(
            ReaderState.Unavailable(bookmark, 1, SnapshotUnavailableReason.CORRUPT),
        )
        val vm = viewModel()
        assertEquals(SnapshotUnavailableReason.CORRUPT, (vm.state.value as ReaderState.Unavailable).reason)

        reader.seed(
            ReaderState.Unavailable(bookmark, 2, SnapshotUnavailableReason.UNSUPPORTED_SCHEMA),
        )
        assertEquals(
            SnapshotUnavailableReason.UNSUPPORTED_SCHEMA,
            (vm.state.value as ReaderState.Unavailable).reason,
        )
    }

    @Test
    fun goneStateIsExposedWithoutContent() = runTest {
        reader.seed(ReaderState.Gone(bookmark, 1))

        assertTrue(viewModel().state.value is ReaderState.Gone)
    }

    @Test
    fun staleOlderGenerationDoesNotOverwriteNewerContent() = runTest {
        reader.seed(content(5))
        val vm = viewModel()
        assertTrue(vm.state.value is ReaderState.Content)

        // A delayed result for an older generation must be dropped (R05).
        reader.seed(noSnapshot(4, setOf(ReaderAction.OPEN_ORIGINAL)))

        val state = vm.state.value
        assertTrue("stale generation must not replace Content, was $state", state is ReaderState.Content)
        assertEquals(5L, state.generation)
    }

    @Test
    fun retryRefreshesAndSurfacesRecoveredContent() = runTest {
        reader.seed(
            ReaderState.Unavailable(bookmark, 1, SnapshotUnavailableReason.CORRUPT),
        )
        reader.retryState = content(9)
        val vm = viewModel()

        vm.retrySnapshot()

        assertEquals(FeedbackKind.INFO, vm.message.value?.kind)
        assertTrue("a successful retry re-reads and shows the recovered body", vm.state.value is ReaderState.Content)
    }

    @Test
    fun retryFailureKeepsStateAndSurfacesError() = runTest {
        reader.seed(
            ReaderState.Unavailable(bookmark, 1, SnapshotUnavailableReason.CORRUPT),
        )
        reader.retryResult = AppResult.Failure(AppError(AppErrorCode.SNAPSHOT_CORRUPT))
        val vm = viewModel()

        vm.retrySnapshot()

        assertTrue(vm.state.value is ReaderState.Unavailable)
        assertEquals(FeedbackKind.WARNING, vm.message.value?.kind)
    }

    @Test
    fun unsupportedFetchShowsWarningAndKeepsEmptyState() = runTest {
        reader.seed(noSnapshot(1, setOf(ReaderAction.OPEN_ORIGINAL, ReaderAction.FETCH_SNAPSHOT)))
        val vm = viewModel(articleFetch(AppResult.Success(CaptureOutcome.Unsupported(AppErrorCode.UNSUPPORTED_SCHEMA))))

        vm.fetchArticle()

        val message = vm.message.value
        assertNotNull(message)
        assertEquals(FeedbackKind.WARNING, message!!.kind)
        assertTrue(message.text.contains("尚未支持"))
        assertTrue("no fabricated content after Unsupported", vm.state.value is ReaderState.NoSnapshot)
        assertEquals(false, vm.fetching.value)
    }

    @Test
    fun failedFetchSurfacesErrorKindAndLeavesStateUntouched() = runTest {
        reader.seed(noSnapshot(1, setOf(ReaderAction.OPEN_ORIGINAL, ReaderAction.FETCH_SNAPSHOT)))
        val vm = viewModel(
            articleFetch(AppResult.Success(CaptureOutcome.Failed(AppError(AppErrorCode.AUTHENTICATION_FAILED)))),
        )

        vm.fetchArticle()

        assertEquals(FeedbackKind.ERROR, vm.message.value?.kind)
        assertTrue(vm.state.value is ReaderState.NoSnapshot)
    }

    @Test
    fun capturedFetchProducesNoMessageAndAwaitsObservedState() = runTest {
        reader.seed(noSnapshot(1, setOf(ReaderAction.OPEN_ORIGINAL, ReaderAction.FETCH_SNAPSHOT)))
        val updated = VersionStamp(2L, 2L, WriterId("w"))
        val vm = viewModel(articleFetch(AppResult.Success(CaptureOutcome.Captured(CaptureKind.ARTICLE, updated))))

        vm.fetchArticle()

        // The refreshed body must arrive through observeReader, never as a fabricated success banner.
        assertNull("a captured body must arrive through the observed state", vm.message.value)
        assertTrue(vm.state.value is ReaderState.NoSnapshot)
        assertEquals(false, vm.fetching.value)
    }

    @Test
    fun exactPositionResolvesExactAnchorWithoutHint() = runTest {
        reader.seed(ReaderState.Content(bookmark, 1, twoParagraphDocument(), storedPosition("hash", "p2", textOffset = 2)))

        val restore = viewModel().restore.value

        assertEquals(ReaderRestore("p2", 2, adjusted = false), restore)
    }

    @Test
    fun changedSnapshotFallsBackToSameKeyWithAdjustedHint() = runTest {
        reader.seed(
            ReaderState.Content(bookmark, 1, twoParagraphDocument(), storedPosition("old-hash", "p2", textOffset = 99)),
        )

        val restore = viewModel().restore.value

        assertEquals("p2", restore?.blockKey)
        assertEquals(true, restore?.adjusted)
    }

    @Test
    fun missingAnchorFallsBackByOrdinalWithAdjustedHint() = runTest {
        reader.seed(
            ReaderState.Content(
                bookmark,
                1,
                twoParagraphDocument(),
                storedPosition("old-hash", "gone", blockOrdinal = 1),
            ),
        )

        val restore = viewModel().restore.value

        assertEquals("p2", restore?.blockKey)
        assertEquals(true, restore?.adjusted)
    }

    @Test
    fun noStoredPositionStartsAtBeginningWithoutHint() = runTest {
        reader.seed(ReaderState.Content(bookmark, 1, twoParagraphDocument(), null))

        assertEquals(ReaderRestore(blockKey = null, textOffset = 0, adjusted = false), viewModel().restore.value)
    }

    @Test
    fun firstVisibleTextBlockIsRecordedLocallyWithAllAnchors() = runTest {
        reader.seed(ReaderState.Content(bookmark, 1, twoParagraphDocument(), null))
        val vm = viewModel(clock = { 1_234L })

        vm.onFirstVisibleIndex(1, 0)
        vm.flushPosition()

        val saved = reader.savedPosition(bookmark)
        assertEquals("hash", saved?.snapshotHash)
        assertEquals("p2", saved?.blockKey)
        assertEquals(1, saved?.blockOrdinal)
        assertEquals(0, saved?.textOffset)
        assertEquals(1_234L, saved?.updatedAt)
    }

    @Test
    fun mediaBlockAtTopIsSkippedInFavourOfFirstTextBlock() = runTest {
        val mediaFirst = document().copy(
            blocks = listOf(
                ArticleBlock.Image("img1", ImageContent(ImageId("i1"), "https://example.com/i.jpg", null, 10, 10)),
                ArticleBlock.Paragraph("p2", TextContent("第二段正文")),
            ),
        )
        reader.seed(ReaderState.Content(bookmark, 1, mediaFirst, null))
        val vm = viewModel()

        vm.onFirstVisibleIndex(0, 0)
        vm.flushPosition()

        val saved = reader.savedPosition(bookmark)
        assertEquals("p2", saved?.blockKey)
        assertEquals(0, saved?.blockOrdinal)
    }

    @Test
    fun flushWithoutScrollingSavesNothing() = runTest {
        reader.seed(ReaderState.Content(bookmark, 1, twoParagraphDocument(), null))
        val vm = viewModel()

        vm.flushPosition()

        assertNull(reader.savedPosition(bookmark))
    }

    @Test
    fun readingAppearanceReflectsPersistedSettingsAndUpdatesLocally() = runTest {
        settings = FakeSettingsRepository(initial = com.dunodoge.flowpage.core.model.LocalSettings(
            reading = ReadingSettings(fontScale = 1.2f, theme = ReaderTheme.SEPIA),
        ))
        reader.seed(ReaderState.Content(bookmark, 1, twoParagraphDocument(), null))
        val vm = viewModel()
        assertEquals(ReaderTheme.SEPIA, vm.reading.value.theme)

        vm.updateReading(ReadingSettings(fontScale = 1.6f, theme = ReaderTheme.DARK))

        val persisted = settings.current().reading
        assertEquals(1.6f, persisted.fontScale, 0.0001f)
        assertEquals(ReaderTheme.DARK, persisted.theme)
    }
}

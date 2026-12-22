package com.dunodoge.flowpage.feature.collection

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkTagReader
import com.dunodoge.flowpage.core.contracts.DetailEdit
import com.dunodoge.flowpage.core.contracts.DetailWriteRepository
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.ReadState
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * JVM tests for [DetailViewModel] (task 6.5 / L23 / L26 / L27): object lifecycle (soft delete / purge =>
 * Unavailable, ordinary status change => Available), the id+generation stale-result guard (both a
 * different object and a same-id new generation), and edit failure keeping the stored object.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailViewModelTest {

    private lateinit var library: FakeLibraryRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        library = FakeLibraryRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun bookmark(
        id: String,
        title: String,
        readState: ReadState = ReadState.UNREAD,
        starred: Boolean = false,
        archived: Boolean = false,
        deletedAt: Long? = null,
    ): Bookmark = Bookmark(
        id = BookmarkId(id),
        url = NormalizedUrl.requireValid("https://example.com/$id"),
        title = title,
        folderId = null,
        rev = 1,
        modifiedAt = 1L,
        writerId = WriterId("w"),
        deletedAt = deletedAt,
        purgeAfter = null,
        readState = readState,
        starred = starred,
        archived = archived,
    )

    private fun available(state: DetailState): DetailState.Available {
        assertTrue("expected Available but was $state", state is DetailState.Available)
        return state as DetailState.Available
    }

    @Test
    fun selectingObjectEmitsAvailable() = runTest {
        library.seedBookmark(bookmark("a", "A"))
        val viewModel = DetailViewModel(library)

        viewModel.selectBookmark(BookmarkId("a"))

        assertEquals(BookmarkId("a"), available(viewModel.detail.value).bookmark.id)
    }

    @Test
    fun switchingSelectionDropsStaleResponseForOldObject() = runTest {
        val repository = ControlledDetailRepository(library)
        val viewModel = DetailViewModel(repository)

        viewModel.selectBookmark(BookmarkId("a"))
        viewModel.selectBookmark(BookmarkId("b"))
        repository.opened[1].value = bookmark("b", "B")
        assertEquals("B", available(viewModel.detail.value).bookmark.title)

        // A delayed response for the previous object arrives late; it must not overwrite the new one.
        repository.opened[0].value = bookmark("a", "A")
        assertEquals("B", available(viewModel.detail.value).bookmark.title)
    }

    @Test
    fun sameIdNewGenerationDropsStaleResponse() = runTest {
        val repository = ControlledDetailRepository(library)
        val viewModel = DetailViewModel(repository)

        viewModel.selectBookmark(BookmarkId("a")) // first observation (generation 1)
        viewModel.refresh() // re-issues the same id under generation 2

        // A late response for the OLD generation (opened[0]) must not be applied.
        repository.opened[0].value = bookmark("a", "OLD")
        assertFalse(viewModel.detail.value is DetailState.Available)

        // The current generation's response applies.
        repository.opened[1].value = bookmark("a", "NEW")
        assertEquals("NEW", available(viewModel.detail.value).bookmark.title)
    }

    @Test
    fun softDeletedSelectionBecomesUnavailable() = runTest {
        library.seedBookmark(bookmark("a", "A"))
        val viewModel = DetailViewModel(library)

        viewModel.selectBookmark(BookmarkId("a"))
        assertTrue(viewModel.detail.value is DetailState.Available)

        library.softDeleteBookmark(BookmarkId("a"), OperationId("op-soft"))

        assertTrue(viewModel.detail.value is DetailState.Unavailable)
    }

    @Test
    fun purgedSelectionBecomesUnavailable() = runTest {
        library.seedBookmark(bookmark("a", "A"))
        val viewModel = DetailViewModel(library)

        viewModel.selectBookmark(BookmarkId("a"))
        assertTrue(viewModel.detail.value is DetailState.Available)

        library.purgeBookmark(BookmarkId("a"), OperationId("op-purge"))

        assertTrue(viewModel.detail.value is DetailState.Unavailable)
    }

    @Test
    fun ordinaryStatusChangeUpdatesInPlace() = runTest {
        library.seedBookmark(bookmark("a", "A"))
        val viewModel = DetailViewModel(library)

        viewModel.selectBookmark(BookmarkId("a"))
        assertFalse(available(viewModel.detail.value).bookmark.starred)

        assertTrue(viewModel.setStar(true) is AppResult.Success)
        assertTrue(available(viewModel.detail.value).bookmark.starred)

        assertTrue(viewModel.setRead(true) is AppResult.Success)
        assertEquals(ReadState.READ, available(viewModel.detail.value).bookmark.readState)
    }

    @Test
    fun archivedSelectionStaysAvailable() = runTest {
        library.seedBookmark(bookmark("a", "A"))
        val viewModel = DetailViewModel(library)

        viewModel.selectBookmark(BookmarkId("a"))

        assertTrue(viewModel.setArchive(true) is AppResult.Success)

        // Archiving a bookmark updates the detail in place; it never vacates the detail (L23/L26).
        val state = available(viewModel.detail.value)
        assertTrue(state.bookmark.archived)
        assertEquals(BookmarkId("a"), state.bookmark.id)
    }

    @Test
    fun editFailureKeepsStoredObjectAndReturnsError() = runTest {
        library.seedBookmark(bookmark("a", "A"))
        val viewModel = DetailViewModel(library)

        viewModel.selectBookmark(BookmarkId("a"))

        library.failNext = AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UPDATE_BOOKMARK)
        val result = viewModel.updateDetail(DetailEdit("New", "note", null, emptyList()))

        assertTrue(result is AppResult.Failure)
        assertEquals("A", available(viewModel.detail.value).bookmark.title)
    }

    @Test
    fun updateDetailSubmitsTitleNoteFolderTagsInOneCall() = runTest {
        library.seedBookmark(bookmark("a", "A"))
        val recording = RecordingDetailRepository(library)
        val viewModel = DetailViewModel(recording)
        viewModel.selectBookmark(BookmarkId("a"))

        val edit = DetailEdit("新标题", "新备注", FolderId("f1"), listOf("甲", "乙"))
        assertTrue(viewModel.updateDetail(edit) is AppResult.Success)

        // Exactly one write carrying every field (no separate title/move/tags round-trips).
        assertEquals(1, recording.edits.size)
        assertEquals(edit, recording.edits.single())
        val state = available(viewModel.detail.value)
        assertEquals("新标题", state.bookmark.title)
        assertEquals("新备注", state.bookmark.note)
        assertEquals(FolderId("f1"), state.bookmark.folderId)
    }

    @Test
    fun restoreAfterSoftDeleteKeepsBusinessState() = runTest {
        library.seedBookmark(bookmark("a", "A", readState = ReadState.READ, starred = true, archived = true))
        val viewModel = DetailViewModel(library)
        viewModel.selectBookmark(BookmarkId("a"))

        library.softDeleteBookmark(BookmarkId("a"), OperationId("op-soft"))
        assertTrue(viewModel.detail.value is DetailState.Unavailable)

        library.restoreBookmark(BookmarkId("a"), OperationId("op-restore"))
        val state = available(viewModel.detail.value)
        assertEquals(BookmarkId("a"), state.bookmark.id)
        assertTrue(state.bookmark.starred)
        assertTrue(state.bookmark.archived)
        assertEquals(ReadState.READ, state.bookmark.readState)
    }

    @Test
    fun detailExposesCurrentTagNamesForPrefill() = runTest {
        library.seedBookmark(bookmark("a", "A"))
        // A repository that can report the bookmark's current tags lets the editor prefill them (B1 / L21),
        // so a title-only save resends the same set instead of an empty one.
        val reader = TagAwareRepository(library, listOf("甲", "乙"))
        val viewModel = DetailViewModel(reader)
        viewModel.selectBookmark(BookmarkId("a"))

        assertEquals(listOf("甲", "乙"), available(viewModel.detail.value).tagNames)
    }

    /** Delegating wrapper that also reports a fixed current tag set, so the prefill path can be asserted. */
    private class TagAwareRepository(
        private val inner: FakeLibraryRepository,
        private val tags: List<String>,
    ) : DetailWriteRepository by inner, BookmarkTagReader {
        override suspend fun tagNamesOf(bookmarkId: BookmarkId): List<String> = tags
    }

    /**
     * Delegating wrapper that records every [updateDetail] edit so a test can assert the detail is committed
     * as a single full-field write (L21), while still delegating the real postconditions to the fake.
     */
    private class RecordingDetailRepository(
        private val inner: FakeLibraryRepository,
    ) : DetailWriteRepository by inner {
        val edits = mutableListOf<DetailEdit>()

        override suspend fun updateDetail(
            id: BookmarkId,
            edit: DetailEdit,
            operationId: OperationId,
        ): AppResult<Bookmark> {
            edits += edit
            return inner.updateDetail(id, edit, operationId)
        }
    }

    /**
     * Delegating wrapper whose each [observeBookmark] subscription returns a fresh controllable
     * [MutableStateFlow]. A bookmark is only "delivered" when the test sets a flow, modelling an async
     * response that may arrive after the selection (or its generation) already changed. Every subscription
     * is recorded in [opened] so a test can target a specific generation's late response.
     */
    private class ControlledDetailRepository(
        private val inner: FakeLibraryRepository,
    ) : DetailWriteRepository by inner {
        val opened = mutableListOf<MutableStateFlow<Bookmark?>>()

        override fun observeBookmark(id: BookmarkId): Flow<Bookmark?> {
            val flow = MutableStateFlow<Bookmark?>(null)
            opened += flow
            return flow
        }
    }
}
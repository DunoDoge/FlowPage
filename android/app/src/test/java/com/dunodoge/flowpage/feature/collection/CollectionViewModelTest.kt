package com.dunodoge.flowpage.feature.collection

import androidx.lifecycle.SavedStateHandle
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.feature.common.MutableConnectivitySource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Write-path tests for the collection ViewModel (task 5.3): failure keeps input, success clears. */
@OptIn(ExperimentalCoroutinesApi::class)
class CollectionViewModelTest {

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

    private fun newViewModel(): CollectionViewModel = CollectionViewModel(
        savedStateHandle = SavedStateHandle(),
        library = library,
        connectivitySource = MutableConnectivitySource(),
    )

    @Test
    fun saveSuccessClearsDraftAndWritesOnce() = runTest {
        val viewModel = newViewModel()
        viewModel.onDraftUrlChange("https://example.com/a")
        viewModel.onDraftTitleChange("示例")

        val result = viewModel.saveDraft()

        assertTrue(result.getOrNull() is SaveBookmarkOutcome.Created)
        assertEquals(1, library.committedBookmarkCount())
        assertEquals("", viewModel.draftUrl.value)
        assertEquals("", viewModel.draftTitle.value)
    }

    @Test
    fun saveFailureKeepsDraftAndWritesNothing() = runTest {
        val viewModel = newViewModel()
        viewModel.onDraftUrlChange("https://example.com/a")
        viewModel.onDraftTitleChange("示例")
        library.failNext = AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SAVE_BOOKMARK)

        val result = viewModel.saveDraft()

        assertTrue(result is AppResult.Failure)
        assertEquals(0, library.committedBookmarkCount())
        assertEquals("https://example.com/a", viewModel.draftUrl.value)
        assertEquals("示例", viewModel.draftTitle.value)
    }

    @Test
    fun confirmingTwiceWritesOnlyOnce() = runTest {
        val viewModel = newViewModel()
        viewModel.onDraftUrlChange("https://example.com/a")
        viewModel.saveDraft()

        viewModel.onDraftUrlChange("https://example.com/a")
        val second = viewModel.saveDraft()

        assertTrue(second.getOrNull() is SaveBookmarkOutcome.Existing)
        assertEquals(1, library.committedBookmarkCount())
    }
}
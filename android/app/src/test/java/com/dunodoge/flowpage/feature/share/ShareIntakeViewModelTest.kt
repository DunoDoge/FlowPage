package com.dunodoge.flowpage.feature.share

import androidx.lifecycle.SavedStateHandle
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.model.AppErrorCode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ACTION_SEND intake tests (task 5.4): zero writes before confirm, exactly one on confirm. */
class ShareIntakeViewModelTest {

    @Test
    fun nothingIsWrittenBeforeConfirmation() {
        val library = FakeLibraryRepository()
        val viewModel = ShareIntakeViewModel(
            savedStateHandle = SavedStateHandle(),
            library = library,
            initialSharedText = "https://example.com/a",
        )

        assertEquals("https://example.com/a", viewModel.url.value)
        assertEquals(0, library.committedBookmarkCount())
    }

    @Test
    fun cancellingWritesNothing() {
        val library = FakeLibraryRepository()
        // A draft is created but confirm() is never called (user cancels).
        ShareIntakeViewModel(
            savedStateHandle = SavedStateHandle(),
            library = library,
            initialSharedText = "https://example.com/a",
        )
        assertEquals(0, library.committedBookmarkCount())
    }

    @Test
    fun confirmWritesExactlyOnce() = runTest {
        val library = FakeLibraryRepository()
        val viewModel = ShareIntakeViewModel(
            savedStateHandle = SavedStateHandle(),
            library = library,
            initialSharedText = "https://example.com/a",
        )

        assertTrue(viewModel.confirm().getOrNull() != null)
        assertEquals(1, library.committedBookmarkCount())

        // Confirming the same link again de-duplicates: still one row.
        viewModel.confirm()
        assertEquals(1, library.committedBookmarkCount())
    }

    @Test
    fun failedConfirmKeepsDraft() = runTest {
        val library = FakeLibraryRepository()
        library.failNext = AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SAVE_BOOKMARK)
        val viewModel = ShareIntakeViewModel(
            savedStateHandle = SavedStateHandle(),
            library = library,
            initialSharedText = "https://example.com/a",
        )

        val result = viewModel.confirm()

        assertTrue(result is AppResult.Failure)
        assertEquals(0, library.committedBookmarkCount())
        assertEquals("https://example.com/a", viewModel.url.value)
        assertEquals(ShareIntakeStatus.ERROR, viewModel.status.value)
    }

    @Test
    fun sharePayloadUsesCurrentDraftOnly() {
        val viewModel = ShareIntakeViewModel(
            savedStateHandle = SavedStateHandle(),
            library = FakeLibraryRepository(),
            initialSharedText = "标题 https://example.com/a",
        )
        val payload = viewModel.sharePayload()
        assertEquals("标题", payload.subject)
        assertEquals("https://example.com/a", payload.text)
    }
}
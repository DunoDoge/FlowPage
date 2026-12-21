package com.dunodoge.flowpage.feature.collection

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.Connectivity
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.UiState
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure reducer tests for the collection screen states (task 5.3). */
class CollectionReducerTest {

    private fun bookmark(id: String): BookmarkSummary = BookmarkSummary(
        id = BookmarkId(id),
        url = NormalizedUrl.requireValid("https://example.com/$id"),
        title = "标题 $id",
        folderId = null,
        deletedAt = null,
    )

    private val localError = AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SAVE_BOOKMARK)

    @Test
    fun emptyLibraryWithNoFilterIsEmpty() {
        val result = deriveCollectionUiState(
            bookmarks = emptyList(),
            query = CollectionQueryState(),
            connectivity = Connectivity.ONLINE,
        )
        assertTrue(result is UiState.Empty)
    }

    @Test
    fun emptyResultWithActiveFilterIsFilteredEmpty() {
        val bySearch = deriveCollectionUiState(
            bookmarks = emptyList(),
            query = CollectionQueryState(search = "无匹配"),
            connectivity = Connectivity.ONLINE,
        )
        assertTrue(bySearch is UiState.FilteredEmpty)

        val byTrash = deriveCollectionUiState(
            bookmarks = emptyList(),
            query = CollectionQueryState(filter = LibraryFilter.TRASH),
            connectivity = Connectivity.ONLINE,
        )
        assertTrue(byTrash is UiState.FilteredEmpty)
    }

    @Test
    fun emptyLibraryWithReadErrorIsRecoverableError() {
        val result = deriveCollectionUiState(
            bookmarks = emptyList(),
            query = CollectionQueryState(),
            connectivity = Connectivity.ONLINE,
            error = localError,
        )
        assertTrue(result is UiState.Error)
        assertEquals(localError, (result as UiState.Error).error)
    }

    @Test
    fun emptyLibraryWhileOfflineIsOfflineState() {
        val result = deriveCollectionUiState(
            bookmarks = emptyList(),
            query = CollectionQueryState(),
            connectivity = Connectivity.OFFLINE,
        )
        assertTrue(result is UiState.Offline)
    }

    @Test
    fun contentKeepsLocalDataAndCarriesOfflineNonBlocking() {
        val data = listOf(bookmark("1"), bookmark("2"))
        val result = deriveCollectionUiState(
            bookmarks = data,
            query = CollectionQueryState(),
            connectivity = Connectivity.OFFLINE,
            error = localError,
        )
        assertTrue(result is UiState.Content)
        val content = result as UiState.Content<List<BookmarkSummary>>
        assertEquals(data, content.data)
        assertEquals(Connectivity.OFFLINE, content.connectivity)
        assertEquals(localError, content.nonBlockingError)
    }
}
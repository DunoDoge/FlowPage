package com.dunodoge.flowpage.feature.collection

import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.TagId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure tests for the 5.5/5.6 presentation classifier [classifyLibraryState] and the query projection
 * [CollectionQueryState.toLibraryQuery] (matrix L01–L06 + READ_ERROR). Kept separate from the legacy
 * [deriveCollectionUiState] contract so both state models stay independently verified.
 */
class LibraryListStateTest {

    @Test
    fun emptyLibraryWithNoConditionIsEmptyLibrary() {
        val state = classifyLibraryState(hasContent = false, query = CollectionQueryState())
        assertTrue(state is LibraryListState.EmptyLibrary)
    }

    @Test
    fun emptyResultWithKeywordIsNoResults() {
        val state = classifyLibraryState(hasContent = false, query = CollectionQueryState(search = "无匹配"))
        assertTrue(state is LibraryListState.NoResults)
    }

    @Test
    fun emptyResultWithSmartViewFilterIsFilteredEmpty() {
        val state = classifyLibraryState(
            hasContent = false,
            query = CollectionQueryState(filter = LibraryFilter.TRASH),
        )
        assertTrue(state is LibraryListState.FilteredEmpty)
    }

    @Test
    fun emptyResultWithFolderConditionIsFilteredEmpty() {
        val state = classifyLibraryState(
            hasContent = false,
            query = CollectionQueryState(folderId = FolderId("f1")),
        )
        assertTrue(state is LibraryListState.FilteredEmpty)
    }

    @Test
    fun readErrorIsNeverDisguisedAsEmptyEvenWithActiveFilter() {
        val state = classifyLibraryState(
            hasContent = false,
            query = CollectionQueryState(search = "关键词"),
            readErrorMessage = "读取失败",
        )
        assertTrue(state is LibraryListState.ReadError)
        assertEquals("读取失败", (state as LibraryListState.ReadError).message)
    }

    @Test
    fun contentKeepsRowsAndCarriesSoftErrorNonBlocking() {
        val state = classifyLibraryState(
            hasContent = true,
            query = CollectionQueryState(),
            readErrorMessage = "读取失败",
            offline = true,
        )
        assertTrue(state is LibraryListState.Content)
        val content = state as LibraryListState.Content
        assertTrue(content.offline)
        assertEquals("读取失败", content.softErrorMessage)
    }

    @Test
    fun emptyWhileLoadingIsLoadingNotEmpty() {
        val state = classifyLibraryState(hasContent = false, query = CollectionQueryState(), loading = true)
        assertTrue(state is LibraryListState.Loading)
    }

    @Test
    fun queryStateProjectsToSingleLibraryQuery() {
        val query = CollectionQueryState(
            search = "关键词",
            filter = LibraryFilter.UNREAD,
            sort = SortOrder.TITLE,
            folderId = FolderId("f1"),
            tagId = TagId("t1"),
            queryGeneration = 7,
        )
        val library = query.toLibraryQuery()
        assertEquals(LibraryFilter.UNREAD, library.filter)
        assertEquals("关键词", library.search)
        assertEquals(SortOrder.TITLE, library.sort)
        assertEquals(FolderId("f1"), library.folderId)
        assertEquals(TagId("t1"), library.tagId)
        assertEquals(7L, library.queryGeneration)
    }

    @Test
    fun blankSearchProjectsToNullLibraryQuerySearch() {
        val library = CollectionQueryState(search = "   ").toLibraryQuery()
        assertEquals(null, library.search)
    }

    @Test
    fun isFilteredReflectsAnyActiveCondition() {
        assertFalse(CollectionQueryState().isFiltered)
        assertTrue(CollectionQueryState(search = "x").isFiltered)
        assertTrue(CollectionQueryState(filter = LibraryFilter.STARRED).isFiltered)
        assertTrue(CollectionQueryState(folderId = FolderId("f")).isFiltered)
        assertTrue(CollectionQueryState(tagId = TagId("t")).isFiltered)
    }
}
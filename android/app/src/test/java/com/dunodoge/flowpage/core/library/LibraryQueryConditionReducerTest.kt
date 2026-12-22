package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.LibraryQueryReducer
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.TagId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * JVM coverage for the pure condition reducer (task 5.1, L05/L06): each condition can be set and
 * individually cleared, all conditions can be cleared at once, smart views are mutually exclusive, and
 * the generation advances only when a condition actually changes (so unchanged edits don't reload).
 */
class LibraryQueryConditionReducerTest {

    private val folder = FolderId("f1")
    private val tag = TagId("work")

    @Test
    fun eachConditionCanBeSetAndIndividuallyCleared() {
        var query = LibraryQuery()
        query = LibraryQueryReducer.withFolder(query, folder)
        query = LibraryQueryReducer.withTag(query, tag)
        query = LibraryQueryReducer.withSearch(query, "kotlin")
        assertEquals(folder, query.folderId)
        assertEquals(tag, query.tagId)
        assertEquals("kotlin", query.search)

        assertEquals(null, LibraryQueryReducer.clearFolder(query).folderId)
        assertEquals(null, LibraryQueryReducer.clearTag(query).tagId)
        assertEquals(null, LibraryQueryReducer.clearSearch(query).search)
    }

    @Test
    fun smartViewsAreMutuallyExclusive() {
        var query = LibraryQueryReducer.withSmartView(LibraryQuery(), LibraryFilter.UNREAD)
        assertEquals(LibraryFilter.UNREAD, query.filter)
        query = LibraryQueryReducer.withSmartView(query, LibraryFilter.STARRED)
        assertEquals(LibraryFilter.STARRED, query.filter)
        query = LibraryQueryReducer.withSmartView(query, LibraryFilter.ARCHIVED)
        // Exactly one view is active at a time — the previous unread/starred state cannot survive.
        assertEquals(LibraryFilter.ARCHIVED, query.filter)
    }

    @Test
    fun switchingSmartViewKeepsOtherConditions() {
        val query = LibraryQuery(
            filter = LibraryFilter.ALL,
            folderId = folder,
            tagId = tag,
            search = "abc",
            sort = SortOrder.TITLE,
        )
        val switched = LibraryQueryReducer.withSmartView(query, LibraryFilter.STARRED)
        assertEquals(LibraryFilter.STARRED, switched.filter)
        assertEquals(folder, switched.folderId)
        assertEquals(tag, switched.tagId)
        assertEquals("abc", switched.search)
        assertEquals(SortOrder.TITLE, switched.sort)
    }

    @Test
    fun blankSearchClearsTheKeywordCondition() {
        val query = LibraryQuery(filter = LibraryFilter.ALL, search = "x")
        assertNull(LibraryQueryReducer.withSearch(query, "   ").search)
    }

    @Test
    fun clearAllResetsEveryConditionButKeepsSort() {
        val query = LibraryQuery(
            filter = LibraryFilter.STARRED,
            folderId = folder,
            tagId = tag,
            search = "abc",
            sort = SortOrder.DOMAIN,
        )
        val cleared = LibraryQueryReducer.clearAll(query)
        assertEquals(LibraryFilter.ALL, cleared.filter)
        assertNull(cleared.folderId)
        assertNull(cleared.tagId)
        assertNull(cleared.search)
        assertEquals(SortOrder.DOMAIN, cleared.sort)
        assertFalse(cleared.hasActiveConditions)
    }

    @Test
    fun generationAdvancesOnlyWhenAConditionChanges() {
        val base = LibraryQuery(queryGeneration = 5)
        // Same value -> no-op, generation unchanged.
        assertEquals(5, LibraryQueryReducer.withFolder(base, null).queryGeneration)
        assertEquals(5, LibraryQueryReducer.withSmartView(base, LibraryFilter.ALL).queryGeneration)
        // Real change -> generation advances once.
        assertEquals(6, LibraryQueryReducer.withFolder(base, folder).queryGeneration)
        assertEquals(6, LibraryQueryReducer.withSmartView(base, LibraryFilter.STARRED).queryGeneration)
        assertEquals(6, LibraryQueryReducer.withSearch(base, "k").queryGeneration)
    }

    @Test
    fun switchingSortRebuildsGenerationButSameSortIsNoOp() {
        val base = LibraryQuery(sort = SortOrder.LATEST, queryGeneration = 3)
        assertEquals(3, LibraryQueryReducer.withSort(base, SortOrder.LATEST).queryGeneration)

        val changed = LibraryQueryReducer.withSort(base, SortOrder.TITLE)
        assertEquals(SortOrder.TITLE, changed.sort)
        assertEquals(4, changed.queryGeneration)
        // Sort is not a filter: other conditions are preserved.
        assertEquals(base.filter, changed.filter)
    }

    @Test
    fun onTagMergedMigratesActiveFilterToTargetAndBumpsGeneration() {
        val source = TagId("a")
        val target = TagId("b")
        val query = LibraryQuery(tagId = source, queryGeneration = 7)
        val migrated = LibraryQueryReducer.onTagMerged(query, source, target)
        assertEquals(target, migrated.tagId)
        assertEquals(8, migrated.queryGeneration)
    }

    @Test
    fun onTagMergedLeavesUnrelatedOrNullFilterUnchanged() {
        val source = TagId("a")
        val target = TagId("b")

        val filteredElsewhere = LibraryQuery(tagId = TagId("c"), queryGeneration = 4)
        val unchanged = LibraryQueryReducer.onTagMerged(filteredElsewhere, source, target)
        assertEquals(TagId("c"), unchanged.tagId)
        assertEquals(4, unchanged.queryGeneration)

        val noTag = LibraryQuery(tagId = null, queryGeneration = 2)
        val stillNoTag = LibraryQueryReducer.onTagMerged(noTag, source, target)
        assertNull(stillNoTag.tagId)
        assertEquals(2, stillNoTag.queryGeneration)
    }
}
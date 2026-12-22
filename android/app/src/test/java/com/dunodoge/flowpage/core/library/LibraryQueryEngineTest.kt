package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.LibraryQueryReducer
import com.dunodoge.flowpage.core.contracts.LibraryViewCounts
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.ReadState
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.TagId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM coverage for [LibraryQueryEngine] (task 5.1, matrix L01/L02/L05/L06). The engine is the exact
 * predicate the production [RoomLibraryRepository] uses, so these cases prove the real query behavior:
 * smart-view ranges and mutual exclusivity, folder/tag/keyword intersection, real per-view counts, and
 * the empty result (no fabricated rows/counts).
 */
class LibraryQueryEngineTest {

    private val f1 = FolderId("f1")
    private val f2 = FolderId("f2")
    private val workTag = TagId("work")
    private val homeTag = TagId("home")

    private fun row(
        id: String,
        title: String,
        url: String,
        folder: FolderId?,
        readState: ReadState,
        starred: Boolean,
        archived: Boolean,
        deleted: Boolean,
        summary: String? = null,
        note: String? = null,
    ): BookmarkEntity = BookmarkEntity(
        id = id,
        url = url,
        title = title,
        folderId = folder?.value,
        rev = 1,
        modifiedAt = 0,
        writerId = "w",
        deletedAt = if (deleted) 900L else null,
        purgeAfter = null,
        summary = summary,
        note = note,
        readState = readState,
        starred = starred,
        archived = archived,
    )

    private val b1 = row(
        id = "b1", title = "Alpha", url = "https://a.example/1", folder = f1,
        readState = ReadState.UNREAD, starred = false, archived = false, deleted = false,
        summary = "project alpha overview",
    )
    private val b2 = row(
        id = "b2", title = "Beta", url = "https://b.example/2", folder = f1,
        readState = ReadState.READ, starred = true, archived = false, deleted = false,
        note = "important note",
    )
    private val b3 = row(
        id = "b3", title = "Gamma", url = "https://c.example/3", folder = f2,
        readState = ReadState.UNREAD, starred = false, archived = true, deleted = false,
        summary = "archived note",
    )
    private val b4 = row("b4", "Delta", "https://d.example/4", null, ReadState.READ, false, false, true, null)

    private val rows = listOf(b1, b2, b3, b4)
    private val tagIdsOf = mapOf(
        "b1" to setOf(workTag.value),
        "b2" to setOf(homeTag.value),
        "b3" to setOf(workTag.value),
    )

    private fun ids(query: LibraryQuery): List<String> =
        LibraryQueryEngine.select(rows, tagIdsOf, query).map { it.id }

    // --- Smart views (L01/L05): ranges and mutual exclusivity -----------------------------------

    @Test
    fun allViewExcludesArchivedAndTrashed() {
        assertEquals(listOf("b1", "b2"), ids(LibraryQuery(filter = LibraryFilter.ALL)))
    }

    @Test
    fun unreadViewExcludesArchived() {
        assertEquals(listOf("b1"), ids(LibraryQuery(filter = LibraryFilter.UNREAD)))
    }

    @Test
    fun starredView() {
        assertEquals(listOf("b2"), ids(LibraryQuery(filter = LibraryFilter.STARRED)))
    }

    @Test
    fun archivedViewShowsOnlyArchived() {
        assertEquals(listOf("b3"), ids(LibraryQuery(filter = LibraryFilter.ARCHIVED)))
    }

    @Test
    fun trashViewShowsOnlyTrashed() {
        assertEquals(listOf("b4"), ids(LibraryQuery(filter = LibraryFilter.TRASH)))
    }

    @Test
    fun switchingFromUnreadToArchivedClearsTheUnreadDimension() {
        val unread = LibraryQuery(filter = LibraryFilter.UNREAD)
        val switched = LibraryQueryReducer.withSmartView(unread, LibraryFilter.ARCHIVED)
        assertEquals(LibraryFilter.ARCHIVED, switched.filter)
        // Only the archived row remains: the unread row b1 must not leak into the archived scope.
        assertEquals(listOf("b3"), ids(switched))
    }

    // --- Folder / tag / keyword composition (L06): intersection ---------------------------------

    @Test
    fun folderFilterMatchesDirectly() {
        assertEquals(listOf("b1", "b2"), ids(LibraryQuery(filter = LibraryFilter.ALL, folderId = f1)))
    }

    @Test
    fun folderFilterShowsOnlyDirectMembersNotDescendants() {
        // A bookmark filed directly in `parent` is shown; one filed in a CHILD folder is not, so
        // filtering by a folder never leaks descendant members into its own list (L16 direct-only).
        val parent = FolderId("parent")
        val child = FolderId("child")
        val direct = row("dir1", "Direct", "https://x.example/1", parent, ReadState.UNREAD, false, false, false)
        val nested = row("deep1", "Nested", "https://x.example/2", child, ReadState.UNREAD, false, false, false)
        val result = LibraryQueryEngine.select(
            listOf(direct, nested),
            emptyMap(),
            LibraryQuery(filter = LibraryFilter.ALL, folderId = parent),
        )
        assertEquals(listOf("dir1"), result.map { it.id })
    }

    @Test
    fun tagFilterMatchesAssociation() {
        assertEquals(listOf("b1"), ids(LibraryQuery(filter = LibraryFilter.ALL, tagId = workTag)))
    }

    @Test
    fun keywordMatchesTitleUrlSummaryAndNote() {
        assertEquals(listOf("b2"), ids(LibraryQuery(filter = LibraryFilter.ALL, search = "beta")))
        assertEquals(listOf("b2"), ids(LibraryQuery(filter = LibraryFilter.ALL, search = "b.example")))
        assertEquals(listOf("b1"), ids(LibraryQuery(filter = LibraryFilter.ALL, search = "project")))
        assertEquals(listOf("b2"), ids(LibraryQuery(filter = LibraryFilter.ALL, search = "important")))
    }

    @Test
    fun keywordIsCaseInsensitiveAndTrimmed() {
        assertEquals(listOf("b1"), ids(LibraryQuery(filter = LibraryFilter.ALL, search = "  PROJECT  ")))
    }

    @Test
    fun combinationIsIntersectionOfFolderTagAndKeyword() {
        // f1 AND tag home AND keyword "beta" -> b2 only.
        val query = LibraryQuery(filter = LibraryFilter.ALL, folderId = f1, tagId = homeTag, search = "beta")
        assertEquals(listOf("b2"), ids(query))
        // f1 AND tag work -> b1 (b2 is home, b3 is f2/archived).
        assertEquals(
            listOf("b1"),
            ids(LibraryQuery(filter = LibraryFilter.ALL, folderId = f1, tagId = workTag)),
        )
    }

    @Test
    fun noMatchProducesEmptyResult() {
        assertTrue(ids(LibraryQuery(filter = LibraryFilter.ALL, search = "does-not-exist")).isEmpty())
        assertTrue(ids(LibraryQuery(filter = LibraryFilter.UNREAD, folderId = f2)).isEmpty())
    }

    // --- Real per-view counts (L05) --------------------------------------------------------------

    @Test
    fun viewCountsAreRealPerViewNumbers() {
        val counts = LibraryQueryEngine.viewCounts(rows, tagIdsOf, LibraryQuery(filter = LibraryFilter.ALL))
        assertEquals(LibraryViewCounts(all = 2, unread = 1, starred = 1, archived = 1, trash = 1), counts)
    }

    @Test
    fun viewCountsRespectFolderAndTagConditions() {
        val folderScoped = LibraryQueryEngine.viewCounts(
            rows,
            tagIdsOf,
            LibraryQuery(filter = LibraryFilter.ALL, folderId = f1),
        )
        assertEquals(LibraryViewCounts(all = 2, unread = 1, starred = 1, archived = 0, trash = 0), folderScoped)

        val tagScoped = LibraryQueryEngine.viewCounts(
            rows,
            tagIdsOf,
            LibraryQuery(filter = LibraryFilter.ALL, tagId = workTag),
        )
        assertEquals(LibraryViewCounts(all = 1, unread = 1, starred = 0, archived = 1, trash = 0), tagScoped)
    }

    @Test
    fun viewCountIsZeroForEmptyAndNeverFabricated() {
        val empty = LibraryQueryEngine.viewCounts(emptyList(), emptyMap(), LibraryQuery(filter = LibraryFilter.ALL))
        assertEquals(LibraryViewCounts(all = 0, unread = 0, starred = 0, archived = 0, trash = 0), empty)
    }

    @Test
    fun sortOrderIsAppliedAfterSelection() {
        // b1 modifiedAt=0, b2 modifiedAt=0 in the fixture; selection keeps input order for equal keys.
        val selected = LibraryQueryEngine.select(
            rows,
            tagIdsOf,
            LibraryQuery(filter = LibraryFilter.ALL, sort = SortOrder.LATEST),
        )
        assertEquals(listOf("b1", "b2"), selected.map { it.id })
    }
}
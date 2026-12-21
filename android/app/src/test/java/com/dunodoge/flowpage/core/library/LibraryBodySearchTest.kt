package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.LibraryViewCounts
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.ReadState
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.TagId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM coverage for the body-search composition (task 5.3 / matrix L10/L11/L12).
 *
 * The body index match itself is produced by the escaped SQL query over `bookmark_body_index`; this test
 * exercises the exact production predicate [LibraryQueryEngine] uses to combine it with metadata and the
 * smart-view/folder/tag conditions, plus the [LibrarySearch] snippet/fallback derivation. A bookmark id in
 * [LibraryQueryEngine.select]'s `bodyHitIds` represents "the indexed body matched the keyword, metadata did
 * not" — so these cases prove the real L10/L11/L12 behaviours without a database.
 */
class LibraryBodySearchTest {

    private val f1 = FolderId("f1")
    private val workTag = TagId("work")

    private fun row(
        id: String,
        title: String,
        url: String,
        folder: FolderId? = null,
        readState: ReadState = ReadState.UNREAD,
        starred: Boolean = false,
        archived: Boolean = false,
        deleted: Boolean = false,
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

    private fun ids(query: LibraryQuery, bodyHitIds: Set<String> = emptySet()): List<String> =
        LibraryQueryEngine.select(rows, tagIdsOf, query, bodyHitIds).map { it.id }

    private val b1 = row(id = "b1", title = "Alpha", url = "https://a.example/1", folder = f1, summary = "project alpha")
    private val b2 = row(id = "b2", title = "Beta guide", url = "https://b.example/2", note = "important")
    private val b4 = row(id = "b4", title = "50% off sale", url = "https://d.example/4")
    private val b5 = row(id = "b5", title = "normal title", url = "https://e.example/5")
    private val b6 = row(id = "b6", title = "Archived", url = "https://f.example/6", archived = true)

    private val rows = listOf(b1, b2, b4, b5, b6)
    private val tagIdsOf = mapOf("b1" to setOf(workTag.value))

    // --- L10: body-only keyword hits -----------------------------------------------------------

    @Test
    fun bodyOnlyKeywordHitsThroughBodyIndex() {
        // "kubernetes" appears in none of b1's metadata fields; it is only a body-index hit.
        val query = LibraryQuery(filter = LibraryFilter.ALL, search = "kubernetes")
        assertTrue("metadata-only should not match", ids(query, bodyHitIds = emptySet()).isEmpty())
        assertEquals(listOf("b1"), ids(query, bodyHitIds = setOf("b1")))
    }

    @Test
    fun metadataStillMatchesWhenBodyIndexIsAbsent() {
        // Backfill pending: no body index row for b2, yet metadata search must still return it (L12).
        assertEquals(listOf("b2"), ids(LibraryQuery(filter = LibraryFilter.ALL, search = "beta"), bodyHitIds = emptySet()))
    }

    @Test
    fun bodyOnlyTermIsNotFalselyReportedWhenNotIndexed() {
        // A body-only word on a bookmark whose body was not indexed produces no hit — never fabricated.
        assertTrue(ids(LibraryQuery(filter = LibraryFilter.ALL, search = "kubernetes"), bodyHitIds = emptySet()).isEmpty())
    }

    // --- Media fields never enter the body index -----------------------------------------------

    @Test
    fun mediaAddressesNeverMatchBecauseTheyAreNotInTheBodyIndex() {
        // A media/image URL is not text-block content, so it never produces a body-hit id and never
        // appears in metadata here: searching it returns nothing.
        val query = LibraryQuery(filter = LibraryFilter.ALL, search = "https://cdn.example/cover.jpg")
        assertTrue(ids(query, bodyHitIds = emptySet()).isEmpty())
    }

    // --- L10/special chars: LIKE metacharacters are literal ------------------------------------

    @Test
    fun likeMetacharactersInKeywordDoNotOverMatch() {
        // "%" and "50%" match only the row that literally contains a percent sign.
        assertEquals(listOf("b4"), ids(LibraryQuery(filter = LibraryFilter.ALL, search = "%"), bodyHitIds = emptySet()))
        assertEquals(listOf("b4"), ids(LibraryQuery(filter = LibraryFilter.ALL, search = "50%"), bodyHitIds = emptySet()))
        // "_" matches nothing because no metadata contains an underscore (not a wildcard).
        assertTrue(ids(LibraryQuery(filter = LibraryFilter.ALL, search = "_"), bodyHitIds = emptySet()).isEmpty())
    }

    // --- Body hits still obey the smart-view / folder / tag intersection -----------------------

    @Test
    fun bodyHitDoesNotBypassSmartViewScope() {
        // b6 is archived: even as a body hit it must not appear in the default ALL view.
        assertTrue(ids(LibraryQuery(filter = LibraryFilter.ALL, search = "kubernetes"), setOf("b6")).isEmpty())
        assertEquals(
            listOf("b6"),
            ids(LibraryQuery(filter = LibraryFilter.ARCHIVED, search = "kubernetes"), setOf("b6")),
        )
    }

    @Test
    fun bodyHitCombinesWithFolderAndTag() {
        val query = LibraryQuery(filter = LibraryFilter.ALL, folderId = f1, tagId = workTag, search = "kubernetes")
        assertEquals(listOf("b1"), ids(query, bodyHitIds = setOf("b1")))
        // Wrong folder: the body hit must not leak in.
        val wrongFolder = query.copy(folderId = FolderId("f2"))
        assertTrue(ids(wrongFolder, bodyHitIds = setOf("b1")).isEmpty())
    }

    @Test
    fun viewCountsCountBodyHitsUnderTheKeyword() {
        val counts = LibraryQueryEngine.viewCounts(
            rows,
            tagIdsOf,
            LibraryQuery(filter = LibraryFilter.ALL, search = "kubernetes"),
            bodyHitIds = setOf("b1"),
        )
        assertEquals(LibraryViewCounts(all = 1, unread = 1, starred = 0, archived = 0, trash = 0), counts)
    }

    @Test
    fun sortStillAppliesToCombinedResults() {
        val selected = LibraryQueryEngine.select(
            rows,
            tagIdsOf,
            LibraryQuery(filter = LibraryFilter.ALL, search = "kubernetes", sort = SortOrder.LATEST),
            bodyHitIds = setOf("b1", "b2"),
        )
        assertEquals(listOf("b1", "b2"), selected.map { it.id })
    }

    // --- L11: snippet derivation + summary fallback -------------------------------------------

    @Test
    fun bodyHitWithBodyTextProducesSnippet() {
        val match = LibrarySearch.bodyMatch(isBodyHit = true, bodyText = "the kubernetes cluster runs", keyword = "kubernetes")
        assertTrue(match.hit)
        assertTrue(match.snippet!!.contains("kubernetes"))
    }

    @Test
    fun snippetFailureKeepsBodyHit() {
        // Hit confirmed by the index but snippet cannot be built (e.g. body missing) -> keep the marker.
        val missingBody = LibrarySearch.bodyMatch(isBodyHit = true, bodyText = null, keyword = "kubernetes")
        assertTrue(missingBody.hit)
        assertNull(missingBody.snippet)

        // Body present but keyword unlocatable (case-mapping / whitespace edge) -> still a hit, no snippet.
        val unlocatable = LibrarySearch.bodyMatch(isBodyHit = true, bodyText = "no such word", keyword = "kubernetes")
        assertTrue(unlocatable.hit)
        assertNull(unlocatable.snippet)
    }

    @Test
    fun nonBodyHitHasNoSnippet() {
        val match = LibrarySearch.bodyMatch(isBodyHit = false, bodyText = "kubernetes cluster", keyword = "kubernetes")
        assertFalse(match.hit)
        assertNull(match.snippet)
    }
}
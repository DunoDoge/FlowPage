package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.contracts.fake.FakeCollectionRepository
import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.ReadState
import com.dunodoge.flowpage.core.model.Retention
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.TagId
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.testing.Fixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNCHECKED_CAST")
private fun <T> AppResult<T>.requireSuccess(): T = (this as AppResult.Success<T>).value

private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it != "null" }

/**
 * Contract tests for the library management contracts (task 3.4): the extended [LibraryQuery]
 * (smart view + generation), the tag-filter migration reducer, per-item batch conservation /
 * idempotency through the same store, folder delete → group restore, and the golden query fixtures.
 */
class CollectionQueryBatchTest {

    @Test
    @Suppress("USELESS_IS_CHECK")
    fun collectionRepositoryFakeIsSubstitutableAndDelegatesSameStore() = runTest {
        val inner = FakeLibraryRepository()
        val collection: CollectionRepository = FakeCollectionRepository(inner)
        assertTrue(collection is LibraryRepository)

        collection.saveBookmark(BookmarkDraft("https://example.com/a", "A"), OperationId("save")).requireSuccess()

        // The write went through the one inner store: both views observe the same fact.
        assertEquals(1, inner.committedBookmarkCount())
        assertEquals(1, collection.observeBookmarks(LibraryQuery()).first().size)
    }

    @Test
    fun libraryQueryExposesGenerationAndSmartViewAliases() {
        val query = LibraryQuery(filter = LibraryFilter.STARRED, search = "x", queryGeneration = 7)
        assertEquals(LibraryFilter.STARRED, query.smartView)
        assertEquals("x", query.searchText)
        assertEquals(7, query.queryGeneration)
        assertEquals(0, LibraryQuery().queryGeneration)
    }

    @Test
    fun tagMergeMigratesOnlyTheMatchingFilter() {
        val source = TagId("work")
        val target = TagId("job")
        val matching = LibraryQuery(filter = LibraryFilter.ALL, tagId = source, queryGeneration = 3)
        val unrelated = LibraryQuery(filter = LibraryFilter.ALL, tagId = TagId("other"), queryGeneration = 3)

        val migrated = LibraryQueryReducer.onTagMerged(matching, source, target)
        assertEquals(target, migrated.tagId)
        assertEquals(4, migrated.queryGeneration)

        val unchanged = LibraryQueryReducer.onTagMerged(unrelated, source, target)
        assertEquals(unrelated, unchanged)
        assertEquals(3, unchanged.queryGeneration)
    }

    @Test
    fun batchPartialSuccessKeepsConservationAndAppliesOthers() = runTest {
        val inner = FakeLibraryRepository()
        val collection = FakeCollectionRepository(inner)
        val b1 = seed(inner, "b1")
        val b2 = seed(inner, "b2")
        val missing = BookmarkId("missing")

        collection.failItemId = b2
        val command = BatchBookmarkCommand(
            batchId = com.dunodoge.flowpage.core.model.BatchId("batch-1"),
            selectedIds = linkedSetOf(b1, b2, missing),
            action = BatchAction.STAR,
        )
        val report = collection.executeBatch(command).requireSuccess()

        assertEquals(3, report.items.size)
        assertTrue(report.conserves(3))
        assertEquals(BatchItemStatus.APPLIED, report.items.first { it.bookmarkId == b1 }.status)
        assertEquals(BatchItemStatus.FAILED, report.items.first { it.bookmarkId == b2 }.status)
        assertEquals(BatchItemStatus.SKIPPED, report.items.first { it.bookmarkId == missing }.status)
        assertEquals(true, inner.peekBookmark(b1)?.starred)
        assertEquals(false, inner.peekBookmark(b2)?.starred)
    }

    @Test
    fun batchReplayIsIdempotent() = runTest {
        val inner = FakeLibraryRepository()
        val collection = FakeCollectionRepository(inner)
        val id = seed(inner, "b1")
        val command = BatchBookmarkCommand(
            batchId = com.dunodoge.flowpage.core.model.BatchId("batch-x"),
            selectedIds = linkedSetOf(id),
            action = BatchAction.ARCHIVE,
        )

        val first = collection.executeBatch(command).requireSuccess()
        val writesAfterFirst = inner.outboxWrites
        val second = collection.executeBatch(command).requireSuccess()

        assertEquals(first, second)
        assertEquals(writesAfterFirst, inner.outboxWrites)
    }

    @Test
    fun deleteFolderTreeThenRestoreGroup() = runTest {
        val inner = FakeLibraryRepository()
        val collection = FakeCollectionRepository(inner)
        val folder = inner.createFolder(CreateFolderCommand("Inbox", null), OperationId("f")).requireSuccess()
        val created = inner.saveBookmark(
            BookmarkDraft("https://example.com/m", "M", folderId = folder.id),
            OperationId("m"),
        ).requireSuccess() as SaveBookmarkOutcome.Created

        val preview = collection.deleteFolderTree(folder.id, OperationId("del")).requireSuccess()
        assertTrue(preview.subtreeFolderIds.contains(folder.id))
        assertTrue(preview.memberBookmarkIds.contains(created.bookmark.id))
        assertNotNull(inner.peekBookmark(created.bookmark.id)?.deletedAt)

        val restored = collection.restoreDeletionGroup(
            RestoreCommand(preview.deletionGroupId, folderIds = setOf(folder.id)),
        ).requireSuccess()
        assertTrue(restored.restoredBookmarkIds.contains(created.bookmark.id))
        assertNull(inner.peekBookmark(created.bookmark.id)?.deletedAt)
    }

    @Test
    fun batchReportCategoriesConserveInputCount() {
        val report = BatchOperationReport(
            batchId = com.dunodoge.flowpage.core.model.BatchId("b"),
            items = listOf(
                BatchItemResult("1", BookmarkId("a"), BatchItemStatus.NEW),
                BatchItemResult("2", BookmarkId("b"), BatchItemStatus.EXISTING),
                BatchItemResult("3", null, BatchItemStatus.INVALID),
                BatchItemResult("4", BookmarkId("c"), BatchItemStatus.FAILED),
                BatchItemResult("5", BookmarkId("d"), BatchItemStatus.SKIPPED),
                BatchItemResult("6", BookmarkId("e"), BatchItemStatus.APPLIED),
            ),
        )
        assertEquals(1, report.created)
        assertEquals(1, report.existing)
        assertEquals(1, report.invalid)
        assertEquals(1, report.failed)
        assertEquals(1, report.skipped)
        assertEquals(1, report.applied)
        assertTrue(report.conserves(6))
    }

    @Test
    fun queryFixturesDriveSmartViewFolderTagSearchSort() = runTest {
        val inner = FakeLibraryRepository()
        val collection = FakeCollectionRepository(inner)
        val json = Fixtures.parseJsonObject("json/library_query_v1.json")

        json.getValue("bookmarks").jsonArray.forEach { element ->
            val item = element.jsonObject
            val id = BookmarkId(item.getValue("id").jsonPrimitive.content)
            val deleted = item.getValue("deleted").jsonPrimitive.boolean
            val bookmark = Bookmark(
                id = id,
                url = NormalizedUrl.requireValid(item.getValue("url").jsonPrimitive.content),
                title = item.getValue("title").jsonPrimitive.content,
                folderId = item.str("folder")?.let(::FolderId),
                rev = 1,
                modifiedAt = item.getValue("modifiedAt").jsonPrimitive.int.toLong(),
                writerId = WriterId("w"),
                deletedAt = if (deleted) 900L else null,
                purgeAfter = if (deleted) 900L + Retention.SOFT_DELETE_RETENTION_MILLIS else null,
                summary = item.str("summary"),
                readState = ReadState.valueOf(item.getValue("readState").jsonPrimitive.content),
                starred = item.getValue("starred").jsonPrimitive.boolean,
                archived = item.getValue("archived").jsonPrimitive.boolean,
            )
            inner.seedBookmark(bookmark)
            item.getValue("tags").jsonArray.forEach { tag ->
                inner.seedTagAssociation(id, tag.jsonPrimitive.content)
            }
        }

        json.getValue("cases").jsonArray.forEach { element ->
            val case = element.jsonObject
            val queryJson = case.getValue("query").jsonObject
            val tagName = queryJson.str("tag")
            val query = LibraryQuery(
                filter = LibraryFilter.valueOf(queryJson.getValue("smartView").jsonPrimitive.content),
                search = queryJson.str("search"),
                sort = SortOrder.valueOf(queryJson.str("sort") ?: "LATEST"),
                folderId = queryJson.str("folder")?.let(::FolderId),
                tagId = tagName?.let { inner.tagIdForName(it) },
            )
            val expected = case.getValue("expectedIds").jsonArray.map { it.jsonPrimitive.content }
            val actual = collection.observeLibrary(query).first().map { it.id.value }
            assertEquals("case: ${case.getValue("id")}", expected, actual)
        }
    }

    private fun seed(inner: FakeLibraryRepository, id: String): BookmarkId {
        val bookmarkId = BookmarkId(id)
        inner.seedBookmark(
            Bookmark(
                id = bookmarkId,
                url = NormalizedUrl.requireValid("https://example.com/$id"),
                title = "Title $id",
                folderId = null,
                rev = 1,
                modifiedAt = 100,
                writerId = WriterId("w"),
                deletedAt = null,
                purgeAfter = null,
            ),
        )
        return bookmarkId
    }
}
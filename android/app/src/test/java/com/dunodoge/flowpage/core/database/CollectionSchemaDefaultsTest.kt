package com.dunodoge.flowpage.core.database

import com.dunodoge.flowpage.core.model.LocatorType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the B-03/B-04 field defaults and the "display truncation never mutates the stored value"
 * contract at the storage type level (task 3.1 acceptance). Pure JVM — entity data classes only.
 */
class CollectionSchemaDefaultsTest {

    private fun bookmark(
        summary: String? = null,
        note: String? = null,
    ): BookmarkEntity = BookmarkEntity(
        id = "bm-1",
        url = "https://example.com/a",
        title = "Example",
        folderId = null,
        rev = 1,
        modifiedAt = 1,
        writerId = "w",
        deletedAt = null,
        purgeAfter = null,
        summary = summary,
        note = note,
    )

    @Test
    fun businessDefaultsMatchB03B04() {
        val entity = bookmark()
        assertNull(entity.summary)
        assertNull(entity.note)
        assertEquals(ReadState.UNREAD, entity.readState)
        assertEquals(false, entity.starred)
        assertEquals(false, entity.archived)
        assertEquals("", entity.titleInitial)
        assertEquals("", entity.titleSortKey)
        assertNull(entity.deletionGroupId)
        assertEquals(false, entity.deletedDirectly)
    }

    @Test
    fun displayTruncationDoesNotAlterTheStoredFullValue() {
        val longSummary = "摘要".repeat(5000)
        val longNote = "备注".repeat(5000)
        val entity = bookmark(summary = longSummary, note = longNote)
        assertEquals(longSummary, entity.summary)
        assertEquals(longNote, entity.note)
        assertTrue(entity.summary!!.length == longSummary.length)
        assertTrue(entity.note!!.length == longNote.length)
    }

    @Test
    fun readingPositionAnchorDefaults() {
        val position = ReadingPositionEntity(
            bookmarkId = "bm-1",
            locatorType = LocatorType.UNSPECIFIED,
            locatorValue = "0",
            updatedAt = 1,
        )
        assertNull(position.snapshotHash)
        assertNull(position.blockKey)
        assertEquals(0, position.blockOrdinal)
        assertEquals(0, position.textOffset)
    }

    @Test
    fun closedStateEnumsUseUpperSnakeCase() {
        assertEquals(listOf("UNREAD", "READ"), ReadState.values().map { it.name })
        assertEquals(listOf("READY", "STALE", "FAILED"), BodyIndexState.values().map { it.name })
        assertEquals(
            listOf("STARTED", "IN_PROGRESS", "COMPLETED", "FAILED"),
            WipePhase.values().map { it.name },
        )
    }
}
package com.dunodoge.flowpage.core.reader

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.LocatorType
import com.dunodoge.flowpage.core.model.ReadingPosition
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Reader 7.2 / matrix R08: per-bookmark debounced saving with virtual-time verification. Rapid records
 * for one bookmark collapse to a single write of the LAST position; [flush] persists immediately;
 * different bookmarks are independent.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ReadingPositionRecorderTest {

    private fun position(id: String, offset: Int) = ReadingPosition(
        bookmarkId = BookmarkId(id),
        locatorType = LocatorType.UNSPECIFIED,
        locatorValue = "",
        updatedAt = offset.toLong(),
        snapshotHash = "hash",
        blockKey = "p1",
        blockOrdinal = 0,
        textOffset = offset,
    )

    @Test
    fun rapidRecordsSaveOnlyTheLastPositionOnce() = runTest {
        val saved = ArrayList<ReadingPosition>()
        val recorder = ReadingPositionRecorder(backgroundScope, debounceMillis = 500) {
            saved.add(it)
            AppResult.Success(Unit)
        }

        recorder.record(position("b1", 1))
        advanceTimeBy(100)
        recorder.record(position("b1", 2))
        advanceTimeBy(100)
        recorder.record(position("b1", 3))
        advanceTimeBy(600)
        runCurrent()

        assertEquals(1, saved.size)
        assertEquals(3, saved.single().textOffset)
    }

    @Test
    fun flushPersistsPendingImmediately() = runTest {
        val saved = ArrayList<ReadingPosition>()
        val recorder = ReadingPositionRecorder(backgroundScope, debounceMillis = 500) {
            saved.add(it)
            AppResult.Success(Unit)
        }

        recorder.record(position("b1", 9))
        recorder.flush()

        assertEquals(1, saved.size)
        assertEquals(9, saved.single().textOffset)
    }

    @Test
    fun bookmarksAreDebouncedIndependently() = runTest {
        val saved = ArrayList<ReadingPosition>()
        val recorder = ReadingPositionRecorder(backgroundScope, debounceMillis = 500) {
            saved.add(it)
            AppResult.Success(Unit)
        }

        recorder.record(position("b1", 1))
        recorder.record(position("b2", 2))
        advanceTimeBy(600)
        runCurrent()

        assertEquals(2, saved.size)
        assertEquals(setOf("b1", "b2"), saved.map { it.bookmarkId.value }.toSet())
        assertEquals(1, saved.first { it.bookmarkId.value == "b1" }.textOffset)
        assertEquals(2, saved.first { it.bookmarkId.value == "b2" }.textOffset)
    }
}
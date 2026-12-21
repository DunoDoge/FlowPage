package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.contracts.fake.FakeSnapshotStore
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNCHECKED_CAST")
private fun <T> AppResult<T>.requireSuccess(): T = (this as AppResult.Success<T>).value

/**
 * [SnapshotStore] contract: write→open round-trips, missing/corrupt degrade to typed failures without
 * removing metadata, and injected write failures persist nothing.
 */
class SnapshotStoreContractTest {

    @Test
    fun writeThenOpenReturnsMatchingHandle() = runTest {
        val store = FakeSnapshotStore()
        val bookmarkId = BookmarkId("bm")

        val meta = store.write(SnapshotWrite(bookmarkId, 1, "hello".toByteArray())).requireSuccess()
        val handle = store.open(bookmarkId).requireSuccess()

        assertEquals(meta.contentHash, handle.contentHash)
        assertEquals(5L, handle.byteCount)
    }

    @Test
    fun openMissingReturnsSnapshotMissing() = runTest {
        val store = FakeSnapshotStore()
        val result = store.open(BookmarkId("none"))

        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.SNAPSHOT_MISSING, (result as AppResult.Failure).error.code)
    }

    @Test
    fun markCorruptDegradesWithoutRemovingMetadata() = runTest {
        val store = FakeSnapshotStore()
        val bookmarkId = BookmarkId("bm")
        store.write(SnapshotWrite(bookmarkId, 1, "data".toByteArray()))

        store.markUnreadable(bookmarkId, SnapshotError.CORRUPT).requireSuccess()

        val open = store.open(bookmarkId)
        assertTrue(open is AppResult.Failure)
        assertEquals(AppErrorCode.SNAPSHOT_CORRUPT, (open as AppResult.Failure).error.code)
        assertNotNull(store.peek(bookmarkId))
    }

    @Test
    fun writeFailureSurfacesAndPersistsNothing() = runTest {
        val store = FakeSnapshotStore()
        val bookmarkId = BookmarkId("bm")
        store.failNext = AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SNAPSHOT)

        val result = store.write(SnapshotWrite(bookmarkId, 1, "x".toByteArray()))

        assertTrue(result is AppResult.Failure)
        assertNull(store.peek(bookmarkId))
    }

    @Test
    fun removeClearsMetadataAndContent() = runTest {
        val store = FakeSnapshotStore()
        val bookmarkId = BookmarkId("bm")
        store.write(SnapshotWrite(bookmarkId, 1, "x".toByteArray()))

        store.remove(bookmarkId).requireSuccess()

        assertNull(store.peek(bookmarkId))
        assertFalse(store.hasContent(bookmarkId))
    }
}
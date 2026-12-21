package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.contracts.fake.FakeSyncLocalStore
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkPayload
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.FolderPayload
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.Outbox
import com.dunodoge.flowpage.core.model.OutboxKind
import com.dunodoge.flowpage.core.model.OutboxStatus
import com.dunodoge.flowpage.core.model.SyncEntityType
import com.dunodoge.flowpage.core.model.TagPayload
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNCHECKED_CAST")
private fun <T> AppResult<T>.requireSuccess(): T = (this as AppResult.Success<T>).value

/** [SyncLocalStore] contract: precise ack, connection isolation, no echo outbox. */
class SyncLocalStoreContractTest {

    private fun version(rev: Long) = VersionStamp(modifiedAt = rev, rev = rev, writerId = WriterId("w"))

    private fun outbox(
        operationId: String,
        connectionId: ConnectionId,
        target: VersionStamp,
        completedAt: Long? = null,
    ) = Outbox(
        operationId = OperationId(operationId),
        connectionId = connectionId,
        entityType = SyncEntityType.BOOKMARK,
        entityId = "e1",
        kind = OutboxKind.UPSERT,
        targetVersion = target,
        baseVersion = null,
        enqueuedAt = 0L,
        status = OutboxStatus.PENDING,
        lastError = null,
        completedAt = completedAt,
    )

    @Test
    fun acknowledgeRequiresOperationIdAndMatchingTargetVersion() = runTest {
        val store = FakeSyncLocalStore()
        val connectionId = ConnectionId("c")
        val targetV1 = version(1L)
        store.addOutbox(outbox("op1", connectionId, targetV1))

        // Wrong target version must NOT complete the newer edit.
        val wrong = store.acknowledge(RemoteAck(connectionId, OperationId("op1"), version(2L)))
        assertTrue(wrong is AppResult.Failure)
        assertEquals(1, store.outboxCount())

        // Exact match completes it.
        store.acknowledge(RemoteAck(connectionId, OperationId("op1"), targetV1)).requireSuccess()
        assertEquals(0, store.outboxCount())
    }

    @Test
    fun applyRemoteDoesNotEnqueueEchoOutbox() = runTest {
        val store = FakeSyncLocalStore()
        val connectionId = ConnectionId("c")

        store.applyRemote(
            RemoteRecord(
                connectionId = connectionId,
                entityType = SyncEntityType.BOOKMARK,
                entityId = "e1",
                version = version(1L),
                payload = RemoteEntityPayload.Bookmark(BookmarkPayload("https://example.com/e1", "E1", null, null)),
            ),
        ).requireSuccess()

        assertEquals(1, store.appliedCount())
        assertEquals(0, store.outboxCount())
    }

    @Test
    fun roundSnapshotIsConnectionIsolated() = runTest {
        val store = FakeSyncLocalStore()
        val connectionA = ConnectionId("a")
        val connectionB = ConnectionId("b")
        store.addOutbox(outbox("opA", connectionA, version(1L)))
        store.addOutbox(outbox("opB", connectionB, version(1L)))

        val snapshot = store.loadRoundSnapshot(connectionA, limit = 10).requireSuccess()

        assertEquals(1, snapshot.items.size)
        assertEquals(OperationId("opA"), snapshot.items[0].operationId)
    }

    @Test
    fun retainedPendingSurvivesAndFailureIsSurfaceable() = runTest {
        val store = FakeSyncLocalStore()
        store.addOutbox(outbox("op1", ConnectionId("c"), version(1L)))

        store.retainPending(OperationId("op1"), AppError(AppErrorCode.TIMEOUT, OperationKind.SYNC)).requireSuccess()
        assertEquals(1, store.outboxCount())

        store.failNext = AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SYNC)
        val failed = store.acknowledge(RemoteAck(ConnectionId("c"), OperationId("op1"), version(1L)))
        assertTrue(failed is AppResult.Failure)
    }

    @Test
    fun applyRemoteWritesAuthorizedFields() = runTest {
        val store = FakeSyncLocalStore()
        val connectionId = ConnectionId("c")

        val bookmark = BookmarkPayload("https://example.com/bm", "标题", null, null, listOf("t1", "t2"))
        store.applyRemote(
            RemoteRecord(
                connectionId = connectionId,
                entityType = SyncEntityType.BOOKMARK,
                entityId = "bm-1",
                version = version(1L),
                payload = RemoteEntityPayload.Bookmark(bookmark),
            ),
        ).requireSuccess()
        val appliedBookmark = store.appliedBookmark("bm-1")!!
        assertEquals("https://example.com/bm", appliedBookmark.url)
        assertEquals("标题", appliedBookmark.title)
        assertEquals(listOf("t1", "t2"), appliedBookmark.tagIds)

        store.applyRemote(
            RemoteRecord(
                connectionId = connectionId,
                entityType = SyncEntityType.FOLDER,
                entityId = "f1",
                version = version(1L),
                payload = RemoteEntityPayload.Folder(FolderPayload("工作", null, null)),
            ),
        ).requireSuccess()
        assertEquals("工作", store.appliedFolder("f1")!!.name)

        store.applyRemote(
            RemoteRecord(
                connectionId = connectionId,
                entityType = SyncEntityType.TAG,
                entityId = "t1",
                version = version(1L),
                payload = RemoteEntityPayload.Tag(TagPayload("阅读")),
            ),
        ).requireSuccess()
        assertEquals("阅读", store.appliedTag("t1")!!.name)
    }
}
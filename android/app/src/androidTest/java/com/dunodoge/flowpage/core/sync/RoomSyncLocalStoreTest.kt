package com.dunodoge.flowpage.core.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.RemoteAck
import com.dunodoge.flowpage.core.contracts.RemoteApplyOutcome
import com.dunodoge.flowpage.core.contracts.RemoteEntityPayload
import com.dunodoge.flowpage.core.contracts.RemoteRecord
import com.dunodoge.flowpage.core.contracts.SyncRoundSnapshot
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.OutboxEntity
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkPayload
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.SyncEntityType
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Device test for [RoomSyncLocalStore]: bounded/isolated round snapshot, precise ack, no echo outbox. */
@RunWith(AndroidJUnit4::class)
class RoomSyncLocalStoreTest {

    private lateinit var database: FlowPageDatabase
    private lateinit var store: RoomSyncLocalStore
    private val connectionA = ConnectionId("conn-a")
    private val connectionB = ConnectionId("conn-b")

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            FlowPageDatabase::class.java,
        ).allowMainThreadQueries().build()
        store = RoomSyncLocalStore(database, clock = { NOW }, idGenerator = { "conflict-1" })
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun roundSnapshotIsBoundedAndConnectionIsolated() = runBlocking {
        repeat(3) { database.outboxDao().insert(outbox("op-a-$it", connectionA.value, "bm-$it")) }
        database.outboxDao().insert(outbox("op-b-0", connectionB.value, "bm-x"))

        val snapshot = (store.loadRoundSnapshot(connectionA, 2) as AppResult.Success<SyncRoundSnapshot>).value

        assertEquals(connectionA, snapshot.connectionId)
        assertEquals(2, snapshot.items.size)
        assertTrue(snapshot.items.all { it.connectionId == connectionA })
    }

    @Test
    fun acknowledgeRequiresExactTargetVersion() = runBlocking {
        database.outboxDao().insert(outbox("op-1", connectionA.value, "bm-1", modifiedAt = 500, rev = 2, writer = "w"))

        val mismatch = store.acknowledge(
            RemoteAck(connectionA, OperationId("op-1"), VersionStamp(500, 9, WriterId("w"))),
        )
        assertTrue(mismatch is AppResult.Failure)
        assertEquals(
            AppErrorCode.OPERATION_ID_CONFLICT,
            (mismatch as AppResult.Failure).error.code,
        )

        val matched = store.acknowledge(
            RemoteAck(connectionA, OperationId("op-1"), VersionStamp(500, 2, WriterId("w"))),
        )
        assertTrue(matched is AppResult.Success)
        assertEquals("COMPLETED", database.outboxDao().findByOperation("op-1", connectionA.value)?.status)
    }

    @Test
    fun applyRemoteWritesEntityWithoutEchoOutbox() = runBlocking {
        val record = RemoteRecord(
            connectionId = connectionA,
            entityType = SyncEntityType.BOOKMARK,
            entityId = "bm-remote",
            version = VersionStamp(NOW, 1, WriterId("remote-writer")),
            deleted = false,
            payload = RemoteEntityPayload.Bookmark(
                BookmarkPayload(url = "https://example.com/x", title = "T", folderId = null, deletedAt = null),
            ),
        )

        val outcome = (store.applyRemote(record) as AppResult.Success<RemoteApplyOutcome>).value

        assertTrue(outcome is RemoteApplyOutcome.Applied)
        assertEquals(0, database.outboxDao().countForConnection(connectionA.value))
        assertNotNull(database.bookmarkDao().findById("bm-remote"))
    }

    @Test
    fun applyRemoteOlderThanLocalIsStaleIgnored() = runBlocking {
        val newer = RemoteRecord(
            connectionId = connectionA,
            entityType = SyncEntityType.BOOKMARK,
            entityId = "bm-lww",
            version = VersionStamp(2000, 3, WriterId("w")),
            payload = RemoteEntityPayload.Bookmark(
                BookmarkPayload(url = "https://example.com/new", title = "New", folderId = null, deletedAt = null),
            ),
        )
        store.applyRemote(newer)

        val older = newer.copy(
            version = VersionStamp(1000, 1, WriterId("w")),
            payload = RemoteEntityPayload.Bookmark(
                BookmarkPayload(url = "https://example.com/old", title = "Old", folderId = null, deletedAt = null),
            ),
        )
        val outcome = (store.applyRemote(older) as AppResult.Success<RemoteApplyOutcome>).value

        assertTrue(outcome is RemoteApplyOutcome.StaleIgnored)
        assertEquals("New", database.bookmarkDao().findById("bm-lww")?.title)
    }

    @Test
    fun retainPendingKeepsRowForRetry() = runBlocking {
        database.outboxDao().insert(outbox("op-retain", connectionA.value, "bm-1"))

        store.retainPending(
            OperationId("op-retain"),
            AppError(AppErrorCode.NETWORK_INTERRUPTED, OperationKind.SYNC),
        )

        val row = database.outboxDao().findByOperation("op-retain", connectionA.value)
        assertEquals("PENDING", row?.status)
        assertEquals(AppErrorCode.NETWORK_INTERRUPTED.name, row?.lastError)
    }

    private fun outbox(
        operationId: String,
        connectionId: String,
        entityId: String,
        modifiedAt: Long = NOW,
        rev: Long = 1,
        writer: String = "w",
    ): OutboxEntity = OutboxEntity(
        operationId = operationId,
        connectionId = connectionId,
        entityType = SyncEntityType.BOOKMARK.name,
        entityId = entityId,
        kind = "UPSERT",
        targetModifiedAt = modifiedAt,
        targetRev = rev,
        targetWriterId = writer,
        baseModifiedAt = null,
        baseRev = null,
        baseWriterId = null,
        enqueuedAt = NOW,
        status = "PENDING",
        lastError = null,
        completedAt = null,
    )

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
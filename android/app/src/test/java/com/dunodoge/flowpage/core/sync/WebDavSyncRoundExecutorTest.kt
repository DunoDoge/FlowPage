package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.fake.FakeCredentialStore
import com.dunodoge.flowpage.core.contracts.fake.FakeSyncLocalStore
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkPayload
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.ETag
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.Outbox
import com.dunodoge.flowpage.core.model.OutboxKind
import com.dunodoge.flowpage.core.model.OutboxStatus
import com.dunodoge.flowpage.core.model.SyncEntityType
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.network.HttpTransportConfig
import com.dunodoge.flowpage.core.network.OkHttpTransport
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Integration tests for [WebDavSyncRoundExecutor] against MockWebServer using the real
 * [OkHttpWebDavClient] (W5-1) and the contract [FakeSyncLocalStore]. Covers conditional writes,
 * ETag-based content-skip, 412 whole-record LWW, bounded retry and 401 stop.
 */
class WebDavSyncRoundExecutorTest {

    private lateinit var server: MockWebServer
    private lateinit var credentials: FakeCredentialStore
    private lateinit var client: OkHttpWebDavClient
    private lateinit var store: FakeSyncLocalStore
    private lateinit var source: FakeSyncLocalSource
    private val connectionId = ConnectionId("conn-1")
    private val writer = WriterId("writer-local")

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        credentials = FakeCredentialStore()
        runBlockingSeed()
        store = FakeSyncLocalStore()
        source = FakeSyncLocalSource()
        val baseUrl = server.url("/dav/flowpage/")
        client = OkHttpWebDavClient(
            config = WebDavConfig(baseUrl, "alice", connectionId),
            credentialStore = credentials,
            transport = OkHttpTransport.create(
                HttpTransportConfig(2_000L, 2_000L, 1_000_000L),
                server.url("/"),
            ),
            multistatusParser = { bytes ->
                parseWithDom(bytes.toString(Charsets.UTF_8), DavOrigin(baseUrl.scheme, baseUrl.host, baseUrl.port))
            },
        )
    }

    private fun runBlockingSeed() {
        kotlinx.coroutines.runBlocking { credentials.replace(connectionId, CredentialMaterial.of("s3cret")) }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun executor(retry: RetryPolicy = RetryPolicy(maxAttempts = 3, baseDelayMillis = 1L)) =
        WebDavSyncRoundExecutor(
            client = client,
            store = store,
            source = source,
            snapshotSyncEnabled = { false },
            clock = { 1_000L },
            writerId = writer,
            retry = retry,
        )

    private fun bookmarkOutbox(version: VersionStamp): Outbox = Outbox(
        operationId = OperationId("op-1"),
        connectionId = connectionId,
        entityType = SyncEntityType.BOOKMARK,
        entityId = "bm-1",
        kind = OutboxKind.UPSERT,
        targetVersion = version,
        baseVersion = null,
        enqueuedAt = 1_000L,
        status = OutboxStatus.PENDING,
        lastError = null,
        completedAt = null,
    )

    private fun uploadBody(version: VersionStamp, title: String = "T"): UploadBody {
        val payload = BookmarkPayload(url = "https://example.com/x", title = title, folderId = null, deletedAt = null)
        val bytes = SyncEnvelopeEncoder.encode(
            com.dunodoge.flowpage.core.model.RecordType.BOOKMARK,
            "bm-1",
            version,
            SyncEnvelopeEncoder.bookmarkPayload(payload),
        )
        return UploadBody(version, bytes)
    }

    @Test
    fun createUsesIfNoneMatchThenAcknowledges() = runTest {
        val version = VersionStamp(1_000L, 1L, writer)
        store.addOutbox(bookmarkOutbox(version))
        source.uploads["BOOKMARK:bm-1"] = uploadBody(version)
        server.enqueue(multistatus(207, EMPTY))
        server.enqueue(multistatus(207, EMPTY))
        server.enqueue(MockResponse().setResponseCode(201).setHeader("ETag", "\"new\""))

        val result = executor().run(connectionId)

        assertTrue(result is AppResult.Success)
        assertEquals(1, (result as AppResult.Success<SyncRunResult>).value.succeeded)
        assertEquals(0, store.outboxCount())
        server.takeRequest() // folders PROPFIND
        server.takeRequest() // bookmarks PROPFIND
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("*", put.getHeader("If-None-Match"))
    }

    @Test
    fun unchangedEtagSkipsContentGet() = runTest {
        source.etags["BOOKMARK:bm-1"] = ETag("\"e1\"")
        server.enqueue(multistatus(207, EMPTY))
        server.enqueue(multistatus(207, ONE_BOOKMARK_WITH_ETAG))

        executor().run(connectionId)

        // Only the two PROPFIND listings, no GET for unchanged content.
        assertEquals(2, server.requestCount)
    }

    @Test
    fun preconditionConflictRemoteNewerRecordsConflict() = runTest {
        val localVersion = VersionStamp(1_000L, 1L, writer)
        store.addOutbox(bookmarkOutbox(localVersion))
        source.etags["BOOKMARK:bm-1"] = ETag("\"old\"")
        source.uploads["BOOKMARK:bm-1"] = uploadBody(localVersion)
        val remoteNewer = uploadBody(VersionStamp(2_000L, 2L, WriterId("remote"))).bytes.toString(Charsets.UTF_8)

        server.enqueue(multistatus(207, EMPTY))
        server.enqueue(multistatus(207, EMPTY))
        server.enqueue(MockResponse().setResponseCode(412))
        server.enqueue(MockResponse().setResponseCode(200).setHeader("ETag", "\"new\"").setBody(remoteNewer))

        val result = executor().run(connectionId)

        assertTrue(result is AppResult.Success)
        assertEquals(1, (result as AppResult.Success<SyncRunResult>).value.conflicts)
        assertEquals(0, store.outboxCount())
    }

    @Test
    fun serviceUnavailableRetriesThenSucceeds() = runTest {
        val version = VersionStamp(1_000L, 1L, writer)
        store.addOutbox(bookmarkOutbox(version))
        source.uploads["BOOKMARK:bm-1"] = uploadBody(version)
        server.enqueue(multistatus(207, EMPTY))
        server.enqueue(multistatus(207, EMPTY))
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(201).setHeader("ETag", "\"ok\""))

        val result = executor().run(connectionId)

        assertEquals("requestCount", 5, server.requestCount)
        assertTrue(result is AppResult.Success)
        assertEquals(1, (result as AppResult.Success<SyncRunResult>).value.succeeded)
    }

    @Test
    fun unauthorizedStopsRound() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))

        val result = executor().run(connectionId)

        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.AUTHENTICATION_FAILED, (result as AppResult.Failure).error.code)
        assertEquals(1, server.requestCount)
    }

    private fun multistatus(code: Int, body: String): MockResponse =
        MockResponse().setResponseCode(code).setBody(body)

    private companion object {
        const val EMPTY = "<?xml version=\"1.0\"?><D:multistatus xmlns:D=\"DAV:\"/>"
        const val ONE_BOOKMARK_WITH_ETAG =
            "<?xml version=\"1.0\"?><D:multistatus xmlns:D=\"DAV:\"><D:response>" +
                "<D:href>/dav/flowpage/bookmarks/bm-1.json</D:href>" +
                "<D:propstat><D:prop><D:getetag>\"e1\"</D:getetag></D:prop>" +
                "<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response></D:multistatus>"
    }
}

/** In-memory [SyncLocalSource] for executor tests. */
private class FakeSyncLocalSource : SyncLocalSource {
    val etags = HashMap<String, ETag?>()
    val uploads = HashMap<String, UploadBody>()
    var localTombstones: List<LocalTombstone> = emptyList()

    override suspend fun etagOf(connectionId: ConnectionId, entityType: SyncEntityType, entityId: String): ETag? =
        etags["${entityType.name}:$entityId"]

    override suspend fun recordSync(
        connectionId: ConnectionId,
        entityType: SyncEntityType,
        entityId: String,
        etag: ETag?,
        version: VersionStamp,
    ) {
        etags["${entityType.name}:$entityId"] = etag
    }

    override suspend fun envelopeForUpload(entityType: SyncEntityType, entityId: String): UploadBody? =
        uploads["${entityType.name}:$entityId"]

    override suspend fun tombstones(): List<LocalTombstone> = localTombstones
}
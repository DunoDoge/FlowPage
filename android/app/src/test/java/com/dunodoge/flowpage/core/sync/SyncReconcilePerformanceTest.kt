package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.fake.FakeCredentialStore
import com.dunodoge.flowpage.core.contracts.fake.FakeSyncLocalStore
import com.dunodoge.flowpage.core.model.BookmarkPayload
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.ETag
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.Outbox
import com.dunodoge.flowpage.core.model.OutboxKind
import com.dunodoge.flowpage.core.model.OutboxStatus
import com.dunodoge.flowpage.core.model.RecordType
import com.dunodoge.flowpage.core.model.SyncEntityType
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.network.HttpTransportConfig
import com.dunodoge.flowpage.core.network.OkHttpTransport
import com.dunodoge.flowpage.perf.PerformanceDataset
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * 14.2 reconcile performance against a controlled WebDAV service ([MockWebServer]) using the real
 * [WebDavSyncRoundExecutor] + real [OkHttpWebDavClient] + the contract [FakeSyncLocalStore]:
 * - first 1000-bookmark round: no omissions/duplicates (1000 GET content transfers, 2 PROPFIND only);
 * - immediately following unchanged round: content GET = 0, content request count = 0, only 2 PROPFIND;
 * - rate-limit wait (Retry-After) is measured on its own, not hidden in ordinary query time.
 *
 * Uses real wall-clock timing (`runBlocking`, not virtual time) so the numbers reflect real request
 * handling. Payloads use example.com only.
 */
class SyncReconcilePerformanceTest {

    private lateinit var server: MockWebServer
    private lateinit var credentials: FakeCredentialStore
    private lateinit var client: OkHttpWebDavClient
    private val connectionId = ConnectionId("conn-perf")
    private val writer = WriterId(PerformanceDataset.WRITER_ID)
    private val specs = PerformanceDataset.activeBookmarks()
    private val specById = specs.associateBy { it.id }
    private lateinit var origin: HttpUrl

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        origin = server.url("/")
        credentials = FakeCredentialStore()
        runBlocking { credentials.replace(connectionId, CredentialMaterial.of("s3cret")) }
        client = OkHttpWebDavClient(
            config = WebDavConfig(server.url("/dav/flowpage/"), "alice", connectionId),
            credentialStore = credentials,
            transport = OkHttpTransport.create(HttpTransportConfig(2_000L, 2_000L, 1_000_000L), origin),
            multistatusParser = { bytes ->
                parseWithDom(bytes.toString(Charsets.UTF_8), DavOrigin(origin.scheme, origin.host, origin.port))
            },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun firstRoundThenUnchangedRoundCountsAndTime() = runBlocking {
        installFullDispatcher()
        val store = FakeSyncLocalStore()
        val source = PerfSyncLocalSource()
        val executor = WebDavSyncRoundExecutor(client, store, source, { false }, { 1_000L }, writer, RetryPolicy(3, 50L))

        val t0 = System.nanoTime()
        val first = executor.run(connectionId)
        val firstMs = (System.nanoTime() - t0) / 1_000_000
        assertTrue(first is AppResult.Success)
        val v1 = (first as AppResult.Success<SyncRunResult>).value
        println(
            "[PERF][reconcile] first round: succeeded=${v1.succeeded} " +
                "contentTransfers=${v1.contentTransferRequests} failed=${v1.failed} " +
                "requests=${server.requestCount} elapsedMs=$firstMs",
        )
        assertEquals(PerformanceDataset.ACTIVE_BOOKMARKS, v1.succeeded)
        assertEquals(PerformanceDataset.ACTIVE_BOOKMARKS, v1.contentTransferRequests)
        assertEquals(0, v1.failed)
        assertEquals(2 + PerformanceDataset.ACTIVE_BOOKMARKS, server.requestCount)
        assertEquals(PerformanceDataset.ACTIVE_BOOKMARKS, source.etags.size)
        assertEquals(PerformanceDataset.ACTIVE_BOOKMARKS, store.appliedCount())

        val requestsBefore = server.requestCount
        val t1 = System.nanoTime()
        val second = executor.run(connectionId)
        val secondMs = (System.nanoTime() - t1) / 1_000_000
        assertTrue(second is AppResult.Success)
        val v2 = (second as AppResult.Success<SyncRunResult>).value
        println(
            "[PERF][reconcile] unchanged round: succeeded=${v2.succeeded} " +
                "contentTransfers=${v2.contentTransferRequests} requestDelta=${server.requestCount - requestsBefore} " +
                "elapsedMs=$secondMs",
        )
        assertEquals(0, v2.contentTransferRequests)
        assertEquals(2, server.requestCount - requestsBefore)
        assertTrue("unchanged round must be well under 30s, was $secondMs", secondMs < 30_000L)
    }

    @Test
    fun rateLimitWaitIsMeasuredSeparately() = runBlocking {
        val store = FakeSyncLocalStore()
        val source = PerfSyncLocalSource()
        val version = VersionStamp(1_000L, 1L, writer)
        store.addOutbox(bookmarkOutbox(version, entityId = "B-0000"))
        source.uploads["BOOKMARK:B-0000"] = uploadBody(version, entityId = "B-0000")
        var puts = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.method) {
                    "PROPFIND" -> MockResponse().setResponseCode(207).setBody(EMPTY_MULTISTATUS)
                    "PUT" -> {
                        puts += 1
                        if (puts == 1) {
                            MockResponse().setResponseCode(429).setHeader("Retry-After", "1")
                        } else {
                            MockResponse().setResponseCode(201).setHeader("ETag", "\"ok\"")
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val executor = WebDavSyncRoundExecutor(
            client, store, source, { false }, { 1_000L }, writer,
            RetryPolicy(maxAttempts = 3, baseDelayMillis = 1_000L),
        )
        val t0 = System.nanoTime()
        val result = executor.run(connectionId)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000
        println(
            "[PERF][reconcile] rate-limited round: puts=$puts requests=${server.requestCount} " +
                "elapsedMs=$elapsedMs (Retry-After wait ~1000ms measured separately)",
        )
        assertEquals(2, puts)
        assertTrue(result is AppResult.Success)
        assertTrue("elapsed must include the ~1s Retry-After wait, was $elapsedMs", elapsedMs >= 900L)
    }

    private fun installFullDispatcher() {
        val putCount = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: "/"
                return when {
                    request.method == "PROPFIND" && path.contains("/folders/") ->
                        MockResponse().setResponseCode(207).setBody(EMPTY_MULTISTATUS)
                    request.method == "PROPFIND" && path.contains("/bookmarks/") ->
                        MockResponse().setResponseCode(207).setBody(bookmarkListing())
                    request.method == "GET" -> {
                        val id = path.substringAfterLast('/').removeSuffix(".json")
                        val spec = specById[id]
                        MockResponse()
                            .setResponseCode(200)
                            .setHeader("ETag", "\"e-$id\"")
                            .setBody(String(envelopeFor(spec!!), Charsets.UTF_8))
                    }
                    request.method == "PUT" ->
                        MockResponse().setResponseCode(201).setHeader("ETag", "\"new-${putCount.incrementAndGet()}\"")
                    request.method == "DELETE" -> MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
    }

    private fun bookmarkListing(): String {
        val sb = StringBuilder("<?xml version=\"1.0\"?><D:multistatus xmlns:D=\"DAV:\">")
        for (spec in specs) {
            sb.append("<D:response><D:href>/dav/flowpage/bookmarks/${spec.id}.json</D:href>")
                .append("<D:propstat><D:prop><D:getetag>\"e-${spec.id}\"</D:getetag></D:prop>")
                .append("<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>")
        }
        sb.append("</D:multistatus>")
        return sb.toString()
    }

    private fun envelopeFor(spec: PerformanceDataset.BookmarkSpec): ByteArray = SyncEnvelopeEncoder.encode(
        RecordType.BOOKMARK,
        spec.id,
        VersionStamp(spec.modifiedAt, spec.rev, WriterId("remote-writer")),
        SyncEnvelopeEncoder.bookmarkPayload(
            BookmarkPayload(spec.url, spec.title, spec.folderId, null, spec.tagIds),
        ),
    )

    private fun uploadBody(version: VersionStamp, entityId: String): UploadBody {
        val spec = specById[entityId]
            ?: PerformanceDataset.BookmarkSpec(entityId, "https://example.com/bm/$entityId", "T", null, emptyList(), 1_000L, 1L, false, null, null)
        val bytes = SyncEnvelopeEncoder.encode(
            RecordType.BOOKMARK,
            entityId,
            version,
            SyncEnvelopeEncoder.bookmarkPayload(
                BookmarkPayload(spec.url, spec.title, spec.folderId, null, spec.tagIds),
            ),
        )
        return UploadBody(version, bytes)
    }

    private fun bookmarkOutbox(version: VersionStamp, entityId: String): Outbox = Outbox(
        operationId = OperationId("op-$entityId"),
        connectionId = connectionId,
        entityType = SyncEntityType.BOOKMARK,
        entityId = entityId,
        kind = OutboxKind.UPSERT,
        targetVersion = version,
        baseVersion = null,
        enqueuedAt = 1_000L,
        status = OutboxStatus.PENDING,
        lastError = null,
        completedAt = null,
    )

    private companion object {
        const val EMPTY_MULTISTATUS = "<?xml version=\"1.0\"?><D:multistatus xmlns:D=\"DAV:\"/>"
    }
}

/** In-memory [SyncLocalSource] for reconcile performance tests. */
private class PerfSyncLocalSource : SyncLocalSource {
    val etags = HashMap<String, ETag?>()
    val uploads = HashMap<String, UploadBody>()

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

    override suspend fun tombstones(): List<LocalTombstone> = emptyList()
}
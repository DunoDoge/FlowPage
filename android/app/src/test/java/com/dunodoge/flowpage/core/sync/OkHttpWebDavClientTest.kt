package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.contracts.RemoteEntitySet
import com.dunodoge.flowpage.core.contracts.RemotePayload
import com.dunodoge.flowpage.core.contracts.RemoteResourceRef
import com.dunodoge.flowpage.core.contracts.TransportResult
import com.dunodoge.flowpage.core.contracts.fake.FakeCredentialStore
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.ETag
import com.dunodoge.flowpage.core.network.HttpTransportConfig
import com.dunodoge.flowpage.core.network.OkHttpTransport
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.Credentials
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test


/**
 * [OkHttpWebDavClient] wire-level behaviour against MockWebServer: exact method, conditional headers,
 * Depth, request count and status mapping (412 no-retry, 401/403).
 */
class OkHttpWebDavClientTest {

    private lateinit var server: MockWebServer
    private lateinit var store: FakeCredentialStore
    private lateinit var client: OkHttpWebDavClient
    private val connectionId = ConnectionId("conn-1")

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        store = FakeCredentialStore()
        runBlocking { store.replace(connectionId, CredentialMaterial.of("s3cret")) }
        val baseUrl = server.url("/dav/flowpage/")
        client = OkHttpWebDavClient(
            config = WebDavConfig(baseUrl, "alice", connectionId),
            credentialStore = store,
            transport = OkHttpTransport.create(
                HttpTransportConfig(2000L, 2000L, 1_000_000L),
                server.url("/"),
            ),
            multistatusParser = { bytes ->
                parseWithDom(bytes.toString(Charsets.UTF_8), DavOrigin(baseUrl.scheme, baseUrl.host, baseUrl.port))
            },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun createSendsConditionalPutWithIfNoneMatch() = runTest {
        server.enqueue(MockResponse().setResponseCode(201).setHeader("ETag", "\"new\""))

        val result = client.create(
            RemoteResourceRef("/dav/flowpage/bookmarks/bm-1.json"),
            RemotePayload("{}".toByteArray()),
        )

        assertTrue(result is TransportResult.Success)
        val recorded = server.takeRequest()
        assertEquals("PUT", recorded.method)
        assertEquals("/dav/flowpage/bookmarks/bm-1.json", recorded.path)
        assertEquals("*", recorded.getHeader("If-None-Match"))
        assertEquals(Credentials.basic("alice", "s3cret"), recorded.getHeader("Authorization"))
    }

    @Test
    fun updateSendsIfMatch() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setHeader("ETag", "\"v2\""))

        val result = client.update(
            RemoteResourceRef("/dav/flowpage/bookmarks/bm-1.json"),
            ETag("\"v1\""),
            RemotePayload("{}".toByteArray()),
        )

        assertTrue(result is TransportResult.Success)
        val recorded = server.takeRequest()
        assertEquals("PUT", recorded.method)
        assertEquals("\"v1\"", recorded.getHeader("If-Match"))
    }

    @Test
    fun deleteSendsIfMatch() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))

        val result = client.delete(RemoteResourceRef("/dav/flowpage/bookmarks/bm-1.json"), ETag("\"v1\""))

        assertTrue(result is TransportResult.Success)
        val recorded = server.takeRequest()
        assertEquals("DELETE", recorded.method)
        assertEquals("\"v1\"", recorded.getHeader("If-Match"))
    }

    @Test
    fun preconditionFailureIsConditionConflictWithoutRetry() = runTest {
        server.enqueue(MockResponse().setResponseCode(412))

        val result = client.update(
            RemoteResourceRef("/dav/flowpage/bookmarks/bm-1.json"),
            ETag("\"v1\""),
            RemotePayload("{}".toByteArray()),
        )

        assertTrue(result is TransportResult.Failure)
        assertEquals(AppErrorCode.CONDITION_CONFLICT, (result as TransportResult.Failure).error.code)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun unauthorizedMapsToAuthenticationFailed() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))

        val result = client.verifyConnection()

        assertTrue(result is TransportResult.Failure)
        assertEquals(AppErrorCode.AUTHENTICATION_FAILED, (result as TransportResult.Failure).error.code)
    }

    @Test
    fun forbiddenMapsToPermissionDenied() = runTest {
        server.enqueue(MockResponse().setResponseCode(403))

        val result = client.verifyConnection()

        assertTrue(result is TransportResult.Failure)
        assertEquals(AppErrorCode.PERMISSION_DENIED, (result as TransportResult.Failure).error.code)
    }

    @Test
    fun verifyUsesDepthZeroReadOnlyPropfind() = runTest {
        server.enqueue(MockResponse().setResponseCode(207).setBody(EMPTY_MULTISTATUS))

        val result = client.verifyConnection()

        assertTrue(result is TransportResult.Success)
        val recorded = server.takeRequest()
        assertEquals("PROPFIND", recorded.method)
        assertEquals("0", recorded.getHeader("Depth"))
    }

    @Test
    fun listParsesMultistatusAndSkipsNonSuccess() = runTest {
        server.enqueue(MockResponse().setResponseCode(207).setBody(MIXED_MULTISTATUS))

        val result = client.list(RemoteEntitySet.BOOKMARKS)

        assertTrue(result is TransportResult.Success)
        val stats = (result as TransportResult.Success<List<com.dunodoge.flowpage.core.contracts.RemoteResourceStat>>).value
        assertEquals(1, stats.size)
        assertEquals("\"ea\"", stats[0].etag?.value)
        val recorded = server.takeRequest()
        assertEquals("PROPFIND", recorded.method)
        assertEquals("1", recorded.getHeader("Depth"))
    }

    @Test
    fun listExcludesCollectionSelfDirectoryEntry() = runTest {
        // PROPFIND Depth:1 returns the collection's own directory entry (href ending "/") plus files.
        // GET on a directory is rejected by JianguoYun (403 OperationNotAllowed), so list() must drop it.
        server.enqueue(MockResponse().setResponseCode(207).setBody(SELF_PLUS_FILE_MULTISTATUS))

        val result = client.list(RemoteEntitySet.BOOKMARKS)

        assertTrue(result is TransportResult.Success)
        val stats = (result as TransportResult.Success<List<com.dunodoge.flowpage.core.contracts.RemoteResourceStat>>).value
        assertEquals(1, stats.size)
        assertEquals("/dav/flowpage/bookmarks/a.json", stats[0].relativePath)
    }

    private companion object {
        const val EMPTY_MULTISTATUS =
            "<?xml version=\"1.0\"?><D:multistatus xmlns:D=\"DAV:\"/>"

        const val SELF_PLUS_FILE_MULTISTATUS =
            "<?xml version=\"1.0\"?><D:multistatus xmlns:D=\"DAV:\">" +
                "<D:response><D:href>/dav/flowpage/bookmarks/</D:href>" +
                "<D:propstat><D:prop><D:getlastmodified>Sat, 01 Jan 2000 00:00:00 GMT</D:getlastmodified></D:prop>" +
                "<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>" +
                "<D:response><D:href>/dav/flowpage/bookmarks/a.json</D:href>" +
                "<D:propstat><D:prop><D:getetag>\"ef\"</D:getetag></D:prop>" +
                "<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response></D:multistatus>"

        const val MIXED_MULTISTATUS =
            "<?xml version=\"1.0\"?><D:multistatus xmlns:D=\"DAV:\">" +
                "<D:response><D:href>/dav/flowpage/bookmarks/a.json</D:href>" +
                "<D:propstat><D:prop><D:getetag>\"ea\"</D:getetag></D:prop>" +
                "<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>" +
                "<D:response><D:href>/dav/flowpage/bookmarks/b.json</D:href>" +
                "<D:status>HTTP/1.1 403 Forbidden</D:status></D:response></D:multistatus>"
    }
}
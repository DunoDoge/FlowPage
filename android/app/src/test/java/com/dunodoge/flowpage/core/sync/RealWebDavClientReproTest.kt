package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.contracts.CredentialStore
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.RemotePayload
import com.dunodoge.flowpage.core.contracts.RemoteResourceRef
import com.dunodoge.flowpage.core.contracts.TransportResult
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.ETag
import com.dunodoge.flowpage.core.network.HttpLogger
import com.dunodoge.flowpage.core.network.HttpOutcome
import com.dunodoge.flowpage.core.network.HttpRequest
import com.dunodoge.flowpage.core.network.HttpTransport
import com.dunodoge.flowpage.core.network.HttpTransportConfig
import com.dunodoge.flowpage.core.network.OkHttpTransport
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.io.File

/**
 * JVM-only real-network reproduction of the §13.2 `403 PERMISSION_DENIED` (diagnostic, not a gate).
 *
 * It drives the PRODUCTION [OkHttpWebDavClient] and the PRODUCTION [OkHttpTransport.create] against a
 * real JianguoYun WebDAV endpoint and walks verify(PROPFIND, Depth 0) → ensureCollection(MKCOL
 * bookmarks) → create(PUT If-None-Match) → get(GET) → update(PUT If-Match) → delete(DELETE If-Match),
 * printing each request's method / full URL / status / body(≤200B, truncated) plus how the app maps it.
 *
 * Intent: if every step succeeds on this machine (the same network the reviewer curl'd → 201), the
 * production client logic is correct and the device 403 is device-specific (OkHttp/TLS/MTU/proxy);
 * if a step returns 403 here too, the app request logic is at fault and can be diffed against curl.
 *
 * Gating and safety: only runs when `-Drealsync=true` (otherwise JUnit Assume-skips, so the normal
 * 785-case Debug gate is unaffected). Credentials are read at runtime from a local file (path via
 * `-Drealsync.creds` or env `REALSYNC_CREDS`; two lines: account, app-password) and never hardcoded, committed,
 * printed, or attached to any assertion message — the secret only ever enters an in-memory
 * [InMemoryCredentialStore] and the request Authorization header.
 */
class RealWebDavClientReproTest {

    @Test
    fun reproduceRealWebDavFlow() = runBlocking {
        Assume.assumeTrue("enabled with -Drealsync=true", System.getProperty("realsync") == "true")
        val credsPath = System.getProperty("realsync.creds") ?: System.getenv("REALSYNC_CREDS") ?: ""
        val credsFile = File(credsPath)
        Assume.assumeTrue("credentials file not found: $credsPath", credsFile.isFile)
        val lines = credsFile.readLines().map { it.trim() }.filter { it.isNotEmpty() }
        Assume.assumeTrue("credentials file needs two non-empty lines (account, app-password)", lines.size >= 2)
        val account = lines[0]

        val connectionId = ConnectionId("realsync-jvm-probe")
        val baseUrl = "https://dav.jianguoyun.com/dav/".toHttpUrl()
        val store = InMemoryCredentialStore(connectionId, CredentialMaterial.of(lines[1]))
        val inner = OkHttpTransport.create(
            HttpTransportConfig(
                connectTimeoutMillis = 15_000L,
                readTimeoutMillis = 30_000L,
                maxResponseBytes = 4L * 1024L * 1024L,
            ),
            baseUrl,
            HttpLogger.NONE,
        )
        val recording = RecordingTransport(inner)
        val client = OkHttpWebDavClient(
            config = WebDavConfig(baseUrl = baseUrl, account = account, connectionId = connectionId),
            credentialStore = store,
            transport = recording,
            multistatusParser = { DavParseResult.Parsed(emptyList()) },
        )

        val log = StringBuilder()
        fun emit(line: String) {
            println(line)
            log.appendLine(line)
        }

        fun describe(r: TransportResult<*>): String = when (r) {
            is TransportResult.Success -> "SUCCESS"
            is TransportResult.Failure -> "FAILURE(${r.error.code})"
        }

        val ts = System.currentTimeMillis()
        val ref = RemoteResourceRef("bookmarks/probe-$ts.json")
        val steps = mutableListOf<String>()

        emit("[RC-JVM] base=$baseUrl accountLen=${account.length} (secret read at runtime, never printed)")

        // 1. verify: PROPFIND Depth:0 on the collection root
        drainStart(recording); val v = client.verifyConnection(); drainLast(recording, "1.verify", ::emit)
        steps += "verify=${describe(v)}"

        // 2. ensureCollection: MKCOL bookmarks/
        drainStart(recording); val mk = client.ensureCollection("bookmarks"); drainLast(recording, "2.mkcol", ::emit)
        steps += "mkcol=${describe(mk)}"

        // 3. create: PUT If-None-Match:*
        drainStart(recording)
        val create = client.create(ref, RemotePayload("{\"probe\":\"$ts\"}".toByteArray()))
        drainLast(recording, "3.create", ::emit)
        var etag: ETag? = (create as? TransportResult.Success)?.value?.etag
        steps += "create=${describe(create)} etag=${etag?.value}"

        // 4. get: GET (also a fallback source of the ETag)
        drainStart(recording)
        val get = client.get(ref)
        drainLast(recording, "4.get", ::emit)
        if (etag == null) etag = (get as? TransportResult.Success)?.value?.etag
        steps += "get=${describe(get)} etag=${(get as? TransportResult.Success)?.value?.etag?.value}"

        // 5 + 6. update + delete (need an ETag precondition)
        if (etag == null) {
            steps += "update=SKIPPED(no-etag) delete=SKIPPED(no-etag)"
        } else {
            drainStart(recording)
            val update = client.update(ref, etag!!, RemotePayload("{\"probe\":\"updated-$ts\"}".toByteArray()))
            drainLast(recording, "5.update", ::emit)
            val deleteEtag = (update as? TransportResult.Success)?.value?.etag ?: etag!!
            steps += "update=${describe(update)}"

            drainStart(recording)
            val delete = client.delete(ref, deleteEtag)
            drainLast(recording, "6.delete", ::emit)
            steps += "delete=${describe(delete)}"
        }

        emit("[RC-JVM] SUMMARY: ${steps.joinToString(" | ")}")
        val outFile = File(System.getProperty("realsync.out") ?: "realsync-repro-output.txt")
        runCatching { outFile.writeText(log.toString()) }

        // Diagnostic only: we sent every request; the printed statuses are the evidence (a 403 here
        // reproduces the app bug; all 2xx means the device 403 is device-specific). Do not gate the
        // build on a live third-party service's success.
        assertTrue("no HTTP exchange was recorded", recording.events.isNotEmpty())
    }

    private fun drainStart(recording: RecordingTransport) {
        recording.mark()
    }

    private fun drainLast(
        recording: RecordingTransport,
        label: String,
        emit: (String) -> Unit,
    ) {
        recording.eventsSinceMark().forEach { e ->
            val status = if (e.failure != null) "FAIL(${e.failure})" else e.status.toString()
            emit("[RC-JVM] $label ${e.method} ${redactUrl(e.url)} -> $status body=${preview(e.body)}")
        }
    }

    /** Full URL is safe to print (credentials travel in the Authorization header, never in the URL). */
    private fun redactUrl(url: String): String = url

    private fun preview(body: ByteArray): String {
        if (body.isEmpty()) return "\"\""
        val text = body.toString(Charsets.UTF_8).replace(Regex("\\s+"), " ").trim()
        return "\"" + text.take(200) + (if (text.length > 200) "…" else "") + "\""
    }

    private data class Exchange(
        val method: String,
        val url: String,
        val status: Int,
        val body: ByteArray,
        val failure: String?,
    )

    /** Transparent recording decorator over the production transport; never mutates requests/responses. */
    private class RecordingTransport(private val delegate: HttpTransport) : HttpTransport {
        val events = mutableListOf<Exchange>()
        private var mark = 0

        fun mark() {
            mark = events.size
        }

        fun eventsSinceMark(): List<Exchange> =
            if (mark <= events.size) events.subList(mark, events.size).toList() else emptyList()

        override suspend fun execute(request: HttpRequest): HttpOutcome {
            val outcome = delegate.execute(request)
            when (outcome) {
                is HttpOutcome.Response -> events += Exchange(
                    method = request.method,
                    url = request.url,
                    status = outcome.response.status,
                    body = outcome.response.body,
                    failure = null,
                )
                is HttpOutcome.Failure ->
                    events += Exchange(request.method, request.url, -1, ByteArray(0), outcome.code.name)
            }
            return outcome
        }
    }

    /** Minimal in-memory [CredentialStore] (no Android Keystore) holding one connection's secret. */
    private class InMemoryCredentialStore(
        private val onlyConnection: ConnectionId,
        material: CredentialMaterial,
    ) : CredentialStore {
        private var current: CredentialMaterial? = material

        override suspend fun hasUsableCredentials(connectionId: ConnectionId): Boolean =
            connectionId == onlyConnection && current != null

        override suspend fun replace(connectionId: ConnectionId, material: CredentialMaterial): AppResult<Unit> {
            current = material
            return AppResult.Success(Unit)
        }

        override suspend fun readForAuthentication(connectionId: ConnectionId): AppResult<CredentialMaterial> {
            val material = current?.takeIf { connectionId == onlyConnection }
                ?: return AppResult.Failure(AppError(AppErrorCode.CREDENTIAL_UNAVAILABLE, OperationKind.CREDENTIAL))
            return AppResult.Success(material)
        }

        override suspend fun clear(connectionId: ConnectionId): AppResult<Unit> {
            if (connectionId == onlyConnection) current = null
            return AppResult.Success(Unit)
        }

        override suspend fun clearAll(): AppResult<Unit> {
            current = null
            return AppResult.Success(Unit)
        }
    }
}
package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ConnectionVerification
import com.dunodoge.flowpage.core.contracts.CredentialStore
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.RemoteDeleteAck
import com.dunodoge.flowpage.core.contracts.RemoteEntitySet
import com.dunodoge.flowpage.core.contracts.RemotePayload
import com.dunodoge.flowpage.core.contracts.RemoteResourceContent
import com.dunodoge.flowpage.core.contracts.RemoteResourceRef
import com.dunodoge.flowpage.core.contracts.RemoteResourceStat
import com.dunodoge.flowpage.core.contracts.RemoteWriteAck
import com.dunodoge.flowpage.core.contracts.TransportResult
import com.dunodoge.flowpage.core.contracts.WebDavClient
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.ETag
import com.dunodoge.flowpage.core.network.HttpLogger
import com.dunodoge.flowpage.core.network.HttpOutcome
import com.dunodoge.flowpage.core.network.HttpRequest
import com.dunodoge.flowpage.core.network.HttpResponse
import com.dunodoge.flowpage.core.network.HttpTransport
import com.dunodoge.flowpage.core.network.HttpTransportConfig
import com.dunodoge.flowpage.core.network.OkHttpTransport
import com.dunodoge.flowpage.core.network.ResponseHeaders
import com.dunodoge.flowpage.core.network.OriginAuthPolicy
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.ByteArrayInputStream

/**
 * Connection parameters for a WebDAV endpoint. [baseUrl] must be the collection root (with a trailing
 * slash) so that collection and resource paths resolve beneath it.
 */
data class WebDavConfig(
    val baseUrl: HttpUrl,
    val account: String,
    val connectionId: ConnectionId,
    val connectTimeoutMillis: Long = 15_000L,
    val readTimeoutMillis: Long = 30_000L,
    val maxResponseBytes: Long = 16L * 1024L * 1024L,
)

/**
 * Production [WebDavClient] (design D11/D14). Every response maps to a closed [TransportResult]; the
 * ETag is treated as an opaque precondition token. `create` sends `If-None-Match: *`; `update` and
 * `delete` send `If-Match`. A 412 is surfaced as CONDITION_CONFLICT and never retried here — retry
 * and reconciliation belong to the sync layer. Authorization is injected only for the trusted origin.
 */
class OkHttpWebDavClient(
    private val config: WebDavConfig,
    private val credentialStore: CredentialStore,
    private val transport: HttpTransport,
    private val multistatusParser: (ByteArray) -> DavParseResult = defaultMultistatusParser(config),
) : WebDavClient {

    override suspend fun verifyConnection(): TransportResult<ConnectionVerification> =
        when (val result = perform("PROPFIND", config.baseUrl, depth(0), PROPFIND_BODY, XML_CONTENT_TYPE)) {
            is TransportResult.Failure -> result
            is TransportResult.Success -> successOrError(result.value) {
                ConnectionVerification(verifiedAt = System.currentTimeMillis())
            }
        }

    override suspend fun list(set: RemoteEntitySet): TransportResult<List<RemoteResourceStat>> {
        val collectionUrl = config.baseUrl.resolve("${collectionOf(set)}/")
            ?: return failure(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        return when (val result = perform("PROPFIND", collectionUrl, depth(1), PROPFIND_BODY, XML_CONTENT_TYPE)) {
            is TransportResult.Failure -> result
            is TransportResult.Success -> {
                val response = result.value
                val collectionError = statusError(response.status)
                if (collectionError != null) {
                    failure(collectionError)
                } else {
                    when (val parsed = multistatusParser(response.body)) {
                        is DavParseResult.Malformed -> failure(parsed.code)
                        is DavParseResult.Parsed -> TransportResult.Success(
                            parsed.responses
                                .filter { it.statusCode in 200..299 && it.href != null }
                                .map { davResponse ->
                                    RemoteResourceStat(
                                        relativePath = davResponse.href!!,
                                        etag = davResponse.etag?.let { raw -> ETag(raw) },
                                        modifiedAt = null,
                                    )
                                },
                            ResponseHeaders.exposed(response.headers),
                        )
                    }
                }
            }
        }
    }

    override suspend fun get(resource: RemoteResourceRef): TransportResult<RemoteResourceContent> {
        val url = resolveResource(resource) ?: return failure(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        return when (val result = perform("GET", url)) {
            is TransportResult.Failure -> result
            is TransportResult.Success -> successOrError(result.value) { response ->
                RemoteResourceContent(resource, etagOf(response), response.body)
            }
        }
    }

    override suspend fun create(resource: RemoteResourceRef, body: RemotePayload): TransportResult<RemoteWriteAck> {
        val url = resolveResource(resource) ?: return failure(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        val conditional = mapOf(IF_NONE_MATCH to "*")
        return when (val result = perform("PUT", url, conditional, body.bytes, JSON_CONTENT_TYPE)) {
            is TransportResult.Failure -> result
            is TransportResult.Success -> successOrError(result.value) { RemoteWriteAck(etagOf(it)) }
        }
    }

    override suspend fun update(
        resource: RemoteResourceRef,
        etag: ETag,
        body: RemotePayload,
    ): TransportResult<RemoteWriteAck> {
        val url = resolveResource(resource) ?: return failure(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        val conditional = mapOf(IF_MATCH to etag.value)
        return when (val result = perform("PUT", url, conditional, body.bytes, JSON_CONTENT_TYPE)) {
            is TransportResult.Failure -> result
            is TransportResult.Success -> successOrError(result.value) { RemoteWriteAck(etagOf(it)) }
        }
    }

    override suspend fun delete(resource: RemoteResourceRef, etag: ETag): TransportResult<RemoteDeleteAck> {
        val url = resolveResource(resource) ?: return failure(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        val conditional = mapOf(IF_MATCH to etag.value)
        return when (val result = perform("DELETE", url, conditional)) {
            is TransportResult.Failure -> result
            is TransportResult.Success -> successOrError(result.value) { RemoteDeleteAck }
        }
    }

    private suspend fun perform(
        method: String,
        url: HttpUrl,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        contentType: String? = null,
    ): TransportResult<HttpResponse> {
        val authorization = when (val material = credentialStore.readForAuthentication(config.connectionId)) {
            is AppResult.Failure -> return TransportResult.Failure(material.error)
            is AppResult.Success -> {
                var header: String? = null
                material.value.useSecret { chars -> header = Credentials.basic(config.account, String(chars)) }
                header
            }
        }
        val requestHeaders = HashMap(headers)
        if (authorization != null && OriginAuthPolicy.mayAttachAuthorization(url, config.baseUrl)) {
            requestHeaders[AUTHORIZATION] = authorization
        }
        val request = HttpRequest(method, url.toString(), requestHeaders, body, contentType)
        return when (val outcome = transport.execute(request)) {
            is HttpOutcome.Failure -> TransportResult.Failure(AppError.of(outcome.code, OperationKind.SYNC))
            is HttpOutcome.Response -> TransportResult.Success(
                outcome.response,
                ResponseHeaders.exposed(outcome.response.headers),
            )
        }
    }


    /**
     * G1: ensures a per-entity collection exists via MKCOL. Jianguo supports MKCOL for subcollections
     * but rejects root-level PUT, so collections must be created before writing. Treat 2xx / 405
     * (already present) / 409 (already present) as usable; any other status is a protocol error.
     */
    suspend fun ensureCollection(collection: String): TransportResult<Unit> {
        val name = collection.trim().trim('/')
        if (name.isEmpty()) return TransportResult.Success(Unit)
        val url = config.baseUrl.resolve("$name/")
            ?: return TransportResult.Failure(AppError.of(AppErrorCode.REMOTE_PROTOCOL_ERROR, OperationKind.SYNC))
        return when (val result = perform("MKCOL", url)) {
            is TransportResult.Failure -> result
            is TransportResult.Success -> {
                val code = result.value.status
                if (code in 200..299 || code == 405 || code == 409) {
                    TransportResult.Success(Unit, result.responseHeaders)
                } else {
                    TransportResult.Failure(
                        AppError.of(statusError(code) ?: AppErrorCode.REMOTE_PROTOCOL_ERROR, OperationKind.SYNC),
                        result.responseHeaders,
                    )
                }
            }
        }
    }

    private fun resolveResource(resource: RemoteResourceRef): HttpUrl? {
        val path = resource.relativePath.trim()
        if (path.isEmpty()) return null
        return config.baseUrl.resolve(path)
    }

    private fun <T> successOrError(response: HttpResponse, build: (HttpResponse) -> T): TransportResult<T> {
        val error = statusError(response.status)
        val exposed = ResponseHeaders.exposed(response.headers)
        return if (error != null) {
            TransportResult.Failure(AppError.of(error, OperationKind.SYNC), exposed)
        } else {
            TransportResult.Success(build(response), exposed)
        }
    }

    private fun etagOf(response: HttpResponse): ETag? =
        response.headers["etag"]?.trim()?.takeIf { it.isNotEmpty() }?.let { ETag(it) }

    private fun depth(value: Int): Map<String, String> = mapOf("Depth" to value.toString())

    private fun failure(code: AppErrorCode): TransportResult<Nothing> =
        TransportResult.Failure(AppError.of(code, OperationKind.SYNC))

    private fun collectionOf(set: RemoteEntitySet): String = when (set) {
        RemoteEntitySet.BOOKMARKS -> "bookmarks"
        RemoteEntitySet.FOLDERS -> "folders"
        RemoteEntitySet.TAGS -> "tags"
        RemoteEntitySet.TOMBSTONES -> "tombstones"
    }

    companion object {
        private const val AUTHORIZATION = "Authorization"
        private const val IF_MATCH = "If-Match"
        private const val IF_NONE_MATCH = "If-None-Match"
        private const val XML_CONTENT_TYPE = "application/xml; charset=utf-8"
        private const val JSON_CONTENT_TYPE = "application/json; charset=utf-8"
        private val PROPFIND_BODY: ByteArray = (
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                "<D:propfind xmlns:D=\"DAV:\"><D:prop><D:getetag/><D:getlastmodified/></D:prop></D:propfind>"
            ).toByteArray(Charsets.UTF_8)

        /** Default DAV parser for production: Android namespace-aware pull parser over the body. */
        fun defaultMultistatusParser(config: WebDavConfig): (ByteArray) -> DavParseResult = { body ->
            DavMultistatusParser(
                PullParserEventReader(ByteArrayInputStream(body)),
                DavOrigin(config.baseUrl.scheme, config.baseUrl.host, config.baseUrl.port),
            ).parse()
        }

        fun create(
            config: WebDavConfig,
            credentialStore: CredentialStore,
            logger: HttpLogger = HttpLogger.NONE,
        ): OkHttpWebDavClient {
            val transportConfig = HttpTransportConfig(
                connectTimeoutMillis = config.connectTimeoutMillis,
                readTimeoutMillis = config.readTimeoutMillis,
                maxResponseBytes = config.maxResponseBytes,
            )
            val transport = OkHttpTransport.create(transportConfig, config.baseUrl, logger)
            return OkHttpWebDavClient(config, credentialStore, transport)
        }

        fun fromBaseUrl(baseUrl: String, account: String, connectionId: ConnectionId): WebDavConfig =
            WebDavConfig(baseUrl.toHttpUrl(), account, connectionId)
    }
}

/**
 * Status-code to error mapping shared by every WebDAV method (design 2.4/D14). Returns null for a
 * success range; otherwise the stable, user-safe category. 412 stays CONDITION_CONFLICT so callers
 * reconcile instead of blindly retrying; 401/403 stop further writes.
 */
internal fun statusError(status: Int): AppErrorCode? = when {
    status in 200..299 -> null
    status == 401 -> AppErrorCode.AUTHENTICATION_FAILED
    status == 403 -> AppErrorCode.PERMISSION_DENIED
    status == 412 -> AppErrorCode.CONDITION_CONFLICT
    status == 429 -> AppErrorCode.RATE_LIMITED
    status == 502 || status == 503 || status == 504 -> AppErrorCode.SERVICE_UNAVAILABLE
    else -> AppErrorCode.REMOTE_PROTOCOL_ERROR
}
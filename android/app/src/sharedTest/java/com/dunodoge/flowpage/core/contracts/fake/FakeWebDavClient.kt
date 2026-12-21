package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.ConnectionVerification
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
import com.dunodoge.flowpage.core.model.ETag

/**
 * In-memory [WebDavClient] fake. Returns closed [TransportResult] values; carries no response bodies,
 * URLs or auth headers. Failures can be injected for every call, optionally with whitelisted response
 * headers (e.g. `retry-after`) to exercise rate-limit handling.
 */
class FakeWebDavClient : WebDavClient {

    /** Set to make the next call return this failure. */
    var failNext: AppError? = null

    /** Whitelisted response headers carried by an injected [failNext] failure. */
    var failureHeaders: Map<String, String> = emptyMap()

    /** Listing returned by [list]. */
    var listing: List<RemoteResourceStat> = emptyList()

    /** Body returned by [get]. */
    var fetch: ByteArray = ByteArray(0)

    private fun consumeFailure(): AppError? {
        val failure = failNext
        failNext = null
        return failure
    }

    override suspend fun verifyConnection(): TransportResult<ConnectionVerification> {
        consumeFailure()?.let { return TransportResult.Failure(it, failureHeaders) }
        return TransportResult.Success(ConnectionVerification(verifiedAt = 1L))
    }

    override suspend fun list(set: RemoteEntitySet): TransportResult<List<RemoteResourceStat>> {
        consumeFailure()?.let { return TransportResult.Failure(it, failureHeaders) }
        return TransportResult.Success(listing)
    }

    override suspend fun get(resource: RemoteResourceRef): TransportResult<RemoteResourceContent> {
        consumeFailure()?.let { return TransportResult.Failure(it, failureHeaders) }
        return TransportResult.Success(RemoteResourceContent(resource, ETag("etag-1"), fetch))
    }

    override suspend fun create(resource: RemoteResourceRef, body: RemotePayload): TransportResult<RemoteWriteAck> {
        consumeFailure()?.let { return TransportResult.Failure(it, failureHeaders) }
        return TransportResult.Success(RemoteWriteAck(ETag("etag-new")))
    }

    override suspend fun update(
        resource: RemoteResourceRef,
        etag: ETag,
        body: RemotePayload,
    ): TransportResult<RemoteWriteAck> {
        consumeFailure()?.let { return TransportResult.Failure(it, failureHeaders) }
        return TransportResult.Success(RemoteWriteAck(ETag("etag-updated")))
    }

    override suspend fun delete(resource: RemoteResourceRef, etag: ETag): TransportResult<RemoteDeleteAck> {
        consumeFailure()?.let { return TransportResult.Failure(it, failureHeaders) }
        return TransportResult.Success(RemoteDeleteAck)
    }
}

/** Convenience error builder for fakes/tests (never leaks transport detail). */
internal fun transportError(code: com.dunodoge.flowpage.core.model.AppErrorCode): AppError =
    AppError(code, OperationKind.SYNC)
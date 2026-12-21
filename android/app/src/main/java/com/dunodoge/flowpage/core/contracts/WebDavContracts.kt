package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.model.ETag

/**
 * Closed transport result (design 2.2). It carries either a typed value or a stable [AppError]; it
 * NEVER exposes HTTP response bodies, URLs, auth headers or library exceptions to callers/UI.
 *
 * Minimal contract extension (approved for W6 Retry-After): [responseHeaders] carries only a small
 * whitelisted set of response headers (retry-after/etag/last-modified/content-type/content-length),
 * added with a default empty value so existing constructors/usages stay source-compatible. Bodies,
 * URLs, auth headers and cookies are never exposed here.
 */
sealed interface TransportResult<out T> {

    val responseHeaders: Map<String, String>

    data class Success<T>(
        val value: T,
        override val responseHeaders: Map<String, String> = emptyMap(),
    ) : TransportResult<T>

    data class Failure(
        val error: AppError,
        override val responseHeaders: Map<String, String> = emptyMap(),
    ) : TransportResult<Nothing>
}

/** The set of remote resources to enumerate for one PROPFIND. */
enum class RemoteEntitySet {
    BOOKMARKS,
    FOLDERS,
    TAGS,
    TOMBSTONES,
}

/** Remote resource stat from a PROPFIND listing. [relativePath] is a server-relative path, not identity. */
data class RemoteResourceStat(
    val relativePath: String,
    val etag: ETag?,
    val modifiedAt: Long?,
)

/** Reference to a remote resource by its server-relative path. */
data class RemoteResourceRef(val relativePath: String)

/** Fetched remote content with its ETag (if any). */
data class RemoteResourceContent(
    val ref: RemoteResourceRef,
    val etag: ETag?,
    val bytes: ByteArray,
)

/** Body to write to a remote resource. */
data class RemotePayload(val bytes: ByteArray)

/** Acknowledgement of a remote create/update; carries the new ETag if the server returned one. */
data class RemoteWriteAck(val etag: ETag?)

/** Acknowledgement of a remote delete. */
data object RemoteDeleteAck

/** Result of [WebDavClient.verifyConnection]. */
data class ConnectionVerification(val verifiedAt: Long)

/**
 * WebDAV transport contract (design 2.2 / D14). ETag is opaque: used only for preconditions, never
 * parsed. Every response maps to a [TransportResult]; no raw transport detail ever leaks upward.
 *
 * Postconditions:
 * - [update] sends a conditional write (`If-Match: etag`); [create] uses `If-None-Match: *`.
 * - Missing/invalid ETag is represented as an [AppError], never silently treated as success.
 */
interface WebDavClient {

    suspend fun verifyConnection(): TransportResult<ConnectionVerification>

    suspend fun list(set: RemoteEntitySet): TransportResult<List<RemoteResourceStat>>

    suspend fun get(resource: RemoteResourceRef): TransportResult<RemoteResourceContent>

    suspend fun create(resource: RemoteResourceRef, body: RemotePayload): TransportResult<RemoteWriteAck>

    suspend fun update(resource: RemoteResourceRef, etag: ETag, body: RemotePayload): TransportResult<RemoteWriteAck>

    suspend fun delete(resource: RemoteResourceRef, etag: ETag): TransportResult<RemoteDeleteAck>
}
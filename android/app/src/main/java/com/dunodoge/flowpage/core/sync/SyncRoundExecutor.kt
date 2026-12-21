package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.RemoteAck
import com.dunodoge.flowpage.core.contracts.RemoteApplyOutcome
import com.dunodoge.flowpage.core.contracts.RemoteEntityPayload
import com.dunodoge.flowpage.core.contracts.RemoteEntitySet
import com.dunodoge.flowpage.core.contracts.RemotePayload
import com.dunodoge.flowpage.core.contracts.RemoteRecord
import com.dunodoge.flowpage.core.contracts.RemoteResourceRef
import com.dunodoge.flowpage.core.contracts.RemoteResourceStat
import com.dunodoge.flowpage.core.contracts.SyncLocalStore
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.TransportResult
import com.dunodoge.flowpage.core.contracts.WebDavClient
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkPayload
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.ConflictId
import com.dunodoge.flowpage.core.model.ConflictResolution
import com.dunodoge.flowpage.core.model.ConflictWinner
import com.dunodoge.flowpage.core.model.ETag
import com.dunodoge.flowpage.core.model.FolderPayload
import com.dunodoge.flowpage.core.model.Outbox
import com.dunodoge.flowpage.core.model.RecordType
import com.dunodoge.flowpage.core.model.SyncConflict
import com.dunodoge.flowpage.core.model.SyncEntityType
import com.dunodoge.flowpage.core.model.TagPayload
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Local view the round executor reads from (etags, upload envelopes, tombstones). */
interface SyncLocalSource {
    suspend fun etagOf(connectionId: ConnectionId, entityType: SyncEntityType, entityId: String): ETag?
    suspend fun recordSync(
        connectionId: ConnectionId,
        entityType: SyncEntityType,
        entityId: String,
        etag: ETag?,
        version: VersionStamp,
    )
    suspend fun envelopeForUpload(entityType: SyncEntityType, entityId: String): UploadBody?
    suspend fun tombstones(): List<LocalTombstone>
}

/** Encoded upsert envelope plus the local version it represents. */
data class UploadBody(val version: VersionStamp, val bytes: ByteArray)

/** A local deletion fact to publish before deleting the entity resource (D14/D25). */
data class LocalTombstone(val entityType: SyncEntityType, val entityId: String, val version: VersionStamp)

/**
 * Bounded retry policy (design D16). Uses increasing delays and at most [maxAttempts] attempts.
 * The [WebDavClient] transport result now carries whitelisted response headers (#26), so a server
 * `Retry-After` hint is honoured: wait the given delay when it is <= [RETRY_AFTER_MAX_MILLIS], and
 * stop early (no further retries) when it exceeds that ceiling; otherwise a deterministic bounded
 * backoff is applied for the retryable categories.
 */
class RetryPolicy(
    val maxAttempts: Int = 3,
    val baseDelayMillis: Long = 50L,
) {
    fun isRetryable(code: AppErrorCode): Boolean = when (code) {
        AppErrorCode.RATE_LIMITED,
        AppErrorCode.SERVICE_UNAVAILABLE,
        AppErrorCode.TIMEOUT,
        AppErrorCode.NETWORK_INTERRUPTED,
        AppErrorCode.OFFLINE,
        -> true
        else -> false
    }

    suspend fun <T> execute(
        block: suspend () -> TransportResult<T>,
    ): TransportResult<T> {
        var attempt = 1
        var backoff = baseDelayMillis
        while (true) {
            val result = block()
            if (result is TransportResult.Success) return result
            val failure = result as TransportResult.Failure
            if (!isRetryable(failure.error.code) || attempt >= maxAttempts) return result
            val retryAfter = com.dunodoge.flowpage.core.network.ResponseHeaders
                .retryAfterMillis(failure.responseHeaders)
            if (retryAfter != null) {
                if (retryAfter > RETRY_AFTER_MAX_MILLIS) return result
                delay(retryAfter)
            } else {
                delay(backoff)
                backoff *= 2
            }
            attempt += 1
        }
    }

    companion object {
        /** Retry-After values above this (5s) cause an early stop rather than waiting (design D16). */
        const val RETRY_AFTER_MAX_MILLIS: Long = 5_000L
    }
}

/** Encodes a versioned upsert envelope (schemaVersion=1) as the wire JSON bytes. */
object SyncEnvelopeEncoder {
    fun encode(recordType: RecordType, entityId: String, version: VersionStamp, payload: JsonObject): ByteArray {
        val envelope = buildJsonObject {
            put("schemaVersion", com.dunodoge.flowpage.core.model.SyncEnvelope.CURRENT_SCHEMA_VERSION)
            put("recordType", recordType.name)
            put("entityId", entityId)
            put("rev", version.rev)
            put("modifiedAt", version.modifiedAt)
            put("writerId", version.writerId.value)
            put("payload", payload)
        }
        return envelope.toString().toByteArray(Charsets.UTF_8)
    }

    fun bookmarkPayload(payload: BookmarkPayload): JsonObject = buildJsonObject {
        put("url", payload.url)
        put("title", payload.title)
        if (payload.folderId == null) put("folderId", null as String?) else put("folderId", payload.folderId)
        if (payload.deletedAt == null) put("deletedAt", null as Long?) else put("deletedAt", payload.deletedAt)
        putJsonArray("tagIds") { payload.tagIds.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
    }

    fun folderPayload(payload: FolderPayload): JsonObject = buildJsonObject {
        put("name", payload.name)
        if (payload.parentId == null) put("parentId", null as String?) else put("parentId", payload.parentId)
        if (payload.deletedAt == null) put("deletedAt", null as Long?) else put("deletedAt", payload.deletedAt)
    }

    fun tagPayload(payload: TagPayload): JsonObject = buildJsonObject { put("name", payload.name) }
}

/**
 * WebDAV reconciliation round (design D14/D15/D25). Fixed order: local tombstones first, then Folder
 * download/upload before Bookmark download/upload. Download skips content GET when the local and
 * remote ETag match; unmatched/deleted records are applied via whole-record LWW in [SyncLocalStore].
 * Upload uses conditional writes (create If-None-Match, update/delete If-Match); a 412 triggers a
 * read + LWW reconcile (local win retries once with the fresh ETag; remote/tombstone win is recorded
 * as a conflict, never re-uploaded). 401/403 stop the round without retry. Snapshot sync defaults off
 * so no snapshot traffic is emitted when disabled.
 */
class WebDavSyncRoundExecutor(
    private val client: WebDavClient,
    private val store: SyncLocalStore,
    private val source: SyncLocalSource,
    private val snapshotSyncEnabled: () -> Boolean,
    private val clock: () -> Long,
    private val writerId: WriterId,
    private val retry: RetryPolicy = RetryPolicy(),
    private val maxRoundItems: Int = 100,
    private val collectionProvisioner: SyncCollectionProvisioner? = null,
) : SyncRoundBody {

    override suspend fun run(connectionId: ConnectionId): AppResult<SyncRunResult> {
        val counters = Counters()
        // G1: ensure required collections exist (MKCOL) before any read/write; best-effort.
        collectionProvisioner?.let { provisioner ->
            for (collection in SyncResourcePaths.allCollections()) {
                provisioner.ensure(collection)
            }
        }
        val fatal = tombstonePhase(connectionId, counters)
        if (fatal != null) return AppResult.Failure(fatal)
        if (downloadPhase(connectionId, SyncEntityType.FOLDER, RemoteEntitySet.FOLDERS, counters) != null) {
            return AppResult.Failure(counters.fatal ?: AppError(AppErrorCode.SERVICE_UNAVAILABLE, OperationKind.SYNC))
        }
        if (downloadPhase(connectionId, SyncEntityType.BOOKMARK, RemoteEntitySet.BOOKMARKS, counters) != null) {
            return AppResult.Failure(counters.fatal ?: AppError(AppErrorCode.SERVICE_UNAVAILABLE, OperationKind.SYNC))
        }
        uploadPhase(connectionId, SyncEntityType.FOLDER, counters)
        if (counters.fatal != null) return AppResult.Failure(counters.fatal!!)
        uploadPhase(connectionId, SyncEntityType.BOOKMARK, counters)
        if (counters.fatal != null) return AppResult.Failure(counters.fatal!!)
        return AppResult.Success(
            SyncRunResult(
                succeeded = counters.succeeded,
                pending = counters.pending,
                conflicts = counters.conflicts,
                failed = counters.failed,
                contentTransferRequests = counters.contentTransfers,
                errors = counters.errors.toMap(),
            ),
        )
    }

    internal suspend fun downloadPhase(
        connectionId: ConnectionId,
        entityType: SyncEntityType,
        set: RemoteEntitySet,
        counters: Counters,
    ): AppError? {
        val listed = retry.execute { client.list(set) }
        when (listed) {
            is TransportResult.Failure -> return absorbGlobal(listed.error, counters)
            is TransportResult.Success -> Unit
        }
        val stats = (listed as TransportResult.Success).value
        for (stat in stats) {
            if (counters.fatal != null) return counters.fatal
            downloadOne(connectionId, entityType, stat, counters)
        }
        return counters.fatal
    }

    private suspend fun downloadOne(
        connectionId: ConnectionId,
        entityType: SyncEntityType,
        stat: RemoteResourceStat,
        counters: Counters,
    ) {
        val entityId = SyncResourcePaths.entityIdOf(stat.relativePath)
        val localEtag = source.etagOf(connectionId, entityType, entityId)
        if (stat.etag != null && localEtag != null && stat.etag.value == localEtag.value) {
            return // Unchanged: skip content transfer (D14).
        }
        val got = retry.execute { client.get(RemoteResourceRef(stat.relativePath)) }
        when (got) {
            is TransportResult.Failure -> {
                if (absorbGlobal(got.error, counters) != null) return
                counterError(got.error.code, counters); counters.failed += 1
            }
            is TransportResult.Success -> {
                counters.contentTransfers += 1
                val content = got.value
                when (val decoded = SyncWireCodec.decodeEnvelope(String(content.bytes, Charsets.UTF_8))) {
                    is WireDecodeOutcome.Isolated -> Unit // Future major/type: isolate this resource only.
                    is WireDecodeOutcome.Rejected -> {
                        counterError(decoded.code, counters); counters.failed += 1
                    }
                    is WireDecodeOutcome.Decoded -> {
                        val record = toRemoteRecord(connectionId, decoded.record)
                        finishApplied(record, entityType, entityId, content.etag, counters)
                    }
                }
            }
        }
    }

    private suspend fun finishApplied(
        record: RemoteRecord,
        entityType: SyncEntityType,
        entityId: String,
        remoteEtag: ETag?,
        counters: Counters,
    ) {
        when (val applied = store.applyRemote(record)) {
            is AppResult.Failure -> {
                counterError(applied.error.code, counters); counters.failed += 1
            }
            is AppResult.Success -> when (val outcome = applied.value) {
                is RemoteApplyOutcome.Applied -> {
                    source.recordSync(record.connectionId, entityType, entityId, remoteEtag, record.version)
                    counters.succeeded += 1
                }
                is RemoteApplyOutcome.Conflict -> counters.conflicts += 1
                RemoteApplyOutcome.StaleIgnored -> Unit
                RemoteApplyOutcome.Unsupported -> Unit
            }
        }
    }

    internal suspend fun uploadPhase(
        connectionId: ConnectionId,
        entityType: SyncEntityType,
        counters: Counters,
    ) {
        val snapshot = when (val loaded = store.loadRoundSnapshot(connectionId, maxRoundItems)) {
            is AppResult.Failure -> {
                counterError(loaded.error.code, counters); counters.failed += 1; return
            }
            is AppResult.Success -> loaded.value
        }
        for (item in snapshot.items.filter { it.entityType == entityType }) {
            if (counters.fatal != null) return
            uploadOne(connectionId, item, counters)
        }
    }

    private suspend fun uploadOne(connectionId: ConnectionId, item: Outbox, counters: Counters) {
        val upload = source.envelopeForUpload(item.entityType, item.entityId)
        if (upload == null) {
            store.retainPending(item.operationId, AppError(AppErrorCode.REMOTE_PROTOCOL_ERROR, OperationKind.SYNC))
            counters.pending += 1
            return
        }
        val etag = source.etagOf(connectionId, item.entityType, item.entityId)
        val ref = RemoteResourceRef(SyncResourcePaths.relativePathOf(item.entityType, item.entityId))
        if (etag == null) {
            writeOutcome(retry.execute { client.create(ref, RemotePayload(upload.bytes)) }, connectionId, item, null, counters)
        } else {
            writeOutcome(retry.execute { client.update(ref, etag, RemotePayload(upload.bytes)) }, connectionId, item, etag, counters)
        }
    }

    private suspend fun writeOutcome(
        result: TransportResult<com.dunodoge.flowpage.core.contracts.RemoteWriteAck>,
        connectionId: ConnectionId,
        item: Outbox,
        baseEtag: ETag?,
        counters: Counters,
    ) {
        when (result) {
            is TransportResult.Failure -> handleWriteFailure(result.error, connectionId, item, counters)
            is TransportResult.Success -> {
                // G2: a 201/200 PUT may omit ETag (Jianguo). Learn it via a follow-up read; never mark
                // the record in-sync without a confirmed ETag (it stays un-reconciled for the next round).
                val ref = RemoteResourceRef(SyncResourcePaths.relativePathOf(item.entityType, item.entityId))
                val confirmedEtag = result.value.etag ?: learnEtag(ref)
                store.acknowledge(RemoteAck(connectionId, item.operationId, item.targetVersion))
                if (confirmedEtag != null) {
                    source.recordSync(connectionId, item.entityType, item.entityId, confirmedEtag, item.targetVersion)
                }
                counters.succeeded += 1
            }
        }
    }

    private suspend fun learnEtag(ref: RemoteResourceRef): ETag? {
        val fetched = client.get(ref)
        return (fetched as? TransportResult.Success)?.value?.etag
    }

    private suspend fun handleWriteFailure(
        error: AppError,
        connectionId: ConnectionId,
        item: Outbox,
        counters: Counters,
    ) {
        if (error.code == AppErrorCode.AUTHENTICATION_FAILED || error.code == AppErrorCode.PERMISSION_DENIED) {
            counters.fatal = error
            return
        }
        if (error.code != AppErrorCode.CONDITION_CONFLICT) {
            store.retainPending(item.operationId, error)
            counters.pending += 1
            return
        }
        reconcileConflict(connectionId, item, counters)
    }

    /** 412: read remote, resolve by whole-record LWW, retry-once on local win, record conflict otherwise. */
    private suspend fun reconcileConflict(connectionId: ConnectionId, item: Outbox, counters: Counters) {
        val ref = RemoteResourceRef(SyncResourcePaths.relativePathOf(item.entityType, item.entityId))
        val remote = client.get(ref)
        if (remote is TransportResult.Failure) {
            store.retainPending(item.operationId, remote.error)
            counters.pending += 1
            return
        }
        val content = (remote as TransportResult.Success).value
        val decoded = SyncWireCodec.decodeEnvelope(String(content.bytes, Charsets.UTF_8))
        val remoteRecord = (decoded as? WireDecodeOutcome.Decoded)?.let { toRemoteRecord(connectionId, it.record) }
        val localVersion = item.targetVersion
        val remoteVersion = remoteRecord?.version
        val localWins = remoteVersion == null || localVersion > remoteVersion
        val winner = if (localWins) ConflictWinner.LOCAL else ConflictWinner.REMOTE
        store.retainConflict(
            SyncConflict(
                conflictId = ConflictId("${item.operationId.value}-${clock()}"),
                connectionId = connectionId,
                entityType = item.entityType,
                entityId = item.entityId,
                localRev = localVersion.rev,
                remoteRev = remoteVersion?.rev ?: 0L,
                localEtag = source.etagOf(connectionId, item.entityType, item.entityId),
                remoteEtag = content.etag,
                localVersion = localVersion,
                remoteVersion = remoteVersion ?: localVersion,
                occurredAt = clock(),
                winner = winner,
                resolution = ConflictResolution.LWW,
            ),
        )
        counters.conflicts += 1
        if (localWins) {
            val upload = source.envelopeForUpload(item.entityType, item.entityId) ?: return
            val retried = content.etag?.let { client.update(ref, it, RemotePayload(upload.bytes)) }
            if (retried is TransportResult.Success) {
                store.acknowledge(RemoteAck(connectionId, item.operationId, item.targetVersion))
                source.recordSync(connectionId, item.entityType, item.entityId, retried.value.etag, item.targetVersion)
            } else {
                store.retainPending(item.operationId, AppError(AppErrorCode.CONDITION_CONFLICT, OperationKind.SYNC))
            }
        } else {
            // Remote/tombstone wins: apply remote, complete the losing local intent (no re-upload).
            remoteRecord?.let { store.applyRemote(it) }
            store.acknowledge(RemoteAck(connectionId, item.operationId, item.targetVersion))
        }
    }

    private fun absorbGlobal(error: AppError, counters: Counters): AppError? {
        return when (error.code) {
            AppErrorCode.AUTHENTICATION_FAILED, AppErrorCode.PERMISSION_DENIED -> {
                counters.fatal = error
                error
            }
            AppErrorCode.OFFLINE -> {
                counters.fatal = error
                error
            }
            else -> {
                counterError(error.code, counters)
                null
            }
        }
    }

    private fun toRemoteRecord(connectionId: ConnectionId, record: WireRecord): RemoteRecord {
        val payload = when (record) {
            is WireRecord.Bookmark -> RemoteEntityPayload.Bookmark(record.typed.payload)
            is WireRecord.Folder -> RemoteEntityPayload.Folder(record.typed.payload)
            is WireRecord.Tag -> RemoteEntityPayload.Tag(record.typed.payload)
        }
        val deleted = when (record) {
            is WireRecord.Bookmark -> record.typed.payload.deletedAt != null
            is WireRecord.Folder -> record.typed.payload.deletedAt != null
            is WireRecord.Tag -> false
        }
        val entityType = when (record) {
            is WireRecord.Bookmark -> SyncEntityType.BOOKMARK
            is WireRecord.Folder -> SyncEntityType.FOLDER
            is WireRecord.Tag -> SyncEntityType.TAG
        }
        return RemoteRecord(
            connectionId = connectionId,
            entityType = entityType,
            entityId = record.entityId,
            version = record.version,
            deleted = deleted,
            payload = if (deleted) null else payload,
        )
    }

    private fun counterError(code: AppErrorCode, counters: Counters) {
        counters.errors[code] = (counters.errors[code] ?: 0) + 1
    }

    /** Mutable per-round counters (internal aggregation only; never leaks transport detail). */
    class Counters {
        var succeeded = 0
        var pending = 0
        var conflicts = 0
        var failed = 0
        var contentTransfers = 0
        var fatal: AppError? = null
        val errors = LinkedHashMap<AppErrorCode, Int>()
    }


    internal suspend fun tombstonePhase(connectionId: ConnectionId, counters: Counters): AppError? {
        for (tombstone in source.tombstones()) {
            if (counters.fatal != null) return counters.fatal
            val ref = RemoteResourceRef(SyncResourcePaths.relativePathOf(tombstone.entityType, tombstone.entityId))
            val expected = source.etagOf(connectionId, tombstone.entityType, tombstone.entityId)
                ?: continue // No confirmed ETag yet; leave for a later round (never unconditional).
            // G3: Jianguo does not enforce If-Match on DELETE. Read the current ETag and only delete when
            // it matches the expected value; on mismatch treat as a conflict and never delete.
            when (val current = client.get(ref)) {
                is TransportResult.Failure -> {
                    if (absorbGlobal(current.error, counters) != null) return counters.fatal
                    counterError(current.error.code, counters)
                    counters.failed += 1
                }
                is TransportResult.Success -> {
                    val currentEtag = current.value.etag
                    if (currentEtag != null && currentEtag.value == expected.value) {
                        when (val deleted = client.delete(ref, expected)) {
                            is TransportResult.Failure -> {
                                if (absorbGlobal(deleted.error, counters) != null) return counters.fatal
                                counterError(deleted.error.code, counters)
                                counters.failed += 1
                            }
                            is TransportResult.Success -> {
                                source.recordSync(connectionId, tombstone.entityType, tombstone.entityId, null, tombstone.version)
                                counters.succeeded += 1
                            }
                        }
                    } else {
                        counters.conflicts += 1
                    }
                }
            }
        }
        return counters.fatal
    }
}

/** Best-effort provisioner that ensures a server collection exists (MKCOL) before a round (G1). */
fun interface SyncCollectionProvisioner {
    suspend fun ensure(collection: String): Boolean
}

/** Deterministic server-relative paths for resources (fixtures: `<collection>/<id>.json`). */
object SyncResourcePaths {
    fun collectionOf(entityType: SyncEntityType): String = when (entityType) {
        SyncEntityType.BOOKMARK -> "bookmarks"
        SyncEntityType.FOLDER -> "folders"
        SyncEntityType.TAG -> "tags"
        SyncEntityType.TOMBSTONE -> "tombstones"
    }

    fun allCollections(): List<String> = SyncEntityType.values().map { collectionOf(it) }

    fun relativePathOf(entityType: SyncEntityType, entityId: String): String =
        "${collectionOf(entityType)}/$entityId.json"

    fun entityIdOf(relativePath: String): String {
        val name = relativePath.substringAfterLast('/')
        return if (name.endsWith(".json")) name.dropLast(".json".length) else name
    }
}
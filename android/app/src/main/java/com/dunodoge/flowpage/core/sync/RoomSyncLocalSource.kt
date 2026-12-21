package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.database.SyncRecordEntity
import com.dunodoge.flowpage.core.model.BookmarkPayload
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.ETag
import com.dunodoge.flowpage.core.model.FolderPayload
import com.dunodoge.flowpage.core.model.RecordSyncState
import com.dunodoge.flowpage.core.model.RecordType
import com.dunodoge.flowpage.core.model.SyncEntityType
import com.dunodoge.flowpage.core.model.TagPayload
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId

/**
 * Room-backed [SyncLocalSource] (design D14). Reads the on-device entity + recorded ETag for the round
 * executor and encodes upload envelopes; records the confirmed ETag/version after a successful
 * create/update/get. Only authorized B-04 metadata is emitted; reading positions and credentials are
 * never included.
 */
class RoomSyncLocalSource(
    private val database: FlowPageDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) : SyncLocalSource {

    override suspend fun etagOf(connectionId: ConnectionId, entityType: SyncEntityType, entityId: String): ETag? =
        database.syncRecordDao().find(connectionId.value, entityType.name, entityId)?.etag?.let { ETag(it) }

    override suspend fun recordSync(
        connectionId: ConnectionId,
        entityType: SyncEntityType,
        entityId: String,
        etag: ETag?,
        version: VersionStamp,
    ) {
        database.syncRecordDao().upsert(
            SyncRecordEntity(
                connectionId = connectionId.value,
                entityType = entityType.name,
                entityId = entityId,
                lastSyncedModifiedAt = version.modifiedAt,
                lastSyncedRev = version.rev,
                lastSyncedWriterId = version.writerId.value,
                etag = etag?.value,
                lastSyncedAt = clock(),
                state = RecordSyncState.IN_SYNC.name,
                lastError = null,
            ),
        )
    }

    override suspend fun envelopeForUpload(entityType: SyncEntityType, entityId: String): UploadBody? =
        when (entityType) {
            SyncEntityType.BOOKMARK -> bookmarkEnvelope(entityId)
            SyncEntityType.FOLDER -> folderEnvelope(entityId)
            SyncEntityType.TAG -> tagEnvelope(entityId)
            SyncEntityType.TOMBSTONE -> null
        }

    private suspend fun bookmarkEnvelope(entityId: String): UploadBody? {
        val entity = database.bookmarkDao().findById(entityId) ?: return null
        val version = VersionStamp(entity.modifiedAt, entity.rev, WriterId(entity.writerId))
        val payload = BookmarkPayload(
            url = entity.url,
            title = entity.title,
            folderId = entity.folderId,
            deletedAt = entity.deletedAt,
            tagIds = database.bookmarkTagDao().tagIdsOf(entityId),
        )
        val bytes = SyncEnvelopeEncoder.encode(
            RecordType.BOOKMARK,
            entityId,
            version,
            SyncEnvelopeEncoder.bookmarkPayload(payload),
        )
        return UploadBody(version, bytes)
    }

    private suspend fun folderEnvelope(entityId: String): UploadBody? {
        val entity = database.folderDao().findById(entityId) ?: return null
        val version = VersionStamp(entity.modifiedAt, entity.rev, WriterId(entity.writerId))
        val payload = FolderPayload(
            name = entity.name,
            parentId = if (entity.parentKey == ROOT_PARENT_KEY) null else entity.parentKey,
            deletedAt = entity.deletedAt,
        )
        val bytes = SyncEnvelopeEncoder.encode(
            RecordType.FOLDER,
            entityId,
            version,
            SyncEnvelopeEncoder.folderPayload(payload),
        )
        return UploadBody(version, bytes)
    }

    private suspend fun tagEnvelope(entityId: String): UploadBody? {
        val entity = database.tagDao().findById(entityId) ?: return null
        val version = VersionStamp(entity.modifiedAt, entity.rev, WriterId(entity.writerId))
        val bytes = SyncEnvelopeEncoder.encode(
            RecordType.TAG,
            entityId,
            version,
            SyncEnvelopeEncoder.tagPayload(TagPayload(entity.name)),
        )
        return UploadBody(version, bytes)
    }

    override suspend fun tombstones(): List<LocalTombstone> =
        database.tombstoneDao().all().map { row ->
            LocalTombstone(
                entityType = SyncEntityType.valueOf(row.entityType),
                entityId = row.entityId,
                version = VersionStamp(row.versionModifiedAt, row.versionRev, WriterId(row.versionWriterId)),
            )
        }
}
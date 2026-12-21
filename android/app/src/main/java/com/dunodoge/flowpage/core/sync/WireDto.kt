package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkPayload
import com.dunodoge.flowpage.core.model.FolderPayload
import com.dunodoge.flowpage.core.model.RecordType
import com.dunodoge.flowpage.core.model.SyncEnvelope
import com.dunodoge.flowpage.core.model.TagPayload
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * Explicit wire DTOs (design D12). Every core field is required (no defaults masking absence); only
 * authorized B-04 metadata is represented, so no credential, reading position, diagnostic or local
 * file path can ever be serialized.
 */
@Serializable
internal data class EnvelopeDto(
    val schemaVersion: Int,
    val recordType: String,
    val entityId: String,
    val rev: Long,
    val modifiedAt: Long,
    val writerId: String,
    val payload: JsonObject,
)

@Serializable
internal data class BookmarkPayloadDto(
    val url: String,
    val title: String,
    val folderId: String?,
    val deletedAt: Long?,
    val tagIds: List<String>,
)

@Serializable
internal data class FolderPayloadDto(
    val name: String,
    val parentId: String?,
    val deletedAt: Long?,
)

@Serializable
internal data class TagPayloadDto(val name: String)

/** A decoded, typed wire record carrying a strongly typed payload and derived version stamp. */
sealed interface WireRecord {
    val envelope: SyncEnvelope<*>
    val entityId: String
    val version: VersionStamp

    data class Bookmark(val typed: SyncEnvelope<BookmarkPayload>) : WireRecord {
        override val envelope: SyncEnvelope<*> get() = typed
        override val entityId: String get() = typed.entityId
        override val version: VersionStamp get() = typed.version
    }

    data class Folder(val typed: SyncEnvelope<FolderPayload>) : WireRecord {
        override val envelope: SyncEnvelope<*> get() = typed
        override val entityId: String get() = typed.entityId
        override val version: VersionStamp get() = typed.version
    }

    data class Tag(val typed: SyncEnvelope<TagPayload>) : WireRecord {
        override val envelope: SyncEnvelope<*> get() = typed
        override val entityId: String get() = typed.entityId
        override val version: VersionStamp get() = typed.version
    }
}

sealed interface WireDecodeOutcome {
    data class Decoded(val record: WireRecord) : WireDecodeOutcome
    data class Rejected(val code: AppErrorCode) : WireDecodeOutcome
    data class Isolated(val code: AppErrorCode) : WireDecodeOutcome
}

/**
 * Strict wire codec (design D12). Within the current major version unknown optional fields are
 * ignored; missing required fields, wrong types, empty entity id and out-of-range versions are
 * rejected; a future major version or unknown record type is isolated (never applied or deleted).
 */
object SyncWireCodec {

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = false
        explicitNulls = true
        coerceInputValues = false
    }

    fun decodeEnvelope(text: String): WireDecodeOutcome =
        try {
            decodeEnvelope(json.parseToJsonElement(text))
        } catch (e: SerializationException) {
            WireDecodeOutcome.Rejected(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        } catch (e: IllegalArgumentException) {
            WireDecodeOutcome.Rejected(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        }

    fun decodeEnvelope(element: JsonElement): WireDecodeOutcome {
        val dto = try {
            json.decodeFromJsonElement(EnvelopeDto.serializer(), element)
        } catch (e: SerializationException) {
            return WireDecodeOutcome.Rejected(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        } catch (e: IllegalArgumentException) {
            return WireDecodeOutcome.Rejected(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        }
        if (dto.schemaVersion != SyncEnvelope.CURRENT_SCHEMA_VERSION) {
            return WireDecodeOutcome.Isolated(AppErrorCode.UNSUPPORTED_SCHEMA)
        }
        if (dto.entityId.isBlank()) return WireDecodeOutcome.Rejected(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        if (dto.rev < 0L || dto.modifiedAt < 0L) {
            return WireDecodeOutcome.Rejected(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        }
        val recordType = when (dto.recordType) {
            RecordType.BOOKMARK.name -> RecordType.BOOKMARK
            RecordType.FOLDER.name -> RecordType.FOLDER
            RecordType.TAG.name -> RecordType.TAG
            else -> return WireDecodeOutcome.Isolated(AppErrorCode.UNSUPPORTED_SCHEMA)
        }
        return try {
            decodeTyped(dto, recordType)
        } catch (e: SerializationException) {
            WireDecodeOutcome.Rejected(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        } catch (e: IllegalArgumentException) {
            WireDecodeOutcome.Rejected(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        }
    }

    private fun decodeTyped(dto: EnvelopeDto, recordType: RecordType): WireDecodeOutcome {
        val writer = WriterId(dto.writerId)
        VersionStamp(dto.modifiedAt, dto.rev, writer)
        return when (recordType) {
            RecordType.BOOKMARK -> {
                val payload = json.decodeFromJsonElement(BookmarkPayloadDto.serializer(), dto.payload)
                val envelope = SyncEnvelope(
                    schemaVersion = dto.schemaVersion,
                    recordType = recordType,
                    entityId = dto.entityId,
                    rev = dto.rev,
                    modifiedAt = dto.modifiedAt,
                    writerId = writer,
                    payload = BookmarkPayload(
                        url = payload.url,
                        title = payload.title,
                        folderId = payload.folderId,
                        deletedAt = payload.deletedAt,
                        tagIds = payload.tagIds,
                    ),
                )
                WireDecodeOutcome.Decoded(WireRecord.Bookmark(envelope))
            }
            RecordType.FOLDER -> {
                val payload = json.decodeFromJsonElement(FolderPayloadDto.serializer(), dto.payload)
                val envelope = SyncEnvelope(
                    schemaVersion = dto.schemaVersion,
                    recordType = recordType,
                    entityId = dto.entityId,
                    rev = dto.rev,
                    modifiedAt = dto.modifiedAt,
                    writerId = writer,
                    payload = FolderPayload(payload.name, payload.parentId, payload.deletedAt),
                )
                WireDecodeOutcome.Decoded(WireRecord.Folder(envelope))
            }
            RecordType.TAG -> {
                val payload = json.decodeFromJsonElement(TagPayloadDto.serializer(), dto.payload)
                val envelope = SyncEnvelope(
                    schemaVersion = dto.schemaVersion,
                    recordType = recordType,
                    entityId = dto.entityId,
                    rev = dto.rev,
                    modifiedAt = dto.modifiedAt,
                    writerId = writer,
                    payload = TagPayload(payload.name),
                )
                WireDecodeOutcome.Decoded(WireRecord.Tag(envelope))
            }
        }
    }
}
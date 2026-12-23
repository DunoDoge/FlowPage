package com.dunodoge.flowpage.core.transfer

import androidx.room.withTransaction
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ImportItemResult
import com.dunodoge.flowpage.core.contracts.ImportItemStatus
import com.dunodoge.flowpage.core.contracts.ImportMergePolicy
import com.dunodoge.flowpage.core.contracts.ImportMetadataField
import com.dunodoge.flowpage.core.contracts.ImportPreview
import com.dunodoge.flowpage.core.contracts.ImportProgress
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.BookmarkTagEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.OperationReceiptEntity
import com.dunodoge.flowpage.core.database.OutboxEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.database.ReadState as DbReadState
import com.dunodoge.flowpage.core.database.TagEntity
import com.dunodoge.flowpage.core.intake.FallbackTitles
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.OutboxKind
import com.dunodoge.flowpage.core.model.OutboxStatus
import com.dunodoge.flowpage.core.model.SyncEntityType
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.text.BookmarkSortKeys
import com.dunodoge.flowpage.core.text.LinkNormalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Commits a prepared import into collection facts, one bookmark per independent idempotent transaction
 * (design D19). Guarantees:
 * - the per-item operationId is `import:{importId}:{itemKey}` (stable across retries of the SAME
 *   prepared import): a replay returns the first stored result with no second write, no extra rev and
 *   no extra outbox row; a brand-new import of the same file dedupes by normalized URL / nameKey and
 *   therefore also produces zero new entities on the second pass;
 * - imported folders/tags are matched by (parent + nameKey) / nameKey (find-or-merge) against a SINGLE
 *   index built once per confirm (no per-folder full-table scan — O(N) not O(N²)); imported entities
 *   NEVER reuse file external ids, so a colliding external id can never overwrite a different local
 *   entity and every relation is remapped to a fresh local id;
 * - a receipt hit is reused ONLY when its operationKind and requestFingerprint match the current call;
 *   a mismatch (e.g. the same previewId retried under a different policy) fails that item with
 *   OPERATION_ID_CONFLICT instead of silently replaying a stale result;
 * - a NEW / merge entry whose (remapped) folder reference is absent from the file is SKIPPED (no
 *   Bookmark/Folder/outbox, never root-relocated); a bookmark whose file folder FAILED to create is
 *   FAILED (storage/conflict), never conflated with SKIPPED; other valid items continue;
 * - a default import of an already-present bookmark is EXISTING with zero writes (a soft-deleted hit
 *   stays EXISTING and is never resurrected).
 */
internal class ImportCommitCoordinator(
    private val database: FlowPageDatabase,
    private val writerId: WriterId,
    private val clock: () -> Long,
    private val idGenerator: () -> String,
    private val authorizedConnections: suspend () -> List<ConnectionId> = { emptyList() },
) {

    fun confirm(
        preview: ImportPreview,
        parsed: ParsedImport,
        policy: ImportMergePolicy,
    ): Flow<ImportProgress> = flow {
        val importId = preview.previewId.value
        val resolution = resolveFolders(importId, parsed.folders)
        val total = parsed.bookmarks.size
        var processed = 0
        for (bookmark in parsed.bookmarks) {
            val result = commitBookmark(importId, bookmark, resolution, policy)
            processed += 1
            emit(
                ImportProgress(
                    previewId = preview.previewId,
                    item = result,
                    processed = processed,
                    total = total,
                    done = processed == total,
                ),
            )
        }
    }

    // region Folders

    /** Sealed folder-ensure outcome so a storage/conflict failure is never swallowed into "not found". */
    private sealed interface FolderEnsure {
        data class Resolved(val id: String) : FolderEnsure
        data class Failed(val code: AppErrorCode) : FolderEnsure
    }

    /** Per-confirm folder resolution: external id -> local id for reusables, and failures by external id. */
    private data class FolderResolution(
        val ids: Map<String, String>,
        val failed: Map<String, AppErrorCode>,
    )

    private suspend fun resolveFolders(importId: String, folders: List<ParsedFolder>): FolderResolution {
        if (folders.isEmpty()) return FolderResolution(emptyMap(), emptyMap())
        val byExternal = folders.associateBy { it.externalId }
        // ONE full-table read + in-memory (parentKey, nameKey) index for the whole confirm (avoids O(N²)).
        val index = HashMap<String, String>()
        for (folder in database.folderDao().allFolders()) {
            if (folder.deletedAt == null) index[folder.parentKey + NAME_SEP + folder.nameKey] = folder.id
        }
        val resolved = LinkedHashMap<String, String>()
        val failed = LinkedHashMap<String, AppErrorCode>()
        for (folder in folders.sortedBy { depthOf(it, byExternal) }) {
            val parentActual = folder.parentExternalId?.let { resolved[it] }
            if (folder.parentExternalId != null && parentActual == null) {
                failed[folder.externalId] = AppErrorCode.LOCAL_WRITE_FAILED
                continue
            }
            val parentKey = parentActual ?: ROOT_PARENT_KEY
            val nameKey = NameKey.of(folder.name)
            if (nameKey.isEmpty()) {
                failed[folder.externalId] = AppErrorCode.LOCAL_WRITE_FAILED
                continue
            }
            val key = parentKey + NAME_SEP + nameKey
            val existingId = index[key]
            if (existingId != null) {
                resolved[folder.externalId] = existingId
                continue
            }
            when (val ensured = ensureFolder(importId, folder, parentKey, nameKey)) {
                is FolderEnsure.Resolved -> {
                    resolved[folder.externalId] = ensured.id
                    index[key] = ensured.id
                }
                is FolderEnsure.Failed -> failed[folder.externalId] = ensured.code
            }
        }
        return FolderResolution(resolved, failed)
    }

    private fun depthOf(folder: ParsedFolder, byExternal: Map<String, ParsedFolder>): Int {
        var depth = 0
        var current = folder
        val seen = HashSet<String>()
        while (current.parentExternalId != null && seen.add(current.externalId)) {
            current = byExternal[current.parentExternalId!!] ?: break
            depth += 1
        }
        return depth
    }

    private suspend fun ensureFolder(
        importId: String,
        folder: ParsedFolder,
        parentKey: String,
        nameKey: String,
    ): FolderEnsure {
        val operationId = "import:$importId:folder:${folder.externalId}"
        val fingerprint = "IMPORT_FOLDER|$parentKey|$nameKey"
        return try {
            database.withTransaction {
                val receipt = database.operationReceiptDao().findById(operationId)
                if (receipt != null) {
                    return@withTransaction if (receipt.operationKind == KIND_IMPORT_FOLDER &&
                        receipt.requestFingerprint == fingerprint &&
                        receipt.resultPayload.isNotBlank()
                    ) {
                        FolderEnsure.Resolved(receipt.resultPayload)
                    } else {
                        FolderEnsure.Failed(AppErrorCode.OPERATION_ID_CONFLICT)
                    }
                }
                val now = clock()
                val id = idGenerator()
                database.folderDao().insert(
                    FolderEntity(
                        id = id,
                        parentKey = parentKey,
                        name = folder.name.trim(),
                        nameKey = nameKey,
                        rev = 1,
                        modifiedAt = now,
                        writerId = writerId.value,
                        deletedAt = null,
                        purgeAfter = null,
                    ),
                )
                enqueueUpsert("$operationId:entity", SyncEntityType.FOLDER, id, now, 1, writerId.value)
                database.operationReceiptDao().insert(
                    OperationReceiptEntity(
                        operationId = operationId,
                        operationKind = KIND_IMPORT_FOLDER,
                        requestFingerprint = fingerprint,
                        resultSchemaVersion = RESULT_SCHEMA_VERSION,
                        resultKind = KIND_FOLDER,
                        resultPayload = id,
                        completedAt = now,
                        retentionUntil = null,
                    ),
                )
                FolderEnsure.Resolved(id)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            FolderEnsure.Failed(AppErrorCode.LOCAL_WRITE_FAILED)
        }
    }

    // endregion

    // region Bookmarks

    private suspend fun commitBookmark(
        importId: String,
        bookmark: ParsedBookmark,
        resolution: FolderResolution,
        policy: ImportMergePolicy,
    ): ImportItemResult {
        val operationId = "import:$importId:item:${bookmark.itemKey}"
        val fingerprint = buildString {
            append("IMPORT_ITEM|").append(bookmark.itemKey).append('|').append(bookmark.rawUrl)
            append('|').append(bookmark.folderExternalId ?: "")
            append('|').append(policy.mergeFolderAssignment)
            append('|').append(policy.metadataFields.map { it.name }.sorted().joinToString(","))
            append('|').append(policy.preserveFileCreatedAt)
        }
        return try {
            database.withTransaction {
                val receipt = database.operationReceiptDao().findById(operationId)
                if (receipt != null) {
                    // Only replay when the receipt belongs to THIS request; a different policy under the
                    // same previewId must not silently reuse the old result (design D19 / task 9.4).
                    return@withTransaction if (receipt.operationKind == KIND_IMPORT_ITEM &&
                        receipt.requestFingerprint == fingerprint
                    ) {
                        decodeReceipt(receipt, bookmark.itemKey)
                    } else {
                        ImportItemResult(bookmark.itemKey, ImportItemStatus.FAILED, AppErrorCode.OPERATION_ID_CONFLICT)
                    }
                }
                val result = applyBookmark(importId, operationId, bookmark, resolution, policy)
                database.operationReceiptDao().insert(
                    OperationReceiptEntity(
                        operationId = operationId,
                        operationKind = KIND_IMPORT_ITEM,
                        requestFingerprint = fingerprint,
                        resultSchemaVersion = RESULT_SCHEMA_VERSION,
                        resultKind = result.status.name,
                        resultPayload = result.itemKey,
                        completedAt = clock(),
                        retentionUntil = null,
                    ),
                )
                result
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            ImportItemResult(bookmark.itemKey, ImportItemStatus.FAILED, AppErrorCode.LOCAL_WRITE_FAILED)
        }
    }

    private suspend fun applyBookmark(
        importId: String,
        operationId: String,
        bookmark: ParsedBookmark,
        resolution: FolderResolution,
        policy: ImportMergePolicy,
    ): ImportItemResult {
        val normalized = when (val result = LinkNormalizer.normalize(bookmark.rawUrl)) {
            is AppResult.Success -> result.value.value
            is AppResult.Failure ->
                return ImportItemResult(bookmark.itemKey, ImportItemStatus.INVALID, AppErrorCode.IMPORT_ITEM_INVALID)
        }
        val externalFolder = bookmark.folderExternalId
        // A folder that exists in the FILE but failed to create is a storage/conflict FAILURE, not a
        // dangling skip — propagate so it is never mixed into SKIPPED.
        if (externalFolder != null) {
            resolution.failed[externalFolder]?.let { code ->
                return ImportItemResult(bookmark.itemKey, ImportItemStatus.FAILED, code)
            }
        }
        val resolvedFolder: String? = if (externalFolder == null) null else resolution.ids[externalFolder]
        // Not resolvable AND not failed => the reference is absent from the file entirely (dangling).
        val danglingFolder = externalFolder != null && resolvedFolder == null

        val existing = database.bookmarkDao().findByUrl(normalized)
        if (existing == null) {
            // A NEW entry whose (remapped) folder is dangling is SKIPPED: no Bookmark/Folder/outbox,
            // never root-relocated. `error` is null so SKIPPED stays distinct from a storage FAILED.
            if (danglingFolder) return ImportItemResult(bookmark.itemKey, ImportItemStatus.SKIPPED)
            return insertNew(importId, operationId, bookmark, normalized, resolvedFolder, policy)
        }
        if (existing.deletedAt != null) {
            // A soft-deleted hit stays EXISTING and is never resurrected.
            return ImportItemResult(bookmark.itemKey, ImportItemStatus.EXISTING)
        }

        // Default import keeps an existing row's facts. Only an explicit folder-merge changes ownership,
        // and a merge whose target folder is dangling is SKIPPED (never moved); other valid items continue.
        if (policy.mergeFolderAssignment && danglingFolder) {
            return ImportItemResult(bookmark.itemKey, ImportItemStatus.SKIPPED)
        }
        val folderChanged = policy.mergeFolderAssignment && resolvedFolder != existing.folderId
        val newTitle = if (policy.metadataFields.contains(ImportMetadataField.TITLE) &&
            bookmark.title.isNotBlank() && bookmark.title != existing.title
        ) {
            bookmark.title
        } else {
            existing.title
        }
        val titleChanged = newTitle != existing.title
        val newNote = if (policy.metadataFields.contains(ImportMetadataField.NOTE) && bookmark.note != existing.note) {
            bookmark.note
        } else {
            existing.note
        }
        val noteChanged = newNote != existing.note

        if (!folderChanged && !titleChanged && !noteChanged) {
            return ImportItemResult(bookmark.itemKey, ImportItemStatus.EXISTING)
        }
        val now = clock()
        val bump = folderChanged || titleChanged
        val newRev = if (bump) existing.rev + 1 else existing.rev
        val newModified = if (bump) now else existing.modifiedAt
        database.bookmarkDao().update(
            existing.copy(
                folderId = if (folderChanged) resolvedFolder else existing.folderId,
                title = newTitle,
                rev = newRev,
                modifiedAt = newModified,
            ),
        )
        if (titleChanged) {
            val keys = BookmarkSortKeys.of(newTitle, normalized)
            database.bookmarkDao().updateSortKeys(existing.id, keys.titleInitial, keys.titleSortKey, keys.domainSortKey)
        }
        if (noteChanged) {
            database.bookmarkDao().updateNote(existing.id, newNote)
        }
        if (bump) {
            enqueueUpsert(operationId, SyncEntityType.BOOKMARK, existing.id, newModified, newRev, writerId.value)
        }
        return ImportItemResult(bookmark.itemKey, ImportItemStatus.MERGED)
    }

    private suspend fun insertNew(
        importId: String,
        operationId: String,
        bookmark: ParsedBookmark,
        url: String,
        targetFolderId: String?,
        policy: ImportMergePolicy,
    ): ImportItemResult {
        val title = bookmark.title.ifBlank { FallbackTitles.of(url) }
        val now = clock()
        val id = idGenerator()
        val keys = BookmarkSortKeys.of(title, url)
        val createdAt = if (policy.preserveFileCreatedAt && bookmark.createdAt > 0L) bookmark.createdAt else now
        database.bookmarkDao().insert(
            BookmarkEntity(
                id = id,
                url = url,
                title = title,
                folderId = targetFolderId,
                rev = 1,
                modifiedAt = now,
                writerId = writerId.value,
                deletedAt = null,
                purgeAfter = null,
                summary = null,
                note = bookmark.note,
                readState = if (bookmark.read) DbReadState.READ else DbReadState.UNREAD,
                starred = bookmark.starred,
                archived = bookmark.archived,
                titleInitial = keys.titleInitial,
                titleSortKey = keys.titleSortKey,
                deletionGroupId = null,
                deletedDirectly = false,
                createdAt = createdAt,
                domainSortKey = keys.domainSortKey,
            ),
        )
        attachTags(id, bookmark.tagNames, now, importId)
        enqueueUpsert(operationId, SyncEntityType.BOOKMARK, id, now, 1, writerId.value)
        return ImportItemResult(bookmark.itemKey, ImportItemStatus.NEW)
    }

    private suspend fun attachTags(bookmarkId: String, tagNames: List<String>, now: Long, importId: String) {
        if (tagNames.isEmpty()) return
        val tagDao = database.tagDao()
        val tagIdByNameKey = LinkedHashMap<String, String>()
        for (raw in tagNames) {
            if (raw.isBlank()) continue
            val nameKey = NameKey.of(raw)
            if (nameKey.isEmpty() || tagIdByNameKey.containsKey(nameKey)) continue
            val existing = tagDao.findByNameKey(nameKey)
            val tagId = if (existing != null) {
                existing.id
            } else {
                val id = idGenerator()
                tagDao.insert(
                    TagEntity(
                        id = id,
                        name = raw.trim(),
                        nameKey = nameKey,
                        rev = 1,
                        modifiedAt = now,
                        writerId = writerId.value,
                    ),
                )
                enqueueUpsert("import:$importId:tag:$nameKey", SyncEntityType.TAG, id, now, 1, writerId.value)
                id
            }
            tagIdByNameKey[nameKey] = tagId
        }
        if (tagIdByNameKey.isNotEmpty()) {
            database.bookmarkTagDao().insertAll(tagIdByNameKey.values.map { BookmarkTagEntity(bookmarkId, it) })
        }
    }

    // endregion

    private fun decodeReceipt(receipt: OperationReceiptEntity, itemKey: String): ImportItemResult {
        val status = runCatching { ImportItemStatus.valueOf(receipt.resultKind) }
            .getOrDefault(ImportItemStatus.FAILED)
        val key = receipt.resultPayload.takeIf { it.isNotBlank() } ?: itemKey
        return ImportItemResult(key, status)
    }

    private suspend fun enqueueUpsert(
        operationId: String,
        entityType: SyncEntityType,
        entityId: String,
        modifiedAt: Long,
        rev: Long,
        writerId: String,
    ) {
        val connections = authorizedConnections()
        if (connections.isEmpty()) return
        val now = clock()
        for (connection in connections) {
            database.outboxDao().deletePendingForEntity(connection.value, entityType.name, entityId)
            database.outboxDao().insert(
                OutboxEntity(
                    operationId = operationId,
                    connectionId = connection.value,
                    entityType = entityType.name,
                    entityId = entityId,
                    kind = OutboxKind.UPSERT.name,
                    targetModifiedAt = modifiedAt,
                    targetRev = rev,
                    targetWriterId = writerId,
                    baseModifiedAt = null,
                    baseRev = null,
                    baseWriterId = null,
                    enqueuedAt = now,
                    status = OutboxStatus.PENDING.name,
                    lastError = null,
                    completedAt = null,
                ),
            )
        }
    }

    private companion object {
        const val RESULT_SCHEMA_VERSION = 1
        const val KIND_IMPORT_ITEM = "IMPORT_ITEM"
        const val KIND_IMPORT_FOLDER = "IMPORT_FOLDER"
        const val KIND_FOLDER = "FOLDER"
        const val NAME_SEP = "\u0000"
    }
}

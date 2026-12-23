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
 * - imported folders/tags are matched by (parent + nameKey) / nameKey (find-or-merge), so a re-import
 *   never duplicates them; imported entities NEVER reuse file external ids, so a colliding external id
 *   can never overwrite a different local entity and every relation is remapped to a fresh local id;
 * - a NEW / merge entry whose (remapped) folder reference is still dangling is SKIPPED: no Bookmark,
 *   Folder or outbox is written and an existing bookmark's position is never moved;
 * - a genuine storage failure surfaces as FAILED, never mixed into SKIPPED; other valid items continue;
 * - a default import of an already-present bookmark is EXISTING with zero writes.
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
        val folderIdByExternal = resolveFolders(importId, parsed.folders)
        val total = parsed.bookmarks.size
        var processed = 0
        for (bookmark in parsed.bookmarks) {
            val result = commitBookmark(importId, bookmark, folderIdByExternal, policy)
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

    private suspend fun resolveFolders(importId: String, folders: List<ParsedFolder>): Map<String, String> {
        if (folders.isEmpty()) return emptyMap()
        val byExternal = folders.associateBy { it.externalId }
        val resolved = LinkedHashMap<String, String>()
        for (folder in folders.sortedBy { depthOf(it, byExternal) }) {
            val parentActual = folder.parentExternalId?.let { resolved[it] }
            if (folder.parentExternalId != null && parentActual == null) continue
            val ensured = ensureFolder(importId, folder, parentActual)
            if (ensured != null) resolved[folder.externalId] = ensured
        }
        return resolved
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
        parentActualId: String?,
    ): String? {
        val operationId = "import:$importId:folder:${folder.externalId}"
        val fingerprint = "IMPORT_FOLDER|${parentActualId ?: ""}|${NameKey.of(folder.name)}"
        return try {
            database.withTransaction {
                val receipt = database.operationReceiptDao().findById(operationId)
                if (receipt != null) {
                    return@withTransaction receipt.resultPayload.takeIf { it.isNotBlank() }
                }
                val parentKey = parentActualId ?: ROOT_PARENT_KEY
                val nameKey = NameKey.of(folder.name)
                val found = database.folderDao().allFolders()
                    .firstOrNull { it.parentKey == parentKey && it.nameKey == nameKey && it.deletedAt == null }
                val folderId = if (found != null) {
                    found.id
                } else {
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
                    id
                }
                database.operationReceiptDao().insert(
                    OperationReceiptEntity(
                        operationId = operationId,
                        operationKind = KIND_IMPORT_FOLDER,
                        requestFingerprint = fingerprint,
                        resultSchemaVersion = RESULT_SCHEMA_VERSION,
                        resultKind = KIND_FOLDER,
                        resultPayload = folderId,
                        completedAt = clock(),
                        retentionUntil = null,
                    ),
                )
                folderId
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            null
        }
    }

    // endregion

    // region Bookmarks

    private suspend fun commitBookmark(
        importId: String,
        bookmark: ParsedBookmark,
        folderIdByExternal: Map<String, String>,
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
                    return@withTransaction decodeReceipt(receipt, bookmark.itemKey)
                }
                val result = applyBookmark(importId, operationId, bookmark, folderIdByExternal, policy)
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
        folderIdByExternal: Map<String, String>,
        policy: ImportMergePolicy,
    ): ImportItemResult {
        val normalized = when (val result = LinkNormalizer.normalize(bookmark.rawUrl)) {
            is AppResult.Success -> result.value.value
            is AppResult.Failure ->
                return ImportItemResult(bookmark.itemKey, ImportItemStatus.INVALID, AppErrorCode.IMPORT_ITEM_INVALID)
        }
        val resolvedFolder: String? = if (bookmark.folderExternalId == null) {
            null
        } else {
            folderIdByExternal[bookmark.folderExternalId]
        }
        val danglingFolder = bookmark.folderExternalId != null && resolvedFolder == null

        val existing = database.bookmarkDao().findByUrl(normalized)
        if (existing == null) {
            // A NEW entry whose (remapped) folder is still dangling is SKIPPED: no Bookmark/Folder/outbox,
            // never root-relocated. `error` is null so SKIPPED stays distinct from a storage FAILED.
            if (danglingFolder) return ImportItemResult(bookmark.itemKey, ImportItemStatus.SKIPPED)
            return insertNew(importId, operationId, bookmark, normalized, resolvedFolder, policy)
        }
        if (existing.deletedAt != null) {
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
    }
}
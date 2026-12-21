package com.dunodoge.flowpage.core.library

import androidx.room.withTransaction
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.BookmarkMetadataChange

import com.dunodoge.flowpage.core.contracts.CaptureRejection
import com.dunodoge.flowpage.core.contracts.CreateFolderCommand
import com.dunodoge.flowpage.core.contracts.MoveFolderCommand
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.RenameFolderCommand
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.SnapshotStore
import com.dunodoge.flowpage.core.contracts.SnapshotWrite
import com.dunodoge.flowpage.core.database.BookmarkBodyIndexEntity
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.BookmarkTagEntity
import com.dunodoge.flowpage.core.database.BodyIndexState
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.OperationReceiptEntity
import com.dunodoge.flowpage.core.database.OutboxEntity
import com.dunodoge.flowpage.core.database.PurgeJournalEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.database.TagEntity
import com.dunodoge.flowpage.core.database.TombstoneEntity
import com.dunodoge.flowpage.core.database.toModel
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.Folder
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.OutboxKind
import com.dunodoge.flowpage.core.model.OutboxStatus
import com.dunodoge.flowpage.core.model.Retention
import com.dunodoge.flowpage.core.model.SyncEntityType
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.text.BookmarkSortKeys
import com.dunodoge.flowpage.core.text.LinkNormalizer
import com.dunodoge.flowpage.core.text.SortKeys

private const val RESULT_SCHEMA_VERSION = 1

private class WriteAbort(val error: AppError) : RuntimeException()

/** Minimal sync intent computed from a committed write; expanded per authorized connection in the same tx. */
internal data class OutboxDraft(
    val entityType: SyncEntityType,
    val entityId: String,
    val kind: OutboxKind,
    val targetVersion: VersionStamp,
)

private data class ReceiptValue(val resultKind: String, val payload: String)

/**
 * Single write coordination boundary (design D10 / D24 / D25). Every local-library mutation runs
 * through [runIdempotent], which:
 * - reads the unique OperationReceipt for the operationId inside one Room transaction and replays the
 *   first stored result (mismatched kind/fingerprint -> OPERATION_ID_CONFLICT);
 * - otherwise executes the domain write and commits domain rows + relations + version increments +
 *   the first-result receipt + (optionally) outbox intents in the SAME transaction;
 * - never marks a receipt on failure (a thrown [WriteAbort] rolls everything back, zero half-products);
 * - never enqueues outbox for remote-apply writes (no echo outbox), and does no file/network work
 *   inside the transaction (post-commit hooks run outside).
 */
internal class LibraryWriteCoordinator(
    private val database: FlowPageDatabase,
    private val writerId: WriterId,
    private val clock: () -> Long,
    private val idGenerator: () -> String,
    private val authorizedConnections: suspend () -> List<ConnectionId> = { emptyList() },
    private val snapshotStore: SnapshotStore? = null,
) {

    // region Bookmarks

    suspend fun saveBookmark(
        draft: BookmarkDraft,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<SaveBookmarkOutcome> {
        val normalized = when (val result = LinkNormalizer.normalize(draft.rawUrl)) {
            is AppResult.Success -> result.value
            is AppResult.Failure -> return AppResult.Failure(
                AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SAVE_BOOKMARK),
            )
        }
        val fingerprint = buildString {
            append("SAVE|").append(normalized.value).append('|').append(draft.title).append('|')
            append(draft.folderId?.value ?: "").append('|')
            append(draft.tagNames.map { NameKey.of(it) }.sorted().joinToString(","))
        }
        return runIdempotent(
            source = source,
            operationId = operationId,
            operationKind = OperationKind.SAVE_BOOKMARK,
            fingerprint = fingerprint,
            decode = { receipt -> decodeSaveOutcome(receipt) },
            outboxDrafts = { outcome -> saveOutcomeDrafts(outcome) },
            toReceipt = { outcome -> saveOutcomeReceipt(outcome) },
            execute = { executeSave(normalized, draft) },
        )
    }

    suspend fun updateBookmark(
        id: BookmarkId,
        change: BookmarkMetadataChange,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<com.dunodoge.flowpage.core.model.Bookmark> = runIdempotent(
        source = source,
        operationId = operationId,
        operationKind = OperationKind.UPDATE_BOOKMARK,
        fingerprint = "UPDATE|${id.value}|${change.title}",
        decode = { receipt -> decodeBookmark(receipt) },
        outboxDrafts = { bookmarkUpsertDraft(id) },
        toReceipt = { bookmark -> ReceiptValue(KIND_BOOKMARK, bookmark.id.value) },
        execute = {
            val current = database.bookmarkDao().findById(id.value)
                ?: return@runIdempotent AppResult.Failure(
                    AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UPDATE_BOOKMARK),
                )
            val updated = current.copy(title = change.title, rev = current.rev + 1, modifiedAt = clock())
            database.bookmarkDao().update(updated)
            val keys = BookmarkSortKeys.of(change.title, current.url)
            database.bookmarkDao().updateSortKeys(
                id.value,
                keys.titleInitial,
                keys.titleSortKey,
                keys.domainSortKey,
            )
            AppResult.Success(updated.toModel())
        },
    )

    suspend fun moveBookmark(
        id: BookmarkId,
        targetFolderId: FolderId?,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<Unit> = runIdempotent(
        source = source,
        operationId = operationId,
        operationKind = OperationKind.MOVE_BOOKMARK,
        fingerprint = "MOVE_BM|${id.value}|${targetFolderId?.value ?: ""}",
        decode = { AppResult.Success(Unit) },
        outboxDrafts = { bookmarkUpsertDraft(id) },
        toReceipt = { ReceiptValue(KIND_UNIT, "") },
        execute = {
            val current = database.bookmarkDao().findById(id.value)
                ?: return@runIdempotent AppResult.Failure(
                    AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.MOVE_BOOKMARK),
                )
            val updated = current.copy(folderId = targetFolderId?.value, rev = current.rev + 1, modifiedAt = clock())
            database.bookmarkDao().update(updated)
            AppResult.Success(Unit)
        },
    )

    suspend fun replaceTags(
        id: BookmarkId,
        tagNames: List<String>,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<Unit> = runIdempotent(
        source = source,
        operationId = operationId,
        operationKind = OperationKind.REPLACE_TAGS,
        fingerprint = "TAGS|${id.value}|${tagNames.map { NameKey.of(it) }.sorted().joinToString(",")}",
        decode = { AppResult.Success(Unit) },
        outboxDrafts = { bookmarkUpsertDraft(id) },
        toReceipt = { ReceiptValue(KIND_UNIT, "") },
        execute = {
            if (database.bookmarkDao().findById(id.value) == null) {
                return@runIdempotent AppResult.Failure(
                    AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.REPLACE_TAGS),
                )
            }
            database.bookmarkTagDao().deleteForBookmark(id.value)
            attachTags(id, tagNames, clock())
            AppResult.Success(Unit)
        },
    )

    suspend fun softDeleteBookmark(
        id: BookmarkId,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<Unit> = runIdempotent(
        source = source,
        operationId = operationId,
        operationKind = OperationKind.SOFT_DELETE_BOOKMARK,
        fingerprint = "SOFT_DEL_BM|${id.value}",
        decode = { AppResult.Success(Unit) },
        outboxDrafts = { bookmarkUpsertDraft(id) },
        toReceipt = { ReceiptValue(KIND_UNIT, "") },
        execute = {
            val current = database.bookmarkDao().findById(id.value)
                ?: return@runIdempotent AppResult.Failure(
                    AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SOFT_DELETE_BOOKMARK),
                )
            val now = clock()
            database.bookmarkDao().update(
                current.copy(
                    deletedAt = now,
                    purgeAfter = now + Retention.SOFT_DELETE_RETENTION_MILLIS,
                    rev = current.rev + 1,
                    modifiedAt = now,
                ),
            )
            AppResult.Success(Unit)
        },
    )

    suspend fun restoreBookmark(
        id: BookmarkId,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<Unit> = runIdempotent(
        source = source,
        operationId = operationId,
        operationKind = OperationKind.RESTORE_BOOKMARK,
        fingerprint = "RESTORE_BM|${id.value}",
        decode = { AppResult.Success(Unit) },
        outboxDrafts = { bookmarkUpsertDraft(id) },
        toReceipt = { ReceiptValue(KIND_UNIT, "") },
        execute = {
            val current = database.bookmarkDao().findById(id.value)
                ?: return@runIdempotent AppResult.Failure(
                    AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.RESTORE_BOOKMARK),
                )
            val parent = current.folderId
            val restoredFolder = if (parent != null && !folderIsUsable(parent)) null else parent
            database.bookmarkDao().update(
                current.copy(
                    folderId = restoredFolder,
                    deletedAt = null,
                    purgeAfter = null,
                    rev = current.rev + 1,
                    modifiedAt = clock(),
                ),
            )
            AppResult.Success(Unit)
        },
    )

    suspend fun purgeBookmark(
        id: BookmarkId,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<Unit> {
        var journalId: String? = null
        return runIdempotent(
            source = source,
            operationId = operationId,
            operationKind = OperationKind.PURGE_BOOKMARK,
            fingerprint = "PURGE_BM|${id.value}",
            decode = { AppResult.Success(Unit) },
            outboxDrafts = { emptyList() },
            toReceipt = { ReceiptValue(KIND_UNIT, "") },
            execute = {
                val current = database.bookmarkDao().findById(id.value)
                if (current != null) {
                    journalId = purgeBookmarkRow(current, clock())
                }
                AppResult.Success(Unit)
            },
            afterCommit = {
                journalId?.let { rowId ->
                    val cleared = snapshotStore?.let { it.remove(id) is AppResult.Success } ?: true
                    if (cleared) markJournalDone(rowId)
                }
            },
        )
    }

    // endregion

    // region Folders

    suspend fun createFolder(
        command: CreateFolderCommand,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<Folder> = runIdempotent(
        source = source,
        operationId = operationId,
        operationKind = OperationKind.CREATE_FOLDER,
        fingerprint = "CREATE_FOLDER|${command.parentId?.value ?: ""}|${NameKey.of(command.name)}",
        decode = { receipt -> decodeFolder(receipt) },
        outboxDrafts = { folder -> folderUpsertDraft(folder.id) },
        toReceipt = { folder -> ReceiptValue(KIND_FOLDER, folder.id.value) },
        execute = {
            val nameKey = NameKey.of(command.name)
            val parentKey = command.parentId?.value ?: ROOT_PARENT_KEY
            val clash = database.folderDao().childrenOf(parentKey).any { it.nameKey == nameKey }
            if (clash) {
                return@runIdempotent AppResult.Failure(
                    AppError(AppErrorCode.FOLDER_NAME_CONFLICT, OperationKind.CREATE_FOLDER),
                )
            }
            val id = FolderId(idGenerator())
            val now = clock()
            val entity = FolderEntity(
                id = id.value,
                parentKey = parentKey,
                name = command.name,
                nameKey = nameKey,
                rev = 1,
                modifiedAt = now,
                writerId = writerId.value,
                deletedAt = null,
                purgeAfter = null,
            )
            database.folderDao().insert(entity)
            AppResult.Success(entity.toModel())
        },
    )

    suspend fun renameFolder(
        command: RenameFolderCommand,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<Folder> = runIdempotent(
        source = source,
        operationId = operationId,
        operationKind = OperationKind.RENAME_FOLDER,
        fingerprint = "RENAME_FOLDER|${command.folderId.value}|${NameKey.of(command.newName)}",
        decode = { receipt -> decodeFolder(receipt) },
        outboxDrafts = { folder -> folderUpsertDraft(folder.id) },
        toReceipt = { folder -> ReceiptValue(KIND_FOLDER, folder.id.value) },
        execute = {
            val current = database.folderDao().findById(command.folderId.value)
                ?: return@runIdempotent AppResult.Failure(
                    AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.RENAME_FOLDER),
                )
            val nameKey = NameKey.of(command.newName)
            val clash = database.folderDao().childrenOf(current.parentKey)
                .any { it.id != current.id && it.nameKey == nameKey }
            if (clash) {
                return@runIdempotent AppResult.Failure(
                    AppError(AppErrorCode.FOLDER_NAME_CONFLICT, OperationKind.RENAME_FOLDER),
                )
            }
            val updated = current.copy(name = command.newName, nameKey = nameKey, rev = current.rev + 1, modifiedAt = clock())
            database.folderDao().update(updated)
            AppResult.Success(updated.toModel())
        },
    )

    suspend fun moveFolder(
        command: MoveFolderCommand,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<Folder> = runIdempotent(
        source = source,
        operationId = operationId,
        operationKind = OperationKind.MOVE_FOLDER,
        fingerprint = "MOVE_FOLDER|${command.folderId.value}|${command.newParentId?.value ?: ""}",
        decode = { receipt -> decodeFolder(receipt) },
        outboxDrafts = { folder -> folderUpsertDraft(folder.id) },
        toReceipt = { folder -> ReceiptValue(KIND_FOLDER, folder.id.value) },
        execute = {
            val current = database.folderDao().findById(command.folderId.value)
                ?: return@runIdempotent AppResult.Failure(
                    AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.MOVE_FOLDER),
                )
            if (command.newParentId != null && folderIsInSubtree(command.newParentId.value, current.id)) {
                return@runIdempotent AppResult.Failure(
                    AppError(AppErrorCode.FOLDER_CYCLE, OperationKind.MOVE_FOLDER),
                )
            }
            val newParentKey = command.newParentId?.value ?: ROOT_PARENT_KEY
            val clash = database.folderDao().childrenOf(newParentKey)
                .any { it.id != current.id && it.nameKey == current.nameKey }
            if (clash) {
                return@runIdempotent AppResult.Failure(
                    AppError(AppErrorCode.FOLDER_NAME_CONFLICT, OperationKind.MOVE_FOLDER),
                )
            }
            val updated = current.copy(parentKey = newParentKey, rev = current.rev + 1, modifiedAt = clock())
            database.folderDao().update(updated)
            AppResult.Success(updated.toModel())
        },
    )

    suspend fun softDeleteFolder(
        id: FolderId,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<Unit> = runIdempotent(
        source = source,
        operationId = operationId,
        operationKind = OperationKind.SOFT_DELETE_FOLDER,
        fingerprint = "SOFT_DEL_FOLDER|${id.value}",
        decode = { AppResult.Success(Unit) },
        outboxDrafts = { folderUpsertDraft(id) },
        toReceipt = { ReceiptValue(KIND_UNIT, "") },
        execute = {
            val current = database.folderDao().findById(id.value)
                ?: return@runIdempotent AppResult.Failure(
                    AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SOFT_DELETE_FOLDER),
                )
            val now = clock()
            database.folderDao().update(
                current.copy(
                    deletedAt = now,
                    purgeAfter = now + Retention.SOFT_DELETE_RETENTION_MILLIS,
                    rev = current.rev + 1,
                    modifiedAt = now,
                ),
            )
            // B-06: members move to root, they are not cascade-deleted.
            database.bookmarkDao().detachFromFolder(id.value, now)
            AppResult.Success(Unit)
        },
    )

    suspend fun restoreFolder(
        id: FolderId,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<Unit> = runIdempotent(
        source = source,
        operationId = operationId,
        operationKind = OperationKind.RESTORE_FOLDER,
        fingerprint = "RESTORE_FOLDER|${id.value}",
        decode = { AppResult.Success(Unit) },
        outboxDrafts = { folderUpsertDraft(id) },
        toReceipt = { ReceiptValue(KIND_UNIT, "") },
        execute = {
            val current = database.folderDao().findById(id.value)
                ?: return@runIdempotent AppResult.Failure(
                    AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.RESTORE_FOLDER),
                )
            val parentKey = if (current.parentKey != ROOT_PARENT_KEY && !folderIsUsable(current.parentKey)) {
                ROOT_PARENT_KEY
            } else {
                current.parentKey
            }
            database.folderDao().update(
                current.copy(
                    parentKey = parentKey,
                    deletedAt = null,
                    purgeAfter = null,
                    rev = current.rev + 1,
                    modifiedAt = clock(),
                ),
            )
            AppResult.Success(Unit)
        },
    )

    // endregion

    // region Capture writeback (task 4.5)

    /**
     * Applies post-commit metadata enrichment under the D06 guard inside one transaction. A title change
     * bumps rev/modifiedAt and enqueues a sync intent; a summary-only change is local-only and keeps the
     * version. Returns [CaptureApplyOutcome.Rejected] when the bookmark is gone or its version moved on.
     */
    suspend fun applyCaptureMetadata(
        id: BookmarkId,
        expectedVersion: VersionStamp,
        title: String?,
        summary: String?,
    ): AppResult<CaptureApplyOutcome> = try {
        database.withTransaction {
            val current = database.bookmarkDao().findById(id.value)
            if (current == null || current.deletedAt != null) {
                return@withTransaction AppResult.Success(
                    CaptureApplyOutcome.Rejected(CaptureRejection.BOOKMARK_GONE),
                )
            }
            if (current.toModel().version != expectedVersion) {
                return@withTransaction AppResult.Success(
                    CaptureApplyOutcome.Rejected(CaptureRejection.VERSION_MISMATCH),
                )
            }
            val titleChanged = title != null && title != current.title
            val summaryChanged = summary != null && summary != current.summary
            if (!titleChanged && !summaryChanged) {
                return@withTransaction AppResult.Success(CaptureApplyOutcome.Applied(current.toModel().version))
            }
            val now = clock()
            val newRev = if (titleChanged) current.rev + 1 else current.rev
            val newModifiedAt = if (titleChanged) now else current.modifiedAt
            val newTitle = title ?: current.title
            val keys = if (titleChanged) {
                BookmarkSortKeys.of(newTitle, current.url)
            } else {
                SortKeys(current.titleInitial, current.titleSortKey, current.domainSortKey)
            }
            database.bookmarkDao().updateCaptureColumns(
                id = id.value,
                title = newTitle,
                summary = summary ?: current.summary,
                rev = newRev,
                modifiedAt = newModifiedAt,
                titleInitial = keys.titleInitial,
                titleSortKey = keys.titleSortKey,
                domainSortKey = keys.domainSortKey,
            )
            val appliedVersion = VersionStamp(newModifiedAt, newRev, writerId)
            if (titleChanged) {
                enqueueCaptureUpsert(id, appliedVersion)
            }
            AppResult.Success(CaptureApplyOutcome.Applied(appliedVersion))
        }
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UPDATE_BOOKMARK))
    }

    /**
     * Applies a fetched article snapshot under the D06 guard. The snapshot file is written first (with a
     * cheap pre-guard to skip obviously stale targets), then the optional title enrichment + body index
     * commit in one transaction re-checked against [expectedVersion]. A guarded race leaves the bookmark
     * untouched; the bookmark is never removed.
     */
    suspend fun applyCaptureArticle(
        id: BookmarkId,
        expectedVersion: VersionStamp,
        snapshot: SnapshotWrite,
        bodyText: String,
        title: String?,
    ): AppResult<CaptureApplyOutcome> {
        val before = database.bookmarkDao().findById(id.value)
            ?: return AppResult.Success(CaptureApplyOutcome.Rejected(CaptureRejection.BOOKMARK_GONE))
        if (before.deletedAt != null) {
            return AppResult.Success(CaptureApplyOutcome.Rejected(CaptureRejection.BOOKMARK_GONE))
        }
        if (before.toModel().version != expectedVersion) {
            return AppResult.Success(CaptureApplyOutcome.Rejected(CaptureRejection.VERSION_MISMATCH))
        }
        val store = snapshotStore
            ?: return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SNAPSHOT))
        val meta = when (val written = store.write(snapshot)) {
            is AppResult.Failure -> return written
            is AppResult.Success -> written.value
        }
        return try {
            database.withTransaction {
                val current = database.bookmarkDao().findById(id.value)
                if (current == null || current.deletedAt != null) {
                    return@withTransaction AppResult.Success(
                        CaptureApplyOutcome.Rejected(CaptureRejection.BOOKMARK_GONE),
                    )
                }
                if (current.toModel().version != expectedVersion) {
                    return@withTransaction AppResult.Success(
                        CaptureApplyOutcome.Rejected(CaptureRejection.VERSION_MISMATCH),
                    )
                }
                var newRev = current.rev
                var newModifiedAt = current.modifiedAt
                if (title != null && title != current.title) {
                    val now = clock()
                    newRev = current.rev + 1
                    newModifiedAt = now
                    val keys = BookmarkSortKeys.of(title, current.url)
                    database.bookmarkDao().updateCaptureColumns(
                        id = id.value,
                        title = title,
                        summary = current.summary,
                        rev = newRev,
                        modifiedAt = newModifiedAt,
                        titleInitial = keys.titleInitial,
                        titleSortKey = keys.titleSortKey,
                        domainSortKey = keys.domainSortKey,
                    )
                    enqueueCaptureUpsert(id, VersionStamp(newModifiedAt, newRev, writerId))
                }
                database.bookmarkBodyIndexDao().upsert(
                    BookmarkBodyIndexEntity(
                        bookmarkId = id.value,
                        bodyText = bodyText,
                        searchText = bodyText.lowercase(java.util.Locale.ROOT),
                        snapshotHash = meta.contentHash,
                        indexState = BodyIndexState.READY,
                    ),
                )
                AppResult.Success(CaptureApplyOutcome.Applied(VersionStamp(newModifiedAt, newRev, writerId)))
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SNAPSHOT))
        }
    }

    private suspend fun enqueueCaptureUpsert(id: BookmarkId, version: VersionStamp) {
        enqueueOutboxIfAuthorized(
            source = WriteSource.LOCAL_USER,
            operationId = OperationId("capture:${id.value}:${version.modifiedAt}:${version.rev}"),
            drafts = listOf(OutboxDraft(SyncEntityType.BOOKMARK, id.value, OutboxKind.UPSERT, version)),
        )
    }

    // endregion

    // region Maintenance

    /** Purges bookmarks/folders whose 30-day retention window has elapsed. Returns number purged. */
    suspend fun purgeExpired(now: Long = clock()): Int {
        val bookmarkJournals = ArrayList<Pair<String, String>>()
        val folderJournals = ArrayList<String>()
        database.withTransaction {
            for (bookmark in database.bookmarkDao().expired(now)) {
                bookmarkJournals.add(purgeBookmarkRow(bookmark, now) to bookmark.id)
            }
            for (folder in database.folderDao().expired(now)) {
                folderJournals.add(purgeFolderRow(folder, now))
            }
        }
        for ((journalRowId, bookmarkId) in bookmarkJournals) {
            val cleared = snapshotStore?.let { it.remove(BookmarkId(bookmarkId)) is AppResult.Success } ?: true
            if (cleared) markJournalDone(journalRowId)
        }
        folderJournals.forEach { markJournalDone(it) }
        return bookmarkJournals.size + folderJournals.size
    }

    /** Re-runs any PENDING purge journal rows after a process restart (idempotent compensation). */
    suspend fun reconcilePurgeJournal(): Int {
        val pending = database.purgeJournalDao().byStatus(STATUS_PENDING)
        var done = 0
        for (row in pending) {
            val cleared = if (row.entityType == SyncEntityType.BOOKMARK.name) {
                snapshotStore?.let { it.remove(BookmarkId(row.entityId)) is AppResult.Success } ?: true
            } else {
                true
            }
            if (cleared) {
                markJournalDone(row.id)
                done++
            }
        }
        return done
    }

    // endregion

    // region Idempotency core

    private suspend fun <T> runIdempotent(
        source: WriteSource,
        operationId: OperationId,
        operationKind: OperationKind,
        fingerprint: String,
        decode: suspend (OperationReceiptEntity) -> AppResult<T>,
        outboxDrafts: suspend (T) -> List<OutboxDraft>,
        toReceipt: (T) -> ReceiptValue,
        execute: suspend () -> AppResult<T>,
        afterCommit: suspend (T) -> Unit = {},
    ): AppResult<T> {
        return try {
            val outcome = database.withTransaction<AppResult<T>> {
                val existing = database.operationReceiptDao().findById(operationId.value)
                if (existing != null) {
                    if (existing.operationKind != operationKind.name || existing.requestFingerprint != fingerprint) {
                        return@withTransaction AppResult.Failure(
                            AppError(AppErrorCode.OPERATION_ID_CONFLICT, operationKind),
                        )
                    }
                    return@withTransaction decode(existing)
                }
                when (val result = execute()) {
                    is AppResult.Failure -> throw WriteAbort(result.error)
                    is AppResult.Success -> {
                        val value = result.value
                        val receipt = toReceipt(value)
                        database.operationReceiptDao().insert(
                            OperationReceiptEntity(
                                operationId = operationId.value,
                                operationKind = operationKind.name,
                                requestFingerprint = fingerprint,
                                resultSchemaVersion = RESULT_SCHEMA_VERSION,
                                resultKind = receipt.resultKind,
                                resultPayload = receipt.payload,
                                completedAt = clock(),
                                retentionUntil = null,
                            ),
                        )
                        enqueueOutboxIfAuthorized(source, operationId, outboxDrafts(value))
                        result
                    }
                }
            }
            if (outcome is AppResult.Success) {
                runCatching { afterCommit(outcome.value) }
            }
            outcome
        } catch (abort: WriteAbort) {
            AppResult.Failure(abort.error)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, operationKind))
        }
    }

    private suspend fun enqueueOutboxIfAuthorized(
        source: WriteSource,
        operationId: OperationId,
        drafts: List<OutboxDraft>,
    ) {
        if (source != WriteSource.LOCAL_USER || drafts.isEmpty()) return
        val connections = authorizedConnections()
        if (connections.isEmpty()) return
        val now = clock()
        for (connectionId in connections) {
            for (draft in drafts) {
                // D16 same-entity merge: replace the still-pending intent with this latest version in
                // the same transaction. IN_ROUND (already claimed) rows are never touched.
                database.outboxDao().deletePendingForEntity(
                    connectionId.value,
                    draft.entityType.name,
                    draft.entityId,
                )
                database.outboxDao().insert(
                    OutboxEntity(
                        operationId = operationId.value,
                        connectionId = connectionId.value,
                        entityType = draft.entityType.name,
                        entityId = draft.entityId,
                        kind = draft.kind.name,
                        targetModifiedAt = draft.targetVersion.modifiedAt,
                        targetRev = draft.targetVersion.rev,
                        targetWriterId = draft.targetVersion.writerId.value,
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
    }

    // endregion

    // region Domain helpers

    private suspend fun executeSave(
        normalized: NormalizedUrl,
        draft: BookmarkDraft,
    ): AppResult<SaveBookmarkOutcome> {
        val existing = database.bookmarkDao().findActiveByUrl(normalized.value)
        if (existing != null) {
            return AppResult.Success(
                SaveBookmarkOutcome.Existing(BookmarkId(existing.id), folderPathOf(existing.folderId)),
            )
        }
        // The url unique index spans active AND trashed rows: a soft-deleted bookmark still occupies
        // the URL. Report it as existing (with its last folder) instead of inserting a duplicate that
        // would violate the index (task 4.3: duplicates in the recycle bin never increase the total).
        val trashed = database.bookmarkDao().findByUrl(normalized.value)
        if (trashed != null) {
            return AppResult.Success(
                SaveBookmarkOutcome.Existing(BookmarkId(trashed.id), folderPathOf(trashed.folderId)),
            )
        }
        val now = clock()
        val id = BookmarkId(idGenerator())
        val keys = BookmarkSortKeys.of(draft.title, normalized.value)
        val entity = BookmarkEntity(
            id = id.value,
            url = normalized.value,
            title = draft.title,
            folderId = draft.folderId?.value,
            rev = 1,
            modifiedAt = now,
            writerId = writerId.value,
            deletedAt = null,
            purgeAfter = null,
            titleInitial = keys.titleInitial,
            titleSortKey = keys.titleSortKey,
            domainSortKey = keys.domainSortKey,
            createdAt = now,
        )
        database.bookmarkDao().insert(entity)
        attachTags(id, draft.tagNames, now)
        return AppResult.Success(SaveBookmarkOutcome.Created(entity.toModel()))
    }

    private suspend fun attachTags(bookmarkId: BookmarkId, tagNames: List<String>, now: Long) {
        if (tagNames.isEmpty()) return
        val tagDao = database.tagDao()
        val tagIdsByNameKey = LinkedHashMap<String, String>()
        for (raw in tagNames) {
            if (raw.isBlank()) continue
            val nameKey = NameKey.of(raw)
            if (nameKey.isEmpty() || tagIdsByNameKey.containsKey(nameKey)) continue
            val existing = tagDao.findByNameKey(nameKey)
            val tagId = if (existing != null) {
                existing.id
            } else {
                val id = idGenerator()
                tagDao.insert(TagEntity(id, raw.trim(), nameKey, 1, now, writerId.value))
                id
            }
            tagIdsByNameKey[nameKey] = tagId
        }
        if (tagIdsByNameKey.isNotEmpty()) {
            database.bookmarkTagDao().insertAll(
                tagIdsByNameKey.values.map { BookmarkTagEntity(bookmarkId.value, it) },
            )
        }
    }

    private suspend fun folderPathOf(folderId: String?): List<Folder> {
        val path = ArrayDeque<Folder>()
        val visited = HashSet<String>()
        var current = folderId
        while (current != null && visited.add(current)) {
            val entity = database.folderDao().findById(current) ?: break
            path.addFirst(entity.toModel())
            current = if (entity.parentKey == ROOT_PARENT_KEY) null else entity.parentKey
        }
        return path.toList()
    }

    private suspend fun folderIsUsable(folderId: String): Boolean {
        val folder = database.folderDao().findById(folderId) ?: return false
        return folder.deletedAt == null
    }

    private suspend fun folderIsInSubtree(candidateId: String, ancestorId: String): Boolean {
        val visited = HashSet<String>()
        var current: String? = candidateId
        while (current != null && visited.add(current)) {
            if (current == ancestorId) return true
            val entity = database.folderDao().findById(current) ?: return false
            current = if (entity.parentKey == ROOT_PARENT_KEY) null else entity.parentKey
        }
        return false
    }

    private suspend fun bookmarkUpsertDraft(id: BookmarkId): List<OutboxDraft> {
        val entity = database.bookmarkDao().findById(id.value) ?: return emptyList()
        return listOf(OutboxDraft(SyncEntityType.BOOKMARK, id.value, OutboxKind.UPSERT, entity.toModel().version))
    }

    private suspend fun folderUpsertDraft(id: FolderId): List<OutboxDraft> {
        val entity = database.folderDao().findById(id.value) ?: return emptyList()
        return listOf(OutboxDraft(SyncEntityType.FOLDER, id.value, OutboxKind.UPSERT, entity.toModel().version))
    }

    private suspend fun saveOutcomeDrafts(outcome: SaveBookmarkOutcome): List<OutboxDraft> = when (outcome) {
        is SaveBookmarkOutcome.Created -> listOf(
            OutboxDraft(SyncEntityType.BOOKMARK, outcome.bookmark.id.value, OutboxKind.UPSERT, outcome.bookmark.version),
        )
        is SaveBookmarkOutcome.Existing -> emptyList()
    }

    private fun saveOutcomeReceipt(outcome: SaveBookmarkOutcome): ReceiptValue = when (outcome) {
        is SaveBookmarkOutcome.Created -> ReceiptValue(KIND_CREATED, outcome.bookmark.id.value)
        is SaveBookmarkOutcome.Existing -> ReceiptValue(
            KIND_EXISTING,
            (listOf(outcome.bookmarkId.value) + outcome.folderPath.map { it.id.value }).joinToString("\n"),
        )
    }

    private suspend fun decodeSaveOutcome(receipt: OperationReceiptEntity): AppResult<SaveBookmarkOutcome> {
        val parts = receipt.resultPayload.split('\n')
        return when (receipt.resultKind) {
            KIND_CREATED -> {
                val bookmark = database.bookmarkDao().findById(parts.first())?.toModel()
                    ?: return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SAVE_BOOKMARK))
                AppResult.Success(SaveBookmarkOutcome.Created(bookmark))
            }
            KIND_EXISTING -> {
                val bookmarkId = BookmarkId(parts.first())
                val folderPath = parts.drop(1).filter { it.isNotEmpty() }
                    .mapNotNull { database.folderDao().findById(it)?.toModel() }
                AppResult.Success(SaveBookmarkOutcome.Existing(bookmarkId, folderPath))
            }
            else -> AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SAVE_BOOKMARK))
        }
    }

    private suspend fun decodeBookmark(receipt: OperationReceiptEntity): AppResult<com.dunodoge.flowpage.core.model.Bookmark> {
        val bookmark = database.bookmarkDao().findById(receipt.resultPayload)?.toModel()
            ?: return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UPDATE_BOOKMARK))
        return AppResult.Success(bookmark)
    }

    private suspend fun decodeFolder(receipt: OperationReceiptEntity): AppResult<Folder> {
        val folder = database.folderDao().findById(receipt.resultPayload)?.toModel()
            ?: return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.CREATE_FOLDER))
        return AppResult.Success(folder)
    }

    private suspend fun purgeBookmarkRow(entity: BookmarkEntity, now: Long): String {
        val version = entity.toModel().version
        database.tombstoneDao().insert(
            TombstoneEntity(
                entityType = SyncEntityType.BOOKMARK.name,
                entityId = entity.id,
                versionModifiedAt = version.modifiedAt,
                versionRev = version.rev,
                versionWriterId = version.writerId.value,
                deletedAt = now,
            ),
        )
        val journalId = idGenerator()
        database.purgeJournalDao().insert(
            PurgeJournalEntity(journalId, SyncEntityType.BOOKMARK.name, entity.id, STATUS_PENDING, now),
        )
        database.bookmarkDao().deleteById(entity.id)
        return journalId
    }

    private suspend fun purgeFolderRow(entity: FolderEntity, now: Long): String {
        // Detach any lingering members before deleting the folder row (safety; soft delete already did).
        database.bookmarkDao().detachFromFolder(entity.id, now)
        val version = entity.toModel().version
        database.tombstoneDao().insert(
            TombstoneEntity(
                entityType = SyncEntityType.FOLDER.name,
                entityId = entity.id,
                versionModifiedAt = version.modifiedAt,
                versionRev = version.rev,
                versionWriterId = version.writerId.value,
                deletedAt = now,
            ),
        )
        val journalId = idGenerator()
        database.purgeJournalDao().insert(
            PurgeJournalEntity(journalId, SyncEntityType.FOLDER.name, entity.id, STATUS_PENDING, now),
        )
        database.folderDao().deleteById(entity.id)
        return journalId
    }

    private suspend fun markJournalDone(journalId: String) {
        database.purgeJournalDao().updateStatus(journalId, STATUS_DONE)
    }

    // endregion

    private companion object {
        const val KIND_CREATED = "CREATED"
        const val KIND_EXISTING = "EXISTING"
        const val KIND_BOOKMARK = "BOOKMARK"
        const val KIND_FOLDER = "FOLDER"
        const val KIND_UNIT = "UNIT"
        const val STATUS_PENDING = "PENDING"
        const val STATUS_DONE = "DONE"
    }
}
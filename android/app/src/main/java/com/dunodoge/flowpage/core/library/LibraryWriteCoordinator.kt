package com.dunodoge.flowpage.core.library

import androidx.room.withTransaction
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.BookmarkMetadataChange

import com.dunodoge.flowpage.core.contracts.CaptureRejection
import com.dunodoge.flowpage.core.contracts.CreateFolderCommand
import com.dunodoge.flowpage.core.contracts.DeletePreview
import com.dunodoge.flowpage.core.contracts.DetailEdit
import com.dunodoge.flowpage.core.contracts.MoveFolderCommand
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.RenameFolderCommand
import com.dunodoge.flowpage.core.contracts.RestoreCommand
import com.dunodoge.flowpage.core.contracts.RestoreConflict
import com.dunodoge.flowpage.core.contracts.RestoreConflictKind
import com.dunodoge.flowpage.core.contracts.RestoreOutcome
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.SnapshotStore
import com.dunodoge.flowpage.core.contracts.SnapshotWrite
import com.dunodoge.flowpage.core.contracts.TagFilterMigration
import com.dunodoge.flowpage.core.contracts.TagMergeOutcome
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
import com.dunodoge.flowpage.core.database.ReadState as DbReadState
import com.dunodoge.flowpage.core.database.TagEntity
import com.dunodoge.flowpage.core.database.TombstoneEntity
import com.dunodoge.flowpage.core.database.toModel
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.DeletionGroupId
import com.dunodoge.flowpage.core.model.Folder
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.OutboxKind
import com.dunodoge.flowpage.core.model.OutboxStatus
import com.dunodoge.flowpage.core.model.Retention
import com.dunodoge.flowpage.core.model.SyncEntityType
import com.dunodoge.flowpage.core.model.Tag
import com.dunodoge.flowpage.core.model.TagId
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
    /**
     * Optional per-entity discriminator. The outbox primary key is `(operationId, connectionId)`, so a
     * single logical operation that enqueues MANY entities (folder-tree delete, group restore) must use
     * a distinct effective operationId per entity; the base operationId + this suffix forms it. Blank
     * (the single-entity default) keeps the base operationId unchanged.
     */
    val subKey: String = "",
)

/** Final per-entity operationId stored on an outbox row (base opId, optionally suffixed for multi-entity writes). */
internal fun outboxOperationId(base: OperationId, draft: OutboxDraft): String =
    if (draft.subKey.isEmpty()) base.value else "${base.value}:${draft.subKey}"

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

    // region Detail edit + single-item business state (task 6.5 / L21 / L22 / L23 / L26)

    /**
     * Commits a full detail edit (title + note + folder + tags) in ONE transaction (L21). Version/outbox
     * rule (B-04): `note` is LOCAL-ONLY; rev/modifiedAt are bumped and a BOOKMARK sync intent is enqueued
     * when the title, folder OR tag set actually changes, because tag relations are embedded in the
     * bookmark payload (matching [replaceTags] and the 6.4 tag merge/delete). A pure note-only change
     * persists the note without bumping the version or enqueuing sync. A title change also reindexes the
     * derived sort keys so list ordering follows the new title.
     */
    suspend fun updateDetail(
        id: BookmarkId,
        edit: DetailEdit,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<com.dunodoge.flowpage.core.model.Bookmark> {
        var versionBumped = false
        return runIdempotent(
            source = source,
            operationId = operationId,
            operationKind = OperationKind.UPDATE_BOOKMARK,
            fingerprint = "DETAIL|${id.value}|${edit.title}|${edit.folderId?.value ?: ""}|${edit.note ?: ""}|" +
                edit.tagNames.map { NameKey.of(it) }.sorted().joinToString(","),
            decode = { receipt -> decodeBookmark(receipt) },
            outboxDrafts = { if (versionBumped) bookmarkUpsertDraft(id) else emptyList() },
            toReceipt = { bookmark -> ReceiptValue(KIND_BOOKMARK, bookmark.id.value) },
            execute = {
                val current = database.bookmarkDao().findById(id.value)
                    ?: return@runIdempotent AppResult.Failure(
                        AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UPDATE_BOOKMARK),
                    )
                val titleChanged = edit.title != current.title
                val folderChanged = edit.folderId?.value != current.folderId
                val noteChanged = edit.note != current.note
                // Tag relations are embedded in the bookmark payload (B-04), so a tag-set change is a
                // synced change and must bump the version / enqueue an outbox, exactly like replaceTags.
                val currentKeys = database.bookmarkTagDao().tagIdsOf(id.value)
                    .mapNotNull { database.tagDao().findById(it)?.nameKey }
                    .toSet()
                val desiredKeys = edit.tagNames.map { NameKey.of(it) }.filter { it.isNotEmpty() }.toSet()
                val tagsChanged = currentKeys != desiredKeys
                versionBumped = titleChanged || folderChanged || tagsChanged
                val now = clock()
                val newRev = if (versionBumped) current.rev + 1 else current.rev
                val newModifiedAt = if (versionBumped) now else current.modifiedAt
                val updated = current.copy(
                    title = edit.title,
                    folderId = edit.folderId?.value,
                    note = edit.note,
                    rev = newRev,
                    modifiedAt = newModifiedAt,
                )
                // update() persists only the foundation/authorized columns (title/folder/rev/modifiedAt); note is local-only.
                database.bookmarkDao().update(updated)
                if (titleChanged) {
                    val keys = BookmarkSortKeys.of(edit.title, current.url)
                    database.bookmarkDao().updateSortKeys(
                        id.value,
                        keys.titleInitial,
                        keys.titleSortKey,
                        keys.domainSortKey,
                    )
                }
                if (noteChanged) {
                    database.bookmarkDao().updateNote(id.value, edit.note)
                }
                // Only rebuild the relations when the tag set actually changed (avoid needless churn).
                if (tagsChanged) {
                    database.bookmarkTagDao().deleteForBookmark(id.value)
                    attachTags(id, edit.tagNames, now)
                }
                // Read back so the returned Bookmark reflects the freshly written sort keys / note / version.
                val after = database.bookmarkDao().findById(id.value)!!.toModel()
                AppResult.Success(after)
            },
        )
    }

    /** Explicit read/unread toggle (L22). LOCAL-ONLY (B-04): no rev bump, no outbox. */
    suspend fun setReadState(id: BookmarkId, read: Boolean): AppResult<Unit> =
        updateBusinessState(id) { current ->
            val readState = if (read) DbReadState.READ else DbReadState.UNREAD
            Triple(readState, current.starred, current.archived)
        }

    /** Explicit star/unstar toggle (L23). LOCAL-ONLY (B-04): no rev bump, no outbox. */
    suspend fun setStarred(id: BookmarkId, starred: Boolean): AppResult<Unit> =
        updateBusinessState(id) { current -> Triple(current.readState, starred, current.archived) }

    /** Explicit archive/unarchive toggle (L23). LOCAL-ONLY (B-04): no rev bump, no outbox. */
    suspend fun setArchived(id: BookmarkId, archived: Boolean): AppResult<Unit> =
        updateBusinessState(id) { current -> Triple(current.readState, current.starred, archived) }

    /**
     * Re-reads the current row and writes the three business-state columns (only the targeted dimension
     * changes) in one transaction. These are LOCAL-ONLY so rev/modifiedAt are untouched and no sync
     * intent is enqueued — mirroring the batch business-state path (B-04). A missing row fails cleanly.
     */
    private suspend fun updateBusinessState(
        id: BookmarkId,
        select: (BookmarkEntity) -> Triple<DbReadState, Boolean, Boolean>,
    ): AppResult<Unit> = try {
        database.withTransaction {
            val current = database.bookmarkDao().findById(id.value)
                ?: return@withTransaction AppResult.Failure(
                    AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UPDATE_BOOKMARK),
                )
            val (readState, starred, archived) = select(current)
            database.bookmarkDao().updateBusinessState(current.id, readState, starred, archived)
            AppResult.Success(Unit)
        }
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UPDATE_BOOKMARK))
    }

    // endregion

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
            // D11: a directly deleted bookmark forms its own single-entity delete group so a later
            // single restore can distinguish "deleted directly" from a folder-tree cascade member.
            database.bookmarkDao().updateDeletionState(
                id = current.id,
                deletedAt = now,
                purgeAfter = now + Retention.SOFT_DELETE_RETENTION_MILLIS,
                deletionGroupId = idGenerator(),
                deletedDirectly = true,
                rev = current.rev + 1,
                modifiedAt = now,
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
            // D11: clearing the deletion columns restores the bookmark (tags/star/archive/read untouched).
            database.bookmarkDao().restoreDeletionState(
                id = current.id,
                folderId = restoredFolder,
                rev = current.rev + 1,
                modifiedAt = clock(),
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
            val parentKey = command.parentId?.value ?: ROOT_PARENT_KEY
            when (
                val plan = FolderTreeRules.planCreate(
                    all = database.folderDao().allFolders(),
                    parentKey = parentKey,
                    name = command.name,
                    newId = idGenerator,
                    now = clock(),
                    writerId = writerId,
                )
            ) {
                is FolderMutation.Reject -> AppResult.Failure(AppError(plan.code, OperationKind.CREATE_FOLDER))
                is FolderMutation.Insert -> {
                    database.folderDao().insert(plan.folder)
                    AppResult.Success(plan.folder.toModel())
                }
                is FolderMutation.Update ->
                    AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.CREATE_FOLDER))
            }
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
            when (
                val plan = FolderTreeRules.planRename(
                    all = database.folderDao().allFolders(),
                    folderId = command.folderId,
                    newName = command.newName,
                    now = clock(),
                )
            ) {
                is FolderMutation.Reject -> AppResult.Failure(AppError(plan.code, OperationKind.RENAME_FOLDER))
                is FolderMutation.Update -> {
                    database.folderDao().update(plan.folder)
                    AppResult.Success(plan.folder.toModel())
                }
                is FolderMutation.Insert ->
                    AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.RENAME_FOLDER))
            }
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
            when (
                val plan = FolderTreeRules.planMove(
                    all = database.folderDao().allFolders(),
                    folderId = command.folderId,
                    newParentId = command.newParentId,
                    now = clock(),
                )
            ) {
                is FolderMutation.Reject -> AppResult.Failure(AppError(plan.code, OperationKind.MOVE_FOLDER))
                is FolderMutation.Update -> {
                    database.folderDao().update(plan.folder)
                    AppResult.Success(plan.folder.toModel())
                }
                is FolderMutation.Insert ->
                    AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.MOVE_FOLDER))
            }
        },
    )

    /**
     * D11 replacement for foundation B-06: deleting a folder recycles its whole subtree + members into a
     * single delete group (not "members move to root"). Delegates to [deleteFolderTree] and discards the
     * preview; the group is fully described by the [DeletePreview].
     */
    suspend fun softDeleteFolder(
        id: FolderId,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<Unit> = when (val result = deleteFolderTree(id, operationId, source)) {
        is AppResult.Success -> AppResult.Success(Unit)
        is AppResult.Failure -> result
    }

    /**
     * Deletes a folder's whole subtree into the recycle bin as ONE delete group (design D11 / L18).
     * In one transaction it soft-deletes every live descendant folder and every live member bookmark,
     * stamping them with the same `deletionGroupId` and a 30-day `purgeAfter`; members keep their
     * folder/tag/star/archive/read state so a group or single restore brings them back intact. Each
     * trashed folder releases its same-parent name slot (a freed `nameKey`) so a fresh folder may reuse
     * the name while it is in the recycle bin (a later restore then re-checks conflicts explicitly).
     */
    suspend fun deleteFolderTree(
        id: FolderId,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<DeletePreview> = runIdempotent(
        source = source,
        operationId = operationId,
        operationKind = OperationKind.SOFT_DELETE_FOLDER,
        fingerprint = "DEL_FOLDER_TREE|${id.value}",
        decode = { receipt -> decodeDeletePreview(receipt) },
        outboxDrafts = { preview -> folderTreeDeleteDrafts(preview) },
        toReceipt = { preview -> deletePreviewReceipt(preview) },
        execute = { executeDeleteFolderTree(id) },
    )

    private suspend fun executeDeleteFolderTree(id: FolderId): AppResult<DeletePreview> {
        val all = database.folderDao().allFolders()
        val root = all.firstOrNull { it.id == id.value && it.deletedAt == null }
            ?: return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SOFT_DELETE_FOLDER))
        val subtree = DeletionGroupRules.liveSubtree(all, id)
        if (subtree.isEmpty()) {
            return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SOFT_DELETE_FOLDER))
        }
        val subtreeIds = subtree.map { it.id }
        val members = database.bookmarkDao().liveInFolders(subtreeIds)
        val groupId = idGenerator()
        val now = clock()
        val purgeAfter = now + Retention.SOFT_DELETE_RETENTION_MILLIS
        for (folder in subtree) {
            database.folderDao().update(
                folder.copy(
                    deletedAt = now,
                    purgeAfter = purgeAfter,
                    deletionGroupId = groupId,
                    deletedDirectly = folder.id == root.id,
                    nameKey = DeletionGroupRules.freedNameKey(folder.nameKey, folder.id),
                    rev = folder.rev + 1,
                    modifiedAt = now,
                ),
            )
        }
        for (member in members) {
            database.bookmarkDao().updateDeletionState(
                id = member.id,
                deletedAt = now,
                purgeAfter = purgeAfter,
                deletionGroupId = groupId,
                deletedDirectly = false,
                rev = member.rev + 1,
                modifiedAt = now,
            )
        }
        return AppResult.Success(
            DeletePreview(
                deletionGroupId = DeletionGroupId(groupId),
                rootFolderIds = setOf(id),
                subtreeFolderIds = subtreeIds.map(::FolderId).toSet(),
                memberBookmarkIds = members.map { BookmarkId(it.id) }.toSet(),
                affectedCount = members.size,
            ),
        )
    }

    /**
     * Restores the delete group a folder belongs to (D11). If the folder is already live this is an
     * idempotent no-op; otherwise the whole group (subtree + members) comes back. A name conflict aborts
     * the restore with [AppErrorCode.FOLDER_NAME_CONFLICT] and applies nothing (explicit rename/cancel).
     */
    suspend fun restoreFolder(
        id: FolderId,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<Unit> {
        var restored: RestoreOutcome? = null
        return runIdempotent(
            source = source,
            operationId = operationId,
            operationKind = OperationKind.RESTORE_FOLDER,
            fingerprint = "RESTORE_FOLDER|${id.value}",
            decode = { AppResult.Success(Unit) },
            outboxDrafts = { restored?.let { restoreDrafts(it) } ?: emptyList() },
            toReceipt = { ReceiptValue(KIND_UNIT, "") },
            execute = {
                val current = database.folderDao().findById(id.value)
                    ?: return@runIdempotent AppResult.Failure(
                        AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.RESTORE_FOLDER),
                    )
                when {
                    current.deletedAt == null -> AppResult.Success(Unit) // already live
                    else -> {
                        val groupId = current.deletionGroupId
                        val outcome = if (groupId != null) {
                            applyRestoreGroup(groupId, emptySet(), emptySet())
                        } else {
                            applyRestoreSingleFolder(current)
                        }
                        if (outcome.conflicts.isNotEmpty()) {
                            AppResult.Failure(AppError(AppErrorCode.FOLDER_NAME_CONFLICT, OperationKind.RESTORE_FOLDER))
                        } else {
                            restored = outcome
                            AppResult.Success(Unit)
                        }
                    }
                }
            },
        )
    }

    /**
     * Restores a deletion group (whole tree, or narrowed to [RestoreCommand.bookmarkIds]/[folderIds]);
     * single-item restore only brings back the selected bookmark(s) plus the still-trashed same-group
     * ancestors they need, leaving other members in the recycle bin. Conflicts abort with zero changes.
     */
    suspend fun restoreDeletionGroup(command: RestoreCommand): AppResult<RestoreOutcome> = try {
        val outcome = database.withTransaction {
            val result = applyRestoreGroup(
                groupId = command.deletionGroupId.value,
                bookmarkIds = command.bookmarkIds,
                folderIds = command.folderIds,
            )
            if (result.restoredBookmarkIds.isNotEmpty() || result.restoredFolderIds.isNotEmpty()) {
                enqueueOutboxIfAuthorized(
                    source = WriteSource.LOCAL_USER,
                    operationId = OperationId("restore-group:${command.deletionGroupId.value}"),
                    drafts = restoreDrafts(result),
                )
            }
            result
        }
        AppResult.Success(outcome)
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.RESTORE_FOLDER))
    }

    /** Applies a group restore inside an existing transaction; returns what was restored or conflicts (no partial apply). */
    private suspend fun applyRestoreGroup(
        groupId: String,
        bookmarkIds: Set<BookmarkId>,
        folderIds: Set<FolderId>,
    ): RestoreOutcome {
        val all = database.folderDao().allFolders()
        val groupFolders = all.filter { it.deletionGroupId == groupId && it.deletedAt != null }
        val groupBookmarks = database.bookmarkDao().byDeletionGroup(groupId).filter { it.deletedAt != null }
        val bookmarksToRestore = if (bookmarkIds.isEmpty()) {
            groupBookmarks
        } else {
            groupBookmarks.filter { BookmarkId(it.id) in bookmarkIds }
        }
        val foldersToRestore: Map<String, FolderEntity> = when {
            folderIds.isNotEmpty() ->
                groupFolders.filter { FolderId(it.id) in folderIds }.associateBy { it.id }
            bookmarkIds.isEmpty() ->
                groupFolders.associateBy { it.id }
            else -> {
                val needed = LinkedHashSet<String>()
                for (bookmark in bookmarksToRestore) {
                    needed += DeletionGroupRules.necessaryAncestorIds(all, bookmark.folderId, groupId)
                }
                groupFolders.filter { it.id in needed }.associateBy { it.id }
            }
        }
        if (foldersToRestore.isEmpty() && bookmarksToRestore.isEmpty()) {
            return RestoreOutcome(emptySet(), emptySet(), emptyList())
        }
        val liveIds = all.filter { it.deletedAt == null }.map { it.id }.toSet()
        val liveOrRestoring = liveIds + foldersToRestore.keys
        val conflicts = ArrayList<RestoreConflict>()
        val plannedParent = HashMap<String, String>()
        for (folder in foldersToRestore.values) {
            val parentKey = DeletionGroupRules.restoreParentKey(folder, liveOrRestoring)
            plannedParent[folder.id] = parentKey
            val clash = DeletionGroupRules.liveSiblingConflict(all, folder.id, parentKey, folder.name)
            if (clash != null) {
                conflicts += RestoreConflict(RestoreConflictKind.FOLDER_NAME_CONFLICT, folder.id, folder.name)
            }
        }
        if (conflicts.isNotEmpty()) {
            return RestoreOutcome(emptySet(), emptySet(), conflicts)
        }
        val now = clock()
        for (folder in foldersToRestore.values) {
            database.folderDao().update(
                folder.copy(
                    parentKey = plannedParent.getValue(folder.id),
                    nameKey = NameKey.of(folder.name),
                    deletedAt = null,
                    purgeAfter = null,
                    deletionGroupId = null,
                    deletedDirectly = false,
                    rev = folder.rev + 1,
                    modifiedAt = now,
                ),
            )
        }
        val liveAfterRestore = liveIds + foldersToRestore.keys
        val restoredBookmarkIds = LinkedHashSet<BookmarkId>()
        for (bookmark in bookmarksToRestore) {
            val folderId = bookmark.folderId
            val effectiveFolder = if (folderId != null && folderId in liveAfterRestore) folderId else null
            database.bookmarkDao().restoreDeletionState(
                id = bookmark.id,
                folderId = effectiveFolder,
                rev = bookmark.rev + 1,
                modifiedAt = now,
            )
            restoredBookmarkIds += BookmarkId(bookmark.id)
        }
        return RestoreOutcome(
            restoredBookmarkIds = restoredBookmarkIds,
            restoredFolderIds = foldersToRestore.keys.map(::FolderId).toSet(),
            conflicts = emptyList(),
        )
    }

    /** Restores a single trashed folder that has no group: keeps its parent when usable, else falls back to root. */
    private suspend fun applyRestoreSingleFolder(current: FolderEntity): RestoreOutcome {
        val all = database.folderDao().allFolders()
        val liveIds = all.filter { it.deletedAt == null }.map { it.id }.toSet()
        val parentKey = DeletionGroupRules.restoreParentKey(current, liveIds)
        val clash = DeletionGroupRules.liveSiblingConflict(all, current.id, parentKey, current.name)
        if (clash != null) {
            return RestoreOutcome(
                emptySet(),
                emptySet(),
                listOf(RestoreConflict(RestoreConflictKind.FOLDER_NAME_CONFLICT, current.id, current.name)),
            )
        }
        database.folderDao().update(
            current.copy(
                parentKey = parentKey,
                nameKey = NameKey.of(current.name),
                deletedAt = null,
                purgeAfter = null,
                deletionGroupId = null,
                deletedDirectly = false,
                rev = current.rev + 1,
                modifiedAt = clock(),
            ),
        )
        return RestoreOutcome(emptySet(), setOf(FolderId(current.id)), emptyList())
    }

    /** Permanently deletes every entity of one delete group (tombstones + PurgeJournal, D11/L25). Returns rows purged. */
    suspend fun purgeDeletionGroup(groupId: DeletionGroupId, operationId: OperationId): AppResult<Int> {
        var bookmarkJournals = listOf<Pair<String, String>>()
        var folderJournals = listOf<String>()
        return runIdempotent(
            source = WriteSource.LOCAL_USER,
            operationId = operationId,
            operationKind = OperationKind.PURGE_BOOKMARK,
            fingerprint = "PURGE_GROUP|${groupId.value}",
            decode = { AppResult.Success(0) },
            outboxDrafts = { emptyList() },
            toReceipt = { ReceiptValue(KIND_UNIT, "") },
            execute = {
                val now = clock()
                val bj = ArrayList<Pair<String, String>>()
                val fj = ArrayList<String>()
                for (bookmark in database.bookmarkDao().byDeletionGroup(groupId.value)) {
                    bj += purgeBookmarkRow(bookmark, now) to bookmark.id
                }
                for (folder in database.folderDao().byDeletionGroup(groupId.value)) {
                    fj += purgeFolderRow(folder, now)
                }
                bookmarkJournals = bj
                folderJournals = fj
                AppResult.Success(bj.size + fj.size)
            },
            afterCommit = { completePurgeJournals(bookmarkJournals, folderJournals) },
        )
    }

    /** Empties the whole recycle bin (tombstones + PurgeJournal for every trashed row; D11/L25). Returns rows purged. */
    suspend fun emptyTrash(operationId: OperationId): AppResult<Int> {
        var bookmarkJournals = listOf<Pair<String, String>>()
        var folderJournals = listOf<String>()
        return runIdempotent(
            source = WriteSource.LOCAL_USER,
            operationId = operationId,
            operationKind = OperationKind.PURGE_BOOKMARK,
            fingerprint = "EMPTY_TRASH",
            decode = { AppResult.Success(0) },
            outboxDrafts = { emptyList() },
            toReceipt = { ReceiptValue(KIND_UNIT, "") },
            execute = {
                val now = clock()
                val bj = ArrayList<Pair<String, String>>()
                val fj = ArrayList<String>()
                for (bookmark in database.bookmarkDao().trashedAll()) {
                    bj += purgeBookmarkRow(bookmark, now) to bookmark.id
                }
                for (folder in database.folderDao().trashedAll()) {
                    fj += purgeFolderRow(folder, now)
                }
                bookmarkJournals = bj
                folderJournals = fj
                AppResult.Success(bj.size + fj.size)
            },
            afterCommit = { completePurgeJournals(bookmarkJournals, folderJournals) },
        )
    }

    // endregion

    // region Tags (task 6.4 / L19 / L20)

    /**
     * Creates a tag or reuses the existing one with an equal `nameKey` (equal names share a tag). A
     * blank name fails with `LOCAL_WRITE_FAILED` and writes nothing. Idempotent by [operationId]; a
     * replay returns the first result without a second write or outbox row. Tags participate in the
     * remote record set (`RemoteEntityPayload.Tag`), so a freshly created tag enqueues a TAG upsert.
     */
    suspend fun createTag(
        name: String,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<Tag> {
        val trimmed = name.trim()
        var createdNew = false
        return runIdempotent(
            source = source,
            operationId = operationId,
            operationKind = OperationKind.CREATE_TAG,
            fingerprint = "CREATE_TAG|${NameKey.of(trimmed)}",
            decode = { receipt -> decodeTag(receipt, OperationKind.CREATE_TAG) },
            outboxDrafts = { tag -> if (createdNew) tagUpsertDraft(tag.id) else emptyList() },
            toReceipt = { tag -> ReceiptValue(KIND_TAG, tag.id.value) },
            execute = {
                if (trimmed.isEmpty()) {
                    return@runIdempotent AppResult.Failure(
                        AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.CREATE_TAG),
                    )
                }
                val nameKey = NameKey.of(trimmed)
                val existing = database.tagDao().findByNameKey(nameKey)
                if (existing != null) {
                    AppResult.Success(existing.toModel())
                } else {
                    val now = clock()
                    val entity = TagEntity(
                        id = idGenerator(),
                        name = trimmed,
                        nameKey = nameKey,
                        rev = 1,
                        modifiedAt = now,
                        writerId = writerId.value,
                    )
                    database.tagDao().insert(entity)
                    createdNew = true
                    AppResult.Success(entity.toModel())
                }
            },
        )
    }

    /**
     * Renames a tag. A missing target fails with `LOCAL_WRITE_FAILED`; a `nameKey` clash with ANOTHER
     * tag aborts with `TAG_NAME_CONFLICT` and applies zero changes (the aborted transaction rolls back
     * before the receipt/outbox). Bookmark associations are keyed by tag id, so they are untouched and
     * no bookmark version changes. A TAG upsert carries the new name to the remote set.
     */
    suspend fun renameTag(
        tagId: TagId,
        newName: String,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<Tag> {
        val trimmed = newName.trim()
        return runIdempotent(
            source = source,
            operationId = operationId,
            operationKind = OperationKind.RENAME_TAG,
            fingerprint = "RENAME_TAG|${tagId.value}|${NameKey.of(trimmed)}",
            decode = { receipt -> decodeTag(receipt, OperationKind.RENAME_TAG) },
            outboxDrafts = { tag -> tagUpsertDraft(tag.id) },
            toReceipt = { tag -> ReceiptValue(KIND_TAG, tag.id.value) },
            execute = {
                val current = database.tagDao().findById(tagId.value)
                    ?: return@runIdempotent AppResult.Failure(
                        AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.RENAME_TAG),
                    )
                if (trimmed.isEmpty()) {
                    return@runIdempotent AppResult.Failure(
                        AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.RENAME_TAG),
                    )
                }
                // Renaming to the exact same display name is a no-op: no version bump, no TAG upsert.
                if (trimmed == current.name) {
                    return@runIdempotent AppResult.Success(current.toModel())
                }
                val newKey = NameKey.of(trimmed)
                val clash = database.tagDao().findByNameKey(newKey)
                if (clash != null && clash.id != current.id) {
                    return@runIdempotent AppResult.Failure(
                        AppError(AppErrorCode.TAG_NAME_CONFLICT, OperationKind.RENAME_TAG),
                    )
                }
                val updated = current.copy(
                    name = trimmed,
                    nameKey = newKey,
                    rev = current.rev + 1,
                    modifiedAt = clock(),
                )
                database.tagDao().update(updated)
                AppResult.Success(updated.toModel())
            },
        )
    }

    /**
     * Merges [source] into [target] in ONE transaction (D11 / L19). Ordering is deliberate so an abort
     * can never drop a relation: (1) insert each affected bookmark's (bookmark, target) link — the
     * `(bookmarkId, tagId)` primary key with `OnConflict.IGNORE` de-duplicates a bookmark that already
     * had the target; (2) delete the (bookmark, source) links; (3) bump every affected bookmark's
     * rev/modifiedAt and (4) delete the source tag row. Bookmarks are NEVER deleted. Each affected
     * bookmark gets its own BOOKMARK upsert using a `BOOKMARK:<id>` sub-key so the composite
     * `(operationId, connectionId)` outbox key cannot collide across the many entities of one merge.
     */
    suspend fun mergeTag(
        sourceTag: TagId,
        targetTag: TagId,
        operationId: OperationId,
        writeSource: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<TagMergeOutcome> {
        var affectedIds: List<BookmarkId> = emptyList()
        return runIdempotent(
            source = writeSource,
            operationId = operationId,
            operationKind = OperationKind.MERGE_TAG,
            fingerprint = "MERGE_TAG|${sourceTag.value}|${targetTag.value}",
            decode = { receipt ->
                AppResult.Success(
                    TagMergeOutcome(
                        sourceTagId = sourceTag,
                        targetTagId = targetTag,
                        mergedBookmarkCount = receipt.resultPayload.toIntOrNull() ?: 0,
                        filterMigration = TagFilterMigration(from = sourceTag, to = targetTag),
                    ),
                )
            },
            outboxDrafts = { affectedIds.flatMap { id -> bookmarkUpsertDraft(id, "BOOKMARK:${id.value}") } },
            toReceipt = { outcome -> ReceiptValue(KIND_TAG_MERGE, outcome.mergedBookmarkCount.toString()) },
            execute = {
                if (sourceTag == targetTag) {
                    return@runIdempotent AppResult.Failure(
                        AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.MERGE_TAG),
                    )
                }
                database.tagDao().findById(sourceTag.value)
                    ?: return@runIdempotent AppResult.Failure(
                        AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.MERGE_TAG),
                    )
                database.tagDao().findById(targetTag.value)
                    ?: return@runIdempotent AppResult.Failure(
                        AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.MERGE_TAG),
                    )
                val ids = database.bookmarkTagDao().bookmarkIdsOf(sourceTag.value)
                val now = clock()
                // (1) add target links first (IGNORE de-dupes a bookmark that already had the target)
                if (ids.isNotEmpty()) {
                    database.bookmarkTagDao().insertAll(ids.map { BookmarkTagEntity(it, targetTag.value) })
                }
                // (2) remove the source links
                database.bookmarkTagDao().deleteForTag(sourceTag.value)
                // (3) bump each affected bookmark's version (tags live in a separate table)
                for (bookmarkId in ids) {
                    database.bookmarkDao().findById(bookmarkId)?.let { entity ->
                        database.bookmarkDao().update(entity.copy(rev = entity.rev + 1, modifiedAt = now))
                    }
                }
                // (4) delete the now-empty source tag row (never a bookmark)
                database.tagDao().deleteById(sourceTag.value)
                affectedIds = ids.map(::BookmarkId)
                AppResult.Success(
                    TagMergeOutcome(
                        sourceTagId = sourceTag,
                        targetTagId = targetTag,
                        mergedBookmarkCount = ids.size,
                        filterMigration = TagFilterMigration(from = sourceTag, to = targetTag),
                    ),
                )
            },
        )
    }

    /**
     * Deletes a tag and its associations only (task 6.4 / L19). Affected bookmarks are never removed;
     * they are version-bumped so the changed relation set is re-synced, each with a `BOOKMARK:<id>`
     * sub-key. Missing tag is an idempotent no-op.
     */
    suspend fun deleteTag(
        tagId: TagId,
        operationId: OperationId,
        source: WriteSource = WriteSource.LOCAL_USER,
    ): AppResult<Unit> {
        var affectedIds: List<BookmarkId> = emptyList()
        return runIdempotent(
            source = source,
            operationId = operationId,
            operationKind = OperationKind.DELETE_TAG,
            fingerprint = "DELETE_TAG|${tagId.value}",
            decode = { AppResult.Success(Unit) },
            outboxDrafts = { affectedIds.flatMap { id -> bookmarkUpsertDraft(id, "BOOKMARK:${id.value}") } },
            toReceipt = { ReceiptValue(KIND_UNIT, "") },
            execute = {
                val ids = database.bookmarkTagDao().bookmarkIdsOf(tagId.value)
                val now = clock()
                database.bookmarkTagDao().deleteForTag(tagId.value)
                database.tagDao().deleteById(tagId.value)
                for (bookmarkId in ids) {
                    database.bookmarkDao().findById(bookmarkId)?.let { entity ->
                        database.bookmarkDao().update(entity.copy(rev = entity.rev + 1, modifiedAt = now))
                    }
                }
                affectedIds = ids.map(::BookmarkId)
                AppResult.Success(Unit)
            },
        )
    }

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
                        operationId = outboxOperationId(operationId, draft),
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


    private suspend fun bookmarkUpsertDraft(id: BookmarkId, subKey: String = ""): List<OutboxDraft> {
        val entity = database.bookmarkDao().findById(id.value) ?: return emptyList()
        return listOf(
            OutboxDraft(
                SyncEntityType.BOOKMARK,
                id.value,
                OutboxKind.UPSERT,
                entity.toModel().version,
                subKey = subKey,
            ),
        )
    }

    /** Sync intent for one tag upsert (tags are a first-class remote entity). */
    private suspend fun tagUpsertDraft(id: TagId): List<OutboxDraft> {
        val entity = database.tagDao().findById(id.value) ?: return emptyList()
        return listOf(OutboxDraft(SyncEntityType.TAG, id.value, OutboxKind.UPSERT, entity.toModel().version))
    }

    private suspend fun folderUpsertDraft(id: FolderId): List<OutboxDraft> {
        val entity = database.folderDao().findById(id.value) ?: return emptyList()
        return listOf(OutboxDraft(SyncEntityType.FOLDER, id.value, OutboxKind.UPSERT, entity.toModel().version))
    }

    /** Sync intents for a folder-tree delete: one UPSERT per recycled folder + member bookmark (carries deletedAt). */
    private suspend fun folderTreeDeleteDrafts(preview: DeletePreview): List<OutboxDraft> {
        val drafts = ArrayList<OutboxDraft>(preview.subtreeFolderIds.size + preview.memberBookmarkIds.size)
        for (folderId in preview.subtreeFolderIds) {
            database.folderDao().findById(folderId.value)?.let { entity ->
                drafts += OutboxDraft(
                    SyncEntityType.FOLDER,
                    entity.id,
                    OutboxKind.UPSERT,
                    entity.toModel().version,
                    subKey = "FOLDER:${entity.id}",
                )
            }
        }
        for (bookmarkId in preview.memberBookmarkIds) {
            database.bookmarkDao().findById(bookmarkId.value)?.let { entity ->
                drafts += OutboxDraft(
                    SyncEntityType.BOOKMARK,
                    entity.id,
                    OutboxKind.UPSERT,
                    entity.toModel().version,
                    subKey = "BOOKMARK:${entity.id}",
                )
            }
        }
        return drafts
    }

    /** Sync intents for a restored deletion group (folders first, then members), read from the committed rows. */
    private suspend fun restoreDrafts(outcome: RestoreOutcome): List<OutboxDraft> {
        val drafts = ArrayList<OutboxDraft>(outcome.restoredFolderIds.size + outcome.restoredBookmarkIds.size)
        for (folderId in outcome.restoredFolderIds) {
            database.folderDao().findById(folderId.value)?.let { entity ->
                drafts += OutboxDraft(
                    SyncEntityType.FOLDER,
                    entity.id,
                    OutboxKind.UPSERT,
                    entity.toModel().version,
                    subKey = "FOLDER:${entity.id}",
                )
            }
        }
        for (bookmarkId in outcome.restoredBookmarkIds) {
            database.bookmarkDao().findById(bookmarkId.value)?.let { entity ->
                drafts += OutboxDraft(
                    SyncEntityType.BOOKMARK,
                    entity.id,
                    OutboxKind.UPSERT,
                    entity.toModel().version,
                    subKey = "BOOKMARK:${entity.id}",
                )
            }
        }
        return drafts
    }

    /** Post-commit compensation for a batch purge: drop snapshot files (bookmarks) and mark each journal row DONE. */
    private suspend fun completePurgeJournals(
        bookmarkJournals: List<Pair<String, String>>,
        folderJournals: List<String>,
    ) {
        for ((journalRowId, bookmarkId) in bookmarkJournals) {
            val cleared = snapshotStore?.let { it.remove(BookmarkId(bookmarkId)) is AppResult.Success } ?: true
            if (cleared) markJournalDone(journalRowId)
        }
        folderJournals.forEach { markJournalDone(it) }
    }

    private fun deletePreviewReceipt(preview: DeletePreview): ReceiptValue {
        val payload = listOf(
            preview.deletionGroupId.value,
            preview.affectedCount.toString(),
            preview.rootFolderIds.joinToString(",") { it.value },
            preview.subtreeFolderIds.joinToString(",") { it.value },
            preview.memberBookmarkIds.joinToString(",") { it.value },
        ).joinToString(UNIT_SEPARATOR)
        return ReceiptValue(KIND_DELETE_PREVIEW, payload)
    }

    private fun decodeDeletePreview(receipt: OperationReceiptEntity): AppResult<DeletePreview> {
        if (receipt.resultKind != KIND_DELETE_PREVIEW) {
            return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SOFT_DELETE_FOLDER))
        }
        val parts = receipt.resultPayload.split(UNIT_SEPARATOR)
        if (parts.size < 5) {
            return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SOFT_DELETE_FOLDER))
        }
        fun ids(raw: String): List<String> = raw.split(",").filter { it.isNotEmpty() }
        return AppResult.Success(
            DeletePreview(
                deletionGroupId = DeletionGroupId(parts[0]),
                rootFolderIds = ids(parts[2]).map(::FolderId).toSet(),
                subtreeFolderIds = ids(parts[3]).map(::FolderId).toSet(),
                memberBookmarkIds = ids(parts[4]).map(::BookmarkId).toSet(),
                affectedCount = parts[1].toIntOrNull() ?: 0,
            ),
        )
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

    private suspend fun decodeTag(receipt: OperationReceiptEntity, operationKind: OperationKind): AppResult<Tag> {
        val tag = database.tagDao().findById(receipt.resultPayload)?.toModel()
            ?: return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, operationKind))
        return AppResult.Success(tag)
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
        const val KIND_TAG = "TAG"
        const val KIND_TAG_MERGE = "TAG_MERGE"
        const val KIND_UNIT = "UNIT"
        const val KIND_DELETE_PREVIEW = "DELETE_PREVIEW"
        const val UNIT_SEPARATOR = "\u001F"
        const val STATUS_PENDING = "PENDING"
        const val STATUS_DONE = "DONE"
    }
}
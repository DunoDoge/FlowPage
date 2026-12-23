package com.dunodoge.flowpage.core.database

import com.dunodoge.flowpage.core.model.ArticleSnapshotMeta
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.BookmarkTag
import com.dunodoge.flowpage.core.model.Folder
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.ReadingPosition
import com.dunodoge.flowpage.core.model.Tag
import com.dunodoge.flowpage.core.model.TagId
import com.dunodoge.flowpage.core.model.WriterId

/**
 * Non-null sentinel used in `folders.parentKey` for root-level folders (design 3.2). The mapping to
 * `parentId = null` happens ONLY here, so the root sentinel never leaks to the domain or the wire.
 */
internal const val ROOT_PARENT_KEY: String = "__fp_root_parent__"

internal fun BookmarkEntity.toModel(): Bookmark = Bookmark(
    id = BookmarkId(id),
    url = NormalizedUrl.requireValid(url),
    title = title,
    folderId = folderId?.let(::FolderId),
    rev = rev,
    modifiedAt = modifiedAt,
    writerId = WriterId(writerId),
    deletedAt = deletedAt,
    purgeAfter = purgeAfter,
    // Collection business columns (LOCAL-ONLY / B-04) must survive the entity->model boundary so the
    // detail/reader observe the real note/summary/read/star/archive state (task 6.5). The list path
    // builds its own BookmarkSummary; this mapping additionally serves observeBookmark consumers.
    summary = summary,
    note = note,
    readState = com.dunodoge.flowpage.core.model.ReadState.valueOf(readState.name),
    starred = starred,
    archived = archived,
    titleInitial = titleInitial,
    titleSortKey = titleSortKey,
    // Recycle-bin group metadata (D11) must survive the entity->model boundary: without these two lines
    // a bookmark read back from Room reports `deletionGroupId = null` even though the row carries the
    // delete-group id (this is exactly the "member group id is null after deleteFolderTree" defect).
    deletionGroupId = deletionGroupId,
    deletedDirectly = deletedDirectly,
    createdAt = createdAt,
    domainSortKey = domainSortKey,
)

internal fun Bookmark.toEntity(): BookmarkEntity = BookmarkEntity(
    id = id.value,
    url = url.value,
    title = title,
    folderId = folderId?.value,
    rev = rev,
    modifiedAt = modifiedAt,
    writerId = writerId.value,
    deletedAt = deletedAt,
    purgeAfter = purgeAfter,
    summary = summary,
    note = note,
    readState = ReadState.valueOf(readState.name),
    starred = starred,
    archived = archived,
    titleInitial = titleInitial,
    titleSortKey = titleSortKey,
    deletionGroupId = deletionGroupId,
    deletedDirectly = deletedDirectly,
    createdAt = createdAt,
    domainSortKey = domainSortKey,
)

internal fun FolderEntity.toModel(): Folder = Folder(
    id = FolderId(id),
    parentId = if (parentKey == ROOT_PARENT_KEY) null else FolderId(parentKey),
    name = name,
    nameKey = nameKey,
    rev = rev,
    modifiedAt = modifiedAt,
    writerId = WriterId(writerId),
    deletedAt = deletedAt,
    purgeAfter = purgeAfter,
    deletionGroupId = deletionGroupId,
    deletedDirectly = deletedDirectly,
)

internal fun Folder.toEntity(): FolderEntity = FolderEntity(
    id = id.value,
    parentKey = parentId?.value ?: ROOT_PARENT_KEY,
    name = name,
    nameKey = nameKey,
    rev = rev,
    modifiedAt = modifiedAt,
    writerId = writerId.value,
    deletedAt = deletedAt,
    purgeAfter = purgeAfter,
    deletionGroupId = deletionGroupId,
    deletedDirectly = deletedDirectly,
)

internal fun TagEntity.toModel(): Tag = Tag(
    id = TagId(id),
    name = name,
    nameKey = nameKey,
    rev = rev,
    modifiedAt = modifiedAt,
    writerId = WriterId(writerId),
)

internal fun Tag.toEntity(): TagEntity = TagEntity(
    id = id.value,
    name = name,
    nameKey = nameKey,
    rev = rev,
    modifiedAt = modifiedAt,
    writerId = writerId.value,
)

internal fun BookmarkTagEntity.toModel(): BookmarkTag = BookmarkTag(
    bookmarkId = BookmarkId(bookmarkId),
    tagId = TagId(tagId),
)

internal fun BookmarkTag.toEntity(): BookmarkTagEntity = BookmarkTagEntity(
    bookmarkId = bookmarkId.value,
    tagId = tagId.value,
)

internal fun ArticleSnapshotMetaEntity.toModel(): ArticleSnapshotMeta = ArticleSnapshotMeta(
    bookmarkId = BookmarkId(bookmarkId),
    relativePath = relativePath,
    formatVersion = formatVersion,
    contentHash = contentHash,
    byteCount = byteCount,
    localUpdatedAt = localUpdatedAt,
    status = status,
    lastError = lastError,
)

internal fun ArticleSnapshotMeta.toEntity(): ArticleSnapshotMetaEntity = ArticleSnapshotMetaEntity(
    bookmarkId = bookmarkId.value,
    relativePath = relativePath,
    formatVersion = formatVersion,
    contentHash = contentHash,
    byteCount = byteCount,
    localUpdatedAt = localUpdatedAt,
    status = status,
    lastError = lastError,
)

internal fun ReadingPositionEntity.toModel(): ReadingPosition = ReadingPosition(
    bookmarkId = BookmarkId(bookmarkId),
    locatorType = locatorType,
    locatorValue = locatorValue,
    updatedAt = updatedAt,
    // All four snapshot anchor fields must round-trip (design D15 / R08): without them a saved
    // position loses its blockKey/ordinal/textOffset and can never restore the exact text on reopen.
    snapshotHash = snapshotHash,
    blockKey = blockKey,
    blockOrdinal = blockOrdinal,
    textOffset = textOffset,
)

internal fun ReadingPosition.toEntity(): ReadingPositionEntity = ReadingPositionEntity(
    bookmarkId = bookmarkId.value,
    locatorType = locatorType,
    locatorValue = locatorValue,
    updatedAt = updatedAt,
    snapshotHash = snapshotHash,
    blockKey = blockKey,
    blockOrdinal = blockOrdinal,
    textOffset = textOffset,
)
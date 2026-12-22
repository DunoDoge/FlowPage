package com.dunodoge.flowpage.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.LocatorType
import com.dunodoge.flowpage.core.model.SnapshotStatus

/**
 * Room entities for the local library (design 3.2 / D07). These map 1:1 to the frozen
 * `core/model` domain types through [EntityMappers]; identifiers are stored as raw opaque strings
 * and are only re-wrapped (BookmarkId/FolderId/...) at the mapping boundary.
 *
 * The unique/relational constraints live here, not in the domain layer:
 * - Bookmark.url unique (normalized links deduplicate at the storage edge).
 * - Folder `(parentKey, nameKey)` unique — the non-null [ROOT_PARENT_KEY] sentinel makes root-level
 *   siblings participate in the same unique index (SQL NULLs would not collide).
 * - Tag.nameKey unique (equal names reuse a tag).
 * - BookmarkTag composite identity with an index on each side (bidirectional lookup), surviving a
 *   soft delete of the bookmark because soft delete only flips `deletedAt` on the bookmark row.
 */
@Entity(
    tableName = "bookmarks",
    indices = [
        Index(value = ["url"], unique = true),
        Index(value = ["folderId"]),
        Index(value = ["deletedAt", "purgeAfter"]),
        Index(value = ["modifiedAt"]),
        // Keyset pagination sort indexes (schema v4, task 5.4). Each leads with the smart-view filter
        // columns `(deletedAt, archived)` so the ALL/UNREAD/STARRED/ARCHIVED views get an ordered index
        // SEARCH (no temp sort) on the sort columns that follow:
        // - LATEST     … createdAt DESC, id ASC   (newest first-collected, id ascending tie-break)
        // - EARLIEST   … createdAt ASC,  id ASC
        // - TITLE      … titleInitial, titleSortKey, id  (A–Z section; `#` section is the `titleInitial='#'` range)
        // - DOMAIN     … domainSortKey, id
        // (TRASH — `deletedAt IS NOT NULL` — is a bounded recycle-bin view and falls back to the existing
        // `(deletedAt, purgeAfter)` index; it is intentionally not in the L30 hot-filter path.)
        Index(
            value = ["deletedAt", "archived", "createdAt", "id"],
            orders = [Index.Order.ASC, Index.Order.ASC, Index.Order.DESC, Index.Order.ASC],
            name = "index_bookmarks_sort_latest",
        ),
        Index(value = ["deletedAt", "archived", "createdAt", "id"], name = "index_bookmarks_sort_earliest"),
        Index(
            value = ["deletedAt", "archived", "titleInitial", "titleSortKey", "id"],
            name = "index_bookmarks_sort_title",
        ),
        Index(value = ["deletedAt", "archived", "domainSortKey", "id"], name = "index_bookmarks_sort_domain"),
        // Recycle-bin group lookup (D11): the delete group restore/purge reads members by group id.
        Index(value = ["deletionGroupId"]),
    ],
)
data class BookmarkEntity(
    @PrimaryKey val id: String,
    val url: String,
    val title: String,
    val folderId: String?,
    val rev: Long,
    val modifiedAt: Long,
    val writerId: String,
    val deletedAt: Long?,
    val purgeAfter: Long?,
    // --- Collection business increment (schema v2) ---------------------------------------------
    // All of these are LOCAL-ONLY (B-04): they never enter the remote payload (see BookmarkPayload).
    // `summary`/`note` store the full value verbatim — list display truncation never mutates them.
    val summary: String? = null,
    val note: String? = null,
    @ColumnInfo(defaultValue = "'UNREAD'") val readState: ReadState = ReadState.UNREAD,
    @ColumnInfo(defaultValue = "0") val starred: Boolean = false,
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
    // Derived sort keys (B-04 pinyin rule) populated by the foreground backfill (task 5.2).
    @ColumnInfo(defaultValue = "''") val titleInitial: String = "",
    @ColumnInfo(defaultValue = "''") val titleSortKey: String = "",
    // Recycle-bin group metadata (D11): which delete operation produced this soft delete.
    val deletionGroupId: String? = null,
    @ColumnInfo(defaultValue = "0") val deletedDirectly: Boolean = false,
    // --- Sort keys / creation time (schema v3, task 5.2, LOCAL-ONLY / B-04) ----------------------
    // `createdAt` is the first-collected time (epoch ms) used by the LATEST/EARLIEST ordering; it does
    // not move when a bookmark is edited (unlike `modifiedAt`). `domainSortKey` is the ICU4J-folded
    // host key (Any-Latn -> Latin-ASCII, Locale.ROOT lower-case) used by the DOMAIN ordering. Both are
    // derived/local facts and never enter the remote payload; historical rows are backfilled by the
    // foreground sort-key pass (titleInitial/titleSortKey/domainSortKey) and by MIGRATION_2_3 (createdAt).
    @ColumnInfo(defaultValue = "0") val createdAt: Long = 0,
    @ColumnInfo(defaultValue = "''") val domainSortKey: String = "",
)

@Entity(
    tableName = "folders",
    indices = [
        Index(value = ["parentKey", "nameKey"], unique = true),
        Index(value = ["parentKey"]),
        Index(value = ["deletedAt", "purgeAfter"]),
        // Recycle-bin group lookup (D11): a folder-tree delete stamps members with the same group id.
        Index(value = ["deletionGroupId"]),
    ],
)
data class FolderEntity(
    @PrimaryKey val id: String,
    /** Root-level folders use [ROOT_PARENT_KEY]; mapped to `parentId = null` in [FolderEntity.toModel]. */
    val parentKey: String,
    val name: String,
    val nameKey: String,
    val rev: Long,
    val modifiedAt: Long,
    val writerId: String,
    val deletedAt: Long?,
    val purgeAfter: Long?,
    // Recycle-bin group metadata (D11): the delete operation that grouped this folder's soft delete, and
    // whether this folder was the delete root (`true`) vs. a cascade descendant (`false`). LOCAL-ONLY.
    val deletionGroupId: String? = null,
    @ColumnInfo(defaultValue = "0") val deletedDirectly: Boolean = false,
)

@Entity(
    tableName = "tags",
    indices = [Index(value = ["nameKey"], unique = true)],
)
data class TagEntity(
    @PrimaryKey val id: String,
    val name: String,
    val nameKey: String,
    val rev: Long,
    val modifiedAt: Long,
    val writerId: String,
)

@Entity(
    tableName = "bookmark_tags",
    primaryKeys = ["bookmarkId", "tagId"],
    foreignKeys = [
        ForeignKey(
            entity = BookmarkEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookmarkId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TagEntity::class,
            parentColumns = ["id"],
            childColumns = ["tagId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["bookmarkId"]), Index(value = ["tagId"])],
)
data class BookmarkTagEntity(
    val bookmarkId: String,
    val tagId: String,
)

@Entity(
    tableName = "article_snapshot_meta",
    foreignKeys = [
        ForeignKey(
            entity = BookmarkEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookmarkId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ArticleSnapshotMetaEntity(
    @PrimaryKey val bookmarkId: String,
    val relativePath: String,
    val formatVersion: Int,
    val contentHash: String,
    val byteCount: Long,
    val localUpdatedAt: Long,
    val status: SnapshotStatus,
    val lastError: AppErrorCode?,
)

@Entity(
    tableName = "reading_positions",
    foreignKeys = [
        ForeignKey(
            entity = BookmarkEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookmarkId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ReadingPositionEntity(
    @PrimaryKey val bookmarkId: String,
    val locatorType: LocatorType,
    val locatorValue: String,
    val updatedAt: Long,
    // --- Reader anchor increment (schema v2, D15) ----------------------------------------------
    // Snapshot-scoped anchor so a position survives across content updates: exact blockKey + offset when
    // the same snapshot, else blockOrdinal fallback. LOCAL-ONLY: never synced/exported (B-04/D15).
    val snapshotHash: String? = null,
    val blockKey: String? = null,
    @ColumnInfo(defaultValue = "0") val blockOrdinal: Int = 0,
    @ColumnInfo(defaultValue = "0") val textOffset: Int = 0,
)
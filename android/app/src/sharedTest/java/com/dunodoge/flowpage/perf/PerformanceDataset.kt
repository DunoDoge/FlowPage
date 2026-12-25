package com.dunodoge.flowpage.perf

import java.util.Locale

/**
 * Deterministic 1000-row acceptance dataset (tasks 14.1 / design D22).
 *
 * Pure Kotlin with no Android/Room dependencies so it is shared by JVM performance tests and
 * instrumented (Room) tests through the `sharedTest` source set.
 *
 * Composition (fixed): 1000 active bookmarks + 40 trashed bookmarks, 20 root folders, 30 tags,
 * 2 tag links per bookmark. Every URL uses `example.com`; there are no real accounts, secrets or
 * private data. Regeneration is byte-for-byte identical across runs (all values derive from the row
 * index plus a fixed base timestamp), so generated IDs, versions and relations are reproducible.
 */
object PerformanceDataset {

    /** Stable dataset identity for the four-group performance fixtures (tasks §12.1). */
    const val DATASET_ID = "library-management-1000"
    const val VERSION = 1

    const val ACTIVE_BOOKMARKS = 1000
    const val TRASHED_BOOKMARKS = 40
    const val FOLDERS = 20
    const val TAGS = 30
    const val TAGS_PER_BOOKMARK = 2
    const val WRITER_ID = "perf-writer"
    const val BASE_MODIFIED_AT = 1_700_000_000_000L
    const val RETENTION_MILLIS = 30L * 24L * 60L * 60L * 1000L

    data class FolderSpec(val id: String, val name: String, val nameKey: String)

    data class TagSpec(val id: String, val name: String, val nameKey: String)

    data class BookmarkSpec(
        val id: String,
        val url: String,
        val title: String,
        val folderId: String?,
        val tagIds: List<String>,
        val modifiedAt: Long,
        val rev: Long,
        val trashed: Boolean,
        val deletedAt: Long?,
        val purgeAfter: Long?,
    )

    fun folders(): List<FolderSpec> = (0 until FOLDERS).map { i ->
        val n = String.format(Locale.ROOT, "%03d", i)
        FolderSpec(id = "F-$n", name = "Folder $n", nameKey = "folder $n")
    }

    fun tags(): List<TagSpec> = (0 until TAGS).map { i ->
        val n = String.format(Locale.ROOT, "%03d", i)
        TagSpec(id = "T-$n", name = "tag-$n", nameKey = "tag-$n")
    }

    fun activeBookmarks(): List<BookmarkSpec> = bookmarks(ACTIVE_BOOKMARKS, prefix = "B", trashed = false, offset = 0)

    fun trashedBookmarks(): List<BookmarkSpec> =
        bookmarks(TRASHED_BOOKMARKS, prefix = "X", trashed = true, offset = ACTIVE_BOOKMARKS)

    fun allBookmarks(): List<BookmarkSpec> = activeBookmarks() + trashedBookmarks()

    private fun bookmarks(count: Int, prefix: String, trashed: Boolean, offset: Int): List<BookmarkSpec> {
        val folderIds = folders().map { it.id }
        val tagIds = tags().map { it.id }
        return (0 until count).map { i ->
            val k = offset + i
            val idx = String.format(Locale.ROOT, "%04d", k)
            val t1 = tagIds[k % TAGS]
            var t2 = tagIds[(k * 7 + 3) % TAGS]
            if (t2 == t1) t2 = tagIds[(k * 7 + 4) % TAGS]
            val modified = BASE_MODIFIED_AT + k
            BookmarkSpec(
                id = "$prefix-$idx",
                url = "https://example.com/bm/$idx",
                title = "Bookmark $idx",
                folderId = folderIds[k % FOLDERS],
                tagIds = listOf(t1, t2),
                modifiedAt = modified,
                rev = 1L,
                trashed = trashed,
                deletedAt = if (trashed) modified else null,
                purgeAfter = if (trashed) modified + RETENTION_MILLIS else null,
            )
        }
    }
}
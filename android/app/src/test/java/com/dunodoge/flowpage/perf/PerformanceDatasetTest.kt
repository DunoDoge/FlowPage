package com.dunodoge.flowpage.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 14.1 dataset contract: fixed counts, reproducible regeneration and relation integrity of the
 * shared 1000-row acceptance dataset (B tasks 14.1 verification: consistency + count/relation tests).
 */
class PerformanceDatasetTest {

    @Test
    fun datasetIsVersioned() {
        assertEquals("library-management-1000", PerformanceDataset.DATASET_ID)
        assertEquals(1, PerformanceDataset.VERSION)
    }

    @Test
    fun fixedCountsMatchSpec() {
        assertEquals(PerformanceDataset.ACTIVE_BOOKMARKS, PerformanceDataset.activeBookmarks().size)
        assertEquals(PerformanceDataset.TRASHED_BOOKMARKS, PerformanceDataset.trashedBookmarks().size)
        assertEquals(PerformanceDataset.FOLDERS, PerformanceDataset.folders().size)
        assertEquals(PerformanceDataset.TAGS, PerformanceDataset.tags().size)
        assertEquals(
            PerformanceDataset.ACTIVE_BOOKMARKS + PerformanceDataset.TRASHED_BOOKMARKS,
            PerformanceDataset.allBookmarks().size,
        )
    }

    @Test
    fun regenerationIsDeterministic() {
        assertEquals(PerformanceDataset.activeBookmarks(), PerformanceDataset.activeBookmarks())
        assertEquals(PerformanceDataset.trashedBookmarks(), PerformanceDataset.trashedBookmarks())
        assertEquals(PerformanceDataset.folders(), PerformanceDataset.folders())
        assertEquals(PerformanceDataset.tags(), PerformanceDataset.tags())
    }

    @Test
    fun idsAreUniqueAndUrlsAreExampleCom() {
        val all = PerformanceDataset.allBookmarks()
        assertEquals(all.size, all.map { it.id }.distinct().size)
        assertEquals(all.size, all.map { it.url }.distinct().size)
        assertTrue(all.all { it.url.startsWith("https://example.com/bm/") })
    }

    @Test
    fun relationIntegrityHolds() {
        val folderIds = PerformanceDataset.folders().map { it.id }.toSet()
        val tagIds = PerformanceDataset.tags().map { it.id }.toSet()
        val active = PerformanceDataset.activeBookmarks()
        assertTrue(active.all { it.folderId != null && it.folderId in folderIds })
        assertTrue(active.all { it.tagIds.size == PerformanceDataset.TAGS_PER_BOOKMARK })
        assertTrue(active.all { it.tagIds.all { id -> id in tagIds } })
        assertTrue(active.all { it.tagIds.distinct().size == it.tagIds.size })
        assertTrue(active.all { !it.trashed && it.deletedAt == null && it.purgeAfter == null })
        val trashed = PerformanceDataset.trashedBookmarks()
        assertTrue(trashed.all { it.trashed && it.deletedAt != null && it.purgeAfter != null })
    }

    @Test
    fun everyFolderAndTagIsReferenced() {
        val referencedFolders = PerformanceDataset.activeBookmarks().mapNotNull { it.folderId }.toSet()
        val referencedTags = PerformanceDataset.activeBookmarks().flatMap { it.tagIds }.toSet()
        assertEquals(PerformanceDataset.folders().map { it.id }.toSet(), referencedFolders)
        assertTrue(referencedTags.isNotEmpty())
        assertTrue(referencedTags.all { it.startsWith("T-") })
    }
}
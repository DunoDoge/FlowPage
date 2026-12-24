package com.dunodoge.flowpage.core.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Allowlist semantics of the cache cleanup (task 11.3 / T25). These are pure file-system tests: only the
 * rebuildable reader-image cache and export/fetch temp files may be removed; snapshot bodies, the
 * database, DataStore settings and reading positions are never matched nor deleted.
 */
class LocalDataMaintenanceCacheTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun policyMatchesOnlyImagesAndExportTemps() {
        val cache = tmp.newFolder("cache")
        val images = File(cache, "reader_images").apply { mkdirs() }
        val image = File(images, "a.img").apply { writeText("x") }
        val nested = File(images, "sub").apply { mkdirs() }
        val nestedImage = File(nested, "b.img").apply { writeText("x") }
        val export = File(cache, "flowpage-export-123.html").apply { writeText("x") }

        val snapshot = File(tmp.newFolder("files", "snapshots"), "b1.txt").apply { writeText("body") }
        val database = File(tmp.newFolder("databases"), "flowpage.db").apply { writeText("db") }
        val dataStore = File(tmp.newFolder("datastore"), "flowpage_settings.preferences_pb").apply { writeText("p") }
        val nestedNonImage = File(cache, "coil_cache/entry.bin").apply { parentFile?.mkdirs(); writeText("x") }

        assertTrue(CacheCleanupPolicy.isCachedMedia(cache, image))
        assertTrue(CacheCleanupPolicy.isCachedMedia(cache, nestedImage))
        assertTrue(CacheCleanupPolicy.isCacheTempFile(cache, export))

        assertFalse("snapshot body is not cache", CacheCleanupPolicy.isCachedMedia(cache, snapshot))
        assertFalse(CacheCleanupPolicy.isCacheTempFile(cache, snapshot))
        assertFalse(CacheCleanupPolicy.isCachedMedia(cache, database))
        assertFalse(CacheCleanupPolicy.isCachedMedia(cache, dataStore))
        assertFalse("a nested non-image cache file is out of the allowlist", CacheCleanupPolicy.isCachedMedia(cache, nestedNonImage))
        assertFalse("only export temp prefix counts", CacheCleanupPolicy.isCacheTempFile(cache, File(cache, "random.tmp")))
        assertFalse("temp must be directly under cache dir", CacheCleanupPolicy.isCacheTempFile(cache, File(images, "flowpage-export-9.json")))
    }

    @Test
    fun clearRemovesOnlyAllowlistedFilesAndReportsCounts() {
        val cache = tmp.newFolder("cache")
        val nested = File(cache, "reader_images/sub").apply { mkdirs() }
        val image1 = File(cache, "reader_images/a.img").apply { writeText("x") }
        val image2 = File(nested, "b.img").apply { writeText("x") }
        val export = File(cache, "flowpage-export-1.json").apply { writeText("x") }
        val preservedSnapshot = File(cache, "snapshots/b1.txt").apply { parentFile?.mkdirs(); writeText("body") }
        val preservedOther = File(cache, "unrelated.bin").apply { writeText("x") }

        val result = CacheCleaner.clear(cache)

        assertEquals(2, result.removedImages)
        assertEquals(1, result.removedTempFiles)
        assertEquals(3, result.removedTotal)
        assertFalse(image1.exists())
        assertFalse(image2.exists())
        assertFalse(export.exists())
        assertTrue("snapshot body preserved", preservedSnapshot.exists())
        assertTrue("non-allowlisted file preserved", preservedOther.exists())
        assertTrue("image cache dir emptied", File(cache, "reader_images").listFiles().isNullOrEmpty())
    }

    @Test
    fun clearOnEmptyCacheReportsZero() {
        val result = CacheCleaner.clear(tmp.newFolder("cache"))

        assertEquals(0, result.removedImages)
        assertEquals(0, result.removedTempFiles)
    }
}
package com.dunodoge.flowpage.core.media

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Rebuildable file cache semantics for reader images (task 8.1 / R13): stable keys, hit/miss, delete. */
class ReaderImageCacheTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun cache(): ReaderImageCache = ReaderImageCache(temporaryFolder.newFolder("reader_images"))

    @Test
    fun missingUrlIsNotCachedAndStoreThenHitReturnsPath() {
        val cache = cache()
        val url = "https://example.com/a.jpg"
        assertNull(cache.cachedPathOrNull(url))

        val stored = cache.store(url, byteArrayOf(1, 2, 3))

        assertTrue(stored.isFile)
        assertEquals(stored.absolutePath, cache.cachedPathOrNull(url))
    }

    @Test
    fun emptyFileCountsAsMiss() {
        val cache = cache()
        val url = "https://example.com/empty.jpg"
        cache.fileFor(url).apply { parentFile?.mkdirs() }.writeBytes(ByteArray(0))

        assertNull(cache.cachedPathOrNull(url))
    }

    @Test
    fun differentUrlsUseDifferentFilesAndSameUrlIsStable() {
        val cache = cache()
        val first = cache.fileFor("https://example.com/a.jpg")
        val again = cache.fileFor("https://example.com/a.jpg")
        val other = cache.fileFor("https://example.com/b.jpg")

        assertEquals(first, again)
        assertNotEquals(first, other)
    }

    @Test
    fun deleteRemovesTheCachedFile() {
        val cache = cache()
        val url = "https://example.com/a.jpg"
        cache.store(url, byteArrayOf(9))

        cache.delete(url)

        assertNull(cache.cachedPathOrNull(url))
    }

    @Test
    fun sha256IsDeterministicAndUrlSensitive() {
        val a = ReaderImageCache.sha256("https://example.com/a.jpg")
        assertEquals(a, ReaderImageCache.sha256("https://example.com/a.jpg"))
        assertNotEquals(a, ReaderImageCache.sha256("https://example.com/a.jpg?x=1"))
        assertEquals(64, a.length)
    }
}
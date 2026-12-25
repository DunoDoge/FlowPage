package com.dunodoge.flowpage.perf

import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.ArticleText
import com.dunodoge.flowpage.core.model.SnapshotDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §12.1 reader dataset contract: exactly 1000 ordered blocks, deterministic regeneration, stable block
 * keys, fixed text/image/video counts and media blocks with no text semantics (matrix R26).
 */
class ReaderDatasetTest {

    private val document = ReaderDataset.document()

    @Test
    fun fixedBlockCount() {
        assertEquals(ReaderDataset.TOTAL_BLOCKS, document.blocks.size)
        assertEquals("reader-blocks-1000", ReaderDataset.DATASET_ID)
        assertEquals(1, ReaderDataset.VERSION)
        assertEquals(40, ReaderDataset.imageCount())
        assertEquals(10, ReaderDataset.videoCount())
        assertEquals(950, ReaderDataset.textCount())
        assertEquals(ReaderDataset.textCount(), document.textBlockCount)
        assertEquals(ReaderDataset.imageCount() + ReaderDataset.videoCount(), document.mediaBlockCount)
        assertEquals(ReaderDataset.TOTAL_BLOCKS, document.textBlockCount + document.mediaBlockCount)
    }

    @Test
    fun regenerationIsDeterministic() {
        assertEquals(document, ReaderDataset.document())
        assertEquals(ReaderDataset.blockKeys(), ReaderDataset.document().blocks.map { it.blockKey })
    }

    @Test
    fun blockOrderAndKeysAreStable() {
        assertEquals(ReaderDataset.blockKeys(), document.blocks.map { it.blockKey })
        assertEquals(document.blocks.size, document.blocks.map { it.blockKey }.distinct().size)
        assertEquals("blk-0000", document.blocks.first().blockKey)
        assertEquals("blk-0999", document.blocks.last().blockKey)
    }

    @Test
    fun mediaBlocksAreWellFormedAndTextFree() {
        val images = document.blocks.filterIsInstance<ArticleBlock.Image>()
        val videos = document.blocks.filterIsInstance<ArticleBlock.Video>()
        assertEquals(ReaderDataset.imageCount(), images.size)
        assertEquals(ReaderDataset.videoCount(), videos.size)
        assertTrue(images.all { it.image.url.isNotBlank() })
        assertTrue(images.all { it.image.imageId.value.isNotBlank() })
        assertTrue(videos.all { !it.video.playPageUrl.isNullOrBlank() })

        val body = ArticleText.bodyOf(document)
        assertTrue(body.isNotEmpty())
        assertFalse(body.contains("example.com/image"))
        assertFalse(body.contains("example.com/video"))
    }

    @Test
    fun schemaIdentityIsValid() {
        assertEquals(SnapshotDocument.CURRENT_SCHEMA_VERSION, document.schemaVersion)
        assertTrue(document.contentHash.isNotBlank())
        assertEquals(ReaderDataset.BOOKMARK_ID, document.bookmarkId.value)
        assertEquals(ReaderDataset.SNAPSHOT_ID, document.snapshotId.value)
    }
}
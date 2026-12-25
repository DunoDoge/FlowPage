package com.dunodoge.flowpage.perf

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dunodoge.flowpage.core.contracts.ImageRepository
import com.dunodoge.flowpage.core.contracts.ReaderImageRequest
import com.dunodoge.flowpage.core.contracts.ReaderImageState
import com.dunodoge.flowpage.core.contracts.SnapshotHandle
import com.dunodoge.flowpage.core.contracts.fake.FakeSettingsRepository
import com.dunodoge.flowpage.core.media.CoilImageRepository
import com.dunodoge.flowpage.core.media.ImageLoadResult
import com.dunodoge.flowpage.core.media.ReaderImageLoader
import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.ArticleText
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ImageContent
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.model.ReadingSettings
import com.dunodoge.flowpage.core.model.SnapshotDocument
import com.dunodoge.flowpage.core.model.TextContent
import com.dunodoge.flowpage.core.model.TextLink
import com.dunodoge.flowpage.core.model.VideoContent
import com.dunodoge.flowpage.core.reader.FileSnapshotParser
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

/**
 * Reader performance acceptance for one 1000-block article (§12.3, matrix R06 / R26).
 *
 * Uses the shared [ReaderDataset] (950 text + 40 image + 10 video blocks) serialized to the real
 * `FLOWPAGE-SNAPSHOT` wire and parsed by the production [FileSnapshotParser]:
 * - R06 first screen: per-run time to parse + build the body/first-screen model budget <= 1000ms
 *   (DATA-LAYER PROXY — parse + body build, not a pixel first frame);
 * - R26 all blocks reachable: block index 999 is present/accessible and keys are the fixed order;
 * - REPOSITORY-LEVEL on-demand load proxy (R26 image sub-item): a counting [ReaderImageLoader] behind
 *   the production [CoilImageRepository] shows loads fire only when a request is observed, zero loads
 *   when the reading-image switch is off, and no duplicate URLs. The "visible set" here is a test-driven
 *   window (blocks [0,20) then [20,40)) — a repository-level proxy, NOT the real LazyColumn viewport.
 *   Real LazyColumn viewport request counting was attempted inside createComposeRule but cannot reach
 *   Compose idle with the live image/settings flows (ComposeNotIdleException), so it is left to a real
 *   device; this test does NOT claim "never off-viewport" for the app UI.
 *
 * Pixel first paint / scroll frame metrics are measured separately by [ReaderScrollPerfInstrumentedTest].
 */
@RunWith(AndroidJUnit4::class)
class ReaderBlocksPerfInstrumentedTest {

    private val rootDir: File =
        InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.resolve("perf-reader-blocks")

    @After
    fun tearDown() {
        rootDir.deleteRecursively()
    }

    // R06 — first screen (data-layer proxy): parse + body build each run <= 1s.
    @Test
    fun readerFirstScreenUnder1s() = runBlocking<Unit> {
        val document = ReaderDataset.document()
        val (parser, handle) = prepareParser(document)

        // Warm-up (JIT + first file read) so measured runs reflect steady state.
        val warmup = parseAndBuild(parser, handle)
        Log.i(TAG_R06, "PERF_R06 warmup parseMs=${warmup.parseMs} bodyMs=${warmup.bodyMs} blocks=${warmup.blocks}")
        assertEquals(ReaderDataset.TOTAL_BLOCKS, warmup.blocks)

        val runs = ArrayList<ParseBuild>(RUNS)
        repeat(RUNS) { r ->
            val m = parseAndBuild(parser, handle)
            Log.i(TAG_R06, "PERF_R06 run=${r + 1} parseMs=${m.parseMs} bodyMs=${m.bodyMs} blocks=${m.blocks}")
            assertEquals("parsed block count", ReaderDataset.TOTAL_BLOCKS, m.blocks)
            assertTrue("run ${r + 1} parse ${m.parseMs}ms > 1000ms", m.parseMs <= BUDGET_MS)
            assertTrue("run ${r + 1} first-screen(body) ${m.bodyMs}ms > 1000ms", m.bodyMs <= BUDGET_MS)
            runs += m
        }
    }

    // R26 — every block reachable: 1000 ordered keys, block 999 present and readable.
    @Test
    fun allBlocksReachable() = runBlocking<Unit> {
        val document = ReaderDataset.document()
        val (parser, handle) = prepareParser(document)
        val parsed = (parser.parse(handle) as com.dunodoge.flowpage.core.contracts.AppResult.Success).value

        assertEquals(ReaderDataset.TOTAL_BLOCKS, parsed.blocks.size)
        assertEquals(ReaderDataset.blockKeys(), parsed.blocks.map { it.blockKey })
        val last = parsed.blocks[ReaderDataset.TOTAL_BLOCKS - 1]
        assertEquals("blk-0999", last.blockKey)
        // The final block's content is actually readable (not just an index).
        val lastText = when (last) {
            is ArticleBlock.Heading -> last.content.text
            is ArticleBlock.Paragraph -> last.content.text
            is ArticleBlock.Quote -> last.content.text
            is ArticleBlock.ListBlock -> last.items.joinToString(" ") { it.text }
            else -> last.blockKey
        }
        assertTrue("block 999 content must be non-empty", lastText.isNotEmpty())
        val body = ArticleText.bodyOf(parsed)
        assertTrue("body must be non-empty", body.isNotEmpty())
        Log.i(
            TAG_R26,
            "PERF_R26 reachable blocks=${parsed.blocks.size} lastKey=${last.blockKey} bodyChars=${body.length}",
        )
    }

    // R26 — REPOSITORY-LEVEL on-demand load proxy: loads fire only for observed requests over a
    // test-driven viewport window; the real LazyColumn viewport gating is in ReaderScrollPerfInstrumentedTest.
    @Test
    fun onlyVisibleImagesRequested() = runBlocking<Unit> {
        val document = ReaderDataset.document()
        val imageBlocks = document.blocks.mapIndexedNotNull { idx, b ->
            (b as? ArticleBlock.Image)?.let { idx to it.image }
        }
        assertEquals(ReaderDataset.imageCount(), imageBlocks.size)

        val loader = RecordingLoader()
        val repo: ImageRepository = CoilImageRepository(
            loader = loader,
            settingsRepository = FakeSettingsRepository(LocalSettings(reading = ReadingSettings(loadImages = true))),
        )

        fun requestFor(image: ImageContent) = ReaderImageRequest(
            imageId = image.imageId,
            url = image.url,
            ownerBookmarkId = BookmarkId(ReaderDataset.BOOKMARK_ID),
        )

        // First screen viewport: blocks [0, FIRST_SCREEN_BLOCKS). Subscribe only for images inside it.
        val firstScreenVisible = imageBlocks.filter { it.first < FIRST_SCREEN_BLOCKS }
        for ((_, image) in firstScreenVisible) {
            repo.observeImage(requestFor(image)).awaitLoaded()
        }
        val afterFirst = loader.loadedUrls.size
        assertEquals("only first-screen images may load", firstScreenVisible.size, afterFirst)
        Log.i(
            TAG_R26,
            "PERF_R26 images total=${imageBlocks.size} firstScreenVisible=${firstScreenVisible.size} " +
                "loadedAfterFirstScreen=$afterFirst offscreenNotLoaded=${imageBlocks.size - afterFirst}",
        )
        assertTrue("off-viewport images must not preload", afterFirst < imageBlocks.size)

        // Scroll one more viewport: [FIRST_SCREEN, 2*FIRST_SCREEN). Only newly-visible images load.
        val secondScreenVisible = imageBlocks.filter { it.first in FIRST_SCREEN_BLOCKS until 2 * FIRST_SCREEN_BLOCKS }
        for ((_, image) in secondScreenVisible) {
            repo.observeImage(requestFor(image)).awaitLoaded()
        }
        val afterSecond = loader.loadedUrls.size
        assertEquals("loads grow only by newly-visible images", afterFirst + secondScreenVisible.size, afterSecond)
        Log.i(
            TAG_R26,
            "PERF_R26 afterSecondViewport loaded=$afterSecond added=${secondScreenVisible.size} " +
                "stillOffscreen=${imageBlocks.size - afterSecond}",
        )
        // Distinct request URLs: no duplicate requests for the same image.
        assertEquals(loader.loadedUrls.size, loader.loadedUrls.distinct().size)
    }

    // R26 — with the reading image switch off, zero loads (Hidden), no whole-article preload.
    @Test
    fun imagesHiddenWhenSwitchOffRequestZeroLoads() = runBlocking<Unit> {
        val document = ReaderDataset.document()
        val loader = RecordingLoader()
        val repo: ImageRepository = CoilImageRepository(
            loader = loader,
            settingsRepository = FakeSettingsRepository(LocalSettings(reading = ReadingSettings(loadImages = false))),
        )
        val first = document.blocks.first { it is ArticleBlock.Image } as ArticleBlock.Image
        val state = repo.observeImage(
            ReaderImageRequest(first.image.imageId, first.image.url, BookmarkId(ReaderDataset.BOOKMARK_ID)),
        ).first()
        assertTrue("switch off must yield Hidden", state is ReaderImageState.Hidden)
        assertEquals("no loader call when images disabled", 0, loader.loadedUrls.size)
        Log.i(TAG_R26, "PERF_R26 imagesDisabled loaded=0 state=${state::class.simpleName}")
    }

    private suspend fun kotlinx.coroutines.flow.Flow<ReaderImageState>.awaitLoaded(): ReaderImageState =
        first { it is ReaderImageState.Cached || it is ReaderImageState.Unavailable }

    private suspend fun parseAndBuild(parser: FileSnapshotParser, handle: SnapshotHandle): ParseBuild {
        var start = System.nanoTime()
        val parsed = parser.parse(handle)
        val parseMs = (System.nanoTime() - start) / 1_000_000
        val document = (parsed as com.dunodoge.flowpage.core.contracts.AppResult.Success).value
        start = System.nanoTime()
        val body = ArticleText.bodyOf(document)
        val firstScreenBlocks = document.blocks.take(FIRST_SCREEN_BLOCKS)
        val bodyMs = (System.nanoTime() - start) / 1_000_000
        // Touch the first-screen slice so it is not optimized away.
        check(firstScreenBlocks.isNotEmpty() || body.isEmpty())
        return ParseBuild(parseMs, bodyMs, document.blocks.size)
    }

    private fun prepareParser(document: SnapshotDocument): Pair<FileSnapshotParser, SnapshotHandle> {        val bytes = toWire(document)
        rootDir.mkdirs()
        File(rootDir, WIRE_FILE).writeBytes(bytes)
        val handle = SnapshotHandle(
            bookmarkId = BookmarkId(ReaderDataset.BOOKMARK_ID),
            relativePath = WIRE_FILE,
            formatVersion = 1,
            contentHash = sha256Hex(bytes),
            byteCount = bytes.size.toLong(),
        )
        return FileSnapshotParser(rootDir) to handle
    }

    private data class ParseBuild(val parseMs: Long, val bodyMs: Long, val blocks: Int)

    private class RecordingLoader : ReaderImageLoader {
        val loadedUrls = ArrayList<String>()

        override suspend fun load(url: String): ImageLoadResult {
            loadedUrls += url
            return ImageLoadResult.Loaded("/perf-cache/${loadedUrls.size}.img")
        }
    }

    /** Serializes a [SnapshotDocument] to the authoritative `FLOWPAGE-SNAPSHOT` wire the parser reads. */
    private fun toWire(document: SnapshotDocument): ByteArray {
        val blocks = buildJsonArray { document.blocks.forEach { add(blockJson(it)) } }
        val root = buildJsonObject {
            put("format", "FLOWPAGE-SNAPSHOT")
            put("schemaVersion", document.schemaVersion)
            put("snapshotId", document.snapshotId.value)
            put("bookmarkId", document.bookmarkId.value)
            document.title?.let { put("title", it) }
            put("blocks", blocks)
        }
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    private fun blockJson(block: ArticleBlock): JsonObject = buildJsonObject {
        when (block) {
            is ArticleBlock.Heading -> {
                put("type", "heading")
                put("blockKey", block.blockKey)
                put("level", block.level)
                put("text", block.content.text)
                linksJson(block.content)?.let { put("links", it) }
            }
            is ArticleBlock.Paragraph -> {
                put("type", "paragraph")
                put("blockKey", block.blockKey)
                put("text", block.content.text)
                linksJson(block.content)?.let { put("links", it) }
            }
            is ArticleBlock.Quote -> {
                put("type", "quote")
                put("blockKey", block.blockKey)
                put("text", block.content.text)
            }
            is ArticleBlock.ListBlock -> {
                put("type", "list")
                put("blockKey", block.blockKey)
                put("ordered", block.ordered)
                put("items", JsonArray(block.items.map { kotlinx.serialization.json.JsonPrimitive(it.text) }))
            }
            is ArticleBlock.Image -> {
                put("type", "image")
                put("blockKey", block.blockKey)
                put("imageId", block.image.imageId.value)
                put("url", block.image.url)
                block.image.altText?.let { put("altText", it) }
                block.image.width?.let { put("width", it) }
                block.image.height?.let { put("height", it) }
            }
            is ArticleBlock.Video -> {
                put("type", "video")
                put("blockKey", block.blockKey)
                put("videoId", block.video.videoId.value)
                block.video.playPageUrl?.let { put("playPageUrl", it) }
                block.video.platform?.let { put("platform", it) }
                block.video.coverUrl?.let { put("coverUrl", it) }
                block.video.title?.let { put("title", it) }
                block.video.durationText?.let { put("durationText", it) }
                block.video.description?.let { put("description", it) }
            }
            is ArticleBlock.Unknown -> {
                put("type", "unknown")
                put("blockKey", block.blockKey)
                put("fallbackText", block.fallbackText)
            }
        }
    }

    private fun linksJson(content: TextContent): JsonArray? {
        if (content.links.isEmpty()) return null
        return buildJsonArray {
            content.links.forEach { link: TextLink ->
                add(
                    buildJsonObject {
                        put("start", link.start)
                        put("endExclusive", link.endExclusive)
                        put("target", link.target)
                    },
                )
            }
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val TAG_R06 = "PERF_R06"
        const val TAG_R26 = "PERF_R26"
        const val WIRE_FILE = "perf-reader-1000.txt"
        const val RUNS = 3
        const val BUDGET_MS = 1_000L
        const val FIRST_SCREEN_BLOCKS = 20
    }
}
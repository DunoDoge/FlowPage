package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.contracts.fake.FakeExternalContentNavigator
import com.dunodoge.flowpage.core.contracts.fake.FakeImageRepository
import com.dunodoge.flowpage.core.contracts.fake.FakeReaderRepository
import com.dunodoge.flowpage.core.contracts.fake.FakeSnapshotParser
import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.ArticleText
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ImageContent
import com.dunodoge.flowpage.core.model.ImageId
import com.dunodoge.flowpage.core.model.LocatorType
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.ReadingPosition
import com.dunodoge.flowpage.core.model.SnapshotDocument
import com.dunodoge.flowpage.core.model.SnapshotId
import com.dunodoge.flowpage.core.model.TextContent
import com.dunodoge.flowpage.core.model.TextLink
import com.dunodoge.flowpage.core.model.VideoContent
import com.dunodoge.flowpage.core.model.VideoId
import com.dunodoge.flowpage.core.testing.Fixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

/**
 * Contract tests for the reader / media / external-open contracts (task 3.5): mandatory snapshot
 * identity, media excluded from text semantics, unknown-block safe degrade, ReaderState carrying
 * existence+snapshot+generation, local position persistence, image states, and unverified targets
 * having no action.
 */
class ReaderContractsTest {

    @Test
    @Suppress("USELESS_IS_CHECK")
    fun everyReaderFakeIsSubstitutableForItsContract() {
        assertTrue(FakeReaderRepository() is ReaderRepository)
        assertTrue(FakeSnapshotParser() is SnapshotParser)
        assertTrue(FakeImageRepository() is ImageRepository)
        assertTrue(FakeExternalContentNavigator() is ExternalContentNavigator)
    }

    @Test
    fun snapshotIdentityAndIntegrityAreMandatory() {
        assertEquals(1, SnapshotDocument.CURRENT_SCHEMA_VERSION)
        val valid = SnapshotDocument(
            schemaVersion = 1,
            snapshotId = SnapshotId("s1"),
            bookmarkId = BookmarkId("b1"),
            contentHash = "sha256:abc",
            title = null,
            blocks = emptyList(),
        )
        assertEquals("sha256:abc", valid.contentHash)
        assertThrows { valid.copy(contentHash = "  ") }
        assertThrows { valid.copy(schemaVersion = 0) }
    }

    @Test
    fun snapshotFixtureExcludesMediaFromTextSemantics() {
        val json = Fixtures.parseJsonObject("json/snapshot_v1.json")
        val document = buildSnapshot(json)
        val expected = json.getValue("expected").jsonObject

        assertEquals(expected.getValue("blockOrder").jsonArray.map { it.jsonPrimitive.content }, document.blocks.map { it.blockKey })
        assertEquals(expected.getValue("textBlockCount").jsonPrimitive.int, document.textBlockCount)
        assertEquals(expected.getValue("mediaBlockCount").jsonPrimitive.int, document.mediaBlockCount)
        assertEquals(expected.getValue("textBody").jsonPrimitive.content, ArticleText.bodyOf(document))

        val validLinkCount = document.blocks.filterIsInstance<ArticleBlock.Paragraph>()
            .sumOf { it.content.validLinks().size }
        assertEquals(expected.getValue("validLinkCount").jsonPrimitive.int, validLinkCount)

        // Media fields never leak into the text body / index.
        val body = ArticleText.bodyOf(document)
        assertFalse(body.contains("https://example.com/i.png"))
        assertFalse(body.contains("Video title"))
        assertFalse(body.contains("desc"))
        assertNull(ArticleText.of(document.blocks.first { it.blockKey == "b5" }))
        assertNull(ArticleText.of(document.blocks.first { it.blockKey == "b6" }))
    }

    @Test
    fun readerStateCarriesExistenceSnapshotAndGeneration() = runTest {
        val repo = FakeReaderRepository()
        val id = BookmarkId("b1")
        val document = buildSnapshot(Fixtures.parseJsonObject("json/snapshot_v1.json"))
        val content = ReaderState.Content(id, generation = 7, document = document, position = null)
        repo.seed(content)

        assertEquals(content, repo.observeReader(id).first())

        val position = ReadingPosition(id, LocatorType.UNSPECIFIED, "0", 1_000L, snapshotHash = "sha256:abc")
        assertTrue(repo.savePosition(position) is AppResult.Success)
        assertEquals(position, repo.savedPosition(id))

        repo.seed(ReaderState.Unavailable(id, 7, SnapshotUnavailableReason.MISSING))
        repo.retryState = ReaderState.Content(id, 8, document, position)
        repo.retrySnapshot(id)
        assertEquals(ReaderState.Content(id, 8, document, position), repo.observeReader(id).first())
    }

    @Test
    fun imageStatesAndSingleRetry() = runTest {
        val repo = FakeImageRepository()
        val imageId = ImageId("img-1")
        repo.seed(ReaderImageState.Loading(imageId))
        val request = ReaderImageRequest(imageId, "https://example.com/i.png", BookmarkId("b1"))

        assertEquals(ReaderImageState.Loading(imageId), repo.observeImage(request).first())
        assertTrue(repo.retry(imageId) is AppResult.Success)
        assertTrue(repo.currentState(imageId) is ReaderImageState.Cached)

        repo.seed(ReaderImageState.Hidden(imageId))
        assertEquals(ReaderImageState.Hidden(imageId), repo.currentState(imageId))
    }

    @Test
    fun unverifiedExternalTargetHasNoAction() = runTest {
        val target = ExternalContentTarget.NoVerifiedAction(NormalizedUrl.requireValid("https://example.com/v"), "unknown-platform")
        assertFalse(ExternalTargetPolicy.isActionable(target))

        val navigator = FakeExternalContentNavigator()
        val outcome = navigator.open(target)
        assertTrue(outcome is AppResult.Success)
        assertEquals(ExternalOpenOutcome.Unsupported, (outcome as AppResult.Success).value)

        val http = ExternalContentTarget.HttpLink(NormalizedUrl.requireValid("https://example.com/a"))
        assertTrue(ExternalTargetPolicy.isActionable(http))
        assertEquals(ExternalOpenOutcome.Opened(ExternalOpenMode.SYSTEM_WEB), (navigator.open(http) as AppResult.Success).value)
        assertEquals(http, navigator.lastTarget)
    }

    private inline fun assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (expected: IllegalArgumentException) {
            return
        }
        throw AssertionError("Expected IllegalArgumentException")
    }

    private fun buildSnapshot(json: JsonObject): SnapshotDocument {
        val blocks = json.getValue("blocks").jsonArray.map { element ->
            val b = element.jsonObject
            val key = b.str("blockKey")!!
            when (b.str("type")) {
                "heading" -> ArticleBlock.Heading(key, b.getValue("level").jsonPrimitive.int, TextContent(b.str("text")!!))
                "paragraph" -> ArticleBlock.Paragraph(key, TextContent(b.str("text")!!, parseLinks(b)))
                "list" -> ArticleBlock.ListBlock(
                    key,
                    b.getValue("ordered").jsonPrimitive.boolean,
                    b.getValue("items").jsonArray.map { TextContent(it.jsonPrimitive.content) },
                )
                "quote" -> ArticleBlock.Quote(key, TextContent(b.str("text")!!))
                "image" -> ArticleBlock.Image(
                    key,
                    ImageContent(
                        imageId = ImageId(b.str("imageId")!!),
                        url = b.str("url")!!,
                        altText = b.str("altText"),
                        width = b["width"]?.jsonPrimitive?.int,
                        height = b["height"]?.jsonPrimitive?.int,
                    ),
                )
                "video" -> ArticleBlock.Video(
                    key,
                    VideoContent(
                        videoId = VideoId(b.str("videoId")!!),
                        playPageUrl = b.str("playPageUrl"),
                        platform = b.str("platform"),
                        coverUrl = b.str("coverUrl"),
                        title = b.str("title"),
                        durationText = b.str("durationText"),
                        description = b.str("description"),
                    ),
                )
                else -> ArticleBlock.Unknown(key, b.str("fallbackText"))
            }
        }
        return SnapshotDocument(
            schemaVersion = json.getValue("schemaVersion").jsonPrimitive.int,
            snapshotId = SnapshotId(json.str("snapshotId")!!),
            bookmarkId = BookmarkId(json.str("bookmarkId")!!),
            contentHash = json.str("contentHash")!!,
            title = json.str("title"),
            blocks = blocks,
        )
    }

    private fun parseLinks(b: JsonObject): List<TextLink> {
        val links = b["links"] ?: return emptyList()
        return links.jsonArray.map { element ->
            val l = element.jsonObject
            TextLink(
                start = l.getValue("start").jsonPrimitive.int,
                endExclusive = l.getValue("endExclusive").jsonPrimitive.int,
                target = l.str("target")!!,
            )
        }
    }
}
package com.dunodoge.flowpage.feature.reader

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.ImageRepository
import com.dunodoge.flowpage.core.contracts.MediaErrorKind
import com.dunodoge.flowpage.core.contracts.ReaderImageRequest
import com.dunodoge.flowpage.core.contracts.ReaderImageState
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.contracts.fake.FakeImageRepository
import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ImageContent
import com.dunodoge.flowpage.core.model.ImageId
import com.dunodoge.flowpage.core.model.SnapshotDocument
import com.dunodoge.flowpage.core.model.SnapshotId
import com.dunodoge.flowpage.core.model.TextContent
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Device tests for the reader image pipeline (task 8.1 / R12-R15).
 *
 * The repository is scripted here, so these verify the VIEW-side contract without real network: only
 * visible blocks subscribe (no off-screen prefetch), the switch-off state renders a hidden placeholder
 * with no retry/viewer affordance, a failure renders the closed kind plus a single-image retry that
 * reaches the repository, and a cached file renders an image node. The real Coil download/cache timeline
 * is exercised on-device by the verification run (member B, 8.1).
 */
@RunWith(AndroidJUnit4::class)
class ImageLoadingInstrumentedTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val bookmark = BookmarkId("b1")

    private fun image(key: String, alt: String? = "图 $key") = ArticleBlock.Image(
        key,
        ImageContent(ImageId("id-$key"), "https://example.com/$key.jpg", alt, 800, 400),
    )

    private fun document(vararg blocks: ArticleBlock) = SnapshotDocument(
        schemaVersion = SnapshotDocument.CURRENT_SCHEMA_VERSION,
        snapshotId = SnapshotId("snap-1"),
        bookmarkId = bookmark,
        contentHash = "hash",
        title = "文章标题",
        blocks = blocks.toList(),
    )

    private fun setScreen(repository: ImageRepository, vararg blocks: ArticleBlock) {
        composeTestRule.setContent {
            FlowPageTheme {
                ReaderScreen(
                    state = ReaderState.Content(bookmark, 1, document(*blocks), null),
                    bookmarkTitle = "收藏标题",
                    fetching = false,
                    message = null,
                    onBack = {},
                    onFetchArticle = {},
                    onRetrySnapshot = {},
                    onOpenOriginal = null,
                    onDismissMessage = {},
                    imageRepository = repository,
                )
            }
        }
    }

    @Test
    fun onlyVisibleImagesAreSubscribedAndScrollingRevealsMore() {
        val repository = FakeImageRepository()
        val farBlocks = (1..40).map { i -> ArticleBlock.Paragraph("p$i", TextContent("段落 $i")) as ArticleBlock }
        setScreen(
            repository,
            image("imgNear"),
            *farBlocks.toTypedArray(),
            image("imgFar"),
        )

        composeTestRule.waitForIdle()
        val nearOnly = repository.observed.map { it.imageId.value }
        assertTrue("near image must be requested", nearOnly.contains("id-imgNear"))
        assertTrue("off-screen image must not be requested (R12)", nearOnly.none { it == "id-imgFar" })

        composeTestRule.onNodeWithTag("reader.list").performScrollToNode(hasTestTag("reader.image.imgFar"))
        composeTestRule.waitForIdle()

        assertTrue(
            "scrolling the far image into view subscribes it",
            repository.observed.any { it.imageId.value == "id-imgFar" },
        )
    }

    @Test
    fun disabledSwitchRendersHiddenPlaceholderWithoutRetry() {
        val repository = FakeImageRepository { request ->
            listOf(ReaderImageState.Hidden(request.imageId))
        }
        setScreen(repository, image("imgA"), ArticleBlock.Paragraph("p1", TextContent("正文")))

        composeTestRule.onNodeWithText("图片已隐藏").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reader.image.retry.imgA").assertDoesNotExist()
        // Hidden still allows the placeholder to describe itself for screen readers.
        composeTestRule.onNodeWithTag("reader.image.imgA")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription))
    }

    @Test
    fun failureShowsKindAndSingleImageRetryReachesRepository() {
        val repository = FakeImageRepository { request ->
            listOf(
                ReaderImageState.Loading(request.imageId),
                ReaderImageState.Unavailable(request.imageId, MediaErrorKind.OFFLINE),
            )
        }
        setScreen(repository, image("imgB"), ArticleBlock.Paragraph("p1", TextContent("正文")))

        composeTestRule.onNodeWithText("离线，图片未加载").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reader.image.retry.imgB").performClick()
        composeTestRule.waitForIdle()

        assertEquals(listOf(ImageId("id-imgB")), repository.retried)
    }

    @Test
    fun cachedImageRendersAnImageNode() {
        val cached = File.createTempFile("reader-test", ".png").apply {
            writeBytes(TINY_PNG)
            deleteOnExit()
        }
        val repository = FakeImageRepository { request ->
            listOf(ReaderImageState.Cached(request.imageId, cached.absolutePath))
        }
        setScreen(repository, image("imgC", alt = "缓存图"), ArticleBlock.Paragraph("p1", TextContent("正文")))

        composeTestRule.onNodeWithTag("reader.image.imgC").assertIsDisplayed()
    }

    private companion object {
        /** 1x1 transparent PNG so the Coil pipeline can decode a real cached file. */
        val TINY_PNG: ByteArray = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
            0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15.toByte(), 0xC4.toByte(),
            0x89.toByte(), 0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41,
            0x54, 0x78, 0x9C.toByte(), 0x63, 0x00, 0x01, 0x00, 0x00,
            0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, 0xB4.toByte(), 0x00,
            0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44, 0xAE.toByte(),
            0x42, 0x60, 0x82.toByte(),
        )
    }
}
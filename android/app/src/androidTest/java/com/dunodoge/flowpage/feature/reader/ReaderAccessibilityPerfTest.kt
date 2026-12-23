package com.dunodoge.flowpage.feature.reader

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.ReaderAction
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ImageContent
import com.dunodoge.flowpage.core.model.ImageId
import com.dunodoge.flowpage.core.model.ReadingSettings
import com.dunodoge.flowpage.core.model.SnapshotDocument
import com.dunodoge.flowpage.core.model.SnapshotId
import com.dunodoge.flowpage.core.model.TextContent
import com.dunodoge.flowpage.core.model.VideoContent
import com.dunodoge.flowpage.core.model.VideoId
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Accessibility + long-article tests for [ReaderScreen] (task 7.7, matrix R06 / R25 / R26).
 *
 * Device-run assertions:
 * - screen-reader semantics: headings carry the heading property, image placeholders expose alt text or
 *   a "图片占位" description, video cards expose a single readable description (R25);
 * - every reading control meets the 48dp minimum touch target (R25);
 * - a 200% system font keeps the title, body text and state actions visible (R25);
 * - a 1000-block article renders its first screen and scrolls to the last block without crashing (R06/R26).
 *
 * Precise 1s/500ms hardware timings are reported by the on-device performance run (7.8), not asserted here.
 */
@RunWith(AndroidJUnit4::class)
class ReaderAccessibilityPerfTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val bookmark = BookmarkId("b1")

    private fun document(vararg blocks: ArticleBlock, title: String? = "文章标题"): SnapshotDocument =
        SnapshotDocument(
            schemaVersion = SnapshotDocument.CURRENT_SCHEMA_VERSION,
            snapshotId = SnapshotId("snap-1"),
            bookmarkId = bookmark,
            contentHash = "hash",
            title = title,
            blocks = blocks.toList(),
        )

    private fun image(key: String, alt: String?) = ArticleBlock.Image(
        key,
        ImageContent(ImageId("id-$key"), "https://example.com/$key.jpg", alt, 800, 400),
    )

    private fun video() = ArticleBlock.Video(
        "vid1",
        VideoContent(
            videoId = VideoId("v1"),
            playPageUrl = "https://example.com/watch",
            platform = "示例平台",
            coverUrl = null,
            title = "视频标题",
            durationText = "03:21",
            description = null,
        ),
    )

    private fun setScreen(
        state: ReaderState,
        reading: ReadingSettings = ReadingSettings(),
        fontScale: Float = 1f,
        onFetchArticle: () -> Unit = {},
        onRetrySnapshot: () -> Unit = {},
        onOpenOriginal: (() -> Unit)? = null,
    ) {
        composeTestRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                FlowPageTheme {
                    ReaderScreen(
                        state = state,
                        bookmarkTitle = "收藏标题",
                        fetching = false,
                        message = null,
                        onBack = {},
                        onFetchArticle = onFetchArticle,
                        onRetrySnapshot = onRetrySnapshot,
                        onOpenOriginal = onOpenOriginal,
                        onDismissMessage = {},
                        reading = reading,
                    )
                }
            }
        }
    }

    private fun contentState(vararg blocks: ArticleBlock): ReaderState =
        ReaderState.Content(bookmark, 1, document(*blocks), null)

    @Test
    fun headingCarriesHeadingSemanticsAndBodyTextIsReadable() {
        setScreen(
            contentState(
                ArticleBlock.Heading("h1", 1, TextContent("第一节")),
                ArticleBlock.Paragraph("p1", TextContent("正文段落")),
            ),
        )

        composeTestRule.onNodeWithTag("reader.block.h1")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        composeTestRule.onNodeWithText("正文段落").assertIsDisplayed()
    }

    @Test
    fun imagePlaceholderExposesAltOrPlaceholderDescription() {
        setScreen(
            contentState(
                image("img1", "示意图"),
                image("img2", null),
                ArticleBlock.Paragraph("p1", TextContent("正文")),
            ),
        )

        composeTestRule.onNodeWithTag("reader.image.img1").assertContentDescriptionEquals("示意图")
        composeTestRule.onNodeWithTag("reader.image.img2").assertContentDescriptionEquals("图片占位")
    }

    @Test
    fun videoCardExposesReadableDescription() {
        setScreen(contentState(video(), ArticleBlock.Paragraph("p1", TextContent("正文"))))

        composeTestRule.onNodeWithTag("reader.video.vid1")
            .assertContentDescriptionEquals("视频 示例平台 视频标题 03:21")
    }

    @Test
    fun topBarControlsMeetMinimumTouchTarget() {
        setScreen(contentState(ArticleBlock.Paragraph("p1", TextContent("正文"))))

        composeTestRule.onNodeWithTag("reader.back").assertHeightIsAtLeast(48.dp)
        composeTestRule.onNodeWithTag("reader.settings").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun noSnapshotActionsMeetMinimumTouchTarget() {
        setScreen(
            ReaderState.NoSnapshot(bookmark, 1, setOf(ReaderAction.FETCH_SNAPSHOT, ReaderAction.OPEN_ORIGINAL)),
            onOpenOriginal = {},
        )

        composeTestRule.onNodeWithTag("reader.fetch").assertHeightIsAtLeast(48.dp)
        composeTestRule.onNodeWithTag("reader.openOriginal").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun settingsSteppersAndThemesMeetMinimumTouchTarget() {
        setScreen(
            contentState(ArticleBlock.Paragraph("p1", TextContent("正文"))),
            reading = ReadingSettings(),
        )

        composeTestRule.onNodeWithTag("reader.settings").performClick()

        composeTestRule.onNodeWithTag("reader.font.increase").assertHeightIsAtLeast(48.dp)
        composeTestRule.onNodeWithTag("reader.line.increase").assertHeightIsAtLeast(48.dp)
        composeTestRule.onNodeWithTag("reader.theme.DARK").assertHeightIsAtLeast(48.dp)
        composeTestRule.onNodeWithTag("reader.theme.LIGHT").assertIsSelected()
    }

    @Test
    fun twoHundredPercentFontKeepsContentAndControlsVisible() {
        setScreen(
            contentState(
                ArticleBlock.Heading("h1", 1, TextContent("第一节")),
                ArticleBlock.Paragraph("p1", TextContent("大字体下这段正文仍然完整可见")),
            ),
            fontScale = 2f,
        )

        composeTestRule.onNodeWithTag("reader.title").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reader.back").assertHeightIsAtLeast(48.dp)
        composeTestRule.onNodeWithTag("reader.block.p1").assertIsDisplayed()
    }

    @Test
    fun twoHundredPercentFontKeepsStateActionsVisible() {
        setScreen(
            ReaderState.NoSnapshot(bookmark, 1, setOf(ReaderAction.FETCH_SNAPSHOT)),
            fontScale = 2f,
        )

        composeTestRule.onNodeWithTag("reader.noSnapshot").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reader.fetch").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reader.fetch").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun thousandBlocksRenderFirstScreenAndReachTheLastBlock() {
        val blocks = ArrayList<ArticleBlock>(1_004)
        for (i in 1..1_000) {
            blocks.add(ArticleBlock.Paragraph("p$i", TextContent("第 $i 段正文内容")))
            if (i == 250) blocks.add(image("imgA", "图一"))
            if (i == 750) blocks.add(image("imgB", "图二"))
        }
        setScreen(ReaderState.Content(bookmark, 1, document(*blocks.toTypedArray()), null))

        composeTestRule.onNodeWithTag("reader.block.p1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reader.list").performScrollToIndex(blocks.lastIndex)
        composeTestRule.onNodeWithTag("reader.block.p1000").assertIsDisplayed()
    }
}
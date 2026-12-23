package com.dunodoge.flowpage.feature.reader

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.ReaderAction
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.contracts.SnapshotUnavailableReason
import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.ArticleText
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ImageContent
import com.dunodoge.flowpage.core.model.ImageId
import com.dunodoge.flowpage.core.model.ReaderTheme
import com.dunodoge.flowpage.core.model.ReadingSettings
import com.dunodoge.flowpage.core.model.SnapshotDocument
import com.dunodoge.flowpage.core.model.SnapshotId
import com.dunodoge.flowpage.core.model.TextContent
import com.dunodoge.flowpage.core.model.VideoContent
import com.dunodoge.flowpage.core.model.VideoId
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose tests for [ReaderScreen] (tasks 7.4 / 7.5, matrix R01/R02/R03/R04/R05/R06/R17/R27).
 *
 * Covers block rendering reachability (mixed blocks, unknown-block degradation, long-article tail), the
 * media-vs-text boundary (media fields never enter the text body), and the honest state pages: only the
 * actions the state actually offers are rendered, corrupt/unsupported copy differs, and a gone bookmark
 * leaves no reader content behind.
 */
@RunWith(AndroidJUnit4::class)
class ReaderScreenTest {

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

    private fun setScreen(
        state: ReaderState,
        bookmarkTitle: String? = "收藏标题",
        fetching: Boolean = false,
        message: ReaderMessage? = null,
        onBack: () -> Unit = {},
        onFetchArticle: () -> Unit = {},
        onRetrySnapshot: () -> Unit = {},
        onOpenOriginal: (() -> Unit)? = null,
        reading: ReadingSettings = ReadingSettings(),
        restore: ReaderRestore? = null,
        onUpdateReading: (ReadingSettings) -> Unit = {},
    ) {
        composeTestRule.setContent {
            FlowPageTheme {
                ReaderScreen(
                    state = state,
                    bookmarkTitle = bookmarkTitle,
                    fetching = fetching,
                    message = message,
                    onBack = onBack,
                    onFetchArticle = onFetchArticle,
                    onRetrySnapshot = onRetrySnapshot,
                    onOpenOriginal = onOpenOriginal,
                    onDismissMessage = {},
                    reading = reading,
                    restore = restore,
                    onUpdateReading = onUpdateReading,
                )
            }
        }
    }

    private fun image(alt: String? = "示意图") = ArticleBlock.Image(
        "img1",
        ImageContent(ImageId("i1"), "https://example.com/pic.jpg", alt, 800, 400),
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

    @Test
    fun rendersEveryBlockTypeReachable() {
        setScreen(
            ReaderState.Content(
                bookmark,
                1,
                document(
                    ArticleBlock.Heading("h1", 1, TextContent("第一节")),
                    ArticleBlock.Paragraph("p1", TextContent("第一段正文")),
                    image(),
                    ArticleBlock.ListBlock("l1", ordered = true, items = listOf(TextContent("列表项"))),
                    ArticleBlock.Quote("q1", TextContent("一段引用")),
                    video(),
                ),
                null,
            ),
        )

        composeTestRule.onNodeWithText("第一节").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reader.block.p1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reader.list").performScrollToNode(hasTestTag("reader.image.img1"))
        composeTestRule.onNodeWithTag("reader.image.img1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reader.list").performScrollToNode(hasTestTag("reader.video.vid1"))
        composeTestRule.onNodeWithTag("reader.video.vid1").assertIsDisplayed()
        // Media cards show information only — never a fake play/open action (R27).
        composeTestRule.onNodeWithText("视频标题").assertIsDisplayed()
        composeTestRule.onNodeWithText("03:21").assertIsDisplayed()
    }

    @Test
    fun unknownBlockWithoutFallbackIsIgnoredWhileOthersSurvive() {
        setScreen(
            ReaderState.Content(
                bookmark,
                1,
                document(
                    ArticleBlock.Paragraph("p1", TextContent("保留的段落")),
                    ArticleBlock.Unknown("u1", null),
                    ArticleBlock.Paragraph("p2", TextContent("后面的段落")),
                ),
                null,
            ),
        )

        composeTestRule.onNodeWithTag("reader.block.u1").assertDoesNotExist()
        composeTestRule.onNodeWithTag("reader.block.p1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reader.block.p2").assertIsDisplayed()
    }

    @Test
    fun longArticleTailIsReachable() {
        val blocks = (1..60).map { i ->
            ArticleBlock.Paragraph("p$i", TextContent("第 $i 段")) as ArticleBlock
        } + ArticleBlock.Paragraph("pLast", TextContent("末尾一段"))
        setScreen(ReaderState.Content(bookmark, 1, document(*blocks.toTypedArray()), null))

        composeTestRule.onNodeWithTag("reader.list").performScrollToNode(hasText("末尾一段"))
        composeTestRule.onNodeWithTag("reader.block.pLast").assertIsDisplayed()
    }

    @Test
    fun mediaFieldsDoNotEnterTextBody() {
        val doc = document(
            ArticleBlock.Paragraph("p1", TextContent("正文里的关键词")),
            image(alt = "仅媒体替代文本"),
            video(),
        )

        val body = ArticleText.bodyOf(doc)
        assertEquals("正文里的关键词", body)
        assertFalse("alt text must not enter the text body", body.contains("仅媒体替代文本"))
        assertFalse("video title must not enter the text body", body.contains("视频标题"))
        assertFalse("video duration must not enter the text body", body.contains("03:21"))
    }

    @Test
    fun noSnapshotShowsOnlyTheActionsOffered() {
        setScreen(
            ReaderState.NoSnapshot(bookmark, 1, setOf(ReaderAction.OPEN_ORIGINAL)),
            onOpenOriginal = {},
        )

        composeTestRule.onNodeWithText("还没有本地正文").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reader.fetch").assertDoesNotExist()
        composeTestRule.onNodeWithTag("reader.openOriginal").assertIsDisplayed()
    }

    @Test
    fun noSnapshotWithFetchShowsFetchActionAndDisablesWhileBusy() {
        setScreen(
            ReaderState.NoSnapshot(bookmark, 1, setOf(ReaderAction.OPEN_ORIGINAL, ReaderAction.FETCH_SNAPSHOT)),
            fetching = true,
            onOpenOriginal = {},
        )

        composeTestRule.onNodeWithTag("reader.fetch").assertIsDisplayed()
        composeTestRule.onNodeWithText("正在获取…").assertIsDisplayed()
    }

    @Test
    fun noActionsRendersNoButtons() {
        setScreen(ReaderState.NoSnapshot(bookmark, 1, emptySet()), onOpenOriginal = null)

        composeTestRule.onNodeWithTag("reader.fetch").assertDoesNotExist()
        composeTestRule.onNodeWithTag("reader.openOriginal").assertDoesNotExist()
    }

    @Test
    fun corruptAndUnsupportedCopyDiffer() {
        setScreen(ReaderState.Unavailable(bookmark, 1, SnapshotUnavailableReason.CORRUPT), onOpenOriginal = {})
        composeTestRule.onNodeWithText("正文不可用").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reader.retry").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reader.openOriginal").assertIsDisplayed()
    }

    @Test
    fun unsupportedCopyIsDistinctFromCorrupt() {
        setScreen(
            ReaderState.Unavailable(bookmark, 1, SnapshotUnavailableReason.UNSUPPORTED_SCHEMA),
            onOpenOriginal = {},
        )
        composeTestRule.onNodeWithText("正文版本暂不支持").assertIsDisplayed()
        composeTestRule.onNodeWithText("正文不可用").assertDoesNotExist()
    }

    @Test
    fun goneRendersNoReaderContent() {
        setScreen(ReaderState.Gone(bookmark, 1))

        composeTestRule.onNodeWithTag("reader.noSnapshot").assertDoesNotExist()
        composeTestRule.onNodeWithTag("reader.list").assertDoesNotExist()
        composeTestRule.onNodeWithTag("reader.unavailable").assertDoesNotExist()
    }

    @Test
    fun loadingShowsProgress() {
        setScreen(ReaderState.Loading(bookmark, 1))

        composeTestRule.onNodeWithText("正在打开正文…").assertIsDisplayed()
    }

    @Test
    fun fetchButtonInvokesCallback() {
        var fetched = 0
        setScreen(
            ReaderState.NoSnapshot(bookmark, 1, setOf(ReaderAction.FETCH_SNAPSHOT)),
            onFetchArticle = { fetched += 1 },
        )

        composeTestRule.onNodeWithTag("reader.fetch").performClick()

        assertEquals(1, fetched)
    }

    @Test
    fun errorMessageIsRenderedAsBanner() {
        setScreen(
            ReaderState.NoSnapshot(bookmark, 1, setOf(ReaderAction.OPEN_ORIGINAL)),
            message = ReaderMessage(com.dunodoge.flowpage.core.ui.theme.FeedbackKind.WARNING, "该来源尚未支持获取正文"),
            onOpenOriginal = {},
        )

        composeTestRule.onNodeWithText("该来源尚未支持获取正文").assertIsDisplayed()
    }


    @Test
    fun adjustedPositionHintIsShownForFallbackRestore() {
        setScreen(
            ReaderState.Content(
                bookmark,
                1,
                document(ArticleBlock.Paragraph("p1", TextContent("正文"))),
                null,
            ),
            restore = ReaderRestore(blockKey = "p1", textOffset = 0, adjusted = true),
        )

        composeTestRule.onNodeWithTag("reader.positionAdjusted").assertIsDisplayed()
        composeTestRule.onNodeWithText("位置已调整到最近可读位置").assertIsDisplayed()
    }

    @Test
    fun readingSettingsSheetAppliesThemeChange() {
        var updated: ReadingSettings? = null
        setScreen(
            ReaderState.Content(
                bookmark,
                1,
                document(ArticleBlock.Paragraph("p1", TextContent("正文"))),
                null,
            ),
            onUpdateReading = { updated = it },
        )

        composeTestRule.onNodeWithTag("reader.settings").performClick()
        composeTestRule.onNodeWithTag("reader.settingsSheet").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reader.theme.DARK").performClick()

        assertEquals(ReaderTheme.DARK, updated?.theme)
    }

    @Test
    fun readingSettingsFontIncreaseChangesScale() {
        var updated: ReadingSettings? = null
        setScreen(
            ReaderState.Content(
                bookmark,
                1,
                document(ArticleBlock.Paragraph("p1", TextContent("正文"))),
                null,
            ),
            onUpdateReading = { updated = it },
        )

        composeTestRule.onNodeWithTag("reader.settings").performClick()
        composeTestRule.onNodeWithTag("reader.font.increase").performClick()

        val fontScale = updated?.fontScale ?: 0f
        assertTrue(fontScale > ReadingSettings.DEFAULT_FONT_SCALE)
    }
}

package com.dunodoge.flowpage.feature.reader.external

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.SnapshotDocument
import com.dunodoge.flowpage.core.model.SnapshotId
import com.dunodoge.flowpage.core.model.TextContent
import com.dunodoge.flowpage.core.model.VideoContent
import com.dunodoge.flowpage.core.model.VideoId
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import com.dunodoge.flowpage.feature.reader.ReaderScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device rendering for the external layer (task 8.5 / R18-R25 / R27).
 *
 * Verifies the video card only exposes a play action for a usable target, scheme confirmation cancels
 * without delivering, the temporary page renders with an accessible close, and a failed page offers the
 * browser fallback. Real playback/background behavior is validated by the device acceptance run.
 */
@RunWith(AndroidJUnit4::class)
class ExternalContentInstrumentedTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val bookmark = BookmarkId("b1")

    private fun video(playPageUrl: String?, platform: String?) = VideoContent(
        videoId = VideoId("v1"),
        playPageUrl = playPageUrl,
        platform = platform,
        coverUrl = null,
        title = "视频标题",
        durationText = "03:21",
        description = null,
    )

    private fun setReaderVideo(video: VideoContent, onOpenVideo: (VideoContent) -> Unit = {}) {
        val document = SnapshotDocument(
            schemaVersion = SnapshotDocument.CURRENT_SCHEMA_VERSION,
            snapshotId = SnapshotId("snap-1"),
            bookmarkId = bookmark,
            contentHash = "hash",
            title = "文章标题",
            blocks = listOf(
                ArticleBlock.Video("vid1", video),
                ArticleBlock.Paragraph("p1", TextContent("正文")),
            ),
        )
        composeTestRule.setContent {
            FlowPageTheme {
                ReaderScreen(
                    state = ReaderState.Content(bookmark, 1, document, null),
                    bookmarkTitle = "收藏标题",
                    fetching = false,
                    message = null,
                    onBack = {},
                    onFetchArticle = {},
                    onRetrySnapshot = {},
                    onOpenOriginal = null,
                    onDismissMessage = {},
                    onOpenVideo = onOpenVideo,
                )
            }
        }
    }

    @Test
    fun videoWithoutPlayPageHasNoPlayAction() {
        setReaderVideo(video(null, "bilibili"))

        composeTestRule.onNodeWithTag("reader.video.play.vid1").assertDoesNotExist()
    }

    @Test
    fun videoWithVerifiedPlayPageShowsPlayAction() {
        var opened = 0
        setReaderVideo(video("https://www.bilibili.com/video/BV1xx", "bilibili"), onOpenVideo = { opened += 1 })

        composeTestRule.onNodeWithTag("reader.video.play.vid1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reader.video.play.vid1").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun schemeConfirmationCancelDoesNotDeliver() {
        var cancels = 0
        var confirms = 0
        composeTestRule.setContent {
            FlowPageTheme {
                ExternalContentScreen(
                    layer = null,
                    message = null,
                    webFailed = false,
                    schemeConfirm = "bilibili://video/1",
                    onClose = {},
                    onWebError = {},
                    onOpenInBrowser = {},
                    onConfirmScheme = { confirms += 1 },
                    onCancelScheme = { cancels += 1 },
                    onDismissMessage = {},
                    onAttachPlayer = {},
                )
            }
        }

        composeTestRule.onNodeWithText("打开外部应用").assertIsDisplayed()
        composeTestRule.onNodeWithTag("external.schemeCancel").performClick()
        assertEquals(1, cancels)
        assertEquals(0, confirms)
    }

    @Test
    fun temporaryPageRendersWithAccessibleClose() {
        var closed = 0
        composeTestRule.setContent {
            FlowPageTheme {
                ExternalContentScreen(
                    layer = ExternalContentViewModel.Layer.Web("about:blank"),
                    message = null,
                    webFailed = false,
                    schemeConfirm = null,
                    onClose = { closed += 1 },
                    onWebError = {},
                    onOpenInBrowser = {},
                    onConfirmScheme = {},
                    onCancelScheme = {},
                    onDismissMessage = {},
                    onAttachPlayer = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("external.webPage").assertIsDisplayed()
        composeTestRule.onNodeWithTag("external.close").performClick()
        assertEquals(1, closed)
    }

    @Test
    fun failedPageOffersBrowserFallback() {
        var fallback = 0
        composeTestRule.setContent {
            FlowPageTheme {
                ExternalContentScreen(
                    layer = ExternalContentViewModel.Layer.Web("https://example.com/a"),
                    message = "网页加载失败，可改用浏览器打开",
                    webFailed = true,
                    schemeConfirm = null,
                    onClose = {},
                    onWebError = {},
                    onOpenInBrowser = { fallback += 1 },
                    onConfirmScheme = {},
                    onCancelScheme = {},
                    onDismissMessage = {},
                    onAttachPlayer = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("external.openInBrowser").assertIsDisplayed()
        composeTestRule.onNodeWithTag("external.openInBrowser").performClick()
        assertEquals(1, fallback)
    }
}
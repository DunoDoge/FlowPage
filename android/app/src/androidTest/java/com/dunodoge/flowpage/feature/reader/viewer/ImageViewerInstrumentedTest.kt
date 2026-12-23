package com.dunodoge.flowpage.feature.reader.viewer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.MediaErrorKind
import com.dunodoge.flowpage.core.contracts.ReaderImageState
import com.dunodoge.flowpage.core.model.ImageId
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Device rendering for the image viewer (task 8.4 / R12-R16 / R25).
 *
 * Covers multi-image switch affordances + counter, single-image having NO fake switch controls, a cached
 * image rendering, an unavailable image offering a single retry, and the accessible close control. Real
 * gesture (pinch/long-scroll) and deletion-exit behavior are verified by the device acceptance run.
 */
@RunWith(AndroidJUnit4::class)
class ImageViewerInstrumentedTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun images(count: Int) = (1..count).map { i ->
        ImageViewerViewModel.ViewerImage(ImageId("i$i"), "https://example.com/$i.jpg", "图$i")
    }

    private fun setViewer(
        images: List<ImageViewerViewModel.ViewerImage>,
        index: Int,
        state: ReaderImageState?,
        onClose: () -> Unit = {},
        onPrevious: () -> Unit = {},
        onNext: () -> Unit = {},
        onRetry: () -> Unit = {},
    ) {
        composeTestRule.setContent {
            FlowPageTheme {
                ImageViewerScreen(
                    images = images,
                    currentIndex = index,
                    imageState = state,
                    onClose = onClose,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onRetry = onRetry,
                )
            }
        }
    }

    private fun cachedFile(): File = File.createTempFile("viewer-test", ".png").apply {
        writeBytes(TINY_PNG)
        deleteOnExit()
    }

    @Test
    fun multiImageShowsCounterAndSwitches() {
        var nextCalls = 0
        var previousCalls = 0
        setViewer(images(3), index = 1, state = ReaderImageState.Cached(ImageId("i2"), cachedFile().absolutePath),
            onNext = { nextCalls += 1 }, onPrevious = { previousCalls += 1 })

        composeTestRule.onNodeWithTag("viewer.counter").assertIsDisplayed()
        composeTestRule.onNodeWithText("2 / 3").assertIsDisplayed()
        composeTestRule.onNodeWithTag("viewer.next").performClick()
        composeTestRule.onNodeWithTag("viewer.previous").performClick()

        assertEquals(1, nextCalls)
        assertEquals(1, previousCalls)
    }

    @Test
    fun singleImageHasNoSwitchControls() {
        setViewer(images(1), index = 0, state = ReaderImageState.Cached(ImageId("i1"), cachedFile().absolutePath))

        composeTestRule.onNodeWithTag("viewer.counter").assertDoesNotExist()
        composeTestRule.onNodeWithTag("viewer.next").assertDoesNotExist()
        composeTestRule.onNodeWithTag("viewer.previous").assertDoesNotExist()
        composeTestRule.onNodeWithTag("viewer.image").assertIsDisplayed()
    }

    @Test
    fun unavailableImageOffersSingleRetry() {
        var retries = 0
        setViewer(
            images(1),
            index = 0,
            state = ReaderImageState.Unavailable(ImageId("i1"), MediaErrorKind.OFFLINE),
            onRetry = { retries += 1 },
        )

        composeTestRule.onNodeWithText("离线，图片未加载").assertIsDisplayed()
        composeTestRule.onNodeWithTag("viewer.retry").performClick()
        assertEquals(1, retries)
    }

    @Test
    fun closeControlIsAccessibleAndInvokesCallback() {
        var closed = 0
        setViewer(images(1), index = 0, state = ReaderImageState.Loading(ImageId("i1")), onClose = { closed += 1 })

        composeTestRule.onNodeWithContentDescription("关闭图片查看器").assertIsDisplayed()
        composeTestRule.onNodeWithTag("viewer.close").performClick()
        assertEquals(1, closed)
    }

    private companion object {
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
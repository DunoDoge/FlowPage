package com.dunodoge.flowpage.feature.reader.viewer

import com.dunodoge.flowpage.core.contracts.ReaderImageState
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.contracts.fake.FakeImageRepository
import com.dunodoge.flowpage.core.contracts.fake.FakeReaderRepository
import com.dunodoge.flowpage.core.contracts.fake.FakeSettingsRepository
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ImageId
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.model.ReadingSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [ImageViewerViewModel] behavior (task 8.4 / R12-R16): stable document-order list, multi-image wrap,
 * single-image has no switching, per-switch generation, immediate exit on Gone or images-off, and a real
 * single-image retry delegation.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ImageViewerViewModelTest {

    private val bookmark = BookmarkId("b1")
    private val image1 = ImageViewerViewModel.ViewerImage(ImageId("i1"), "https://example.com/1.jpg", "图1")
    private val image2 = ImageViewerViewModel.ViewerImage(ImageId("i2"), "https://example.com/2.jpg", "图2")
    private val image3 = ImageViewerViewModel.ViewerImage(ImageId("i3"), "https://example.com/3.jpg", "图3")

    private lateinit var imageRepository: FakeImageRepository
    private lateinit var reader: FakeReaderRepository
    private lateinit var settings: FakeSettingsRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        imageRepository = FakeImageRepository()
        reader = FakeReaderRepository()
        settings = FakeSettingsRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(images: List<ImageViewerViewModel.ViewerImage>, initial: ImageId) =
        ImageViewerViewModel(bookmark, images, initial, imageRepository, reader, settings)

    @Test
    fun multiImageSwitchingWrapsInStableOrder() = runTest {
        val vm = viewModel(listOf(image1, image2, image3), initial = ImageId("i2"))

        assertTrue(vm.hasMultiple)
        assertEquals(ImageId("i2"), vm.current.value?.imageId)

        vm.next()
        assertEquals(ImageId("i3"), vm.current.value?.imageId)
        vm.next()
        assertEquals("wraps to the first image", ImageId("i1"), vm.current.value?.imageId)
        vm.previous()
        assertEquals("wraps back to the last image", ImageId("i3"), vm.current.value?.imageId)
    }

    @Test
    fun singleImageHasNoFakeSwitching() = runTest {
        val vm = viewModel(listOf(image1), initial = ImageId("i1"))

        assertFalse(vm.hasMultiple)
        vm.next()
        vm.previous()

        assertEquals(ImageId("i1"), vm.current.value?.imageId)
        assertEquals(0, vm.currentIndex.value)
    }

    @Test
    fun switchingImageObservesTheNewImageUnderANewGeneration() = runTest {
        val vm = viewModel(listOf(image1, image2), initial = ImageId("i1"))
        assertEquals(ImageId("i1"), vm.imageState.value?.imageId)

        vm.next()

        val state = vm.imageState.value
        assertEquals("state follows the newly-selected image", ImageId("i2"), state?.imageId)
        assertTrue("expected a cached state for the new image, was $state", state is ReaderImageState.Cached)
    }

    @Test
    fun bookmarkGoneExitsImmediately() = runTest {
        reader.seed(ReaderState.Gone(bookmark, 1))
        val vm = viewModel(listOf(image1), initial = ImageId("i1"))

        assertTrue("a deleted bookmark must close the viewer", vm.exit.value)
    }

    @Test
    fun disablingImagesExitsImmediately() = runTest {
        val vm = viewModel(listOf(image1), initial = ImageId("i1"))
        assertFalse(vm.exit.value)

        settings.updateReading(ReadingSettings(loadImages = false))

        assertTrue("turning images off must close the viewer (R15)", vm.exit.value)
    }

    @Test
    fun retryDelegatesToTheImageRepository() = runTest {
        val vm = viewModel(listOf(image2), initial = ImageId("i2"))

        vm.retry()

        assertEquals(listOf(ImageId("i2")), imageRepository.retried)
    }

    @Test
    fun unknownInitialImageStartsAtTheFirstImage() = runTest {
        val vm = viewModel(listOf(image1, image2), initial = ImageId("missing"))

        assertEquals(ImageId("i1"), vm.current.value?.imageId)
    }
}
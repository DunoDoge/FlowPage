package com.dunodoge.flowpage.core.media

import app.cash.turbine.test
import com.dunodoge.flowpage.core.contracts.MediaErrorKind
import com.dunodoge.flowpage.core.contracts.ReaderImageRequest
import com.dunodoge.flowpage.core.contracts.ReaderImageState
import com.dunodoge.flowpage.core.contracts.fake.FakeSettingsRepository
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ImageId
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.model.ReadingSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [CoilImageRepository] state machine (task 8.1 / R12-R15): switch-off is Hidden with zero loads, switch-on
 * emits Loading then the real outcome, failures carry a closed kind, retry re-runs only that image, and
 * turning the switch off while observing stops at Hidden.
 */
class CoilImageRepositoryTest {

    private val imageId = ImageId("i1")
    private val request = ReaderImageRequest(imageId, "https://example.com/a.jpg", BookmarkId("b1"))

    private class ScriptedLoader(
        private val script: MutableList<ImageLoadResult> = mutableListOf(),
    ) : ReaderImageLoader {
        val urls = ArrayList<String>()

        override suspend fun load(url: String): ImageLoadResult {
            urls.add(url)
            return if (script.isEmpty()) ImageLoadResult.Loaded("/cache/a.jpg") else script.removeAt(0)
        }
    }

    private fun settings(loadImages: Boolean) = FakeSettingsRepository(
        initial = LocalSettings(reading = ReadingSettings(loadImages = loadImages)),
    )

    @Test
    fun disabledSwitchEmitsHiddenWithZeroLoads() = runTest {
        val loader = ScriptedLoader()

        CoilImageRepository(loader, settings(loadImages = false)).observeImage(request).test {
            assertEquals(ReaderImageState.Hidden(imageId), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }

        assertTrue("switch off must not load anything", loader.urls.isEmpty())
    }

    @Test
    fun enabledSwitchEmitsLoadingThenCached() = runTest {
        val loader = ScriptedLoader(mutableListOf(ImageLoadResult.Loaded("/cache/a.jpg")))

        CoilImageRepository(loader, settings(loadImages = true)).observeImage(request).test {
            assertEquals(ReaderImageState.Loading(imageId), awaitItem())
            assertEquals(ReaderImageState.Cached(imageId, "/cache/a.jpg"), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }

        assertEquals(listOf(request.url), loader.urls)
    }

    @Test
    fun failureMapsToUnavailableKind() = runTest {
        val loader = ScriptedLoader(mutableListOf(ImageLoadResult.Failed(MediaErrorKind.OFFLINE)))

        CoilImageRepository(loader, settings(loadImages = true)).observeImage(request).test {
            assertEquals(ReaderImageState.Loading(imageId), awaitItem())
            assertEquals(ReaderImageState.Unavailable(imageId, MediaErrorKind.OFFLINE), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun retryReRunsTheLoadForThatImage() = runTest {
        val loader = ScriptedLoader(
            mutableListOf(
                ImageLoadResult.Failed(MediaErrorKind.NOT_FOUND),
                ImageLoadResult.Loaded("/cache/a.jpg"),
            ),
        )
        val repository = CoilImageRepository(loader, settings(loadImages = true))

        repository.observeImage(request).test {
            assertEquals(ReaderImageState.Loading(imageId), awaitItem())
            assertEquals(ReaderImageState.Unavailable(imageId, MediaErrorKind.NOT_FOUND), awaitItem())

            repository.retry(imageId)

            assertEquals(ReaderImageState.Loading(imageId), awaitItem())
            assertEquals(ReaderImageState.Cached(imageId, "/cache/a.jpg"), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }

        assertEquals("one initial attempt + one retry", 2, loader.urls.size)
    }

    @Test
    fun turningTheSwitchOffWhileObservingEmitsHidden() = runTest {
        val loader = ScriptedLoader(mutableListOf(ImageLoadResult.Loaded("/cache/a.jpg")))
        val settings = settings(loadImages = true)

        CoilImageRepository(loader, settings).observeImage(request).test {
            assertEquals(ReaderImageState.Loading(imageId), awaitItem())
            assertEquals(ReaderImageState.Cached(imageId, "/cache/a.jpg"), awaitItem())

            settings.updateReading(ReadingSettings(loadImages = false))

            assertEquals(ReaderImageState.Hidden(imageId), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }

        assertEquals(1, loader.urls.size)
    }
}
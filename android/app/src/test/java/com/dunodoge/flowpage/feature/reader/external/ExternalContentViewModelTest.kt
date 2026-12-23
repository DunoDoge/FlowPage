package com.dunodoge.flowpage.feature.reader.external

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ExternalContentTarget
import com.dunodoge.flowpage.core.contracts.ExternalOpenMode
import com.dunodoge.flowpage.core.contracts.ExternalOpenOutcome
import com.dunodoge.flowpage.core.contracts.fake.FakeExternalContentNavigator
import com.dunodoge.flowpage.core.media.MediaPlaybackHandle
import com.dunodoge.flowpage.core.media.MediaSessionController
import com.dunodoge.flowpage.core.media.SchemeLauncher
import com.dunodoge.flowpage.core.model.VideoContent
import com.dunodoge.flowpage.core.model.VideoId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [ExternalContentViewModel] behavior (task 8.5 / R18-R24): embedded video layer only for a verified
 * target, honest message for an unusable video, in-app link layer that never touches the library, explicit
 * scheme confirmation, and onStop closing the layer + releasing the single media session.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ExternalContentViewModelTest {

    private class FakeSchemeLauncher(var success: Boolean = true) : SchemeLauncher {
        val launched = ArrayList<String>()

        override fun launch(schemeUri: String): Boolean {
            launched.add(schemeUri)
            return success
        }
    }

    private class FakeHandle : MediaPlaybackHandle {
        var stops = 0
        var releases = 0

        override fun stopPlayback() {
            stops += 1
        }

        override fun release() {
            releases += 1
        }
    }

    private lateinit var navigator: FakeExternalContentNavigator
    private lateinit var schemeLauncher: FakeSchemeLauncher
    private lateinit var media: MediaSessionController

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        navigator = FakeExternalContentNavigator()
        schemeLauncher = FakeSchemeLauncher()
        media = MediaSessionController()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = ExternalContentViewModel(navigator, schemeLauncher, media)

    private fun video(playPageUrl: String?, platform: String?) = VideoContent(
        videoId = VideoId("v1"),
        playPageUrl = playPageUrl,
        platform = platform,
        coverUrl = null,
        title = "视频标题",
        durationText = "03:21",
        description = null,
    )

    @Test
    fun verifiedVideoOpensEmbeddedLayer() = runTest {
        val vm = viewModel()

        vm.openVideo(video("https://www.bilibili.com/video/BV1xx", "bilibili"))

        val layer = vm.layer.value
        assertTrue("expected embedded video layer, was $layer", layer is ExternalContentViewModel.Layer.Video)
    }

    @Test
    fun videoWithoutUsablePlayPageShowsMessageAndNoLayer() = runTest {
        val vm = viewModel()

        vm.openVideo(video(null, "bilibili"))

        assertNull(vm.layer.value)
        assertNotNull(vm.message.value)
        assertEquals(0, navigator.calls)
    }

    @Test
    fun playPageVideoIsOpenedThroughTheNavigator() = runTest {
        navigator.outcome = AppResult.Success(ExternalOpenOutcome.Opened(ExternalOpenMode.SYSTEM_WEB))
        val vm = viewModel()

        vm.openVideo(video("https://example.com/watch", "example"))

        assertEquals(1, navigator.calls)
        assertTrue(navigator.lastTarget is ExternalContentTarget.PlayPage)
        assertNull("an external open leaves no in-app layer", vm.layer.value)
    }

    @Test
    fun bodyLinkOpensInAppLayerWithoutTouchingTheNavigator() = runTest {
        val vm = viewModel()

        vm.openLink("https://example.com/article")

        assertTrue(vm.layer.value is ExternalContentViewModel.Layer.Web)
        assertEquals("a body link stays in the in-app temporary layer", 0, navigator.calls)
    }

    @Test
    fun nonHttpLinkRequiresConfirmationAndCancelDoesNotLaunch() = runTest {
        val vm = viewModel()

        vm.openLink("bilibili://video/1")
        assertEquals("bilibili://video/1", vm.schemeConfirm.value)

        vm.cancelScheme()

        assertNull(vm.schemeConfirm.value)
        assertTrue("cancel must not deliver anything", schemeLauncher.launched.isEmpty())
    }

    @Test
    fun confirmedSchemeLaunchesExactlyOnce() = runTest {
        val vm = viewModel()

        vm.requestScheme("bilibili://video/1")
        vm.confirmScheme()

        assertEquals(listOf("bilibili://video/1"), schemeLauncher.launched)
        assertNull(vm.schemeConfirm.value)
    }

    @Test
    fun confirmedSchemeWithoutHandlerShowsMessage() = runTest {
        schemeLauncher.success = false
        val vm = viewModel()

        vm.requestScheme("unknown://x")
        vm.confirmScheme()

        assertNotNull(vm.message.value)
        assertTrue(vm.message.value!!.contains("未找到"))
    }

    @Test
    fun navigatorFailureBecomesVisibleMessage() = runTest {
        navigator.outcome = AppResult.Success(
            ExternalOpenOutcome.Failed(
                com.dunodoge.flowpage.core.contracts.AppError(
                    com.dunodoge.flowpage.core.model.AppErrorCode.EXTERNAL_APP_MISSING,
                ),
            ),
        )
        val vm = viewModel()

        vm.openVideo(video("https://example.com/watch", "example"))

        assertNotNull(vm.message.value)
        assertNull(vm.layer.value)
    }

    @Test
    fun onStopClosesLayerAndReleasesTheSingleSession() = runTest {
        val vm = viewModel()
        val handle = FakeHandle()
        vm.openVideo(video("https://www.bilibili.com/video/BV1xx", "bilibili"))
        vm.attachPlayer(handle)

        vm.onStop()

        assertNull("backgrounding must close the playback layer", vm.layer.value)
        assertFalse(media.isActive)
        assertEquals(1, handle.releases)
        assertTrue(handle.stops <= 1)
    }
}
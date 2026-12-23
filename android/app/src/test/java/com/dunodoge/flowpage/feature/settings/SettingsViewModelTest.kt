package com.dunodoge.flowpage.feature.settings

import androidx.lifecycle.SavedStateHandle
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.fake.FakeSettingsRepository
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.model.ReaderTheme
import com.dunodoge.flowpage.core.model.ReadingSettings
import com.dunodoge.flowpage.core.model.SortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [SettingsViewModel] settings use cases (task 11.1 / T20): every change routes through the single
 * [com.dunodoge.flowpage.core.contracts.SettingsRepository], reading fields are preserved across a
 * single-field edit, the load-images switch and the per-connection snapshot switch are independent,
 * defaults stay local-only, and a failed write keeps the previous value with a stable message.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private lateinit var repository: FakeSettingsRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(initial: LocalSettings = LocalSettings()): SettingsViewModel {
        repository = FakeSettingsRepository(initial)
        return SettingsViewModel(SavedStateHandle(), repository, localData = null)
    }

    @Test
    fun darkThemeAndSortRouteThroughRepository() = runTest {
        val vm = viewModel()

        vm.setDarkTheme(true)
        assertEquals(true, repository.current().display.darkTheme)

        vm.setSort(SortOrder.TITLE)
        assertEquals(SortOrder.TITLE, repository.current().sort.order)
    }

    @Test
    fun fontScaleChangePreservesOtherReadingFields() = runTest {
        val vm = viewModel(
            LocalSettings(
                reading = ReadingSettings(
                    fontScale = 1.0f,
                    lineSpacing = 1.4f,
                    theme = ReaderTheme.SEPIA,
                    loadImages = false,
                ),
            ),
        )

        vm.setFontScale(1.5f)

        val reading = repository.current().reading
        assertEquals(1.5f, reading.fontScale, 0.001f)
        assertEquals(1.4f, reading.lineSpacing, 0.001f)
        assertEquals(ReaderTheme.SEPIA, reading.theme)
        assertFalse(reading.loadImages)
    }

    @Test
    fun lineSpacingClampsToSupportedRange() = runTest {
        val vm = viewModel()

        vm.setLineSpacing(9f)
        assertEquals(ReadingSettings.MAX_LINE_SPACING, repository.current().reading.lineSpacing, 0.001f)

        vm.setLineSpacing(0f)
        assertEquals(ReadingSettings.MIN_LINE_SPACING, repository.current().reading.lineSpacing, 0.001f)
    }

    @Test
    fun readerThemePersistsIndependentlyOfDisplayTheme() = runTest {
        val vm = viewModel()

        vm.setReaderTheme(ReaderTheme.DARK)

        assertEquals(ReaderTheme.DARK, repository.current().reading.theme)
        assertNull("display theme must stay untouched", repository.current().display.darkTheme)
    }

    @Test
    fun metadataAndSnapshotSwitchesAreIndependent() = runTest {
        val vm = viewModel()
        val connection = ConnectionId("c1")

        vm.setMetadataSyncAuthorized(connection, true)
        assertTrue(repository.current().connections[connection]!!.metadataSyncAuthorized)
        assertFalse(repository.current().connections[connection]!!.snapshotSyncEnabled)

        vm.setSnapshotSyncEnabled(connection, true)
        assertTrue(repository.current().connections[connection]!!.metadataSyncAuthorized)
        assertTrue(repository.current().connections[connection]!!.snapshotSyncEnabled)
    }

    @Test
    fun loadImagesAndSnapshotSwitchDoNotAffectEachOther() = runTest {
        val vm = viewModel()
        val connection = ConnectionId("c1")

        vm.setLoadImages(false)
        assertFalse(repository.current().reading.loadImages)
        assertNull(
            "toggling load images must not create a connection entry",
            repository.current().connections[connection],
        )

        vm.setSnapshotSyncEnabled(connection, true)
        assertFalse("snapshot switch is independent of load images", repository.current().reading.loadImages)
        assertTrue(repository.current().connections[connection]!!.snapshotSyncEnabled)
    }

    @Test
    fun defaultsAreLocalOnlyAndNotSynced() = runTest {
        val vm = viewModel()
        val connection = ConnectionId("c1")

        assertTrue("load images defaults to on", repository.current().reading.loadImages)
        assertEquals(ReaderTheme.LIGHT, repository.current().reading.theme)
        assertNull("no connection is authorized or opted-in by default", repository.current().connections[connection])
        assertTrue(vm.connectionConfigs.value.isEmpty())
    }

    @Test
    fun failedUpdateRetainsPreviousValueAndSurfacesStableMessage() = runTest {
        val vm = viewModel()
        repository.failNext = AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SETTINGS)

        vm.setFontScale(1.5f)

        assertEquals(ReadingSettings.DEFAULT_FONT_SCALE, repository.current().reading.fontScale, 0.001f)
        assertEquals("本地保存失败，请重试。", vm.message.value)
    }
}
package com.dunodoge.flowpage.core.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.DisplaySettings
import com.dunodoge.flowpage.core.model.ReaderTheme
import com.dunodoge.flowpage.core.model.ReadingSettings
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.SortSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** End-to-end persistence semantics of [PreferencesSettingsRepository] over a real DataStore file. */
class PreferencesSettingsRepositoryTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun TestScope.newRepository(): PreferencesSettingsRepository {
        val file = File(temporaryFolder.newFolder(), "settings.preferences_pb")
        val store = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { file },
        )
        return PreferencesSettingsRepository(store)
    }

    @Test
    fun defaultsThenUpdatesArePersistedAndReemitted() = runTest {
        val repository = newRepository()

        val initial = repository.settings.first()
        assertNull(initial.display.darkTheme)
        assertEquals(SortOrder.LATEST, initial.sort.order)
        assertTrue(initial.reading.loadImages)
        assertTrue(initial.connections.isEmpty())

        assertTrue(repository.updateDisplay(DisplaySettings(darkTheme = true)) is AppResult.Success)
        assertTrue(repository.updateSorting(SortSettings(order = SortOrder.DOMAIN)) is AppResult.Success)
        assertTrue(repository.updateReading(ReadingSettings(loadImages = false)) is AppResult.Success)
        assertTrue(repository.setMetadataSyncAuthorized(ConnectionId("c1"), true) is AppResult.Success)
        assertTrue(repository.setSnapshotSyncEnabled(ConnectionId("c1"), true) is AppResult.Success)

        val updated = repository.settings.first()
        assertEquals(true, updated.display.darkTheme)
        assertEquals(SortOrder.DOMAIN, updated.sort.order)
        assertFalse(updated.reading.loadImages)
        val connection = updated.connections.getValue(ConnectionId("c1"))
        assertTrue(connection.metadataSyncAuthorized)
        assertTrue(connection.snapshotSyncEnabled)
    }

    @Test
    fun readerAppearanceIsPersistedAndReemitted() = runTest {
        val repository = newRepository()
        val reading = ReadingSettings(
            fontScale = 1.4f,
            lineSpacing = 1.5f,
            theme = ReaderTheme.SEPIA,
            loadImages = false,
        )

        assertTrue(repository.updateReading(reading) is AppResult.Success)

        val persisted = repository.settings.first().reading
        assertEquals(1.4f, persisted.fontScale, 0.0001f)
        assertEquals(1.5f, persisted.lineSpacing, 0.0001f)
        assertEquals(ReaderTheme.SEPIA, persisted.theme)
        assertFalse(persisted.loadImages)
    }

    @Test
    fun updatingReadingNeverChangesSnapshotSyncAuthorization() = runTest {
        val repository = newRepository()
        assertTrue(repository.setSnapshotSyncEnabled(ConnectionId("c1"), true) is AppResult.Success)

        assertTrue(
            repository.updateReading(ReadingSettings(theme = ReaderTheme.DARK, loadImages = false)) is AppResult.Success,
        )

        val connection = repository.settings.first().connections.getValue(ConnectionId("c1"))
        assertTrue("reading preferences must not enable/disable snapshot sync (R11)", connection.snapshotSyncEnabled)
    }

    @Test
    fun outOfRangeReaderValuesAreClampedBeforePersisting() = runTest {
        val repository = newRepository()
        assertTrue(repository.updateReading(ReadingSettings(fontScale = 99f, lineSpacing = 0.1f)) is AppResult.Success)

        val persisted = repository.settings.first().reading
        assertEquals(ReadingSettings.MAX_FONT_SCALE, persisted.fontScale, 0.0001f)
        assertEquals(ReadingSettings.MIN_LINE_SPACING, persisted.lineSpacing, 0.0001f)
    }
}
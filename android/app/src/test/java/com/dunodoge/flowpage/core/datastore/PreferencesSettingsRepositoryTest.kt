package com.dunodoge.flowpage.core.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.DisplaySettings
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
}
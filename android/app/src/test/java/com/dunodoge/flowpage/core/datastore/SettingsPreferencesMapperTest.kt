package com.dunodoge.flowpage.core.datastore

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.preferencesOf
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.SortOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure decode mapping for the typed preference keys (B-02): defaults + per-connection switches. */
class SettingsPreferencesMapperTest {

    @Test
    fun emptyPreferencesYieldDocumentedDefaults() {
        val settings = SettingsPreferencesMapper.decode(preferencesOf())
        assertNull(settings.display.darkTheme)
        assertEquals(SortOrder.LATEST, settings.sort.order)
        assertTrue(settings.reading.loadImages)
        assertTrue(settings.connections.isEmpty())
    }

    @Test
    fun decodeReadsPersistedValues() {
        val preferences = mutablePreferencesOf().apply {
            this[SettingsPreferencesMapper.DARK_THEME] = true
            this[SettingsPreferencesMapper.SORT_ORDER] = SortOrder.TITLE.name
            this[SettingsPreferencesMapper.LOAD_IMAGES] = false
            this[SettingsPreferencesMapper.metadataKey("conn-1")] = true
            this[SettingsPreferencesMapper.snapshotKey("conn-1")] = false
        }
        val settings = SettingsPreferencesMapper.decode(preferences)
        assertEquals(true, settings.display.darkTheme)
        assertEquals(SortOrder.TITLE, settings.sort.order)
        assertFalse(settings.reading.loadImages)

        val connection = settings.connections.getValue(ConnectionId("conn-1"))
        assertTrue(connection.metadataSyncAuthorized)
        assertFalse(connection.snapshotSyncEnabled)
    }

    @Test
    fun snapshotSyncDefaultsFalseWhenOnlyMetadataIsSet() {
        val preferences = mutablePreferencesOf().apply {
            this[SettingsPreferencesMapper.metadataKey("c")] = true
        }
        val connection = SettingsPreferencesMapper.decode(preferences).connections.getValue(ConnectionId("c"))
        assertTrue(connection.metadataSyncAuthorized)
        assertFalse(connection.snapshotSyncEnabled)
    }

    @Test
    fun unknownSortOrderFallsBackToLatest() {
        val preferences = mutablePreferencesOf().apply {
            this[SettingsPreferencesMapper.SORT_ORDER] = "NOT_A_REAL_ORDER"
        }
        assertEquals(SortOrder.LATEST, SettingsPreferencesMapper.decode(preferences).sort.order)
    }
}
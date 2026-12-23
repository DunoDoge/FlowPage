package com.dunodoge.flowpage.core.datastore

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.preferencesOf
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.ReaderTheme
import com.dunodoge.flowpage.core.model.ReadingSettings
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
    fun emptyPreferencesYieldReaderDefaults() {
        val reading = SettingsPreferencesMapper.decode(preferencesOf()).reading
        assertEquals(ReadingSettings.DEFAULT_FONT_SCALE, reading.fontScale, 0.0001f)
        assertEquals(ReadingSettings.DEFAULT_LINE_SPACING, reading.lineSpacing, 0.0001f)
        assertEquals(ReaderTheme.LIGHT, reading.theme)
        assertTrue(reading.loadImages)
    }

    @Test
    fun decodeReadsReaderAppearance() {
        val preferences = mutablePreferencesOf().apply {
            this[SettingsPreferencesMapper.FONT_SCALE] = 1.4f
            this[SettingsPreferencesMapper.LINE_SPACING] = 1.6f
            this[SettingsPreferencesMapper.READER_THEME] = ReaderTheme.SEPIA.name
            this[SettingsPreferencesMapper.LOAD_IMAGES] = false
        }
        val reading = SettingsPreferencesMapper.decode(preferences).reading
        assertEquals(1.4f, reading.fontScale, 0.0001f)
        assertEquals(1.6f, reading.lineSpacing, 0.0001f)
        assertEquals(ReaderTheme.SEPIA, reading.theme)
        assertFalse(reading.loadImages)
    }

    @Test
    fun unknownThemeAndOutOfRangeValuesAreClampedOnDecode() {
        val preferences = mutablePreferencesOf().apply {
            this[SettingsPreferencesMapper.READER_THEME] = "NOT_A_REAL_THEME"
            this[SettingsPreferencesMapper.FONT_SCALE] = 9f
            this[SettingsPreferencesMapper.LINE_SPACING] = 0.2f
        }
        val reading = SettingsPreferencesMapper.decode(preferences).reading
        assertEquals(ReaderTheme.LIGHT, reading.theme)
        assertEquals(ReadingSettings.MAX_FONT_SCALE, reading.fontScale, 0.0001f)
        assertEquals(ReadingSettings.MIN_LINE_SPACING, reading.lineSpacing, 0.0001f)
    }

    @Test
    fun unknownSortOrderFallsBackToLatest() {
        val preferences = mutablePreferencesOf().apply {
            this[SettingsPreferencesMapper.SORT_ORDER] = "NOT_A_REAL_ORDER"
        }
        assertEquals(SortOrder.LATEST, SettingsPreferencesMapper.decode(preferences).sort.order)
    }
}
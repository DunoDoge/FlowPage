package com.dunodoge.flowpage.core.datastore

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.ConnectionSyncSettings
import com.dunodoge.flowpage.core.model.DisplaySettings
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.model.ReaderTheme
import com.dunodoge.flowpage.core.model.ReadingSettings
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.SortSettings
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Maps the typed [Preferences] keys to/from [LocalSettings] (B-02 / design 3.2). This is the single
 * place that knows the on-disk key layout; [PreferencesSettingsRepository] only orchestrates reads
 * and transactional writes. Defaults are fixed here (darkTheme=null follows system, sort=LATEST,
 * loadImages=true, per-connection snapshotSyncEnabled=false) so they are stable across reads.
 */
internal object SettingsPreferencesMapper {

    val DARK_THEME: Preferences.Key<Boolean> = booleanPreferencesKey("display.dark_theme")
    val SORT_ORDER: Preferences.Key<String> = stringPreferencesKey("sort.order")
    val LOAD_IMAGES: Preferences.Key<Boolean> = booleanPreferencesKey("reading.load_images")
    val FONT_SCALE: Preferences.Key<Float> = floatPreferencesKey("reading.font_scale")
    val LINE_SPACING: Preferences.Key<Float> = floatPreferencesKey("reading.line_spacing")
    val READER_THEME: Preferences.Key<String> = stringPreferencesKey("reading.theme")

    private const val CONN_METADATA_PREFIX = "connection.metadata_authorized."
    private const val CONN_SNAPSHOT_PREFIX = "connection.snapshot_sync_enabled."

    fun metadataKey(connectionId: String): Preferences.Key<Boolean> =
        booleanPreferencesKey(CONN_METADATA_PREFIX + encode(connectionId))

    fun snapshotKey(connectionId: String): Preferences.Key<Boolean> =
        booleanPreferencesKey(CONN_SNAPSHOT_PREFIX + encode(connectionId))

    fun decode(preferences: Preferences): LocalSettings {
        val darkTheme = if (preferences.contains(DARK_THEME)) preferences[DARK_THEME] else null
        val order = preferences[SORT_ORDER]
            ?.let { stored -> SortOrder.entries.firstOrNull { it.name == stored } }
            ?: SortOrder.LATEST
        val reading = ReadingSettings(
            fontScale = preferences[FONT_SCALE] ?: ReadingSettings.DEFAULT_FONT_SCALE,
            lineSpacing = preferences[LINE_SPACING] ?: ReadingSettings.DEFAULT_LINE_SPACING,
            theme = preferences[READER_THEME]
                ?.let { stored -> ReaderTheme.entries.firstOrNull { it.name == stored } }
                ?: ReaderTheme.LIGHT,
            loadImages = preferences[LOAD_IMAGES] ?: true,
        ).clamped()
        return LocalSettings(
            display = DisplaySettings(darkTheme = darkTheme),
            sort = SortSettings(order = order),
            reading = reading,
            connections = decodeConnections(preferences),
        )
    }

    private fun decodeConnections(preferences: Preferences): Map<ConnectionId, ConnectionSyncSettings> {
        val ids = LinkedHashSet<String>()
        for (key in preferences.asMap().keys) {
            val name = key.name
            when {
                name.startsWith(CONN_METADATA_PREFIX) -> ids.add(decodeId(name.removePrefix(CONN_METADATA_PREFIX)))
                name.startsWith(CONN_SNAPSHOT_PREFIX) -> ids.add(decodeId(name.removePrefix(CONN_SNAPSHOT_PREFIX)))
            }
        }
        if (ids.isEmpty()) return emptyMap()

        val result = LinkedHashMap<ConnectionId, ConnectionSyncSettings>(ids.size)
        for (id in ids) {
            val metadataAuthorized = preferences[metadataKey(id)] ?: false
            val snapshotEnabled = preferences[snapshotKey(id)] ?: false
            result[ConnectionId(id)] = ConnectionSyncSettings(
                metadataSyncAuthorized = metadataAuthorized,
                snapshotSyncEnabled = snapshotEnabled,
            )
        }
        return result
    }

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun decodeId(value: String): String = URLDecoder.decode(value, Charsets.UTF_8.name())
}
package com.dunodoge.flowpage.feature.shell

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository
import com.dunodoge.flowpage.core.contracts.fake.FakeReaderRepository
import com.dunodoge.flowpage.core.contracts.fake.FakeSettingsRepository
import com.dunodoge.flowpage.core.contracts.fake.FakeSyncEngine
import com.dunodoge.flowpage.core.contracts.fake.FakeTransferUseCases
import com.dunodoge.flowpage.core.media.MediaSessionController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure unit tests for the four-group release gate (§12.6, matrix I18/L31/R27/T30): token parsing,
 * unknown-token dropping, and the visible-set filter used to hide un-released groups' entries.
 */
class ReleaseFeatureGatingTest {

    @Test
    fun allGroupsAreFour() {
        assertEquals(4, FeatureGroup.ALL.size)
        assertEquals(
            setOf(FeatureGroup.INTAKE, FeatureGroup.LIBRARY, FeatureGroup.READER, FeatureGroup.TRANSFER),
            FeatureGroup.ALL,
        )
    }

    @Test
    fun parseKnownTokensTrimmedAndCaseInsensitive() {
        assertEquals(setOf(FeatureGroup.INTAKE, FeatureGroup.READER), FeatureGroup.parse("INTAKE, READER"))
        assertEquals(setOf(FeatureGroup.TRANSFER), FeatureGroup.parse("transfer"))
    }

    @Test
    fun parseBlankOrDefaultsToAll() {
        assertEquals(FeatureGroup.ALL, FeatureGroup.parse(""))
        assertEquals(FeatureGroup.ALL, FeatureGroup.parse(null))
    }

    @Test
    fun parseDropsUnknownTokens() {
        assertEquals(setOf(FeatureGroup.LIBRARY), FeatureGroup.parse("LIBRARY,UNKNOWN,BOGUS"))
    }

    @Test
    fun visibleSetFiltersUnreleasedGroups() {
        val all = FeatureGroup.ALL
        val released = setOf(FeatureGroup.INTAKE, FeatureGroup.READER)
        val visible = ReleaseFeatureGates.visible(all, released)
        assertEquals(released, visible)
        assertFalse(FeatureGroup.TRANSFER in visible)
        assertFalse(FeatureGroup.LIBRARY in visible)
        assertEquals(all, ReleaseFeatureGates.visible(all, FeatureGroup.ALL))
        assertTrue(ReleaseFeatureGates.visible(all, emptySet()).isEmpty())
    }

    /** Directly asserts the null-branch: an un-released group's deps are nulled in production(). */
    @Test
    fun productionGatesUnreleasedGroupDepsToNull() {
        val reader = FakeReaderRepository()
        val transfer = FakeTransferUseCases()
        val media = MediaSessionController()
        val exportTarget: (String) -> SafTarget = {
            object : SafTarget {
                override val displayName: String? = "perf-target"
                override suspend fun write(content: ByteArray): AppResult<Unit> = AppResult.Success(Unit)
            }
        }

        val all = FeatureDependencies.production(
            libraryRepository = FakeLibraryRepository(),
            settingsRepository = FakeSettingsRepository(),
            syncEngine = FakeSyncEngine(),
            readerRepository = reader,
            mediaSessionController = media,
            transferUseCases = transfer,
            createExportTarget = exportTarget,
            releasedGroups = FeatureGroup.ALL,
        )
        assertSame(reader, all.readerRepository)
        assertSame(media, all.mediaSessionController)
        assertSame(transfer, all.transferUseCases)
        assertNotNull(all.createExportTarget)

        val libraryOnly = FeatureDependencies.production(
            libraryRepository = FakeLibraryRepository(),
            settingsRepository = FakeSettingsRepository(),
            syncEngine = FakeSyncEngine(),
            readerRepository = reader,
            mediaSessionController = media,
            transferUseCases = transfer,
            createExportTarget = exportTarget,
            releasedGroups = setOf(FeatureGroup.LIBRARY),
        )
        assertNull("READER not released -> readerRepository nulled", libraryOnly.readerRepository)
        assertNull("READER not released -> mediaSessionController nulled", libraryOnly.mediaSessionController)
        assertNull("TRANSFER not released -> transferUseCases nulled", libraryOnly.transferUseCases)
        assertNull("TRANSFER not released -> createExportTarget nulled", libraryOnly.createExportTarget)
    }
}
package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.contracts.fake.FakeSettingsRepository
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.DisplaySettings
import com.dunodoge.flowpage.core.model.LocalSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [SettingsRepository] contract: single-source persisted updates that re-emit; snapshot sync defaults off. */
class SettingsRepositoryContractTest {

    @Test
    fun displayUpdatePersistsAndReemits() = runTest {
        val repo = FakeSettingsRepository()
        assertNull(repo.current().display.darkTheme)

        repo.updateDisplay(DisplaySettings(darkTheme = true)).let { assertTrue(it is AppResult.Success) }

        assertEquals(true, repo.settings.first().display.darkTheme)
    }

    @Test
    fun snapshotSyncDefaultsToDisabledUntilEnabled() = runTest {
        val repo = FakeSettingsRepository()
        val connectionId = ConnectionId("c1")

        // No entry yet -> snapshot sync is effectively off.
        assertNull(repo.settings.first().connections[connectionId])

        repo.setSnapshotSyncEnabled(connectionId, false)
        assertEquals(false, repo.current().connections[connectionId]?.snapshotSyncEnabled)

        repo.setSnapshotSyncEnabled(connectionId, true)
        assertEquals(true, repo.settings.first().connections[connectionId]?.snapshotSyncEnabled)
    }

    @Test
    fun metadataAuthorizationIsPerConnection() = runTest {
        val repo = FakeSettingsRepository()
        val connectionId = ConnectionId("c1")

        repo.setMetadataSyncAuthorized(connectionId, true)

        assertEquals(true, repo.current().connections[connectionId]?.metadataSyncAuthorized)
    }

    @Test
    fun failedUpdateRetainsPreviousValue() = runTest {
        val repo = FakeSettingsRepository()
        repo.updateDisplay(DisplaySettings(darkTheme = false))
        repo.failNext = AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SETTINGS)

        val result = repo.updateDisplay(DisplaySettings(darkTheme = true))

        assertTrue(result is AppResult.Failure)
        assertEquals(false, repo.current().display.darkTheme)
    }

    @Test
    fun clearAllResetsEveryPreferenceToDefaults() = runTest {
        val repo = FakeSettingsRepository()
        repo.updateDisplay(DisplaySettings(darkTheme = true))
        repo.setSnapshotSyncEnabled(ConnectionId("c1"), true)

        assertTrue(repo.clearAll() is AppResult.Success)

        assertEquals(LocalSettings(), repo.current())
        assertEquals(LocalSettings(), repo.settings.first())
    }
}
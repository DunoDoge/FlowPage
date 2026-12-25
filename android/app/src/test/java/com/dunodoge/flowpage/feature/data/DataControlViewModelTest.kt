package com.dunodoge.flowpage.feature.data

import androidx.lifecycle.SavedStateHandle
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.WipeScope
import com.dunodoge.flowpage.core.contracts.fake.FakeLocalDataWiper
import com.dunodoge.flowpage.core.library.ClearCacheResult
import com.dunodoge.flowpage.core.model.AppErrorCode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [DataControlViewModel] behavior (T25/T26/T27/T30): the cache clean and the full wipe are two
 * independent, non-confusable flows; the cache clean runs the allow-listed cleaner and shows real counts;
 * the wipe previews 9 scopes then runs on an explicit token; residue is reported as [WipeUiState.Incomplete]
 * (never Done); retry resumes; a null wiper hides the whole wipe branch.
 */
class DataControlViewModelTest {

    @Test
    fun cacheConfirmRunsCleanerAndShowsRealCounts() = runTest {
        var invoked = 0
        val viewModel = DataControlViewModel(
            SavedStateHandle(),
            clearCacheOperation = { invoked++; AppResult.Success(ClearCacheResult(removedImages = 3, removedTempFiles = 2)) },
        )

        viewModel.requestClearCache()
        assertEquals(CacheUiState.Confirming, viewModel.cache.value)

        viewModel.confirmClearCache()

        assertEquals(1, invoked)
        val done = viewModel.cache.value as CacheUiState.Done
        assertEquals(3, done.removedImages)
        assertEquals(2, done.removedTempFiles)
    }

    @Test
    fun cacheCancelDoesNotClean() = runTest {
        var invoked = false
        val viewModel = DataControlViewModel(
            SavedStateHandle(),
            clearCacheOperation = { invoked = true; AppResult.Success(ClearCacheResult(0, 0)) },
        )

        viewModel.requestClearCache()
        viewModel.cancelClearCache()

        assertEquals(CacheUiState.Idle, viewModel.cache.value)
        assertFalse(invoked)
    }

    @Test
    fun wipePreviewExposesAllNineScopeCounts() = runTest {
        val wiper = FakeLocalDataWiper().apply {
            scopeCounts = WipeScope.values().associateWith { it.ordinal + 1 }
        }
        val viewModel = DataControlViewModel(SavedStateHandle(), wiper = wiper)

        viewModel.startWipePreview()

        val confirming = viewModel.wipe.value as WipeUiState.Confirming
        assertEquals(WipeScope.values().size, confirming.preview.scopeCounts.size)
        assertEquals(1, confirming.preview.scopeCounts[WipeScope.SYNC_CONNECTIONS])
        assertTrue(confirming.preview.irrecoverable)
        assertFalse(confirming.preview.remoteDeleted)
    }

    @Test
    fun wipeConfirmTokenRunsExecuteAndCompletesWhenClean() = runTest {
        val wiper = FakeLocalDataWiper()
        val viewModel = DataControlViewModel(SavedStateHandle(), wiper = wiper)

        viewModel.startWipePreview()
        viewModel.confirmWipe("清空")

        assertTrue(viewModel.wipe.value is WipeUiState.Done)
        assertEquals(1, wiper.executeCalls)
    }

    @Test
    fun residualScopesReportIncompleteNeverDone() = runTest {
        val wiper = FakeLocalDataWiper().apply {
            failScopes = setOf(WipeScope.SNAPSHOTS, WipeScope.MEDIA)
        }
        val viewModel = DataControlViewModel(SavedStateHandle(), wiper = wiper)

        viewModel.startWipePreview()
        viewModel.confirmWipe("清空")

        val incomplete = viewModel.wipe.value as WipeUiState.Incomplete
        assertEquals(setOf(WipeScope.SNAPSHOTS, WipeScope.MEDIA), incomplete.remainingScopes)
        assertEquals(AppErrorCode.LOCAL_WRITE_FAILED, incomplete.errorCode)
        assertTrue("residue must not be reported as done", viewModel.wipe.value !is WipeUiState.Done)
    }

    @Test
    fun retryResumesTheJournalToCompletion() = runTest {
        val wiper = FakeLocalDataWiper().apply { failScopes = setOf(WipeScope.SNAPSHOTS) }
        val viewModel = DataControlViewModel(SavedStateHandle(), wiper = wiper)

        viewModel.startWipePreview()
        viewModel.confirmWipe("清空")
        assertTrue(viewModel.wipe.value is WipeUiState.Incomplete)

        wiper.failScopes = emptySet()
        viewModel.retryWipe()

        assertTrue(viewModel.wipe.value is WipeUiState.Done)
        assertEquals(1, wiper.resumeCalls)
    }

    @Test
    fun cacheAndWipeAreNotConfused() = runTest {
        var cacheInvoked = 0
        val wiper = FakeLocalDataWiper()
        val viewModel = DataControlViewModel(
            SavedStateHandle(),
            clearCacheOperation = { cacheInvoked++; AppResult.Success(ClearCacheResult(1, 0)) },
            wiper = wiper,
        )

        viewModel.requestClearCache()
        viewModel.confirmClearCache()
        assertEquals("cache clean must not run the wipe", 0, wiper.executeCalls)

        viewModel.startWipePreview()
        viewModel.confirmWipe("清空")
        assertEquals("wipe must not re-run the cache clean", 1, cacheInvoked)
        assertEquals(1, wiper.executeCalls)
    }

    @Test
    fun nullWiperHidesTheWipeBranchAndNoOps() = runTest {
        val viewModel = DataControlViewModel(
            SavedStateHandle(),
            clearCacheOperation = { AppResult.Success(ClearCacheResult(0, 0)) },
            wiper = null,
        )

        assertTrue(viewModel.cacheAvailable)
        assertFalse(viewModel.wipeAvailable)

        viewModel.startWipePreview()
        assertEquals(WipeUiState.Idle, viewModel.wipe.value)
    }

    @Test
    fun blankConfirmTokenIsRejectedWithoutExecuting() = runTest {
        val wiper = FakeLocalDataWiper()
        val viewModel = DataControlViewModel(SavedStateHandle(), wiper = wiper)

        viewModel.startWipePreview()
        viewModel.confirmWipe("   ")

        assertTrue(viewModel.wipe.value is WipeUiState.Error)
        assertEquals(0, wiper.executeCalls)
    }

    @Test
    fun wrongNonBlankConfirmTokenIsRejectedWithoutExecuting() = runTest {
        val wiper = FakeLocalDataWiper()
        val viewModel = DataControlViewModel(SavedStateHandle(), wiper = wiper)

        viewModel.startWipePreview()
        viewModel.confirmWipe("确认")

        assertTrue(viewModel.wipe.value is WipeUiState.Error)
        assertEquals(0, wiper.executeCalls)
    }
}
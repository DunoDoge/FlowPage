package com.dunodoge.flowpage.feature.sync

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncUiState
import com.dunodoge.flowpage.core.contracts.fake.FakeSyncEngine
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.SyncResultKind
import com.dunodoge.flowpage.core.sync.SyncStatus
import com.dunodoge.flowpage.core.sync.SyncStatusFactory
import com.dunodoge.flowpage.core.sync.SyncStatusStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Sync page + persisted-status semantics (T21/T22 / M1/M2). The last-sync summary is now written by the
 * composition-root round wrapper (single writer); the ViewModel only READS it, so a restart shows the
 * stored attempt instead of a contradictory "尚未同步". Covers the pure [SyncStatusFactory] mapping
 * (counts + local-error flag) and the [SyncStatusStore] persistence of those fields.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SyncViewModelTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.newStore(): SyncStatusStore {
        val file = File(temporaryFolder.newFolder(), "sync-status.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { file },
        )
        return SyncStatusStore(dataStore)
    }

    @Test
    fun viewModelReadsPersistedStatusAfterRestart() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val store = newStore()
        store.recordCompleted(
            SyncStatus(
                lastCompletedAtEpochMillis = 5_000L,
                lastResultKind = SyncResultKind.PARTIAL,
                succeeded = 3,
                pending = 2,
                conflicts = 1,
                failed = 4,
            ),
        )
        val engine = FakeSyncEngine { AppResult.Success(SyncRunResult(0, 0, 0, 0)) }

        val viewModel = SyncViewModel(SavedStateHandle(), engine, statusStore = store)
        runCurrent()

        val status = viewModel.syncStatus.value
        assertEquals(5_000L, status.lastCompletedAtEpochMillis)
        assertEquals(SyncResultKind.PARTIAL, status.lastResultKind)
        assertEquals(3, status.succeeded)
        assertEquals(2, status.pending)
        assertEquals(1, status.conflicts)
        assertEquals(4, status.failed)
    }

    @Test
    fun manualSyncDoesNotWriteTheStoreItself() = runTest {
        // Persistence is owned by the round wrapper (single writer), not the ViewModel.
        val store = newStore()
        store.recordCompleted(SyncStatus(lastCompletedAtEpochMillis = 111L, lastResultKind = SyncResultKind.SUCCESS))
        val engine = FakeSyncEngine { AppResult.Success(SyncRunResult(2, 0, 0, 0)) }
        val viewModel = SyncViewModel(SavedStateHandle(), engine, statusStore = store)

        viewModel.sync()

        assertEquals("2 records reconciled in-memory", 2, viewModel.lastResult.value?.succeeded)
        assertEquals("ViewModel must not overwrite the persisted status", 111L, store.status.first().lastCompletedAtEpochMillis)
    }

    @Test
    fun inFlightRunShowsRunningWithoutPrematureStatusChange() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val store = newStore()
        store.recordCompleted(SyncStatus(lastCompletedAtEpochMillis = 500L, lastResultKind = SyncResultKind.SUCCESS))
        val gate = CompletableDeferred<Unit>()
        val engine = FakeSyncEngine {
            gate.await()
            AppResult.Success(SyncRunResult(1, 0, 0, 0))
        }
        val viewModel = SyncViewModel(SavedStateHandle(), engine, statusStore = store)

        val job = launch { viewModel.sync() }
        runCurrent()
        assertTrue("running must reflect the in-flight call", viewModel.running.value)
        assertEquals(500L, store.status.first().lastCompletedAtEpochMillis)

        gate.complete(Unit)
        job.join()
        assertFalse(viewModel.running.value)
    }

    @Test
    fun failedRunSurfacesStableMessage() = runTest {
        val engine = FakeSyncEngine {
            AppResult.Failure(AppError(AppErrorCode.AUTHENTICATION_FAILED, OperationKind.SYNC))
        }
        val viewModel = SyncViewModel(SavedStateHandle(), engine, statusStore = newStore())

        viewModel.sync()

        assertEquals(SyncUiState.AUTH_FAILED, viewModel.engineState.value)
        assertEquals("认证失败，请检查服务地址与账号。", viewModel.message.value)
    }

    @Test
    fun failedRunAfterSuccessClearsStaleInMemoryCounts() = runTest {
        var nextResult: AppResult<SyncRunResult> = AppResult.Success(SyncRunResult(5, 0, 0, 0))
        val engine = FakeSyncEngine { nextResult }
        val viewModel = SyncViewModel(SavedStateHandle(), engine, statusStore = newStore())

        viewModel.sync()
        assertEquals(5, viewModel.lastResult.value?.succeeded)
        assertNull(viewModel.message.value)

        nextResult = AppResult.Failure(AppError(AppErrorCode.AUTHENTICATION_FAILED, OperationKind.SYNC))
        viewModel.sync()

        assertNull("失败后必须清空上一轮内存计数，避免与失败状态矛盾", viewModel.lastResult.value)
        assertEquals("认证失败，请检查服务地址与账号。", viewModel.message.value)
        assertFalse(viewModel.running.value)
    }

    @Test
    fun missingStoresDegradeGracefully() = runTest {
        val engine = FakeSyncEngine { AppResult.Success(SyncRunResult(1, 0, 0, 0)) }
        val viewModel = SyncViewModel(SavedStateHandle(), engine)

        viewModel.sync()

        assertNull(viewModel.connectionLabel.value)
        assertNull(viewModel.syncStatus.value.lastCompletedAtEpochMillis)
        assertFalse(viewModel.running.value)
    }

    @Test
    fun statusFactoryCarriesCountsAndLocalErrorFlag() {
        val run = SyncRunResult(
            succeeded = 4,
            pending = 1,
            conflicts = 0,
            failed = 1,
            errors = mapOf(AppErrorCode.LOCAL_WRITE_FAILED to 1),
        )

        val status = SyncStatusFactory.fromCompletion(1_000L, AppResult.Success(run))

        assertEquals(1_000L, status.lastCompletedAtEpochMillis)
        assertEquals(SyncResultKind.PARTIAL, status.lastResultKind)
        assertEquals(4, status.succeeded)
        assertEquals(1, status.pending)
        assertEquals(1, status.failed)
        assertTrue("a local write error must be flagged", status.hasLocalError)
    }

    @Test
    fun statusFactoryFlagsLocalFailureButNotRemoteFailure() {
        val local = SyncStatusFactory.fromCompletion(
            1_000L,
            AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SYNC)),
        )
        val remote = SyncStatusFactory.fromCompletion(
            1_000L,
            AppResult.Failure(AppError(AppErrorCode.OFFLINE, OperationKind.SYNC)),
        )

        assertTrue(local.hasLocalError)
        assertEquals(SyncResultKind.FAILED, local.lastResultKind)
        assertFalse(remote.hasLocalError)
        assertEquals(SyncResultKind.OFFLINE, remote.lastResultKind)
    }

    @Test
    fun storePersistsCountsAndLocalErrorFlag() = runTest {
        val store = newStore()

        store.recordCompleted(
            SyncStatus(
                lastCompletedAtEpochMillis = 2_000L,
                lastResultKind = SyncResultKind.PARTIAL,
                succeeded = 3,
                pending = 2,
                conflicts = 1,
                failed = 4,
                hasLocalError = true,
            ),
        )

        val persisted = store.status.first()
        assertEquals(2_000L, persisted.lastCompletedAtEpochMillis)
        assertEquals(SyncResultKind.PARTIAL, persisted.lastResultKind)
        assertEquals(3, persisted.succeeded)
        assertEquals(2, persisted.pending)
        assertEquals(1, persisted.conflicts)
        assertEquals(4, persisted.failed)
        assertTrue(persisted.hasLocalError)
    }
}
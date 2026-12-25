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
import com.dunodoge.flowpage.core.sync.DefaultSyncEngine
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
 * [SyncViewModel] truthful-state behavior (T21/T22): a real completion persists its time + result kind,
 * a fresh ViewModel reads the persisted value ("restart"), failures surface a stable message and kind,
 * an in-flight run reports [SyncViewModel.running] without writing a premature completion, and the
 * unconfigured engine never records a phantom completed sync.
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
    fun successfulCompletionPersistsTimeAndResultKind() = runTest {
        val store = newStore()
        val engine = FakeSyncEngine {
            AppResult.Success(SyncRunResult(succeeded = 2, pending = 0, conflicts = 0, failed = 0))
        }
        val viewModel = SyncViewModel(SavedStateHandle(), engine, statusStore = store, clock = { 1_000L })

        viewModel.sync()

        val status = store.status.first()
        assertEquals(1_000L, status.lastCompletedAtEpochMillis)
        assertEquals(SyncResultKind.SUCCESS, status.lastResultKind)
    }

    @Test
    fun failedCompletionSurfacesMessageAndFailureKind() = runTest {
        val store = newStore()
        val engine = FakeSyncEngine {
            AppResult.Failure(AppError(AppErrorCode.AUTHENTICATION_FAILED, OperationKind.SYNC))
        }
        val viewModel = SyncViewModel(SavedStateHandle(), engine, statusStore = store, clock = { 2_000L })

        viewModel.sync()

        assertEquals(SyncUiState.AUTH_FAILED, viewModel.engineState.value)
        assertEquals("认证失败，请检查服务地址与账号。", viewModel.message.value)
        val status = store.status.first()
        assertEquals(2_000L, status.lastCompletedAtEpochMillis)
        assertEquals(SyncResultKind.AUTH_FAILED, status.lastResultKind)
    }

    @Test
    fun freshViewModelReadsPersistedTimeAfterRestart() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val store = newStore()
        val engine = FakeSyncEngine { AppResult.Success(SyncRunResult(1, 0, 0, 0)) }
        SyncViewModel(SavedStateHandle(), engine, statusStore = store, clock = { 5_000L }).sync()

        val restarted = SyncViewModel(SavedStateHandle(), engine, statusStore = store, clock = { 0L })
        runCurrent()

        assertEquals(5_000L, restarted.syncStatus.value.lastCompletedAtEpochMillis)
        assertEquals(SyncResultKind.SUCCESS, restarted.syncStatus.value.lastResultKind)
    }

    @Test
    fun inFlightRunShowsRunningWithoutWritingPrematureCompletion() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val store = newStore()
        val gate = CompletableDeferred<Unit>()
        val engine = FakeSyncEngine {
            gate.await()
            AppResult.Success(SyncRunResult(1, 0, 0, 0))
        }
        val viewModel = SyncViewModel(SavedStateHandle(), engine, statusStore = store, clock = { 9_000L })

        val job = launch { viewModel.sync() }
        runCurrent()
        assertTrue("running must reflect the in-flight call", viewModel.running.value)
        assertNull(
            "no completion may be written before the round finishes",
            store.status.first().lastCompletedAtEpochMillis,
        )

        gate.complete(Unit)
        job.join()
        assertFalse(viewModel.running.value)
        assertEquals(9_000L, store.status.first().lastCompletedAtEpochMillis)
    }

    @Test
    fun unconfiguredEngineNeverRecordsAPhantomSync() = runTest {
        val store = newStore()
        val engine = DefaultSyncEngine(
            configuredConnection = { null },
            online = { true },
            round = { AppResult.Success(SyncRunResult(0, 0, 0, 0)) },
        )
        val viewModel = SyncViewModel(SavedStateHandle(), engine, statusStore = store, clock = { 3_000L })

        viewModel.sync()

        assertEquals(SyncUiState.UNCONFIGURED, viewModel.engineState.value)
        assertNull(
            "an unconfigured run dispatches nothing and must not be shown as a completed sync",
            store.status.first().lastCompletedAtEpochMillis,
        )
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
}
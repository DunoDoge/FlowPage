package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.contracts.fake.FakeDiagnosticsRepository
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.SyncDiagnostic
import com.dunodoge.flowpage.core.model.SyncResultKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNCHECKED_CAST")
private fun <T> AppResult<T>.requireSuccess(): T = (this as AppResult.Success<T>).value

/** [DiagnosticsRepository] contract: bounded local collection of the four-field diagnostic only. */
class DiagnosticsRepositoryContractTest {

    @Test
    fun recordThenObserveKeepsFourFieldDiagnostic() = runTest {
        val repo = FakeDiagnosticsRepository()
        repo.record(SyncDiagnostic(SyncResultKind.SUCCESS, 120L, null, 3)).requireSuccess()

        val observed = repo.observe().first()

        assertEquals(1, observed.size)
        assertEquals(SyncResultKind.SUCCESS, observed[0].result)
        assertEquals(120L, observed[0].durationMillis)
        assertNull(observed[0].errorCategory)
        assertEquals(3, observed[0].requestCount)
    }

    @Test
    fun collectionIsBoundedToCapacityKeepingNewest() = runTest {
        val repo = FakeDiagnosticsRepository(capacity = 3)
        repeat(5) { index ->
            repo.record(SyncDiagnostic(SyncResultKind.SUCCESS, index.toLong(), null, index))
        }

        val observed = repo.observe().first()
        assertEquals(3, observed.size)
        assertEquals(4, observed[0].requestCount)
    }

    @Test
    fun clearEmptiesCollection() = runTest {
        val repo = FakeDiagnosticsRepository()
        repo.record(SyncDiagnostic(SyncResultKind.SUCCESS, 1L, null, 1)).requireSuccess()

        repo.clear().requireSuccess()

        assertTrue(repo.observe().first().isEmpty())
    }

    @Test
    fun recordFailureIsSurfaced() = runTest {
        val repo = FakeDiagnosticsRepository()
        repo.failNext = AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SETTINGS)

        val result = repo.record(SyncDiagnostic(SyncResultKind.SUCCESS, 1L, null, 1))

        assertTrue(result is AppResult.Failure)
    }
}
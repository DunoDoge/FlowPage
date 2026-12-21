package com.dunodoge.flowpage.core.diagnostics

import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.SyncDiagnostic
import com.dunodoge.flowpage.core.model.SyncResultKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** [FileDiagnosticsRepository]: four-field persistence, bounded eviction, offline clear, reload. */
class FileDiagnosticsRepositoryTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun recordPersistsAndReloads() = runTest {
        val file = File(temp.root, "diagnostics.jsonl")
        val repository = FileDiagnosticsRepository(file)

        repository.record(SyncDiagnostic(SyncResultKind.SUCCESS, 5L, null, 2))

        val reloaded = FileDiagnosticsRepository(file)
        val entries = reloaded.observe().first()
        assertEquals(1, entries.size)
        assertEquals(SyncResultKind.SUCCESS, entries[0].result)
        assertEquals(2, entries[0].requestCount)
    }

    @Test
    fun boundedEvictsOldestFirst() = runTest {
        val file = File(temp.root, "diagnostics.jsonl")
        val repository = FileDiagnosticsRepository(file, capacity = 2)

        repository.record(SyncDiagnostic(SyncResultKind.SUCCESS, 1L, null, 1))
        repository.record(SyncDiagnostic(SyncResultKind.PARTIAL, 2L, AppErrorCode.RATE_LIMITED, 2))
        repository.record(SyncDiagnostic(SyncResultKind.FAILED, 3L, AppErrorCode.OFFLINE, 3))

        val entries = repository.observe().first()
        assertEquals(2, entries.size)
        // Newest first.
        assertEquals(3L, entries[0].durationMillis)
        assertEquals(2L, entries[1].durationMillis)
    }

    @Test
    fun clearDeletesStoreAndEmpties() = runTest {
        val file = File(temp.root, "diagnostics.jsonl")
        val repository = FileDiagnosticsRepository(file)
        repository.record(SyncDiagnostic(SyncResultKind.SUCCESS, 1L, null, 1))
        assertTrue(file.exists())

        repository.clear()

        assertFalse(file.exists())
        assertTrue(repository.observe().first().isEmpty())
    }
}
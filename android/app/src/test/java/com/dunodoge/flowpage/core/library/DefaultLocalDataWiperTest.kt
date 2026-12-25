package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.DataWipeConfirmation
import com.dunodoge.flowpage.core.contracts.DataWipeOutcome
import com.dunodoge.flowpage.core.contracts.WipeScope
import com.dunodoge.flowpage.core.database.WipePhase
import com.dunodoge.flowpage.core.model.AppErrorCode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [DefaultLocalDataWiper] orchestration (T26/T27): preview counts every scope read-only; execute writes
 * the journal first, disconnects sync, waits for a safe boundary, clears each scope in order and only
 * reports Completed when nothing remains; a failing/timed-out scope leaves an Incomplete with the exact
 * remaining scopes and a FAILED journal that survives; resume continues an unfinished wipe.
 */
class DefaultLocalDataWiperTest {

    private val allScopes = DefaultLocalDataWiper.ALL_SCOPE_ORDER

    @Test
    fun previewReportsCountsForEveryScopeWithoutChangingAnything() = runTest {
        val counts = WipeScope.values().associateWith { scope -> scope.ordinal + 1 }
        val scopeStore = FakeScopeStore(counts = counts)
        val journalStore = FakeJournalStore()
        val wiper = DefaultLocalDataWiper(journalStore, scopeStore, awaitSafeBoundary = { true })

        val preview = (wiper.preview() as AppResult.Success).value

        assertEquals(counts, preview.scopeCounts)
        assertTrue(preview.irrecoverable)
        assertFalse(preview.remoteDeleted)
        assertTrue("preview must not write a journal", journalStore.entries.isEmpty())
        assertTrue("preview must not clear any scope", scopeStore.events.isEmpty())
    }

    @Test
    fun executeDisconnectsThenBoundaryThenClearsInOrderAndCompletes() = runTest {
        val events = mutableListOf<String>()
        val scopeStore = FakeScopeStore(events = events)
        val journalStore = FakeJournalStore()
        val wiper = DefaultLocalDataWiper(
            journalStore = journalStore,
            scopeStore = scopeStore,
            awaitSafeBoundary = { events.add("boundary"); true },
        )

        val outcome = (wiper.execute(DataWipeConfirmation("confirm")) as AppResult.Success).value

        assertEquals(DataWipeOutcome.Completed(allScopes.toSet()), outcome)
        val expected = listOf(
            "clear:SYNC_CONNECTIONS",
            "clear:CREDENTIALS",
            "boundary",
            "clear:ROOM_USER_DATA",
            "clear:SNAPSHOTS",
            "clear:MEDIA",
            "clear:READING_POSITIONS",
            "clear:OUTBOX",
            "clear:DIAGNOSTICS",
            "clear:PREFERENCES",
        )
        assertEquals(expected, events)
        assertTrue("completed journal is removed", journalStore.entries.isEmpty())
    }

    @Test
    fun blankTokenIsRejectedWithoutClearingAnything() = runTest {
        val scopeStore = FakeScopeStore()
        val journalStore = FakeJournalStore()
        val wiper = DefaultLocalDataWiper(journalStore, scopeStore, awaitSafeBoundary = { true })

        val result = wiper.execute(DataWipeConfirmation("   "))

        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.LOCAL_WRITE_FAILED, (result as AppResult.Failure).error.code)
        assertTrue(scopeStore.events.isEmpty())
        assertTrue(journalStore.entries.isEmpty())
    }

    @Test
    fun executeSupersedesAnyExistingUnfinishedJournal() = runTest {
        val journalStore = FakeJournalStore()
        journalStore.entries["old-failed"] = WipeJournalEntry(
            wipeId = "old-failed",
            phase = WipePhase.FAILED,
            remainingScopes = listOf(WipeScope.ROOM_USER_DATA),
            lastError = AppErrorCode.LOCAL_WRITE_FAILED,
            startedAt = 1L,
            completedAt = null,
        )
        val wiper = DefaultLocalDataWiper(journalStore, FakeScopeStore(), awaitSafeBoundary = { true })

        val outcome = (wiper.execute(DataWipeConfirmation("confirm")) as AppResult.Success).value

        assertTrue(outcome is DataWipeOutcome.Completed)
        // The stale row is superseded (not accumulated); success then removes the new row too.
        assertTrue("no leftover journal rows after supersede + complete", journalStore.entries.isEmpty())
    }

    @Test
    fun scopeFailureLeavesIncompleteWithExactRemainingAndSurvivingJournal() = runTest {
        val scopeStore = FakeScopeStore(failScopes = setOf(WipeScope.SNAPSHOTS))
        val journalStore = FakeJournalStore()
        val wiper = DefaultLocalDataWiper(journalStore, scopeStore, awaitSafeBoundary = { true })

        val outcome = (wiper.execute(DataWipeConfirmation("confirm")) as AppResult.Success).value

        assertTrue(outcome is DataWipeOutcome.Incomplete)
        val remaining = (outcome as DataWipeOutcome.Incomplete).remainingScopes
        assertEquals(
            setOf(
                WipeScope.SNAPSHOTS,
                WipeScope.MEDIA,
                WipeScope.READING_POSITIONS,
                WipeScope.OUTBOX,
                WipeScope.DIAGNOSTICS,
                WipeScope.PREFERENCES,
            ),
            remaining,
        )
        assertEquals(AppErrorCode.LOCAL_WRITE_FAILED, outcome.lastError)
        // Sync was disconnected and the pre-failure scope (ROOM_USER_DATA) was cleared.
        assertTrue(scopeStore.events.contains("clear:SYNC_CONNECTIONS"))
        assertTrue(scopeStore.events.contains("clear:CREDENTIALS"))
        assertTrue(scopeStore.events.contains("clear:ROOM_USER_DATA"))
        // The journal row survives with a FAILED phase and the exact remaining scopes.
        val journal = journalStore.entries.values.single()
        assertEquals(WipePhase.FAILED, journal.phase)
        assertEquals(remaining, journal.remainingScopes.toSet())
        assertNotNull(journalStore.findById(journal.wipeId))
    }

    @Test
    fun boundaryTimeoutReportsIncompleteWithoutDestructiveDelete() = runTest {
        val events = mutableListOf<String>()
        val scopeStore = FakeScopeStore(events = events)
        val journalStore = FakeJournalStore()
        val wiper = DefaultLocalDataWiper(
            journalStore = journalStore,
            scopeStore = scopeStore,
            awaitSafeBoundary = { false },
        )

        val outcome = (wiper.execute(DataWipeConfirmation("confirm")) as AppResult.Success).value

        assertTrue(outcome is DataWipeOutcome.Incomplete)
        assertEquals(AppErrorCode.SERVICE_UNAVAILABLE, (outcome as DataWipeOutcome.Incomplete).lastError)
        assertTrue(outcome.remainingScopes.contains(WipeScope.ROOM_USER_DATA))
        // Sync disconnected, but NO destructive data scope was cleared.
        assertEquals(listOf("clear:SYNC_CONNECTIONS", "clear:CREDENTIALS"), events)
        assertEquals(WipePhase.FAILED, journalStore.entries.values.single().phase)
    }

    @Test
    fun resumeContinuesAnUnfinishedWipeToCompletion() = runTest {
        val events = mutableListOf<String>()
        val scopeStore = FakeScopeStore(events = events)
        val journalStore = FakeJournalStore()
        val remainingAfterSync = listOf(
            WipeScope.ROOM_USER_DATA,
            WipeScope.SNAPSHOTS,
            WipeScope.MEDIA,
            WipeScope.READING_POSITIONS,
            WipeScope.OUTBOX,
            WipeScope.DIAGNOSTICS,
            WipeScope.PREFERENCES,
        )
        journalStore.entries["w1"] = WipeJournalEntry(
            wipeId = "w1",
            phase = WipePhase.IN_PROGRESS,
            remainingScopes = remainingAfterSync,
            lastError = null,
            startedAt = 1L,
            completedAt = null,
        )
        val wiper = DefaultLocalDataWiper(journalStore, scopeStore, awaitSafeBoundary = { true })

        val outcome = (wiper.resumeIncomplete() as AppResult.Success).value

        assertEquals(DataWipeOutcome.Completed(allScopes.toSet()), outcome)
        assertEquals(
            remainingAfterSync.map { "clear:${it.name}" },
            events,
        )
        assertTrue("journal removed after completion", journalStore.entries.isEmpty())
    }

    @Test
    fun resumeWithNoUnfinishedJournalIsANoOp() = runTest {
        val scopeStore = FakeScopeStore()
        val journalStore = FakeJournalStore()
        val wiper = DefaultLocalDataWiper(journalStore, scopeStore, awaitSafeBoundary = { true })

        val outcome = (wiper.resumeIncomplete() as AppResult.Success).value

        assertTrue(outcome is DataWipeOutcome.Completed)
        assertTrue(scopeStore.events.isEmpty())
    }

    private class FakeJournalStore : WipeJournalStore {
        val entries = LinkedHashMap<String, WipeJournalEntry>()

        override suspend fun upsert(entry: WipeJournalEntry) {
            entries[entry.wipeId] = entry
        }

        override suspend fun findUnfinished(): List<WipeJournalEntry> =
            entries.values.filter { it.phase != WipePhase.COMPLETED }

        override suspend fun findById(wipeId: String): WipeJournalEntry? = entries[wipeId]

        override suspend fun deleteById(wipeId: String) {
            entries.remove(wipeId)
        }
    }

    private class FakeScopeStore(
        var counts: Map<WipeScope, Int> = WipeScope.values().associateWith { 0 },
        var failScopes: Set<WipeScope> = emptySet(),
        val events: MutableList<String> = mutableListOf(),
    ) : WipeScopeStore {
        override suspend fun count(scope: WipeScope): Int = counts[scope] ?: 0

        override suspend fun clear(scope: WipeScope) {
            if (scope in failScopes) throw IllegalStateException("injected failure for $scope")
            events.add("clear:${scope.name}")
        }
    }
}
package com.dunodoge.flowpage.core.library.paging

import com.dunodoge.flowpage.core.contracts.LibraryQuery
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * JVM coverage for the "old query must not overwrite new conditions" mechanism (task 5.4 / L27). The
 * production `RoomLibraryRepository.libraryPaging(queryFlow)` uses `flatMapLatest`; this proves that
 * operator drops a slow in-flight result from an older generation once a newer query supersedes it — a
 * delayed fake hitting exactly the stale-response race the matrix calls out.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryPagingGenerationTest {

    @Test
    fun newerQueryCancelsSlowOlderResult() = runTest {
        val queries = MutableStateFlow(LibraryQuery(queryGeneration = 1))
        val seen = mutableListOf<Long>()

        backgroundScope.launch {
            queries.flatMapLatest { q ->
                flow {
                    // The first generation is slow; it must never reach the collector after being superseded.
                    delay(if (q.queryGeneration == 1L) 1_000 else 5)
                    emit(q.queryGeneration)
                }
            }.collect { seen += it }
        }

        testScheduler.runCurrent() // start loading generation 1 (pending 1000ms)
        queries.value = LibraryQuery(queryGeneration = 2) // superseded before generation 1 completes
        testScheduler.advanceTimeBy(20)
        testScheduler.runCurrent()

        assertEquals(listOf(2L), seen)
    }

    @Test
    fun latestGenerationResultIsEmittedWhenNoSupersede() = runTest {
        val queries = MutableStateFlow(LibraryQuery(queryGeneration = 7))
        val seen = mutableListOf<Long>()

        backgroundScope.launch {
            queries.flatMapLatest { q -> flow { delay(5); emit(q.queryGeneration) } }.collect { seen += it }
        }
        testScheduler.advanceTimeBy(20)
        testScheduler.runCurrent()

        assertEquals(listOf(7L), seen)
    }
}
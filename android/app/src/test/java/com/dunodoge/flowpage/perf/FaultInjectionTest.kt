package com.dunodoge.flowpage.perf

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.transfer.ExportBookmark
import com.dunodoge.flowpage.core.transfer.ExportDataSource
import com.dunodoge.flowpage.core.transfer.ExportFolder
import com.dunodoge.flowpage.core.transfer.ExportLink
import com.dunodoge.flowpage.core.transfer.ExportTag
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM consumer test for [FaultInjection] (matrix T29 / §12.1 review Minor #1). Proves each injection
 * point behaves as documented: transport failure throws BEFORE any delegate stream (no partial stream),
 * timeout delays before delegating, parse truncation keeps a deterministic prefix and rejects an
 * out-of-range ratio, and the failing SAF target reports only the closed [AppErrorCode] set.
 */
class FaultInjectionTest {

    private val sample = ExportBookmark(
        id = "tb-1",
        url = "https://example.com/transfer/0001",
        title = "Transfer 0001",
        folderId = null,
        summary = null,
        note = null,
        read = false,
        starred = false,
        archived = false,
        createdAt = 1_700_000_000_000L,
        rev = 1L,
        modifiedAt = 1_700_000_000_000L,
        writerId = "perf-writer",
    )

    private val delegate = object : ExportDataSource {
        override suspend fun folders(): List<ExportFolder> = emptyList()

        override suspend fun tags(): List<ExportTag> = emptyList()

        override suspend fun links(): List<ExportLink> = emptyList()

        override suspend fun scanBookmarks(includeTrash: Boolean, onBookmark: (ExportBookmark) -> Unit) {
            onBookmark(sample)
        }
    }

    @Test
    fun transportFailureThrowsBeforeAnyDelegateStream() = runBlocking {
        val faulty = FaultInjection.faultySource(delegate, FaultInjection.FaultMode.TRANSPORT_FAILURE)
        var seen = 0
        val threw = try {
            faulty.scanBookmarks(false) { seen += 1 }
            false
        } catch (expected: IllegalStateException) {
            true
        }
        assertTrue("transport failure must throw", threw)
        assertEquals("must throw before delegating (no partial stream)", 0, seen)
        // Small reads still delegate; only the bookmark stream is faulted.
        assertEquals(0, faulty.folders().size)
    }

    @Test
    fun timeoutDelaysThenDelegates() = runBlocking {
        val delayMs = 100L
        val faulty = FaultInjection.faultySource(delegate, FaultInjection.FaultMode.TIMEOUT, delayMs)
        var seen = 0
        val start = System.nanoTime()
        faulty.scanBookmarks(false) { seen += 1 }
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        assertEquals(1, seen)
        assertTrue("must wait at least delayMs=$delayMs but was ${elapsedMs}ms", elapsedMs >= delayMs)
    }

    @Test
    fun noneIsPureDelegate() = runBlocking {
        var seen = 0
        FaultInjection.faultySource(delegate, FaultInjection.FaultMode.NONE).scanBookmarks(false) { seen += 1 }
        assertEquals(1, seen)
    }

    @Test
    fun parseTruncationKeepsPrefixAndValidatesRatio() {
        assertEquals("abc", FaultInjection.truncate("abcdef", 0.5))
        assertEquals("", FaultInjection.truncate("abcdef", 0.0))
        assertEquals("abcdef", FaultInjection.truncate("abcdef", 1.0))
        val rejected = try {
            FaultInjection.truncate("x", 1.5)
            false
        } catch (expected: IllegalArgumentException) {
            true
        }
        assertTrue("out-of-range ratio must be rejected", rejected)
    }

    @Test
    fun failingSafTargetAndErrorsUseClosedCodes() = runBlocking {
        val target = FaultInjection.failingSafTarget(AppErrorCode.NETWORK_INTERRUPTED)
        val result = target.write(byteArrayOf(1, 2, 3))
        assertTrue("target write must fail", result is AppResult.Failure)
        assertEquals(AppErrorCode.NETWORK_INTERRUPTED, (result as AppResult.Failure).error.code)
        assertEquals(AppErrorCode.NETWORK_INTERRUPTED, FaultInjection.transportError().code)
        assertEquals(AppErrorCode.TIMEOUT, FaultInjection.timeoutError().code)
    }
}
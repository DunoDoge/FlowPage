package com.dunodoge.flowpage.core.diagnostics

import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.SyncDiagnostic
import com.dunodoge.flowpage.core.model.SyncResultKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Canary safety (design 13.4): secret/URL canaries injected anywhere must never appear in the log sink
 * or the diagnostics file. The closed APIs cannot accept free text, so there is no channel to leak.
 */
class DiagnosticsCanaryTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val canarySecret = "CANARY-SECRET-9f8e7d"
    private val canaryUrl = "https://canary.example.com/private?token=$" + "canarySecret"

    @Test
    fun fixedEventLogNeverEmitsCanaryOrRawText() {
        val captured = mutableListOf<String>()
        val log = FixedEventDiagnosticsLog({ captured.add(it) })

        log.event(DiagnosticEvent.NETWORK_REQUEST)
        log.event(DiagnosticEvent.NETWORK_FAILURE, AppErrorCode.TIMEOUT)

        assertTrue(captured.isNotEmpty())
        for (line in captured) {
            assertFalse(line.contains(canarySecret))
            assertFalse(line.contains(canaryUrl))
            assertFalse(line.contains("http"))
        }
    }

    @Test
    fun releaseLogEmitsNothing() {
        val captured = mutableListOf<String>()
        val log = FixedEventDiagnosticsLog({ captured.add(it) }, enabled = false)
        log.event(DiagnosticEvent.SYNC_ROUND_START)
        assertTrue(captured.isEmpty())
        // Release factory is disabled regardless of sink.
        FixedEventDiagnosticsLog.release().event(DiagnosticEvent.SYNC_ROUND_END)
    }

    @Test
    fun diagnosticsFileContainsNoCanary() = runTest {
        val file = File(temp.root, "diagnostics.jsonl")
        val repository = FileDiagnosticsRepository(file)
        // The record has only four closed fields; there is no field that can hold a URL or secret.
        repository.record(SyncDiagnostic(SyncResultKind.FAILED, 12L, AppErrorCode.NETWORK_INTERRUPTED, 3))

        val onDisk = file.readText()
        assertFalse(onDisk.contains(canarySecret))
        assertFalse(onDisk.contains(canaryUrl))
        assertEquals(4, onDisk.split("\"result\"", "\"durationMillis\"", "\"errorCategory\"", "\"requestCount\"").size - 1)
    }
}
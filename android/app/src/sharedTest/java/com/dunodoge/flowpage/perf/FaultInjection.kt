package com.dunodoge.flowpage.perf

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.transfer.ExportBookmark
import com.dunodoge.flowpage.core.transfer.ExportDataSource
import com.dunodoge.flowpage.core.transfer.ExportFolder
import com.dunodoge.flowpage.core.transfer.ExportLink
import com.dunodoge.flowpage.core.transfer.ExportTag
import kotlinx.coroutines.delay

/**
 * Reusable fault-injection helper for the 1000-row / 1000-block performance suites (§12.2–§12.4).
 *
 * It never mutates the shared datasets: callers wrap a valid [ExportDataSource] or truncate a rendered
 * payload on demand, so the same fixtures drive both the happy path and the failure path. The three
 * [FaultMode]s map to the failure classes the acceptance tasks must prove — transport failure,
 * timeout and parse truncation — and every surface uses only the closed [AppErrorCode] set.
 */
object FaultInjection {

    enum class FaultMode { NONE, TRANSPORT_FAILURE, TIMEOUT, PARSE_TRUNCATION }

    /** Simulated transport failure (retryable) surfaced through the closed error-code set. */
    fun transportError(): AppError = AppError.of(AppErrorCode.NETWORK_INTERRUPTED, OperationKind.UNKNOWN)

    /** Simulated timeout surfaced through the closed error-code set. */
    fun timeoutError(): AppError = AppError.of(AppErrorCode.TIMEOUT, OperationKind.UNKNOWN)

    /** Deterministically keeps the first [keepRatio] (0..1) of [text] to simulate a truncated payload. */
    fun truncate(text: String, keepRatio: Double): String {
        require(keepRatio in 0.0..1.0) { "keepRatio must be in [0,1]" }
        val keep = (text.length * keepRatio).toInt().coerceIn(0, text.length)
        return text.substring(0, keep)
    }

    /** A SAF target that always fails to write (target transport failure). */
    fun failingSafTarget(code: AppErrorCode = AppErrorCode.NETWORK_INTERRUPTED): SafTarget =
        object : SafTarget {
            override val displayName: String = "fault-target"

            override suspend fun write(content: ByteArray): AppResult<Unit> =
                AppResult.Failure(AppError.of(code, OperationKind.UNKNOWN))
        }

    /**
     * Decorates a valid [ExportDataSource] with a failure mode:
     * - [FaultMode.TRANSPORT_FAILURE]: [scanBookmarks] throws after the folder/tag reads (mid-stream);
     * - [FaultMode.TIMEOUT]: [scanBookmarks] delays [delayMs] before delegating (breaches the budget);
     * - [FaultMode.NONE]: pure delegate.
     */
    fun faultySource(
        delegate: ExportDataSource,
        mode: FaultMode = FaultMode.TRANSPORT_FAILURE,
        delayMs: Long = 5_000L,
    ): ExportDataSource = object : ExportDataSource {
        override suspend fun folders(): List<ExportFolder> = delegate.folders()

        override suspend fun tags(): List<ExportTag> = delegate.tags()

        override suspend fun links(): List<ExportLink> = delegate.links()

        override suspend fun scanBookmarks(includeTrash: Boolean, onBookmark: (ExportBookmark) -> Unit) {
            when (mode) {
                FaultMode.TIMEOUT -> delay(delayMs)
                FaultMode.TRANSPORT_FAILURE -> throw IllegalStateException("injected transport failure")
                else -> Unit
            }
            delegate.scanBookmarks(includeTrash, onBookmark)
        }
    }
}
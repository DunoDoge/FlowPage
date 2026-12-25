package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.SyncDiagnostic
import com.dunodoge.flowpage.core.model.SyncResultKind

/**
 * Pure mapping from a completed sync round to the four-field [SyncDiagnostic] (design D21 / T23).
 *
 * Only the truth of the round is recorded:
 * - [SyncResultKind.SUCCESS] ONLY when nothing is pending/conflicted/failed and no per-record error was
 *   collected; any leftover work makes the round [SyncResultKind.PARTIAL] (never reported as success).
 * - [SyncDiagnostic.errorCategory] for a completed round is the first collected per-record error code.
 * - [SyncDiagnostic.requestCount] is the round's real content-transfer request count
 *   [SyncRunResult.contentTransferRequests]; it deliberately EXCLUDES WebDAV LIST/propfind traffic, so a
 *   value of 0 means "no content payloads were moved", not "no requests at all". This is a measured
 *   number, never fabricated.
 *
 * A round that failed before producing a [SyncRunResult] maps the [AppErrorCode] to a stable failure
 * kind; there is no payload context to count, so the request count is 0.
 */
object SyncDiagnosticRecorder {

    fun record(
        result: AppResult<SyncRunResult>,
        durationMillis: Long,
        error: AppError? = null,
    ): SyncDiagnostic {
        val safeDuration = durationMillis.coerceAtLeast(0L)
        return when (result) {
            is AppResult.Success -> {
                val run = result.value
                val hasLeftover = run.pending != 0 || run.conflicts != 0 || run.failed != 0
                SyncDiagnostic(
                    result = if (hasLeftover) SyncResultKind.PARTIAL else SyncResultKind.SUCCESS,
                    durationMillis = safeDuration,
                    errorCategory = run.errors.keys.firstOrNull(),
                    requestCount = run.contentTransferRequests,
                )
            }

            is AppResult.Failure -> {
                val code = (error ?: result.error).code
                SyncDiagnostic(
                    result = failureKind(code),
                    durationMillis = safeDuration,
                    errorCategory = code,
                    // A failure that never produced a round result has no content transfers to count.
                    requestCount = 0,
                )
            }
        }
    }

    /** Maps a closed [AppErrorCode] to the diagnostic result kind for a failed round. */
    fun failureKind(code: AppErrorCode): SyncResultKind = when (code) {
        AppErrorCode.AUTHENTICATION_FAILED -> SyncResultKind.AUTH_FAILED
        AppErrorCode.RATE_LIMITED -> SyncResultKind.RATE_LIMITED
        AppErrorCode.SERVICE_UNAVAILABLE -> SyncResultKind.SERVICE_ERROR
        AppErrorCode.OFFLINE -> SyncResultKind.OFFLINE
        AppErrorCode.CANCELLED -> SyncResultKind.CANCELLED
        else -> SyncResultKind.FAILED
    }
}
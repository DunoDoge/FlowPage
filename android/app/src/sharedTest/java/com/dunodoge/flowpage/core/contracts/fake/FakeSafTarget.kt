package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SafTarget

/**
 * In-memory [SafTarget] fake. It captures exactly what was written so tests can prove a write-only-on-
 * complete-success boundary, and can be told to fail ([failNext]) to exercise cancellation/failure.
 */
class FakeSafTarget(
    override val displayName: String? = "fake-target",
) : SafTarget {

    var written: ByteArray? = null
        private set

    /** Set to make the next [write] fail; it is consumed once. */
    var failNext: AppError? = null

    override suspend fun write(content: ByteArray): AppResult<Unit> {
        val failure = failNext
        if (failure != null) {
            failNext = null
            return AppResult.Failure(failure)
        }
        written = content
        return AppResult.Success(Unit)
    }

    fun isWritten(): Boolean = written != null
}
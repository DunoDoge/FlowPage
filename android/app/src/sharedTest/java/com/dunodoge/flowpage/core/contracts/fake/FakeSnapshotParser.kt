package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SnapshotHandle
import com.dunodoge.flowpage.core.contracts.SnapshotParser
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.SnapshotDocument

/**
 * Scriptable [SnapshotParser] fake. Returns a complete [SnapshotDocument] only when configured so; a
 * corrupt/truncated/unsupported snapshot is expressed as a failure and never as a partial document.
 */
class FakeSnapshotParser(
    var result: AppResult<SnapshotDocument> = AppResult.Failure(
        AppError(AppErrorCode.SNAPSHOT_MISSING),
    ),
) : SnapshotParser {

    var calls: Int = 0
        private set

    override suspend fun parse(handle: SnapshotHandle): AppResult<SnapshotDocument> {
        calls += 1
        return result
    }
}
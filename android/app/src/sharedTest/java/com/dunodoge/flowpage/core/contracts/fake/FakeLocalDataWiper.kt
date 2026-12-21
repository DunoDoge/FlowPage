package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.DataWipeConfirmation
import com.dunodoge.flowpage.core.contracts.DataWipeOutcome
import com.dunodoge.flowpage.core.contracts.DataWipePreview
import com.dunodoge.flowpage.core.contracts.LocalDataWiper
import com.dunodoge.flowpage.core.contracts.WipeScope
import com.dunodoge.flowpage.core.model.AppErrorCode

/**
 * Production-semantics [LocalDataWiper] fake. It reports COMPLETED only when no scope is configured to
 * remain; otherwise it reports [DataWipeOutcome.Incomplete] with the remaining scopes (models
 * WipeJournal residue + resume), never a fake "all done".
 */
class FakeLocalDataWiper : LocalDataWiper {

    var scopeCounts: Map<WipeScope, Int> = WipeScope.values().associateWith { 0 }

    /** Scopes that should remain after the wipe (simulates a failed/partial wipe). */
    var failScopes: Set<WipeScope> = emptySet()

    var executeCalls: Int = 0
        private set
    var resumeCalls: Int = 0
        private set

    override suspend fun preview(): AppResult<DataWipePreview> =
        AppResult.Success(DataWipePreview(scopeCounts = scopeCounts, irrecoverable = true, remoteDeleted = false))

    override suspend fun execute(confirmation: DataWipeConfirmation): AppResult<DataWipeOutcome> {
        executeCalls += 1
        return outcome()
    }

    override suspend fun resumeIncomplete(): AppResult<DataWipeOutcome> {
        resumeCalls += 1
        return outcome()
    }

    private fun outcome(): AppResult<DataWipeOutcome> =
        if (failScopes.isEmpty()) {
            AppResult.Success(DataWipeOutcome.Completed(WipeScope.values().toSet()))
        } else {
            AppResult.Success(DataWipeOutcome.Incomplete(failScopes, AppErrorCode.LOCAL_WRITE_FAILED))
        }
}
package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ExternalContentNavigator
import com.dunodoge.flowpage.core.contracts.ExternalContentTarget
import com.dunodoge.flowpage.core.contracts.ExternalOpenMode
import com.dunodoge.flowpage.core.contracts.ExternalOpenOutcome

/**
 * Production-semantics [ExternalContentNavigator] fake. It records the last opened target and returns a
 * scriptable outcome; an unverified [ExternalContentTarget.NoVerifiedAction] always yields
 * [ExternalOpenOutcome.Unsupported] (no action), honouring the N row regardless of the script.
 */
class FakeExternalContentNavigator(
    var outcome: AppResult<ExternalOpenOutcome> = AppResult.Success(ExternalOpenOutcome.Opened(ExternalOpenMode.SYSTEM_WEB)),
) : ExternalContentNavigator {

    var lastTarget: ExternalContentTarget? = null
        private set

    var calls: Int = 0
        private set

    override suspend fun open(target: ExternalContentTarget): AppResult<ExternalOpenOutcome> {
        calls += 1
        lastTarget = target
        if (target is ExternalContentTarget.NoVerifiedAction) {
            return AppResult.Success(ExternalOpenOutcome.Unsupported)
        }
        return outcome
    }
}
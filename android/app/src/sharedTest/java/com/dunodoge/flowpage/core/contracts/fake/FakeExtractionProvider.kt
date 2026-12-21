package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ExtractedArticle
import com.dunodoge.flowpage.core.contracts.ExtractionCapability
import com.dunodoge.flowpage.core.contracts.ExtractionProvider
import com.dunodoge.flowpage.core.contracts.ExtractionRequest

/**
 * Scriptable [ExtractionProvider] fake. Only a provider with `verified = true` should be registered by
 * the extraction registry; an unregistered capability is a real "unsupported" branch, never a fake
 * success. Tests set [result] to drive success/failure paths and inspect [calls].
 */
class FakeExtractionProvider(
    override val capability: ExtractionCapability = ExtractionCapability(
        providerId = "fake-provider",
        supportedHosts = emptySet(),
        verified = true,
    ),
    var result: AppResult<ExtractedArticle> = AppResult.Failure(
        com.dunodoge.flowpage.core.contracts.AppError(
            com.dunodoge.flowpage.core.model.AppErrorCode.SNAPSHOT_MISSING,
        ),
    ),
) : ExtractionProvider {

    var calls: Int = 0
        private set

    override suspend fun extract(request: ExtractionRequest): AppResult<ExtractedArticle> {
        calls += 1
        return result
    }
}
package com.dunodoge.flowpage.core.intake.fake

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.intake.PageMetadata
import com.dunodoge.flowpage.core.intake.PageMetadataFetcher
import com.dunodoge.flowpage.core.model.NormalizedUrl

/**
 * Scriptable [PageMetadataFetcher] fake. Set [result] to drive success/offline/timeout paths, and
 * [onFetch] to run a side effect (e.g. simulate a user edit or delete) between the version read and the
 * guarded write, exercising the D06 late-result guard.
 */
class FakePageMetadataFetcher(
    var result: AppResult<PageMetadata> = AppResult.Success(PageMetadata(title = null, description = null)),
) : PageMetadataFetcher {

    var calls: Int = 0
        private set

    var onFetch: (() -> Unit)? = null

    override suspend fun fetch(url: NormalizedUrl): AppResult<PageMetadata> {
        calls += 1
        onFetch?.invoke()
        return result
    }
}
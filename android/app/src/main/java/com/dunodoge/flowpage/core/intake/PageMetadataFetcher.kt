package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.model.NormalizedUrl

/**
 * Bare page metadata read from a generic HTTP fetch (design D06 / task 4.5). [title] and [description]
 * are null when the page does not expose them; a fetch failure is expressed as an [AppResult.Failure]
 * carrying a stable [com.dunodoge.flowpage.core.model.AppErrorCode] (offline/timeout/etc.), which the
 * capture use case classifies into Pending/Failed outcomes.
 */
data class PageMetadata(
    val title: String?,
    val description: String?,
)

/**
 * Fetches and parses generic page metadata (title + description). This is generic HTTP metadata, NOT a
 * site-specific article extraction: it needs no verified [com.dunodoge.flowpage.core.contracts.ExtractionProvider]
 * and is always available. It never invents data — a page without a title/description yields nulls.
 */
interface PageMetadataFetcher {

    suspend fun fetch(url: NormalizedUrl): AppResult<PageMetadata>
}
package com.dunodoge.flowpage.core.media

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ExternalContentNavigator
import com.dunodoge.flowpage.core.contracts.ExternalContentTarget
import com.dunodoge.flowpage.core.contracts.ExternalOpenMode
import com.dunodoge.flowpage.core.contracts.ExternalOpenOutcome
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.NormalizedUrl

/**
 * [ExternalContentNavigator] over a platform launcher (task 8.2 / design D17).
 *
 * - HTTP(S) link / original page / play page → Custom Tabs when available, else the system web handler;
 *   when neither can be launched the result is an honest [ExternalOpenOutcome.Failed] (never a fake open);
 * - embedded player → [ExternalOpenOutcome.Opened]`(EMBEDDED_PLAYER)` only to say the POLICY allows it; the
 *   actual player and lifecycle live in §8.3/§8.5 and this navigator starts nothing externally;
 * - non-HTTP custom scheme → [ExternalOpenOutcome.Cancelled]: it is never launched silently, because an
 *   explicit user confirmation is required (the confirming UI is §8.5);
 * - unverified target → [ExternalOpenOutcome.Unsupported] (callers must not render an action, R27).
 *
 * This type never writes a bookmark; opening — success or failure — leaves the library and the reading
 * position untouched (R22/R23/R24).
 */
class DefaultExternalContentNavigator(
    private val launcher: ExternalLauncher,
) : ExternalContentNavigator {

    override suspend fun open(target: ExternalContentTarget): AppResult<ExternalOpenOutcome> = when (target) {
        is ExternalContentTarget.NoVerifiedAction -> AppResult.Success(ExternalOpenOutcome.Unsupported)
        is ExternalContentTarget.Embedded ->
            AppResult.Success(ExternalOpenOutcome.Opened(ExternalOpenMode.EMBEDDED_PLAYER))
        is ExternalContentTarget.CustomScheme -> AppResult.Success(ExternalOpenOutcome.Cancelled)
        is ExternalContentTarget.HttpLink -> openHttp(target.url)
        is ExternalContentTarget.OriginalPage -> openHttp(target.url)
        is ExternalContentTarget.PlayPage -> openHttp(target.url)
    }

    private fun openHttp(url: NormalizedUrl): AppResult<ExternalOpenOutcome> {
        if (launcher.launchCustomTab(url.value)) {
            return AppResult.Success(ExternalOpenOutcome.Opened(ExternalOpenMode.CUSTOM_TABS))
        }
        if (launcher.launchSystemWeb(url.value)) {
            return AppResult.Success(ExternalOpenOutcome.Opened(ExternalOpenMode.SYSTEM_WEB))
        }
        return AppResult.Success(
            ExternalOpenOutcome.Failed(AppError(AppErrorCode.EXTERNAL_APP_MISSING, OperationKind.UNKNOWN)),
        )
    }
}
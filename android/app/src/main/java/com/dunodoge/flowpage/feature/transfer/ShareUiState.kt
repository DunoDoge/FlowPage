package com.dunodoge.flowpage.feature.transfer

import com.dunodoge.flowpage.core.contracts.ShareOutcome
import com.dunodoge.flowpage.core.contracts.SharePreview
import com.dunodoge.flowpage.feature.share.SharePayload

/** Launch the real system sharesheet; returns the truthful started/cancelled/error status (never "success"). */
interface ShareLauncher {
    fun share(payload: SharePayload): ShareOutcome
}

/** Sealed share-sheet state (task 10.6). */
sealed interface ShareUiState {

    data object Loading : ShareUiState

    data class Preview(val preview: SharePreview) : ShareUiState

    data class Result(val outcome: ShareOutcome) : ShareUiState

    /** Nothing shareable (empty selection / all trashed / deleted) — no share action is exposed. */
    data object Empty : ShareUiState
}
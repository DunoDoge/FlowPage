package com.dunodoge.flowpage.feature.transfer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ShareOutcome
import com.dunodoge.flowpage.core.contracts.SharePreview
import com.dunodoge.flowpage.core.contracts.ShareRequest
import com.dunodoge.flowpage.core.contracts.TransferUseCases
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.feature.share.SharePayload
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * UDF ViewModel for the share sheet (task 10.6 / 10.6-fix). It re-reads the selection through
 * [TransferUseCases.prepareShare] both on load AND again right before confirming (so a bookmark deleted
 * in the gap is never shared as a stale link). Single share text follows title / summary / url; batch is
 * the non-trash full-link text on one line. It reports only the truthful
 * [ShareOutcome.started]/`cancelled`/`error` — never a fabricated "success".
 */
class ShareViewModel(
    private val transferUseCases: TransferUseCases,
    private val shareLauncher: ShareLauncher,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val _uiState = MutableStateFlow<ShareUiState>(ShareUiState.Loading)
    val uiState: StateFlow<ShareUiState> = _uiState.asStateFlow()

    private var currentIds: Set<BookmarkId> = emptySet()

    fun load(bookmarkIds: Set<BookmarkId>) {
        currentIds = bookmarkIds
        _uiState.value = ShareUiState.Loading
        viewModelScope.launch {
            _uiState.value = when (val result = prepare(bookmarkIds)) {
                is AppResult.Success -> ShareUiState.Preview(result.value)
                is AppResult.Failure -> ShareUiState.Empty
            }
        }
    }

    fun confirm() {
        val ids = currentIds
        if (ids.isEmpty()) return
        viewModelScope.launch {
            // Re-read the facts right before sharing so a since-deleted object is not shared.
            when (val result = prepare(ids)) {
                is AppResult.Success -> {
                    val outcome = runCatching { shareLauncher.share(buildPayload(result.value)) }
                        .getOrElse { ShareOutcome(started = false, error = null) }
                    _uiState.value = ShareUiState.Result(outcome)
                }
                is AppResult.Failure -> _uiState.value = ShareUiState.Result(
                    ShareOutcome(started = false, error = result.error),
                )
            }
        }
    }

    private suspend fun prepare(ids: Set<BookmarkId>): AppResult<SharePreview> =
        withContext(workDispatcher) { transferUseCases.prepareShare(ShareRequest(ids)) }

    private fun buildPayload(preview: SharePreview): SharePayload = when (preview) {
        is SharePreview.Single -> SharePayload(
            subject = preview.title,
            text = buildString {
                append(preview.title)
                preview.summary?.takeIf { it.isNotBlank() }?.let {
                    append('\n')
                    append(it)
                }
                append('\n')
                append(preview.url.value)
            },
        )
        is SharePreview.Batch -> SharePayload(subject = "分享链接", text = preview.aggregatedText)
    }
}
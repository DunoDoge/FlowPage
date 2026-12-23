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
 * UDF ViewModel for the share sheet (task 10.6). It re-reads the selection through
 * [TransferUseCases.prepareShare] (single: title/summary/url; batch: non-trash full links one space/one
 * line), then launches the real system sharesheet and reports only the truthful
 * [ShareOutcome.started]/`cancelled`/`error` — never a fake success. Cancelling/failing changes no local
 * data/selection/reading position.
 */
class ShareViewModel(
    private val transferUseCases: TransferUseCases,
    private val shareLauncher: ShareLauncher,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val _uiState = MutableStateFlow<ShareUiState>(ShareUiState.Loading)
    val uiState: StateFlow<ShareUiState> = _uiState.asStateFlow()

    private var loadedPreview: SharePreview? = null

    fun load(bookmarkIds: Set<BookmarkId>) {
        _uiState.value = ShareUiState.Loading
        viewModelScope.launch {
            val result = withContext(workDispatcher) { transferUseCases.prepareShare(ShareRequest(bookmarkIds)) }
            _uiState.value = when (result) {
                is AppResult.Success -> {
                    loadedPreview = result.value
                    ShareUiState.Preview(result.value)
                }
                is AppResult.Failure -> ShareUiState.Empty
            }
        }
    }

    fun confirm() {
        val preview = loadedPreview ?: return
        val payload = when (preview) {
            is SharePreview.Single -> SharePayload(
                subject = preview.title,
                text = buildString {
                    append(preview.title)
                    append('\n')
                    append(preview.url.value)
                },
            )
            is SharePreview.Batch -> SharePayload(
                subject = "分享链接",
                text = preview.aggregatedText,
            )
        }
        val outcome = runCatching { shareLauncher.share(payload) }
            .getOrElse { ShareOutcome(started = false, error = null) }
        _uiState.value = ShareUiState.Result(outcome)
    }
}
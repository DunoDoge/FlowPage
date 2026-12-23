package com.dunodoge.flowpage.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CaptureOutcome
import com.dunodoge.flowpage.core.contracts.CaptureRejection
import com.dunodoge.flowpage.core.contracts.ReaderRepository
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.contracts.SnapshotUnavailableReason
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.reader.ArticleFetchUseCase
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.core.ui.theme.feedbackKindFor
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch

/** User-facing reader feedback (task 7.5). Never a fabricated success: every text comes from a real result. */
data class ReaderMessage(val kind: FeedbackKind, val text: String)

/**
 * Reader ViewModel (tasks 7.4 / 7.5, design D12 / D14).
 *
 * [state] observes [ReaderRepository.observeReader] for one bookmark through `flatMapLatest`, so a new
 * observation (an explicit retry) cancels the previous one. Every emission is additionally checked
 * against the current bookmark id and a monotonic per-view-model generation, so a delayed result for an
 * older object/subscription can never overwrite a newer state (D12 / R05).
 *
 * [ReaderState.Content.position] is the raw locally stored reading position and is passed through
 * untouched for the reading-position restore of task 7.6; this task does not scroll yet.
 *
 * Fetch/retry are the ONLY ways this ViewModel writes: [fetchArticle] reuses the version-guarded
 * [ArticleFetchUseCase] (R02/R03) and [retrySnapshot] re-reads the local snapshot (R03). Neither fakes a
 * success — a Pending/Failed/Unsupported/Rejected outcome becomes an honest message and the observed
 * state stays what the data really is.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderViewModel(
    val bookmarkId: BookmarkId,
    private val reader: ReaderRepository,
    private val articleFetch: ArticleFetchUseCase,
) : ViewModel() {

    private data class Target(val id: BookmarkId, val generation: Long)

    private val target = MutableStateFlow(Target(bookmarkId, 0L))

    /** Highest generation already surfaced; a strictly older emission is dropped (R05 stale guard). */
    private var lastGeneration = -1L

    private val _fetching = MutableStateFlow(false)
    val fetching: StateFlow<Boolean> = _fetching

    private val _message = MutableStateFlow<ReaderMessage?>(null)
    val message: StateFlow<ReaderMessage?> = _message

    val state: StateFlow<ReaderState> = target
        .flatMapLatest { current ->
            reader.observeReader(current.id)
                .transform { observed ->
                    if (observed.bookmarkId == current.id && observed.generation >= lastGeneration) {
                        lastGeneration = observed.generation
                        emit(observed)
                    }
                }
                .onStart { emit(ReaderState.Loading(current.id, current.generation)) }
                .catch {
                    // A read failure has no dedicated reason; the data layer reports unreadable snapshots
                    // as CORRUPT, so mirror that instead of inventing a partial body.
                    emit(
                        ReaderState.Unavailable(
                            current.id,
                            current.generation,
                            SnapshotUnavailableReason.CORRUPT,
                        ),
                    )
                }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ReaderState.Loading(bookmarkId, 0L))

    /** Fetches the article body for the current bookmark; the resulting state arrives via [state]. */
    fun fetchArticle() {
        if (_fetching.value) return
        viewModelScope.launch {
            _fetching.value = true
            _message.value = null
            try {
                _message.value = when (val result = articleFetch.fetch(bookmarkId)) {
                    is AppResult.Failure -> ReaderMessage(feedbackKindFor(result.error.code), result.error.userMessage)
                    is AppResult.Success -> outcomeMessage(result.value)
                }
            } finally {
                _fetching.value = false
            }
        }
    }

    /** Re-reads the local snapshot (R03); success re-issues the observation so a repaired body shows. */
    fun retrySnapshot() {
        if (_fetching.value) return
        viewModelScope.launch {
            _fetching.value = true
            try {
                when (val result = reader.retrySnapshot(bookmarkId)) {
                    is AppResult.Success -> {
                        _message.value = ReaderMessage(FeedbackKind.INFO, "已重新读取正文")
                        refresh()
                    }

                    is AppResult.Failure ->
                        _message.value = ReaderMessage(feedbackKindFor(result.error.code), result.error.userMessage)
                }
            } finally {
                _fetching.value = false
            }
        }
    }

    /** Reported by the route when no activity can handle the original-page intent (real degradation). */
    fun noteOpenOriginalFailed() {
        _message.value = ReaderMessage(FeedbackKind.ERROR, "无法打开原文，请检查浏览器是否可用")
    }

    fun clearMessage() {
        _message.value = null
    }

    private fun refresh() {
        target.value = target.value.copy(generation = target.value.generation + 1)
    }

    /** Maps a real capture outcome to feedback; a successful capture needs none (Content arrives via [state]). */
    private fun outcomeMessage(outcome: CaptureOutcome): ReaderMessage? = when (outcome) {
        is CaptureOutcome.Captured -> null
        CaptureOutcome.Pending -> ReaderMessage(FeedbackKind.WARNING, "网络暂不可用，稍后可重试")
        is CaptureOutcome.Unsupported -> ReaderMessage(FeedbackKind.WARNING, "该来源尚未支持获取正文")
        is CaptureOutcome.Failed -> ReaderMessage(feedbackKindFor(outcome.error.code), outcome.error.userMessage)
        is CaptureOutcome.Rejected -> when (outcome.reason) {
            CaptureRejection.VERSION_MISMATCH ->
                ReaderMessage(FeedbackKind.INFO, "书签已更新，本次结果未写入")

            CaptureRejection.BOOKMARK_GONE ->
                ReaderMessage(FeedbackKind.INFO, "书签已不存在")
        }
    }
}
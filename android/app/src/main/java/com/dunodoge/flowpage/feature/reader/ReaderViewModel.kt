package com.dunodoge.flowpage.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CaptureOutcome
import com.dunodoge.flowpage.core.contracts.CaptureRejection
import com.dunodoge.flowpage.core.contracts.ReaderRepository
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.contracts.SettingsRepository
import com.dunodoge.flowpage.core.contracts.SnapshotUnavailableReason
import com.dunodoge.flowpage.core.model.ArticleText
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.LocatorType
import com.dunodoge.flowpage.core.model.ReadingPosition
import com.dunodoge.flowpage.core.model.ReadingSettings
import com.dunodoge.flowpage.core.reader.ArticleFetchUseCase
import com.dunodoge.flowpage.core.reader.ReadingPositionRecorder
import com.dunodoge.flowpage.core.reader.ReadingPositionResolver
import com.dunodoge.flowpage.core.reader.ResolvedPosition
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.core.ui.theme.feedbackKindFor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch

/** User-facing reader feedback (task 7.5). Never a fabricated success: every text comes from a real result. */
data class ReaderMessage(val kind: FeedbackKind, val text: String)

/**
 * Where the article should be positioned the first time its body appears (task 7.6 / design D15 / R08/R09).
 * A null [blockKey] means "start of the article"; [textOffset] is the in-block scroll offset (pixels) of the
 * anchor block; [adjusted] is the single signal the screen uses to show the "位置已调整" hint.
 */
data class ReaderRestore(
    val blockKey: String?,
    val textOffset: Int,
    val adjusted: Boolean,
)

/**
 * Reader ViewModel (tasks 7.4 / 7.5 / 7.6, design D12 / D14 / D15).
 *
 * [state] observes [ReaderRepository.observeReader] for one bookmark through `flatMapLatest`, so a new
 * observation (an explicit retry) cancels the previous one. Every emission is additionally checked against
 * the current bookmark id and a monotonic per-view-model generation, so a delayed result for an older
 * object/subscription can never overwrite a newer state (D12 / R05).
 *
 * Position (R08/R09): the first body of a snapshot is resolved once through [ReadingPositionResolver] into
 * [restore]; the screen scrolls there (into the block at its saved in-block offset) and shows the adjusted
 * hint only when the anchor could not be exact. The first visible block + its in-block pixel offset is
 * recorded through a debounced [ReadingPositionRecorder] and written only via [ReaderRepository.savePosition]
 * — local-only, never synced (R10). Reading appearance [reading] comes from [SettingsRepository] (R07) and
 * never modifies the snapshot or URL.
 *
 * Fetch/retry are the ONLY ways this ViewModel touches the body: [fetchArticle] reuses the version-guarded
 * [ArticleFetchUseCase] (R02/R03) and [retrySnapshot] re-reads the local snapshot. Neither fakes a success —
 * a Pending/Failed/Unsupported/Rejected outcome becomes an honest message. The reader NEVER drives snapshot
 * sync: it only reads local snapshots and no dependency here can enable a remote fetch (R11).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderViewModel(
    val bookmarkId: BookmarkId,
    private val reader: ReaderRepository,
    private val articleFetch: ArticleFetchUseCase,
    private val settingsRepository: SettingsRepository,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private data class Target(val id: BookmarkId, val generation: Long)

    private val target = MutableStateFlow(Target(bookmarkId, 0L))

    /** Highest generation already surfaced; a strictly older emission is dropped (R05 stale guard). */
    private var lastGeneration = -1L

    private val _fetching = MutableStateFlow(false)
    val fetching: StateFlow<Boolean> = _fetching

    private val _message = MutableStateFlow<ReaderMessage?>(null)
    val message: StateFlow<ReaderMessage?> = _message

    private val _restore = MutableStateFlow<ReaderRestore?>(null)

    /** First-entry position target; null until a body arrives. */
    val restore: StateFlow<ReaderRestore?> = _restore

    /** Latest body, used to derive a position from the first visible block. */
    private var latestContent: ReaderState.Content? = null

    /** The document hash already positioned for; a later re-emission of the same body must not re-jump. */
    private var restoredHash: String? = null

    private val recorder = ReadingPositionRecorder(viewModelScope) { position ->
        reader.savePosition(position)
    }

    /**
     * Independent scope for the final flush so it still runs after [viewModelScope] is cancelled on
     * leave-composition (R08): a pending debounced position is not lost when the route disposes.
     */
    private val flushScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Current reading appearance; every change is persisted locally and reflected here (R07). */
    val reading: StateFlow<ReadingSettings> = settingsRepository.settings
        .map { it.reading }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ReadingSettings())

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
                .onEach(::observeBody)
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

    /** Persists a reading-appearance change (R07); the [reading] flow re-emits so the preview updates. */
    fun updateReading(settings: ReadingSettings) {
        viewModelScope.launch {
            when (val result = settingsRepository.updateReading(settings.clamped())) {
                is AppResult.Failure ->
                    _message.value = ReaderMessage(feedbackKindFor(result.error.code), result.error.userMessage)

                is AppResult.Success -> Unit
            }
        }
    }

    /**
     * Records the current first visible block + its in-block pixel offset (task 7.6 / R08 / D15). Media
     * blocks at the top are skipped in favour of the first text block at or after [index] (only text blocks
     * are valid anchors); the pixel [scrollOffset] is kept only when the anchor is the top item itself.
     */
    fun onFirstVisibleIndex(index: Int, scrollOffset: Int) {
        val content = latestContent ?: return
        val blocks = content.document.blocks
        if (index !in blocks.indices) return
        val topBlock = blocks[index]
        val anchor = if (ArticleText.of(topBlock) != null) {
            topBlock
        } else {
            blocks.drop(index).firstOrNull { ArticleText.of(it) != null } ?: return
        }
        val ordinal = blocks.filter { ArticleText.of(it) != null }.indexOfFirst { it.blockKey == anchor.blockKey }
        if (ordinal < 0) return
        val inBlockOffset = if (anchor === topBlock) scrollOffset.coerceAtLeast(0) else 0
        recorder.record(
            ReadingPosition(
                bookmarkId = bookmarkId,
                locatorType = LocatorType.UNSPECIFIED,
                locatorValue = "",
                updatedAt = clock(),
                snapshotHash = content.document.contentHash,
                blockKey = anchor.blockKey,
                blockOrdinal = ordinal,
                textOffset = inBlockOffset,
            ),
        )
    }

    /** Writes any pending debounced position immediately (onStop / leaving the reader), via the flush scope. */
    fun flushPosition() {
        flushScope.launch { recorder.flush() }
    }

    /** Reported by the route when no activity can handle the original-page intent (real degradation). */
    fun noteOpenOriginalFailed() {
        _message.value = ReaderMessage(FeedbackKind.ERROR, "无法打开原文，请检查浏览器是否可用")
    }

    fun clearMessage() {
        _message.value = null
    }

    /** Resolves the body's first-entry anchor exactly once per snapshot (R08/R09, no re-jump on media). */
    private fun observeBody(state: ReaderState) {
        val content = state as? ReaderState.Content ?: return
        latestContent = content
        val hash = content.document.contentHash
        if (hash == restoredHash) return
        restoredHash = hash
        _restore.value = when (val resolved = ReadingPositionResolver.resolve(content.position, content.document)) {
            is ResolvedPosition.Exact -> ReaderRestore(resolved.blockKey, resolved.textOffset, adjusted = false)
            is ResolvedPosition.Fallback -> ReaderRestore(resolved.blockKey, resolved.textOffset, adjusted = true)
            is ResolvedPosition.Start -> ReaderRestore(blockKey = null, textOffset = 0, adjusted = resolved.adjusted)
        }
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
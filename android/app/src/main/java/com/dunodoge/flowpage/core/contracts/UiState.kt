package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.model.AppErrorCode

/**
 * Generic screen state skeleton (design 2.4). Distinguishes the initial empty library ([Empty]) from
 * a filter that matched nothing ([FilteredEmpty]). Offline and refreshable errors are NON-BLOCKING:
 * when local content exists they are carried on [Content] (via [Connectivity] / [ContentFreshness] /
 * [nonBlockingError]) rather than replacing the content. [Error] is reserved for the case where there
 * is no usable local content at all.
 */
sealed interface UiState<out T> {

    data object Loading : UiState<Nothing>

    /** Initial empty library: prompt the user to add the first bookmark. */
    data object Empty : UiState<Nothing>

    /** Content exists but the current filter/query yields nothing. */
    data object FilteredEmpty : UiState<Nothing>

    /** No local content and the device is offline; not a login wall — local actions still work. */
    data object Offline : UiState<Nothing>

    data class Content<T>(
        val data: T,
        val freshness: ContentFreshness = ContentFreshness.CURRENT,
        val connectivity: Connectivity = Connectivity.ONLINE,
        val nonBlockingError: AppError? = null,
    ) : UiState<T>

    /** Blocking error shown only when there is no usable local content. */
    data class Error(val error: AppError) : UiState<Nothing>
}

enum class ContentFreshness {
    CURRENT,
    REFRESHING,
    STALE,
}

enum class Connectivity {
    ONLINE,
    OFFLINE,
}

/** Maps a failure to a UI state when the caller has no cached content to preserve. */
fun AppError.toUiState(): UiState<Nothing> =
    if (code == AppErrorCode.OFFLINE) UiState.Offline else UiState.Error(this)

/**
 * Maps a result to a UI state, preserving existing local content on failure. When [existing] is
 * non-null a failure becomes a non-blocking [UiState.Content] (offline flag / soft error) so local
 * content is never hidden by a transient error; when there is no content, offline is shown as
 * [UiState.Offline] and other failures as [UiState.Error].
 */
fun <T> AppResult<T>.toUiState(existing: T? = null): UiState<T> = when (this) {
    is AppResult.Success -> UiState.Content(value)
    is AppResult.Failure -> when {
        existing != null -> UiState.Content(
            data = existing,
            connectivity = if (error.code == AppErrorCode.OFFLINE) Connectivity.OFFLINE else Connectivity.ONLINE,
            nonBlockingError = error,
        )
        error.code == AppErrorCode.OFFLINE -> UiState.Offline
        else -> UiState.Error(error)
    }
}
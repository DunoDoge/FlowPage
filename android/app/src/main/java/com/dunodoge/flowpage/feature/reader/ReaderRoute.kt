package com.dunodoge.flowpage.feature.reader

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.feature.shell.FeatureDependencies

/**
 * Reader destination route (tasks 7.4 / 7.5): builds the [ReaderViewModel] for one bookmark and wires the
 * real side effects the stateless [ReaderScreen] only requests as callbacks.
 *
 * - The bookmark's title/URL come from [FeatureDependencies.libraryRepository] so the top bar and the
 *   original-page action always use the saved link (never a guess).
 * - "打开原文" uses a real `ACTION_VIEW` intent; when no activity can handle it the failure is reported
 *   back to the ViewModel as a visible message instead of pretending it opened (R02/R24 degradation).
 * - A [ReaderState.Gone] bookmark pops the route immediately, so a deleted object leaves no content or
 *   action residue (R05).
 *
 * The reader entry is only shown when [FeatureDependencies.readerRepository] and
 * [FeatureDependencies.articleFetch] are wired (see `CollectionRoute`); if this route is somehow reached
 * without them it closes instead of rendering a fake page.
 */
@Composable
fun ReaderRoute(
    dependencies: FeatureDependencies,
    bookmarkId: BookmarkId,
    onBack: () -> Unit,
) {
    val reader = dependencies.readerRepository
    val articleFetch = dependencies.articleFetch
    if (reader == null || articleFetch == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    val viewModel: ReaderViewModel = viewModel(
        key = "reader-${bookmarkId.value}",
        factory = viewModelFactory {
            initializer { ReaderViewModel(bookmarkId, reader, articleFetch) }
        },
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val fetching by viewModel.fetching.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val bookmarkFlow = remember(bookmarkId) { dependencies.libraryRepository.observeBookmark(bookmarkId) }
    val bookmark: Bookmark? by bookmarkFlow.collectAsStateWithLifecycle(initialValue = null)

    LaunchedEffect(state) {
        if (state is ReaderState.Gone) onBack()
    }

    val context = LocalContext.current
    val openOriginal: (() -> Unit)? = bookmark?.url?.value?.let { url ->
        {
            val intent = Intent(Intent.ACTION_VIEW, url.toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val launched = runCatching { context.startActivity(intent) }.isSuccess
            if (!launched) viewModel.noteOpenOriginalFailed()
        }
    }

    ReaderScreen(
        state = state,
        bookmarkTitle = bookmark?.title,
        fetching = fetching,
        message = message,
        onBack = onBack,
        onFetchArticle = viewModel::fetchArticle,
        onRetrySnapshot = viewModel::retrySnapshot,
        onOpenOriginal = openOriginal,
        onDismissMessage = viewModel::clearMessage,
    )
}
package com.dunodoge.flowpage.feature.reader

import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ExternalContentTarget
import com.dunodoge.flowpage.core.contracts.ExternalOpenOutcome
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ImageId
import com.dunodoge.flowpage.feature.reader.external.ExternalContentRoute
import com.dunodoge.flowpage.feature.reader.external.rememberExternalContentViewModel
import com.dunodoge.flowpage.feature.reader.viewer.ImageViewerRoute
import com.dunodoge.flowpage.feature.reader.viewer.ImageViewerViewModel
import com.dunodoge.flowpage.feature.shell.FeatureDependencies
import kotlinx.coroutines.launch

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
 *
 * Reading position (task 7.6 / R08): the debounced recorder is flushed on ON_STOP and when the route
 * leaves composition, so the last visible block is persisted without per-frame writes. Reading settings
 * (R07) come from [FeatureDependencies.settingsRepository] and only ever change local display preferences.
 */
@Composable
fun ReaderRoute(
    dependencies: FeatureDependencies,
    bookmarkId: BookmarkId,
    onBack: () -> Unit,
    onShare: ((BookmarkId) -> Unit)? = null,
) {
    val reader = dependencies.readerRepository
    val articleFetch = dependencies.articleFetch
    if (reader == null || articleFetch == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    val settingsRepository = dependencies.settingsRepository
    val viewModel: ReaderViewModel = viewModel(
        key = "reader-${bookmarkId.value}",
        factory = viewModelFactory {
            initializer { ReaderViewModel(bookmarkId, reader, articleFetch, settingsRepository) }
        },
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val fetching by viewModel.fetching.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val reading by viewModel.reading.collectAsStateWithLifecycle()
    val restore by viewModel.restore.collectAsStateWithLifecycle()

    val bookmarkFlow = remember(bookmarkId) { dependencies.libraryRepository.observeBookmark(bookmarkId) }
    val bookmark: Bookmark? by bookmarkFlow.collectAsStateWithLifecycle(initialValue = null)

    LaunchedEffect(state) {
        if (state is ReaderState.Gone) onBack()
    }

    // Persist the pending debounced position when the app goes to background or the reader is left (R08).
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) viewModel.flushPosition()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.flushPosition()
        }
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val externalNavigator = dependencies.externalNavigator
    // R24: open the SAVED full link through the typed strategy when wired (Custom Tabs → system web →
    // honest failure); legacy ACTION_VIEW remains only for pure UI tests with no navigator. Nothing here
    // touches the bookmark or the reading position, so a failure keeps the whole context.
    val openOriginal: (() -> Unit)? = bookmark?.url?.let { savedUrl ->
        {
            if (externalNavigator == null) {
                val launched = runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, savedUrl.value.toUri())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }.isSuccess
                if (!launched) viewModel.noteOpenOriginalFailed()
            } else {
                scope.launch {
                    val target = ExternalContentTarget.OriginalPage(savedUrl)
                    val outcome = when (val result = externalNavigator.open(target)) {
                        is AppResult.Success -> result.value
                        is AppResult.Failure -> null
                    }
                    if (outcome !is ExternalOpenOutcome.Opened) viewModel.noteOpenOriginalFailed()
                }
            }
        }
    }

    val contentState = state as? ReaderState.Content
    val viewerImages = remember(contentState?.document?.contentHash) {
        contentState?.document?.blocks
            ?.filterIsInstance<ArticleBlock.Image>()
            ?.map { ImageViewerViewModel.ViewerImage(it.image.imageId, it.image.url, it.image.altText) }
            ?: emptyList()
    }
    var viewerImageId by remember(bookmarkId) { mutableStateOf<ImageId?>(null) }
    val externalViewModel = rememberExternalContentViewModel(dependencies)

    // The viewer is an overlay SIBLING of the reader, so the reader stays composed underneath and closing
    // the viewer restores the exact reading anchor without a rebuild (task 8.4 / R16).
    Box(modifier = Modifier.fillMaxSize()) {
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
            reading = reading,
            restore = restore,
            onUpdateReading = viewModel::updateReading,
            onFirstVisibleIndex = viewModel::onFirstVisibleIndex,
            imageRepository = dependencies.imageRepository,
            onOpenImage = { imageId -> viewerImageId = imageId },
            onOpenVideo = externalViewModel::openVideo,
            onOpenLink = externalViewModel::openLink,
            onShare = onShare?.let { share -> { share(bookmarkId) } },
        )

        val startImageId = viewerImageId
        if (startImageId != null && viewerImages.any { it.imageId == startImageId }) {
            ImageViewerRoute(
                dependencies = dependencies,
                bookmarkId = bookmarkId,
                images = viewerImages,
                initialImageId = startImageId,
                onClose = { viewerImageId = null },
            )
        }

        // Temporary external layer (video / body link / scheme confirmation) stacked above the reader; it
        // renders nothing while idle, so it costs nothing until a video or link is opened (task 8.5).
        ExternalContentRoute(
            dependencies = dependencies,
            viewModel = externalViewModel,
            onClose = { externalViewModel.closeLayer() },
        )
    }
}
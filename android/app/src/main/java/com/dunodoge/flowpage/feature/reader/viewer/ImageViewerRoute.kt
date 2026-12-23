package com.dunodoge.flowpage.feature.reader.viewer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ImageId
import com.dunodoge.flowpage.feature.shell.FeatureDependencies

/**
 * Mounts the image viewer for one bookmark (task 8.4 / design D16).
 *
 * The caller renders this ON TOP of the still-composed reader (an overlay sibling), so closing it simply
 * removes the overlay and the reader keeps its exact scroll/reading anchor — the reader is never rebuilt
 * and the reading position is never touched. [ImageViewerViewModel.exit] closes the overlay immediately
 * when the bookmark disappears or image loading is switched off (R15/R16).
 */
@Composable
fun ImageViewerRoute(
    dependencies: FeatureDependencies,
    bookmarkId: BookmarkId,
    images: List<ImageViewerViewModel.ViewerImage>,
    initialImageId: ImageId,
    onClose: () -> Unit,
) {
    val imageRepository = dependencies.imageRepository
    val reader = dependencies.readerRepository
    if (imageRepository == null || reader == null || images.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val settingsRepository = dependencies.settingsRepository

    val viewModel: ImageViewerViewModel = viewModel(
        key = "image-viewer-${bookmarkId.value}-${initialImageId.value}",
        factory = viewModelFactory {
            initializer {
                ImageViewerViewModel(
                    bookmarkId = bookmarkId,
                    images = images,
                    initialImageId = initialImageId,
                    imageRepository = imageRepository,
                    reader = reader,
                    settings = settingsRepository,
                )
            }
        },
    )
    val currentIndex by viewModel.currentIndex.collectAsStateWithLifecycle()
    val imageState by viewModel.imageState.collectAsStateWithLifecycle()
    val exit by viewModel.exit.collectAsStateWithLifecycle()

    LaunchedEffect(exit) {
        if (exit) onClose()
    }

    ImageViewerScreen(
        images = viewModel.images,
        currentIndex = currentIndex,
        imageState = imageState,
        onClose = onClose,
        onPrevious = viewModel::previous,
        onNext = viewModel::next,
        onRetry = viewModel::retry,
    )
}
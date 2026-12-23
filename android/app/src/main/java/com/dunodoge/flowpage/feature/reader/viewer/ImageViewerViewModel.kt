package com.dunodoge.flowpage.feature.reader.viewer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ImageRepository
import com.dunodoge.flowpage.core.contracts.ReaderImageRequest
import com.dunodoge.flowpage.core.contracts.ReaderImageState
import com.dunodoge.flowpage.core.contracts.ReaderRepository
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.contracts.SettingsRepository
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ImageId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Image viewer for ONE bookmark (task 8.4 / design D16 / matrix R12-R16 / R25).
 *
 * Holds the current bookmark's image list in stable document order, the current [ImageId] and a
 * generation that advances on every switch. [imageState] observes only the CURRENT image through
 * `flatMapLatest` and drops emissions from an older generation, so a slow load of the previous image can
 * never paint over the new one.
 *
 * [exit] is the single close signal the UI watches: it becomes true when the bookmark disappears (Gone,
 * which also covers a synced tombstone/purge) or when "load images" is turned off — in both cases the
 * overlay must close immediately (R15/R16). Only one bookmark's images are ever held, so no other
 * bookmark can leak into the viewer.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ImageViewerViewModel(
    val bookmarkId: BookmarkId,
    images: List<ViewerImage>,
    initialImageId: ImageId,
    private val imageRepository: ImageRepository,
    reader: ReaderRepository,
    settings: SettingsRepository,
) : ViewModel() {

    data class ViewerImage(val imageId: ImageId, val url: String, val altText: String? = null)

    /** Deduplicated, document-ordered images of this bookmark only. */
    private val imageList: List<ViewerImage> = images.distinctBy { it.imageId }

    val images: List<ViewerImage> get() = imageList

    val hasMultiple: Boolean = imageList.size > 1

    private val initialIndex = imageList
        .indexOfFirst { it.imageId == initialImageId }
        .coerceAtLeast(0)
        .coerceAtMost(imageList.lastIndex.coerceAtLeast(0))

    private val index = MutableStateFlow(initialIndex)

    /** Advances on every switch so stale async loads are ignored (D16 generation guard). */
    private val generation = MutableStateFlow(0L)

    val currentIndex: StateFlow<Int> = index

    val current: StateFlow<ViewerImage?> = index
        .map { imageList.getOrNull(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, imageList.getOrNull(index.value))

    val readingEnabled: StateFlow<Boolean> = settings.settings
        .map { it.reading.loadImages }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val bookmarkAlive: StateFlow<Boolean> = reader.observeReader(bookmarkId)
        .map { it !is ReaderState.Gone }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** True when the viewer must close: the object is gone or image loading was switched off. */
    val exit: StateFlow<Boolean> = combine(bookmarkAlive, readingEnabled) { alive, enabled ->
        !alive || !enabled
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** State of the CURRENT image only; cancelled and replaced when the selection changes. */
    val imageState: StateFlow<ReaderImageState?> = combine(index, generation) { i, g -> i to g }
        .flatMapLatest { (position, gen) ->
            val image = imageList.getOrNull(position)
            if (image == null) {
                flowOf(null)
            } else {
                imageRepository.observeImage(
                    ReaderImageRequest(image.imageId, image.url, bookmarkId),
                ).map { state -> gen to state }
                    .distinctUntilChanged { old, new -> old.first == new.first && old.second == new.second }
                    .flatMapLatest { (emittedGen, state) ->
                        if (emittedGen == generation.value) flowOf(state) else flowOf()
                    }
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Selects a page; ignored when there is only one image (no fake switching). */
    fun select(index: Int) {
        if (!hasMultiple) return
        if (index !in imageList.indices) return
        if (index == this.index.value) return
        this.index.value = index
        generation.update { it + 1 }
    }

    fun next() {
        if (!hasMultiple) return
        select((index.value + 1) % imageList.size)
    }

    fun previous() {
        if (!hasMultiple) return
        select((index.value - 1 + imageList.size) % imageList.size)
    }

    /** Single-image retry for the current page (R14). */
    fun retry() {
        val image = current.value ?: return
        viewModelScope.launch {
            imageRepository.retry(image.imageId)
        }
    }
}
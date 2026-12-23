package com.dunodoge.flowpage.core.media

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ImageRepository
import com.dunodoge.flowpage.core.contracts.MediaErrorKind
import com.dunodoge.flowpage.core.contracts.ReaderImageRequest
import com.dunodoge.flowpage.core.contracts.ReaderImageState
import com.dunodoge.flowpage.core.contracts.SettingsRepository
import com.dunodoge.flowpage.core.model.ImageId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * [ImageRepository] over a narrow [ReaderImageLoader] (design D16 / R12-R15).
 *
 * `observeImage` is the ONLY request entry point, and the UI calls it only for a visible block while the
 * reading image switch is on. Behavior:
 * - switch off → a single [ReaderImageState.Hidden] with zero loader calls (zero downloads, no viewer);
 * - switch on → [ReaderImageState.Loading] then the loader's [ImageLoadResult] mapped to
 *   [ReaderImageState.Cached] or [ReaderImageState.Unavailable] (closed [MediaErrorKind]);
 * - a new observation (e.g. after scrolling back) cancels the previous one through `flatMapLatest`;
 * - [retry] advances only that image's retry token, re-running the load without touching other images.
 *
 * The whole-article preload is impossible here: nothing loads until an observer subscribes for a specific
 * visible image.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CoilImageRepository(
    private val loader: ReaderImageLoader,
    private val settingsRepository: SettingsRepository,
) : ImageRepository {

    private val retryTokens = MutableStateFlow<Map<ImageId, Long>>(emptyMap())

    override fun observeImage(request: ReaderImageRequest): Flow<ReaderImageState> =
        settingsRepository.settings
            .map { it.reading.loadImages }
            .distinctUntilChanged()
            .flatMapLatest { enabled ->
                if (!enabled) {
                    flowOf(ReaderImageState.Hidden(request.imageId))
                } else {
                    retryTokens
                        .map { tokens -> tokens[request.imageId] ?: 0L }
                        .distinctUntilChanged()
                        .flatMapLatest {
                            flow {
                                emit(ReaderImageState.Loading(request.imageId))
                                emit(loadInto(request))
                            }.catch {
                                // Any unexpected pipeline error is a decode-class failure, never a fake image.
                                emit(ReaderImageState.Unavailable(request.imageId, MediaErrorKind.DECODE_FAILED))
                            }
                        }
                }
            }
            .distinctUntilChanged()

    override suspend fun retry(imageId: ImageId): AppResult<Unit> {
        retryTokens.update { tokens -> tokens + (imageId to (tokens[imageId] ?: 0L) + 1L) }
        return AppResult.Success(Unit)
    }

    private suspend fun loadInto(request: ReaderImageRequest): ReaderImageState =
        when (val result = loader.load(request.url)) {
            is ImageLoadResult.Loaded -> ReaderImageState.Cached(request.imageId, result.model)
            is ImageLoadResult.Failed -> ReaderImageState.Unavailable(request.imageId, result.kind)
        }
}
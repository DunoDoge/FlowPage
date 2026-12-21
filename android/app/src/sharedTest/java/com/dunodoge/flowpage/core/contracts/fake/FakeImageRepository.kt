package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ImageRepository
import com.dunodoge.flowpage.core.contracts.ReaderImageRequest
import com.dunodoge.flowpage.core.contracts.ReaderImageState
import com.dunodoge.flowpage.core.model.ImageId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * Production-semantics [ImageRepository] fake. Images are only served from seeded state; `retry` flips
 * the single image to its configured success state. It never performs network by itself (visibility is
 * a caller concern), matching the "download only when visible" boundary.
 */
class FakeImageRepository : ImageRepository {

    private val states = MutableStateFlow<Map<ImageId, ReaderImageState>>(emptyMap())

    /** State applied to an image after a successful retry. */
    var retryStateFor: (ImageId) -> ReaderImageState = { ReaderImageState.Cached(it, "cache/${it.value}") }

    var retryResult: AppResult<Unit> = AppResult.Success(Unit)

    fun seed(state: ReaderImageState) {
        states.value = states.value + (state.imageId to state)
    }

    fun currentState(imageId: ImageId): ReaderImageState? = states.value[imageId]

    override fun observeImage(request: ReaderImageRequest): Flow<ReaderImageState> =
        states.map { it[request.imageId] ?: ReaderImageState.Loading(request.imageId) }

    override suspend fun retry(imageId: ImageId): AppResult<Unit> {
        if (retryResult is AppResult.Success) {
            seed(retryStateFor(imageId))
        }
        return retryResult
    }
}
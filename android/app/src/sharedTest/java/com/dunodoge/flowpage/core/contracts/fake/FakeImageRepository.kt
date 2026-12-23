package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ImageRepository
import com.dunodoge.flowpage.core.contracts.ReaderImageRequest
import com.dunodoge.flowpage.core.contracts.ReaderImageState
import com.dunodoge.flowpage.core.model.ImageId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow

/**
 * Scriptable [ImageRepository] fake.
 *
 * - [seed] sets a current state (used by contract tests and by UI tests that need a fixed state);
 * - [observeImage] records which images were actually subscribed (i.e. which blocks were visible and
 *   enabled) and emits the seeded state, else the scripted/default sequence (Loading → Cached);
 * - [retry] is recorded and moves that image to a Cached state, mirroring production behavior.
 */
class FakeImageRepository(
    private val statesFor: (ReaderImageRequest) -> List<ReaderImageState> = { request ->
        listOf(
            ReaderImageState.Loading(request.imageId),
            ReaderImageState.Cached(request.imageId, "cached://${request.imageId.value}"),
        )
    },
) : ImageRepository {

    private val states = MutableStateFlow<Map<ImageId, ReaderImageState>>(emptyMap())

    /** Every request observed, in subscription order. */
    val observed = ArrayList<ReaderImageRequest>()

    val retried = ArrayList<ImageId>()

    fun seed(state: ReaderImageState) {
        states.value = states.value + (state.imageId to state)
    }

    fun currentState(imageId: ImageId): ReaderImageState? = states.value[imageId]

    override fun observeImage(request: ReaderImageRequest): Flow<ReaderImageState> = flow {
        observed.add(request)
        val seeded = states.value[request.imageId]
        if (seeded != null) {
            emit(seeded)
        } else {
            statesFor(request).forEach { state ->
                states.value = states.value + (state.imageId to state)
                emit(state)
            }
        }
    }

    override suspend fun retry(imageId: ImageId): AppResult<Unit> {
        retried.add(imageId)
        states.value = states.value + (imageId to ReaderImageState.Cached(imageId, "cached://${imageId.value}"))
        return AppResult.Success(Unit)
    }
}

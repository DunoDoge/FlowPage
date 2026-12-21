package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ReaderRepository
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ReadingPosition
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * Production-semantics [ReaderRepository] fake. It observes a seeded [ReaderState] per bookmark (so a
 * late/old generation can be simulated), records the last saved [ReadingPosition] locally (never
 * synced), and lets [retrySnapshot] be scripted.
 */
class FakeReaderRepository : ReaderRepository {

    private val states = MutableStateFlow<Map<BookmarkId, ReaderState>>(emptyMap())
    private val positions = LinkedHashMap<BookmarkId, ReadingPosition>()

    /** Set to make the next retrySnapshot return this result. */
    var retryResult: AppResult<Unit> = AppResult.Success(Unit)

    /** When set, a successful retry replaces the bookmark state (e.g. Unavailable -> Content). */
    var retryState: ReaderState? = null

    fun seed(state: ReaderState) {
        states.value = states.value + (state.bookmarkId to state)
    }

    fun savedPosition(bookmarkId: BookmarkId): ReadingPosition? = positions[bookmarkId]

    override fun observeReader(bookmarkId: BookmarkId): Flow<ReaderState> =
        states.map { it[bookmarkId] ?: ReaderState.Loading(bookmarkId, 0L) }

    override suspend fun savePosition(position: ReadingPosition): AppResult<Unit> {
        positions[position.bookmarkId] = position
        return AppResult.Success(Unit)
    }

    override suspend fun retrySnapshot(bookmarkId: BookmarkId): AppResult<Unit> {
        if (retryResult is AppResult.Success) {
            retryState?.let { if (it.bookmarkId == bookmarkId) seed(it) }
        }
        return retryResult
    }
}
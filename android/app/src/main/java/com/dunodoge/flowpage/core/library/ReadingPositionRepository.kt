package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.database.ReadingPositionDao

import com.dunodoge.flowpage.core.database.toEntity
import com.dunodoge.flowpage.core.database.toModel
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.LocatorType
import com.dunodoge.flowpage.core.model.ReadingPosition
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Per-bookmark local reading position (task 8.2). LOCAL-ONLY: stored in `reading_positions` and never
 * enters any sync payload. A blank/invalid locator resolves to null so a caller falls back to the
 * readable start of the article.
 */
class ReadingPositionRepository internal constructor(
    private val dao: ReadingPositionDao,
    private val clock: () -> Long,
) {

    fun observe(bookmarkId: BookmarkId): Flow<ReadingPosition?> =
        dao.observeByBookmark(bookmarkId.value).map { it?.toModel()?.takeIf(::isUsable) }

    suspend fun get(bookmarkId: BookmarkId): ReadingPosition? =
        dao.findById(bookmarkId.value)?.toModel()?.takeIf(::isUsable)

    /**
     * Persists a fully-anchored position (design D15 / R08). Uses the caller-supplied [ReadingPosition.updatedAt]
     * verbatim and upserts every anchor field through [toEntity], so a saved blockKey/ordinal/textOffset
     * round-trips exactly. LOCAL-ONLY: single Room row write, zero network/outbox (R10).
     */
    suspend fun savePosition(position: ReadingPosition): AppResult<Unit> = try {
        dao.upsert(position.toEntity())
        AppResult.Success(Unit)
    } catch (failure: Exception) {
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UNKNOWN))
    }

    /** Legacy locator-only save, kept for existing callers/tests; anchors default to null/0. */
    suspend fun save(
        bookmarkId: BookmarkId,
        locatorType: LocatorType,
        locatorValue: String,
    ): AppResult<Unit> = savePosition(
        ReadingPosition(
            bookmarkId = bookmarkId,
            locatorType = locatorType,
            locatorValue = locatorValue,
            updatedAt = clock(),
        ),
    )

    /**
     * A row is a usable reading position when it carries either an anchor ([ReadingPosition.blockKey])
     * or a non-blank legacy locator. A row whose locator is blank but whose anchor is present must NOT
     * be discarded (that previously hid every anchored position on reopen).
     */
    private fun isUsable(position: ReadingPosition): Boolean =
        position.blockKey != null || position.locatorValue.isNotBlank()
}
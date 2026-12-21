package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.database.ReadingPositionDao
import com.dunodoge.flowpage.core.database.ReadingPositionEntity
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
        dao.observeByBookmark(bookmarkId.value).map { it?.toModel() }

    suspend fun get(bookmarkId: BookmarkId): ReadingPosition? {
        val position = dao.findById(bookmarkId.value)?.toModel() ?: return null
        return if (position.locatorValue.isBlank()) null else position
    }

    suspend fun save(
        bookmarkId: BookmarkId,
        locatorType: LocatorType,
        locatorValue: String,
    ): AppResult<Unit> = try {
        dao.upsert(
            ReadingPositionEntity(
                bookmarkId = bookmarkId.value,
                locatorType = locatorType,
                locatorValue = locatorValue,
                updatedAt = clock(),
            ),
        )
        AppResult.Success(Unit)
    } catch (failure: Exception) {
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UNKNOWN))
    }
}
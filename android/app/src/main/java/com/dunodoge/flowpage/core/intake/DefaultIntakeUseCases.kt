package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.contracts.IntakeProgress
import com.dunodoge.flowpage.core.contracts.IntakeUseCases
import com.dunodoge.flowpage.core.contracts.PrepareIntakeRequest
import com.dunodoge.flowpage.core.model.BatchId
import com.dunodoge.flowpage.core.model.DraftId
import com.dunodoge.flowpage.core.model.IntakeItemId
import kotlinx.coroutines.flow.Flow

/**
 * Production [IntakeUseCases] composition (task 4.4): the read/prepare half is [PrepareIntakeUseCase]
 * (task 4.1) and the commit half is [ConfirmIntakeUseCase]. Both share one [draftStore] so confirm
 * observes the exact draft that prepare produced (and any later removals), keeping the four unities:
 * draft ids, item ids, batch operationIds and the preview→confirm facts.
 */
class DefaultIntakeUseCases(
    private val prepareUseCase: PrepareIntakeUseCase,
    private val confirmUseCase: ConfirmIntakeUseCase,
) : IntakeUseCases {

    override suspend fun prepare(request: PrepareIntakeRequest): AppResult<IntakeDraft> =
        prepareUseCase.prepare(request)

    override suspend fun removeItem(draftId: DraftId, itemId: IntakeItemId): AppResult<IntakeDraft> =
        prepareUseCase.removeItem(draftId, itemId)

    override fun confirm(draftId: DraftId, batchId: BatchId): Flow<IntakeProgress> =
        confirmUseCase.confirm(draftId, batchId)

    override suspend fun cancel(draftId: DraftId): AppResult<Unit> = prepareUseCase.cancel(draftId)
}
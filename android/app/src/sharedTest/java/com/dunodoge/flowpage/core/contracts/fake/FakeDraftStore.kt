package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.DraftStore
import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.model.DraftId

/**
 * In-memory production-semantics [DraftStore]. Drafts are private and bounded to this map; deleting a
 * draft removes it entirely. It never touches Bookmark or outbox — a draft is not a collection fact.
 */
class FakeDraftStore : DraftStore {

    private val drafts = LinkedHashMap<DraftId, IntakeDraft>()

    override suspend fun save(draft: IntakeDraft): AppResult<Unit> {
        drafts[draft.draftId] = draft
        return AppResult.Success(Unit)
    }

    override suspend fun load(draftId: DraftId): AppResult<IntakeDraft?> =
        AppResult.Success(drafts[draftId])

    override suspend fun delete(draftId: DraftId): AppResult<Unit> {
        drafts.remove(draftId)
        return AppResult.Success(Unit)
    }

    /** Test helper: current stored draft count. */
    fun size(): Int = drafts.size

    /** Test helper: the most recently saved draft (insertion order), or null when none. */
    fun latest(): IntakeDraft? = drafts.values.lastOrNull()
}
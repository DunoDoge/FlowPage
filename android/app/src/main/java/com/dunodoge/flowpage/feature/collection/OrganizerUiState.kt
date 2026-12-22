package com.dunodoge.flowpage.feature.collection

import com.dunodoge.flowpage.core.contracts.RestoreConflict
import com.dunodoge.flowpage.core.model.DeletionGroupId
import com.dunodoge.flowpage.core.model.FolderId

/** The three organizer panes (design D11 / task 6.7 / L16-L18). */
enum class OrganizerSection { FOLDERS, TAGS, TRASH }

/** A pending folder-delete confirmation (the delete only commits on confirm; D11/L18). */
data class DeleteFolderPrompt(val folderId: FolderId, val name: String, val subtreeBookmarkCount: Int)

/** A restore-name conflict awaiting an explicit rename/retry or cancel (never silently moved; D11/L18). */
data class RestoreConflictPrompt(val groupId: DeletionGroupId, val conflicts: List<RestoreConflict>)

/** A pending purge confirmation (irreversible; D11/L25). */
data class PurgeGroupPrompt(val groupId: DeletionGroupId, val label: String, val count: Int)
package com.dunodoge.flowpage.feature.share

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.LibraryRepository
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.OperationId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

enum class ShareIntakeStatus {
    EDITING,
    SAVING,
    SAVED,
    ERROR,
}

/**
 * Confirmation-draft ViewModel for ACTION_SEND intake (design D05 / task 5.4).
 *
 * The shared text only ever becomes an in-memory [SavedStateHandle]-backed draft; nothing is written
 * until [confirm] is called. Cancelling (leaving without confirming) therefore writes zero rows. The
 * draft survives configuration change / process death, and duplicate URLs are de-duplicated by the
 * repository so confirming twice still writes once.
 */
class ShareIntakeViewModel(
    private val savedStateHandle: SavedStateHandle,
    private val library: LibraryRepository,
    initialSharedText: String? = null,
) : ViewModel() {

    val url: StateFlow<String> = savedStateHandle.getStateFlow(KEY_URL, "")
    val title: StateFlow<String> = savedStateHandle.getStateFlow(KEY_TITLE, "")

    private val statusState = MutableStateFlow(ShareIntakeStatus.EDITING)
    val status: StateFlow<ShareIntakeStatus> = statusState.asStateFlow()

    private val messageState = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = messageState.asStateFlow()

    init {
        if (savedStateHandle.get<String>(KEY_URL).isNullOrEmpty() && !initialSharedText.isNullOrBlank()) {
            val draft = parseSharedText(initialSharedText)
            savedStateHandle[KEY_URL] = draft.url
            savedStateHandle[KEY_TITLE] = draft.title
        }
    }

    fun onUrlChange(value: String) {
        savedStateHandle[KEY_URL] = value
        savedStateHandle[KEY_OP_ID] = null
        statusState.value = ShareIntakeStatus.EDITING
        messageState.value = null
    }

    fun onTitleChange(value: String) {
        savedStateHandle[KEY_TITLE] = value
        savedStateHandle[KEY_OP_ID] = null
    }

    suspend fun confirm(): AppResult<SaveBookmarkOutcome> {
        if (statusState.value == ShareIntakeStatus.SAVING) {
            return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SAVE_BOOKMARK))
        }
        statusState.value = ShareIntakeStatus.SAVING
        val result = library.saveBookmark(
            draft = BookmarkDraft(rawUrl = url.value.trim(), title = title.value.trim()),
            operationId = persistedOperationId(),
        )
        when (result) {
            is AppResult.Success -> {
                statusState.value = ShareIntakeStatus.SAVED
                messageState.value = null
                savedStateHandle[KEY_OP_ID] = null
            }

            is AppResult.Failure -> {
                statusState.value = ShareIntakeStatus.ERROR
                messageState.value = result.error.userMessage
            }
        }
        return result
    }

    /**
     * Persisted operationId: a committed-but-unacknowledged share replays the first result after
     * process recovery instead of writing a duplicate; edited content starts a new operation.
     */
    private fun persistedOperationId(): OperationId {
        val existing = savedStateHandle.get<String>(KEY_OP_ID)
        if (existing != null) return OperationId(existing)
        val id = UUID.randomUUID().toString()
        savedStateHandle[KEY_OP_ID] = id
        return OperationId(id)
    }

    fun sharePayload(): SharePayload = SharePayloadFactory.forBookmark(url.value, title.value)

    companion object {
        private const val KEY_URL = "share_intake_url"
        private const val KEY_TITLE = "share_intake_title"
        private const val KEY_OP_ID = "share_intake_op_id"
    }
}
package com.dunodoge.flowpage.feature.transfer

import com.dunodoge.flowpage.core.contracts.ImportItemStatus
import com.dunodoge.flowpage.core.contracts.ImportPreview
import com.dunodoge.flowpage.core.model.AppErrorCode

/**
 * Why an import could not be prepared (task 9.6). Closed set with readable, user-safe copy; a rejection
 * never carries a raw exception/URL. [EMPTY] drives the empty state (empty file / no usable entries);
 * the others drive the error state (all zero-write, confirm unavailable).
 */
enum class ImportFailure {
    EMPTY,
    UNSUPPORTED,
    TOO_LARGE,
    FUTURE_VERSION,
    STRUCTURE_INVALID,
    PERMISSION_DENIED,
    UNKNOWN,
}

val ImportFailure.title: String
    get() = when (this) {
        ImportFailure.EMPTY -> "没有可导入的书签"
        ImportFailure.UNSUPPORTED -> "不支持的文件类型"
        ImportFailure.TOO_LARGE -> "文件过大"
        ImportFailure.FUTURE_VERSION -> "版本不受支持"
        ImportFailure.STRUCTURE_INVALID -> "文件结构无效"
        ImportFailure.PERMISSION_DENIED -> "无法读取文件"
        ImportFailure.UNKNOWN -> "导入失败"
    }

val ImportFailure.message: String
    get() = when (this) {
        ImportFailure.EMPTY -> "文件为空或未识别到书签条目，未写入任何内容。"
        ImportFailure.UNSUPPORTED -> "仅支持浏览器书签 HTML 或流笺 JSON 文件，未写入任何内容。"
        ImportFailure.TOO_LARGE -> "文件超过导入上限（10 MB 或 20000 条），未写入任何内容，请拆分后再试。"
        ImportFailure.FUTURE_VERSION -> "该文件由更新版本导出，当前版本无法导入，未写入任何内容。"
        ImportFailure.STRUCTURE_INVALID -> "无法解析该文件（可能是普通网页或结构损坏），未写入任何内容。"
        ImportFailure.PERMISSION_DENIED -> "没有该文件的读取授权，请重新选择文件。"
        ImportFailure.UNKNOWN -> "无法完成导入，未写入任何内容。"
    }

/**
 * Explicit, user-selected merge options (task 9.6). Default changes nothing in existing bookmarks:
 * no folder merge, no metadata fields, and file creation time preserved only for NEW items.
 */
data class ImportMergeOptions(
    val mergeFolderAssignment: Boolean = false,
    val title: Boolean = false,
    val note: Boolean = false,
    val preserveFileCreatedAt: Boolean = true,
)

/**
 * Real confirmation progress accumulated only from emitted [com.dunodoge.flowpage.core.contracts.
 * ImportProgress] events (never synthesized). Per-status counts conserve the total after `done`.
 */
data class ImportProgressSnapshot(
    val processed: Int = 0,
    val total: Int = 0,
    val newCount: Int = 0,
    val mergedCount: Int = 0,
    val existingCount: Int = 0,
    val skippedCount: Int = 0,
    val invalidCount: Int = 0,
    val failedCount: Int = 0,
) {
    fun withStatus(status: ImportItemStatus): ImportProgressSnapshot = when (status) {
        ImportItemStatus.NEW -> copy(newCount = newCount + 1)
        ImportItemStatus.MERGED -> copy(mergedCount = mergedCount + 1)
        ImportItemStatus.EXISTING -> copy(existingCount = existingCount + 1)
        ImportItemStatus.SKIPPED -> copy(skippedCount = skippedCount + 1)
        ImportItemStatus.INVALID -> copy(invalidCount = invalidCount + 1)
        ImportItemStatus.FAILED -> copy(failedCount = failedCount + 1)
    }
}

/** One failed item for result localisation/retry; `error` is a stable category, never raw text. */
data class ImportFailedItem(
    val itemKey: String,
    val error: AppErrorCode?,
)

/** Final per-category result. Counts conserve the total; failed items stay retryable (idempotent). */
data class ImportResult(
    val total: Int,
    val newCount: Int,
    val mergedCount: Int,
    val existingCount: Int,
    val skippedCount: Int,
    val invalidCount: Int,
    val failedCount: Int,
    val failedItems: List<ImportFailedItem>,
) {
    val hasFailed: Boolean get() = failedItems.isNotEmpty()
}

/** Sealed UI state for the import screen (task 9.6). UDF: the ViewModel owns one [ImportUiState]. */
sealed interface ImportUiState {

    data object Idle : ImportUiState

    data object Loading : ImportUiState

    data class Preview(
        val preview: ImportPreview,
        val options: ImportMergeOptions,
        val displayName: String?,
    ) : ImportUiState

    data class Confirming(
        val preview: ImportPreview,
        val progress: ImportProgressSnapshot,
    ) : ImportUiState

    data class Result(val result: ImportResult) : ImportUiState

    data class Empty(val failure: ImportFailure) : ImportUiState

    data class Error(
        val failure: ImportFailure,
        val message: String = failure.message,
    ) : ImportUiState
}
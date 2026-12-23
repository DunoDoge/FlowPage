package com.dunodoge.flowpage.feature.transfer

import com.dunodoge.flowpage.core.contracts.ExportManifest
import com.dunodoge.flowpage.core.contracts.TransferFileFormat
import com.dunodoge.flowpage.core.model.AppErrorCode

/** User's export selection (format + whether trash is included). */
data class ExportSelection(
    val format: TransferFileFormat = TransferFileFormat.HTML,
    val includeTrash: Boolean = false,
)

/** A non-blocking notice attached to a preview (range moved / user cancelled the SAF picker). */
enum class ExportNotice {
    RANGE_CHANGED,
    CANCELLED,
}

/** Sealed export-sheet state (task 10.5). UDF: the [ExportViewModel] owns one [ExportUiState]. */
sealed interface ExportUiState {

    data object Idle : ExportUiState

    data object Preparing : ExportUiState

    /** Scoped manifest ready; generation is disabled when [Preview.isEmpty]. */
    data class Preview(
        val manifest: ExportManifest,
        val notice: ExportNotice? = null,
    ) : ExportUiState {
        val isEmpty: Boolean get() = manifest.bookmarkCount == 0
    }

    data object Saving : ExportUiState

    data class Written(val displayName: String?, val bytesWritten: Long) : ExportUiState

    data class Failed(val error: AppErrorCode) : ExportUiState
}
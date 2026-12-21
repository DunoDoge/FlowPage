package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ExportManifest
import com.dunodoge.flowpage.core.contracts.ExportOutcome
import com.dunodoge.flowpage.core.contracts.ExportRequest
import com.dunodoge.flowpage.core.contracts.ImportItemResult
import com.dunodoge.flowpage.core.contracts.ImportMergePolicy
import com.dunodoge.flowpage.core.contracts.ImportPreview
import com.dunodoge.flowpage.core.contracts.ImportProgress
import com.dunodoge.flowpage.core.contracts.ImportRequest
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.contracts.SharePreview
import com.dunodoge.flowpage.core.contracts.ShareRequest
import com.dunodoge.flowpage.core.contracts.TransferUseCases
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.PreviewId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Scriptable [TransferUseCases] fake. Defaults are FAILURES (never a fake success); tests opt into a
 * specific preview/manifest/outcome. `writeExport` writes to the supplied [SafTarget] and only reports
 * [ExportOutcome.Written] after the target reports a complete write.
 */
class FakeTransferUseCases : TransferUseCases {

    var importPreview: AppResult<ImportPreview> = failure()
    var confirmResults: List<ImportItemResult> = emptyList()
    var exportManifest: AppResult<ExportManifest> = failure()
    var exportOverride: AppResult<ExportOutcome>? = null
    var sharePreview: AppResult<SharePreview> = failure()

    var prepareImportCalls: Int = 0
        private set
    var prepareExportCalls: Int = 0
        private set

    override suspend fun prepareImport(request: ImportRequest): AppResult<ImportPreview> {
        prepareImportCalls += 1
        return importPreview
    }

    override fun confirmImport(previewId: PreviewId, policy: ImportMergePolicy): Flow<ImportProgress> = flow {
        val total = confirmResults.size
        confirmResults.forEachIndexed { index, item ->
            emit(
                ImportProgress(
                    previewId = previewId,
                    item = item,
                    processed = index + 1,
                    total = total,
                    done = index + 1 == total,
                ),
            )
        }
    }

    override suspend fun prepareExport(request: ExportRequest): AppResult<ExportManifest> {
        prepareExportCalls += 1
        return exportManifest
    }

    override suspend fun writeExport(manifest: ExportManifest, target: SafTarget): AppResult<ExportOutcome> {
        exportOverride?.let { return it }
        val bytes = "export:${manifest.manifestId.value}".toByteArray()
        return when (val write = target.write(bytes)) {
            is AppResult.Success -> AppResult.Success(ExportOutcome.Written(bytes.size.toLong(), target.displayName))
            is AppResult.Failure -> AppResult.Success(ExportOutcome.Failed(write.error))
        }
    }

    override suspend fun prepareShare(request: ShareRequest): AppResult<SharePreview> = sharePreview

    private fun failure(): AppResult.Failure =
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED))
}
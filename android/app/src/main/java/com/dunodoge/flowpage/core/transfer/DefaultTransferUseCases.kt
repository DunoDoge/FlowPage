package com.dunodoge.flowpage.core.transfer

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ExportManifest
import com.dunodoge.flowpage.core.contracts.ExportOutcome
import com.dunodoge.flowpage.core.contracts.ExportRequest
import com.dunodoge.flowpage.core.contracts.ImportMergePolicy
import com.dunodoge.flowpage.core.contracts.ImportPreview
import com.dunodoge.flowpage.core.contracts.ImportProgress
import com.dunodoge.flowpage.core.contracts.ImportItemResult
import com.dunodoge.flowpage.core.contracts.ImportItemStatus
import com.dunodoge.flowpage.core.contracts.ImportRejection
import com.dunodoge.flowpage.core.contracts.ImportRequest
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.contracts.SharePreview
import com.dunodoge.flowpage.core.contracts.ShareRequest
import com.dunodoge.flowpage.core.contracts.TransferFileFormat
import com.dunodoge.flowpage.core.contracts.TransferUseCases
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.PreviewId
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Default [TransferUseCases] over the SAF gateway + format parsers + import commit coordinator
 * (design D18/D19). This batch (9.x) implements the full non-UI import path:
 * [prepareImport] reads the delivered file via the gateway, sniffs the real format, parses it and builds
 * a bound [ImportPreview]; [confirmImport] streams per-item progress by committing each item in its own
 * idempotent transaction. All blocking file IO runs on [Dispatchers.IO], never on the caller thread.
 *
 * Prepared-import cache lifetime: [prepared] holds at most [MAX_PREPARED] prepared imports in an in-memory
 * LRU. It is PROCESS-LOCAL and only bridges a preview to its confirmation within the SAME app process;
 * it is NOT persisted, so a confirmation after process death cannot be served (the caller must prepare
 * again). This is the documented limitation for the §9 core layer.
 *
 * Export and share are intentionally SAFE FAILURES for now — §10 completes them. They never fake a
 * success result.
 */
class DefaultTransferUseCases(
    private val gateway: SafImportGateway,
    private val database: FlowPageDatabase,
    private val writerId: WriterId = WriterId("import-writer"),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val authorizedConnections: suspend () -> List<ConnectionId> = { emptyList() },
) : TransferUseCases {

    private val builder = ImportPreviewBuilder()
    private val commitCoordinator = ImportCommitCoordinator(
        database = database,
        writerId = writerId,
        clock = clock,
        idGenerator = idGenerator,
        authorizedConnections = authorizedConnections,
    )

    private data class PreparedImport(val preview: ImportPreview, val parsed: ParsedImport)

    private sealed interface ParseOutcome {
        data class Ok(val parsed: ParsedImport) : ParseOutcome
        data class Fail(val code: AppErrorCode) : ParseOutcome
    }

    private val preparedLock = Any()

    /** Bounded, access-ordered LRU: the least-recently-used preview is evicted beyond [MAX_PREPARED]. */
    private val prepared = object : LinkedHashMap<String, PreparedImport>(MAX_PREPARED, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PreparedImport>): Boolean =
            size > MAX_PREPARED
    }

    override suspend fun prepareImport(request: ImportRequest): AppResult<ImportPreview> {
        if (request.sizeBytes > ImportLimits.MAX_IMPORT_BYTES) {
            return failure(AppErrorCode.IMPORT_TOO_LARGE)
        }
        val input = when (val received = gateway.receive(request)) {
            is AppResult.Success -> received.value
            is AppResult.Failure -> return received
        }
        val outcome = try {
            readAndParse(input)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            return failure(AppErrorCode.IMPORT_STRUCTURE_INVALID)
        }
        val parsed = when (outcome) {
            is ParseOutcome.Ok -> outcome.parsed
            is ParseOutcome.Fail -> return failure(outcome.code)
        }
        if (parsed.folders.size + parsed.tags.size + parsed.bookmarks.size > ImportLimits.MAX_IMPORT_ITEMS) {
            return failure(AppErrorCode.IMPORT_TOO_LARGE)
        }
        val previewId = PreviewId(idGenerator())
        val preview = builder.build(previewId, input.sourceFingerprint, parsed) { url ->
            database.bookmarkDao().findByUrl(url) != null
        }
        synchronized(preparedLock) { prepared[previewId.value] = PreparedImport(preview, parsed) }
        return AppResult.Success(preview)
    }

    override fun confirmImport(previewId: PreviewId, policy: ImportMergePolicy): Flow<ImportProgress> = flow {
        // The prepared entry wraps the parsed snapshot already bound to sourceFingerprint at prepare
        // time; confirmation never re-reads the private copy, so a swapped file cannot affect an
        // already-prepared preview. Missing (or evicted) entry -> one explicit FAILED terminal.
        val preparedImport = synchronized(preparedLock) { prepared[previewId.value] }
        if (preparedImport == null) {
            emit(
                ImportProgress(
                    previewId = previewId,
                    item = ImportItemResult("unknown", ImportItemStatus.FAILED, AppErrorCode.LOCAL_WRITE_FAILED),
                    processed = 1,
                    total = 1,
                    done = true,
                ),
            )
            return@flow
        }
        emitAll(commitCoordinator.confirm(preparedImport.preview, preparedImport.parsed, policy))
    }

    override suspend fun prepareExport(request: ExportRequest): AppResult<ExportManifest> =
        failure(AppErrorCode.LOCAL_WRITE_FAILED)

    override suspend fun writeExport(manifest: ExportManifest, target: SafTarget): AppResult<ExportOutcome> =
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED))

    override suspend fun prepareShare(request: ShareRequest): AppResult<SharePreview> =
        failure(AppErrorCode.LOCAL_WRITE_FAILED)

    /** All file IO (read the bounded private copy) runs on [Dispatchers.IO]; parsing is CPU-bound. */
    private suspend fun readAndParse(input: ImportInput): ParseOutcome = withContext(Dispatchers.IO) {
        when (input.format) {
            TransferFileFormat.HTML -> parseHtml(input)
            TransferFileFormat.JSON -> parseJson(input)
        }
    }

    private fun parseHtml(input: ImportInput): ParseOutcome {
        val text = File(input.privatePath).readText(Charsets.UTF_8)
        return when (val outcome = HtmlBookmarkParser.parse(text)) {
            is HtmlParseOutcome.Parsed -> ParseOutcome.Ok(
                ParsedImport(
                    format = TransferFileFormat.HTML,
                    fileVersion = 0,
                    folders = outcome.folders,
                    tags = emptyList(),
                    bookmarks = outcome.bookmarks,
                    ignoredSemanticMarkerCount = outcome.ignoredSemanticMarkerCount,
                ),
            )
            HtmlParseOutcome.Empty -> ParseOutcome.Fail(AppErrorCode.IMPORT_EMPTY)
            HtmlParseOutcome.StructureInvalid -> ParseOutcome.Fail(AppErrorCode.IMPORT_STRUCTURE_INVALID)
        }
    }

    private fun parseJson(input: ImportInput): ParseOutcome =
        File(input.privatePath).reader(Charsets.UTF_8).use { reader ->
            when (val outcome = JsonBookmarkParser.parse(reader, ImportLimits.MAX_IMPORT_ITEMS)) {
                is JsonParseOutcome.Parsed -> ParseOutcome.Ok(
                    ParsedImport(
                        format = TransferFileFormat.JSON,
                        fileVersion = outcome.fileVersion,
                        folders = outcome.folders,
                        tags = outcome.tags,
                        bookmarks = outcome.bookmarks,
                        ignoredSemanticMarkerCount = 0,
                    ),
                )
                is JsonParseOutcome.Rejected -> ParseOutcome.Fail(rejectionToCode(outcome.rejection))
            }
        }

    private fun rejectionToCode(rejection: ImportRejection): AppErrorCode = when (rejection) {
        ImportRejection.UNSUPPORTED_FORMAT -> AppErrorCode.IMPORT_UNSUPPORTED
        ImportRejection.FUTURE_VERSION -> AppErrorCode.UNSUPPORTED_SCHEMA
        ImportRejection.TOO_LARGE -> AppErrorCode.IMPORT_TOO_LARGE
        ImportRejection.EMPTY -> AppErrorCode.IMPORT_EMPTY
        ImportRejection.STRUCTURE_INVALID -> AppErrorCode.IMPORT_STRUCTURE_INVALID
    }

    private fun <T> failure(code: AppErrorCode): AppResult<T> = AppResult.Failure(AppError(code))

    private companion object {
        const val MAX_PREPARED = 16
    }
}

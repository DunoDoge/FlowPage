package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CaptureKind
import com.dunodoge.flowpage.core.contracts.CaptureOutcome
import com.dunodoge.flowpage.core.contracts.CaptureRejection
import com.dunodoge.flowpage.core.contracts.CaptureUseCase
import com.dunodoge.flowpage.core.contracts.ExtractionRequest
import com.dunodoge.flowpage.core.contracts.SnapshotWrite
import com.dunodoge.flowpage.core.library.CaptureApplyOutcome
import com.dunodoge.flowpage.core.library.CaptureBookmarkSnapshot
import com.dunodoge.flowpage.core.library.CaptureBookmarkStore
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.SnapshotDocument
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.reader.SnapshotWireWriter

/**
 * Production post-commit capture (design D06 / task 4.5, matrix I12/I13).
 *
 * The bookmark is already saved when capture runs, so every outcome here only enriches derived data and
 * NEVER rolls back the saved bookmark:
 * - [CaptureKind.METADATA]: one generic HTTP fetch of title/description; a fallback title is replaced
 *   only while it is still a fallback (empty/domain/full URL), and an empty summary is filled.
 * - [CaptureKind.ARTICLE]: delegates to the first *verified* [com.dunodoge.flowpage.core.contracts.ExtractionProvider]
 *   for the host; with none registered it returns [CaptureOutcome.Unsupported] and exposes no extraction.
 *
 * The D06 guard applies to both: the write carries [VersionStamp] `expectedVersion` (read at commit) and
 * the target URL identity; a late result after a user edit is [CaptureOutcome.Rejected]`(VERSION_MISMATCH)`
 * and one after a delete is `(BOOKMARK_GONE)`. Offline/timeout is [CaptureOutcome.Pending]; a real fetch
 * error is [CaptureOutcome.Failed]. No fake success is ever produced, and a store read failure propagates
 * as an [AppResult.Failure] (never mislabelled as a guarded race).
 */
class DefaultCaptureUseCase(
    private val store: CaptureBookmarkStore,
    private val metadataFetcher: PageMetadataFetcher,
    private val providers: ExtractionProviderRegistry,
) : CaptureUseCase {

    /** A resolved target: either ready to enrich, or a guarded race that must not be written. */
    private sealed interface Resolved {
        data class Ready(val snapshot: CaptureBookmarkSnapshot) : Resolved
        data class Race(val reason: CaptureRejection) : Resolved
    }

    override suspend fun capture(
        bookmarkId: BookmarkId,
        expectedVersion: VersionStamp,
        kind: CaptureKind,
    ): AppResult<CaptureOutcome> = when (kind) {
        CaptureKind.METADATA -> captureMetadata(bookmarkId, expectedVersion)
        CaptureKind.ARTICLE -> captureArticle(bookmarkId, expectedVersion)
    }

    private suspend fun captureMetadata(
        bookmarkId: BookmarkId,
        expectedVersion: VersionStamp,
    ): AppResult<CaptureOutcome> {
        val target = when (val resolved = resolve(bookmarkId, expectedVersion)) {
            is AppResult.Failure -> return resolved
            is AppResult.Success -> when (val value = resolved.value) {
                is Resolved.Race -> return AppResult.Success(CaptureOutcome.Rejected(value.reason))
                is Resolved.Ready -> value.snapshot
            }
        }
        val metadata = when (val fetched = metadataFetcher.fetch(target.url)) {
            is AppResult.Failure -> return AppResult.Success(classifyError(fetched.error))
            is AppResult.Success -> fetched.value
        }
        val title = metadata.title?.takeIf { it.isNotBlank() }
            ?.takeIf { FallbackTitles.isFallback(target.title, target.url.value) }
        val summary = metadata.description?.takeIf { it.isNotBlank() }
            ?.takeIf { target.summary.isNullOrBlank() }
        return applyWrite(store.applyMetadata(bookmarkId, expectedVersion, title, summary), CaptureKind.METADATA)
    }

    private suspend fun captureArticle(
        bookmarkId: BookmarkId,
        expectedVersion: VersionStamp,
    ): AppResult<CaptureOutcome> {
        val target = when (val resolved = resolve(bookmarkId, expectedVersion)) {
            is AppResult.Failure -> return resolved
            is AppResult.Success -> when (val value = resolved.value) {
                is Resolved.Race -> return AppResult.Success(CaptureOutcome.Rejected(value.reason))
                is Resolved.Ready -> value.snapshot
            }
        }
        val provider = providers.findProvider(target.url)
            ?: return AppResult.Success(CaptureOutcome.Unsupported(AppErrorCode.UNSUPPORTED_SCHEMA))
        val article = when (val extracted = provider.extract(ExtractionRequest(target.url))) {
            is AppResult.Failure -> return AppResult.Success(classifyError(extracted.error))
            is AppResult.Success -> extracted.value
        }
        // URL identity guard: a provider that returns a different page must not be written to this bookmark.
        if (article.sourceUrl != target.url) {
            return AppResult.Success(CaptureOutcome.Rejected(CaptureRejection.VERSION_MISMATCH))
        }
        if (article.plainText.isBlank()) {
            return AppResult.Success(CaptureOutcome.Failed(AppError(AppErrorCode.REMOTE_PROTOCOL_ERROR)))
        }
        val title = article.title?.takeIf { it.isNotBlank() }
            ?.takeIf { FallbackTitles.isFallback(target.title, target.url.value) }
        // Write the structured FLOWPAGE-SNAPSHOT wire (not the raw plain text) so the parser can read it
        // back as ordered paragraph blocks; the body index still receives the plain text for search.
        val content = SnapshotWireWriter.write(
            bookmarkId = bookmarkId,
            title = article.title?.takeIf { it.isNotBlank() },
            plainText = article.plainText,
        )
        val snapshot = SnapshotWrite(
            bookmarkId = bookmarkId,
            formatVersion = SnapshotDocument.CURRENT_SCHEMA_VERSION,
            content = content,
        )
        return applyWrite(
            store.applyArticle(bookmarkId, expectedVersion, snapshot, article.plainText, title),
            CaptureKind.ARTICLE,
        )
    }

    /** Reads the current target and classifies it against [expectedVersion] in one pass. */
    private suspend fun resolve(
        bookmarkId: BookmarkId,
        expectedVersion: VersionStamp,
    ): AppResult<Resolved> = when (val current = store.current(bookmarkId)) {
        is AppResult.Failure -> AppResult.Failure(current.error)
        is AppResult.Success -> {
            val target = current.value
            val resolved = when {
                target == null || target.deleted -> Resolved.Race(CaptureRejection.BOOKMARK_GONE)
                target.version != expectedVersion -> Resolved.Race(CaptureRejection.VERSION_MISMATCH)
                else -> Resolved.Ready(target)
            }
            AppResult.Success(resolved)
        }
    }

    private fun applyWrite(
        result: AppResult<CaptureApplyOutcome>,
        kind: CaptureKind,
    ): AppResult<CaptureOutcome> = when (result) {
        is AppResult.Failure -> result
        is AppResult.Success -> when (val outcome = result.value) {
            is CaptureApplyOutcome.Applied ->
                AppResult.Success(CaptureOutcome.Captured(kind, outcome.updatedVersion))
            is CaptureApplyOutcome.Rejected ->
                AppResult.Success(CaptureOutcome.Rejected(outcome.reason))
        }
    }

    private fun classifyError(error: AppError): CaptureOutcome = when (error.code) {
        AppErrorCode.OFFLINE,
        AppErrorCode.NETWORK_INTERRUPTED,
        AppErrorCode.TIMEOUT,
        AppErrorCode.SERVICE_UNAVAILABLE,
        AppErrorCode.RATE_LIMITED,
        -> CaptureOutcome.Pending

        else -> CaptureOutcome.Failed(error)
    }
}
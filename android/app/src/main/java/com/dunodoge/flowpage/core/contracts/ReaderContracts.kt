package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ImageId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.ReadingPosition
import com.dunodoge.flowpage.core.model.SnapshotDocument
import kotlinx.coroutines.flow.Flow

/**
 * Reader / media / external-open contracts — frozen by collection task 3.5 (design 3.4 / D13–D17).
 *
 * Boundaries enforced by these types:
 * - A snapshot is identified by `snapshotId` + `contentHash` + `schemaVersion` and is complete by
 *   construction ([SnapshotDocument]); incomplete/corrupt/unsupported snapshots surface as an
 *   [ReaderState.Unavailable] (with a [SnapshotUnavailableReason]), never a partial body.
 * - A [ReaderState] always carries the bookmark existence, the snapshot state and a generation so a
 *   late/old result can never overwrite a newer selection (design D12).
 * - Reading position ([ReadingPosition]) is LOCAL-ONLY and never enters any remote DTO/outbox/export.
 * - An unverified external target has NO action: [ExternalContentTarget.NoVerifiedAction] +
 *   [ExternalTargetPolicy.isActionable] express the N row at type level.
 */

/** Why a snapshot cannot be shown (maps to SNAPSHOT_MISSING / SNAPSHOT_CORRUPT / UNSUPPORTED_SCHEMA). */
enum class SnapshotUnavailableReason {
    MISSING,
    CORRUPT,
    UNSUPPORTED_SCHEMA,
}

/** Reader actions that are actually available in a given state; unverified actions are simply absent. */
enum class ReaderAction {
    FETCH_SNAPSHOT,
    OPEN_ORIGINAL,
    OPEN_IN_BROWSER,
}

/** Reader screen state (design D12 / 3.4). Always carries bookmark existence + snapshot state + generation. */
sealed interface ReaderState {

    val bookmarkId: BookmarkId
    val generation: Long

    data class Loading(
        override val bookmarkId: BookmarkId,
        override val generation: Long,
    ) : ReaderState

    data class Content(
        override val bookmarkId: BookmarkId,
        override val generation: Long,
        val document: SnapshotDocument,
        val position: ReadingPosition?,
    ) : ReaderState

    data class NoSnapshot(
        override val bookmarkId: BookmarkId,
        override val generation: Long,
        val availableActions: Set<ReaderAction>,
    ) : ReaderState

    data class Unavailable(
        override val bookmarkId: BookmarkId,
        override val generation: Long,
        val reason: SnapshotUnavailableReason,
    ) : ReaderState

    /** The bookmark no longer exists for ordinary reading (purged / tombstoned). */
    data class Gone(
        override val bookmarkId: BookmarkId,
        override val generation: Long,
    ) : ReaderState
}

/** Reader observation + local position persistence (design 3.4). */
interface ReaderRepository {

    fun observeReader(bookmarkId: BookmarkId): Flow<ReaderState>

    /** Persists the local reading position; never synced. Postcondition: committed locally. */
    suspend fun savePosition(position: ReadingPosition): AppResult<Unit>

    /** Re-fetches the snapshot body for a bookmark; failure leaves the bookmark intact. */
    suspend fun retrySnapshot(bookmarkId: BookmarkId): AppResult<Unit>
}

/** Parses a bounded handle into a complete [SnapshotDocument]; incomplete input fails, never truncates. */
interface SnapshotParser {

    suspend fun parse(handle: SnapshotHandle): AppResult<SnapshotDocument>
}

/** Why an image is unavailable. Kept in the media contract (not the foundation AppErrorCode set). */
enum class MediaErrorKind {
    OFFLINE,
    DECODE_FAILED,
    NOT_FOUND,
}

/** Request to observe one image block. Only visible requests should be created (design D16). */
data class ReaderImageRequest(
    val imageId: ImageId,
    val url: String,
    val ownerBookmarkId: BookmarkId,
)

/** Image display state (design D16): never triggers a download by itself; caller gated by visibility. */
sealed interface ReaderImageState {

    val imageId: ImageId

    data class Loading(override val imageId: ImageId) : ReaderImageState

    data class Cached(override val imageId: ImageId, val localPath: String) : ReaderImageState

    /** Image loading is disabled by the reading setting: hidden placeholder, no download, no viewer. */
    data class Hidden(override val imageId: ImageId) : ReaderImageState

    data class Unavailable(override val imageId: ImageId, val kind: MediaErrorKind) : ReaderImageState
}

/** Image observation + single-image retry (design D16 / 3.4). */
interface ImageRepository {

    fun observeImage(request: ReaderImageRequest): Flow<ReaderImageState>

    suspend fun retry(imageId: ImageId): AppResult<Unit>
}

/** How an external target is delivered (design D17). */
enum class ExternalOpenMode {
    IN_APP_BROWSER,
    CUSTOM_TABS,
    SYSTEM_WEB,
    EXTERNAL_APP,
    EMBEDDED_PLAYER,
}

/**
 * A strongly typed external open target (design D17). `NoVerifiedAction` models an unverified source
 * (capability row N): it has no actionable target, so callers MUST NOT render an open/play action.
 */
sealed interface ExternalContentTarget {

    val url: NormalizedUrl?

    data class HttpLink(override val url: NormalizedUrl) : ExternalContentTarget

    data class OriginalPage(override val url: NormalizedUrl) : ExternalContentTarget

    data class PlayPage(override val url: NormalizedUrl) : ExternalContentTarget

    data class Embedded(override val url: NormalizedUrl, val platform: String) : ExternalContentTarget

    /** Non-HTTP scheme: a real action but MUST require explicit user confirmation before delivery. */
    data class CustomScheme(val schemeUri: String) : ExternalContentTarget {
        override val url: NormalizedUrl? get() = null
    }

    /** An unverified source/platform: no action is available (N). */
    data class NoVerifiedAction(
        override val url: NormalizedUrl?,
        val platform: String?,
    ) : ExternalContentTarget
}

/** Outcome of an external open (design D17). [Unsupported] means the target had no verified action. */
sealed interface ExternalOpenOutcome {

    data class Opened(val mode: ExternalOpenMode) : ExternalOpenOutcome

    data object Cancelled : ExternalOpenOutcome

    data object Unsupported : ExternalOpenOutcome

    data class Failed(val error: AppError) : ExternalOpenOutcome
}

/** Opens a strongly typed external target; unknown schemes require confirmation, failures keep context. */
interface ExternalContentNavigator {

    suspend fun open(target: ExternalContentTarget): AppResult<ExternalOpenOutcome>
}

/** Pure policy: whether a target has any actionable open (false for unverified sources, design D17). */
object ExternalTargetPolicy {

    fun isActionable(target: ExternalContentTarget): Boolean = target !is ExternalContentTarget.NoVerifiedAction
}
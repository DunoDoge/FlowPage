package com.dunodoge.flowpage.core.reader

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ReaderAction
import com.dunodoge.flowpage.core.contracts.ReaderRepository
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.contracts.SnapshotHandle
import com.dunodoge.flowpage.core.contracts.SnapshotParser
import com.dunodoge.flowpage.core.contracts.SnapshotUnavailableReason
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ReadingPosition
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Existence view of one bookmark; a null source emission means the row is gone. [url] is the stored
 * normalized link, needed to decide which body-fetch action is actually available (task 7.3 / R02).
 */
data class BookmarkReadStatus(val deleted: Boolean, val url: String)

/** Narrow read port for bookmark existence/deletion state (Room adapter in the composition root). */
fun interface BookmarkReaderSource {
    fun observeStatus(bookmarkId: BookmarkId): Flow<BookmarkReadStatus?>
}

/**
 * Narrow capability port: whether a VERIFIED extraction provider can fetch the body of [url] (task 7.3 /
 * R02 / R27). Only a verified provider covering the host answers true; an unregistered or unverified
 * source answers false, so the reader never offers a fetch action it cannot honour.
 */
fun interface ReaderCapabilitySource {
    fun canFetch(url: String): Boolean
}

/** Snapshot availability of a bookmark, independent of whether the file is readable. */
enum class SnapshotMetaStatus { ABSENT, MISSING, CORRUPT, AVAILABLE }

/** Narrow read port for a bookmark's snapshot metadata plus a fresh, re-verifying open. */
interface SnapshotReaderSource {
    fun observeMeta(bookmarkId: BookmarkId): Flow<SnapshotMetaStatus>
    suspend fun open(bookmarkId: BookmarkId): AppResult<SnapshotHandle>
}

/** Reads the stored (raw, fully-anchored) local reading position. */
fun interface PositionReader {
    suspend fun get(bookmarkId: BookmarkId): ReadingPosition?
}

/** Persists a local reading position; never synced (R10). */
fun interface PositionWriter {
    suspend fun save(position: ReadingPosition): AppResult<Unit>
}

/**
 * Production [ReaderRepository] (design D12 / D15, task 7.2, matrix R05/R08/R09/R10/R11).
 *
 * [observeReader] combines the bookmark-existence stream with the snapshot-meta stream and resolves the
 * current state via [flatMapLatest]; every emitted state carries a strictly increasing per-bookmark
 * [ReaderState.generation] so a late parse of an old selection can never overwrite a newer one (R05).
 * [ReaderState.Content.position] is the RAW stored [ReadingPosition] — anchor resolution is the
 * [ReadingPositionResolver]'s job, so the repository never drops the anchors here.
 *
 * The repository holds no network or outbox dependency: [savePosition] only forwards to the local
 * [PositionWriter] (R10) and [retrySnapshot] re-opens + re-parses locally, never touching a remote (R11;
 * the actual body fetch is [ArticleFetchUseCase]). [ReaderState.NoSnapshot.availableActions] is derived
 * per bookmark from [ReaderCapabilitySource]: [ReaderAction.OPEN_ORIGINAL] is always valid (every bookmark
 * has a URL) while [ReaderAction.FETCH_SNAPSHOT] appears only when a verified provider covers the host,
 * so an unregistered source never shows an extraction entry (R02 / R27).
 */
class DefaultReaderRepository(
    private val bookmarkSource: BookmarkReaderSource,
    private val capabilities: ReaderCapabilitySource,
    private val snapshotSource: SnapshotReaderSource,
    private val parser: SnapshotParser,
    private val positionReader: PositionReader,
    private val positionWriter: PositionWriter,
) : ReaderRepository {

    private val generations = ConcurrentHashMap<BookmarkId, AtomicLong>()

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeReader(bookmarkId: BookmarkId): Flow<ReaderState> =
        combine(
            bookmarkSource.observeStatus(bookmarkId),
            snapshotSource.observeMeta(bookmarkId),
        ) { status, meta -> status to meta }
            .flatMapLatest { (status, meta) ->
                flow {
                    val generation = nextGeneration(bookmarkId)
                    emit(resolveState(bookmarkId, generation, status, meta))
                }
            }

    override suspend fun savePosition(position: ReadingPosition): AppResult<Unit> =
        positionWriter.save(position)

    override suspend fun retrySnapshot(bookmarkId: BookmarkId): AppResult<Unit> =
        when (val opened = snapshotSource.open(bookmarkId)) {
            is AppResult.Failure -> AppResult.Failure(opened.error)
            is AppResult.Success -> when (val parsed = parser.parse(opened.value)) {
                is AppResult.Failure -> AppResult.Failure(parsed.error)
                is AppResult.Success -> AppResult.Success(Unit)
            }
        }

    private fun nextGeneration(bookmarkId: BookmarkId): Long =
        generations.computeIfAbsent(bookmarkId) { AtomicLong(0) }.incrementAndGet()

    private suspend fun resolveState(
        bookmarkId: BookmarkId,
        generation: Long,
        status: BookmarkReadStatus?,
        meta: SnapshotMetaStatus,
    ): ReaderState {
        if (status == null || status.deleted) return ReaderState.Gone(bookmarkId, generation)
        val url = status.url
        return when (meta) {
            SnapshotMetaStatus.ABSENT,
            SnapshotMetaStatus.MISSING,
            -> ReaderState.NoSnapshot(bookmarkId, generation, noSnapshotActions(url))

            SnapshotMetaStatus.CORRUPT ->
                ReaderState.Unavailable(bookmarkId, generation, SnapshotUnavailableReason.CORRUPT)

            SnapshotMetaStatus.AVAILABLE -> when (val opened = snapshotSource.open(bookmarkId)) {
                is AppResult.Failure -> unavailableFor(bookmarkId, generation, opened.error.code, url)
                is AppResult.Success -> when (val parsed = parser.parse(opened.value)) {
                    is AppResult.Failure -> unavailableFor(bookmarkId, generation, parsed.error.code, url)
                    is AppResult.Success -> ReaderState.Content(
                        bookmarkId = bookmarkId,
                        generation = generation,
                        document = parsed.value,
                        position = positionReader.get(bookmarkId),
                    )
                }
            }
        }
    }

    /** Maps a snapshot open/parse error into the reader state matrix (missing → empty, else unavailable). */
    private fun unavailableFor(
        bookmarkId: BookmarkId,
        generation: Long,
        code: AppErrorCode,
        url: String,
    ): ReaderState =
        when (code) {
            AppErrorCode.SNAPSHOT_MISSING ->
                ReaderState.NoSnapshot(bookmarkId, generation, noSnapshotActions(url))

            AppErrorCode.UNSUPPORTED_SCHEMA ->
                ReaderState.Unavailable(bookmarkId, generation, SnapshotUnavailableReason.UNSUPPORTED_SCHEMA)

            else -> ReaderState.Unavailable(bookmarkId, generation, SnapshotUnavailableReason.CORRUPT)
        }

    /** Empty-body actions for [url]: original page always, fetch only where a verified provider exists. */
    private fun noSnapshotActions(url: String): Set<ReaderAction> =
        if (capabilities.canFetch(url)) {
            setOf(ReaderAction.OPEN_ORIGINAL, ReaderAction.FETCH_SNAPSHOT)
        } else {
            setOf(ReaderAction.OPEN_ORIGINAL)
        }
}
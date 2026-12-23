package com.dunodoge.flowpage.core.reader

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ReadingPosition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/**
 * Per-bookmark debounced reading-position saver (design D15 / R08). Rapid scroll events call [record];
 * only the last position for each bookmark is written after [debounceMillis], and a newer record for the
 * same bookmark cancels the previous pending write. [flush] writes the latest pending position
 * immediately (use on onStop / explicit exit).
 *
 * Positions are keyed by [BookmarkId] so two articles never overwrite each other. This is LOCAL-ONLY:
 * [save] is the only side effect and callers wire it to the local repository (R10).
 */
class ReadingPositionRecorder(
    private val scope: CoroutineScope,
    private val debounceMillis: Long = DEFAULT_DEBOUNCE_MILLIS,
    private val save: suspend (ReadingPosition) -> AppResult<Unit>,
) {

    private val lock = Any()
    private val jobs = HashMap<BookmarkId, Job>()
    private val pending = LinkedHashMap<BookmarkId, ReadingPosition>()

    /** Records the latest position for its bookmark, resetting that bookmark's debounce timer. */
    fun record(position: ReadingPosition) {
        synchronized(lock) {
            pending[position.bookmarkId] = position
            jobs.remove(position.bookmarkId)?.cancel()
            jobs[position.bookmarkId] = scope.launch {
                delay(debounceMillis)
                val currentJob = coroutineContext[Job]
                val toSave = synchronized(lock) {
                    // Only clear if our job is still the active one; a newer record must win.
                    if (jobs[position.bookmarkId] === currentJob) {
                        jobs.remove(position.bookmarkId)
                        pending.remove(position.bookmarkId)
                    } else {
                        null
                    }
                }
                if (toSave != null) save(toSave)
            }
        }
    }

    /** Immediately persists every still-pending position (cancelling the pending debounce timers). */
    suspend fun flush() {
        val toSave = synchronized(lock) {
            jobs.values.forEach { it.cancel() }
            jobs.clear()
            val snapshot = pending.values.toList()
            pending.clear()
            snapshot
        }
        for (position in toSave) save(position)
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MILLIS: Long = 500L
    }
}
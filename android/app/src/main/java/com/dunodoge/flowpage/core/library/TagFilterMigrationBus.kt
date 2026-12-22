package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.contracts.TagFilterMigration
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Lightweight in-process bus carrying tag-filter migration directives (task 6.7 / L20). The Organizer emits
 * when a merge (or rename) retargets the currently-filtering tag; the collection ViewModel collects and
 * applies it to its persisted query via [com.dunodoge.flowpage.core.contracts.LibraryQueryReducer.onTagMerged]
 * so an active tag filter never silently becomes empty. Production uses [shared]; tests inject their own
 * instance so they stay isolated from one another.
 */
class TagFilterMigrationBus {

    private val _events = MutableSharedFlow<TagFilterMigration>(
        replay = 1,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<TagFilterMigration> = _events.asSharedFlow()

    fun emit(migration: TagFilterMigration) {
        _events.tryEmit(migration)
    }

    companion object {
        val shared: TagFilterMigrationBus by lazy { TagFilterMigrationBus() }
    }
}
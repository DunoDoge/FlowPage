package com.dunodoge.flowpage.core.library

/** Write provenance (design D10). Drives the outbox policy: only local user writes enqueue sync intent. */
internal enum class WriteSource {
    LOCAL_USER,
    REMOTE_SYNC,
    RESTORE,
    PURGE,
}
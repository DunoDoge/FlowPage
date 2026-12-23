package com.dunodoge.flowpage.core.transfer

/**
 * A tiny, thread-safe holder for the single import URI currently being prepared (task 9.5).
 *
 * The frozen [com.dunodoge.flowpage.core.contracts.TransferUseCases.prepareImport] cannot carry a URI,
 * so the SAF gateway resolves the actual stream lazily via a `uriProvider`. The UI writes the selected
 * URI here immediately before calling prepare; the gateway reads it during the bounded private copy.
 * Only a `String` is stored so this stays a plain, JVM-testable class (no Android dependency).
 */
class ImportSourceHolder {

    @Volatile
    private var pendingUri: String? = null

    fun set(uriString: String?) {
        synchronized(this) { pendingUri = uriString }
    }

    fun peek(): String? = pendingUri

    fun take(): String? = synchronized(this) {
        val value = pendingUri
        pendingUri = null
        value
    }

    fun clear() = set(null)
}
package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.model.ConnectionId

/**
 * Maps the sync engine's verified-connection gate ([SyncConnectionStore.cachedActiveId]) to the
 * connection ids that a local user write must enqueue outbox intents for.
 *
 * Only a verified, active connection is authorized; an unconfigured/unverified app (null gate) yields
 * an empty list so a save produces no remote work. Extracted as a pure function so the composition-root
 * wiring in `com.dunodoge.flowpage.app.AppContainer` is verifiable in a plain JVM unit test — the
 * coordinator that consumes it needs Room and is covered separately by instrumented tests.
 */
fun authorizedConnectionsFor(cachedActiveId: ConnectionId?): List<ConnectionId> =
    cachedActiveId?.let { listOf(it) } ?: emptyList()
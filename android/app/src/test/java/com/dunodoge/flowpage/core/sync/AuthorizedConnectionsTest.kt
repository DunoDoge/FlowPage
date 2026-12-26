package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.model.ConnectionId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the composition-root outbox gate: only a verified active connection authorizes local
 * writes to enqueue sync intents. An unconfigured/unverified app (null gate) must authorize nothing
 * so a save enqueues no remote work.
 */
class AuthorizedConnectionsTest {

    @Test
    fun nullGateAuthorizesNoConnection() {
        assertTrue(authorizedConnectionsFor(null).isEmpty())
    }

    @Test
    fun verifiedActiveConnectionIsTheOnlyAuthorizedTarget() {
        val id = ConnectionId("verified-conn")
        assertEquals(listOf(id), authorizedConnectionsFor(id))
    }
}
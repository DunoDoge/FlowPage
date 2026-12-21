package com.dunodoge.flowpage.feature.permission

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Action -> permission -> degrade" tests (task 5.5). */
class PermissionGatewayTest {

    @Test
    fun foundationDeclaresNoRuntimePermissions() {
        val gateway = PermissionGateway.foundation()
        for (action in AppAction.values()) {
            assertTrue("foundation must not require permission for $action", gateway.requiredFor(action).isEmpty())
            assertEquals(
                PermissionDecision.Allowed,
                gateway.evaluate(action) { false },
            )
        }
    }

    @Test
    fun denialDegradesOnlyTheDirectAction() {
        val permission = AppPermission("android.permission.EXAMPLE")
        val gateway = PermissionGateway(mapOf(AppAction.SHARE_OUT to listOf(permission)))

        val denied = gateway.evaluate(AppAction.SHARE_OUT) { false }
        assertTrue(denied is PermissionDecision.Degraded)
        assertEquals(AppAction.SHARE_OUT, (denied as PermissionDecision.Degraded).action)
        assertEquals(listOf(permission), denied.denied)

        // An unrelated action is unaffected by the denied permission.
        assertEquals(PermissionDecision.Allowed, gateway.evaluate(AppAction.SYNC_MANUAL) { false })
    }

    @Test
    fun grantingThePermissionAllowsTheAction() {
        val permission = AppPermission("android.permission.EXAMPLE")
        val gateway = PermissionGateway(mapOf(AppAction.SHARE_OUT to listOf(permission)))
        assertEquals(PermissionDecision.Allowed, gateway.evaluate(AppAction.SHARE_OUT) { true })
    }
}
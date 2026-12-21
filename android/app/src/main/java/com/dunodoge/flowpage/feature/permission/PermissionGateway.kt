package com.dunodoge.flowpage.feature.permission

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind

/** A single runtime permission, named by its platform permission string. */
@JvmInline
value class AppPermission(val value: String)

/** The user-visible operations that *may* need a runtime permission. */
enum class AppAction {
    RECEIVE_SHARE,
    SHARE_OUT,
    SYNC_MANUAL,
}

/** Result of evaluating an action's permissions: allowed, or degraded only for the direct action. */
sealed interface PermissionDecision {
    data object Allowed : PermissionDecision

    data class Degraded(val action: AppAction, val denied: List<AppPermission>) : PermissionDecision
}

/**
 * "Action -> permission -> deny-degrade" gateway (design D05 / task 5.5).
 *
 * Permissions are requested per action, never at launch. For the first version the core flows declare
 * no non-essential runtime permissions, so [foundation] holds an empty requirement map for every
 * action and always returns [PermissionDecision.Allowed]. When a future action does need a permission,
 * a requirement is registered here and a denial degrades *only* that action (the caller hides or
 * explains just that capability); local browsing and unrelated sync stay available. The requirement
 * map is injectable so the degrade path is unit-testable without a device.
 */
class PermissionGateway(
    private val requirements: Map<AppAction, List<AppPermission>> = emptyMap(),
) {

    fun requiredFor(action: AppAction): List<AppPermission> = requirements[action].orEmpty()

    fun evaluate(action: AppAction, isGranted: (AppPermission) -> Boolean): PermissionDecision {
        val denied = requiredFor(action).filterNot(isGranted)
        return if (denied.isEmpty()) {
            PermissionDecision.Allowed
        } else {
            PermissionDecision.Degraded(action = action, denied = denied)
        }
    }

    companion object {
        /** First version: no non-essential runtime permissions are requested. */
        fun foundation(): PermissionGateway = PermissionGateway(emptyMap())
    }
}

/** Visible, non-blocking notice shown only for the directly affected action after a denial. */
@Composable
fun PermissionDegradedBanner(
    decision: PermissionDecision.Degraded,
    onRequestAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FeedbackBanner(
        kind = FeedbackKind.WARNING,
        message = "该操作所需的权限被拒绝，仅停用相关功能，其余本地功能仍可用。",
        modifier = modifier,
        actionLabel = "重新授权",
        onAction = onRequestAgain,
    )
}
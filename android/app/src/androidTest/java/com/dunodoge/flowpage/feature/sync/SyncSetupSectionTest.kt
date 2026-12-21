package com.dunodoge.flowpage.feature.sync

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.SyncConnection
import com.dunodoge.flowpage.core.model.SyncProvider
import com.dunodoge.flowpage.core.sync.VerificationStatus
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Compose UI coverage for the sync setup surface (tasks 9.3/9.4 + 16.1 end-to-end wiring): fields,
 * verify button, classified result, the honest E2EE boundary notice, the default-off snapshot
 * toggle, and the connection list render with hoisted state.
 */
class SyncSetupSectionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun rendersFieldsE2eeNoticeAndClassifiedResult() {
        var snapshotToggled: Boolean? = null
        composeRule.setContent {
            FlowPageTheme {
                SyncSetupSection(
                    endpoint = "https://dav.jianguoyun.com/dav/",
                    account = "alice@example.com",
                    password = "",
                    verifying = false,
                    status = VerificationStatus.SUCCESS,
                    connections = listOf(
                        SyncConnection(
                            id = ConnectionId("c1"),
                            provider = SyncProvider.JIANGUO_WEBDAV,
                            endpoint = "https://dav.jianguoyun.com/dav/",
                            account = "alice@example.com",
                            credentialAlias = "c1",
                            verifiedAt = 1_000L,
                        ),
                    ),
                    snapshotEnabled = false,
                    onEndpointChange = {},
                    onAccountChange = {},
                    onPasswordChange = {},
                    onVerify = {},
                    onSnapshotToggle = { snapshotToggled = it },
                )
            }
        }

        composeRule.onNodeWithText("同步配置（坚果云 WebDAV）").assertIsDisplayed()
        composeRule.onNodeWithText("服务地址（https://…）").assertIsDisplayed()
        composeRule.onNodeWithText("验证并保存").assertIsDisplayed()
        composeRule.onNodeWithText("已验证，连接可用").assertIsDisplayed()
        composeRule.onNodeWithText(e2eeBoundaryNotice()).assertIsDisplayed()
        composeRule.onNodeWithText("同步正文快照").assertIsDisplayed()
        composeRule.onNodeWithText(connectionLine(
            SyncConnection(
                id = ConnectionId("c1"),
                provider = SyncProvider.JIANGUO_WEBDAV,
                endpoint = "https://dav.jianguoyun.com/dav/",
                account = "alice@example.com",
                credentialAlias = "c1",
                verifiedAt = 1_000L,
            ),
        )).assertIsDisplayed()

        composeRule.onNode(isToggleable()).performClick()
        assertEquals(true, snapshotToggled)
    }
}
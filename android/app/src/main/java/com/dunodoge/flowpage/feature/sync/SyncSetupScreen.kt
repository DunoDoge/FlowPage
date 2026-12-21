package com.dunodoge.flowpage.feature.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.model.SyncConnection
import com.dunodoge.flowpage.core.sync.VerificationStatus

/**
 * Sync setup section (task 9.3/9.4): endpoint/account/app-password entry + verify, classified result,
 * the E2EE boundary notice, snapshot toggle (default off) and the connection list. State is hoisted so
 * this is fully testable; the password field never echoes and is not retained by the UI.
 */
@Composable
fun SyncSetupSection(
    endpoint: String,
    account: String,
    password: String,
    verifying: Boolean,
    status: VerificationStatus?,
    connections: List<SyncConnection>,
    snapshotEnabled: Boolean,
    onEndpointChange: (String) -> Unit,
    onAccountChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onVerify: () -> Unit,
    onSnapshotToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth().padding(AppTheme.spacing.lg), verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm)) {
        Text("同步配置（坚果云 WebDAV）")
        OutlinedTextField(value = endpoint, onValueChange = onEndpointChange, label = { Text("服务地址（https://…）") }, singleLine = true)
        OutlinedTextField(value = account, onValueChange = onAccountChange, label = { Text("账号") }, singleLine = true)
        OutlinedTextField(
            value = password,
            onValueChange = onPasswordChange,
            label = { Text("应用密码") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )
        Button(onClick = onVerify, enabled = !verifying) { Text(if (verifying) "验证中…" else "验证并保存") }
        if (status != null) {
            Text(verificationStatusLabel(status))
        }
        Text(e2eeBoundaryNotice())
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("同步正文快照")
            Switch(checked = snapshotEnabled, onCheckedChange = onSnapshotToggle)
        }
        Text(snapshotSyncNotice())
        Text(connectionSwitchNotice())
        if (connections.isNotEmpty()) {
            Text("已配置连接：")
            connections.forEach { connection -> Text(connectionLine(connection)) }
        }
    }
}
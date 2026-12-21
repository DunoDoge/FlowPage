package com.dunodoge.flowpage.feature.sync

import com.dunodoge.flowpage.core.model.SyncConnection
import com.dunodoge.flowpage.core.sync.VerificationStatus

/** Pure, unit-testable presentation for the sync setup flow (task 9.3/9.4). */
fun verificationStatusLabel(status: VerificationStatus): String = when (status) {
    VerificationStatus.SUCCESS -> "已验证，连接可用"
    VerificationStatus.UNREACHABLE -> "无法连接服务器（网络或地址不可达）"
    VerificationStatus.INVALID_CREDENTIALS -> "账号或应用密码无效"
    VerificationStatus.PERMISSION_DENIED -> "权限不足"
    VerificationStatus.PROTOCOL_ERROR -> "协议错误（地址需为 HTTPS 的 WebDAV 根）"
}

/**
 * E2EE boundary: transport/credential protection is NOT content end-to-end encryption. The server can
 * read synced metadata; we must not mislead users into believing otherwise.
 */
fun e2eeBoundaryNotice(): String =
    "传输经 HTTPS 保护，凭据以系统 Keystore 加密保存；这不等于内容端到端加密（E2EE）——" +
        "服务器仍可读取你同步的元数据（如标题、链接、标签）。"

/** Snapshot sync is off by default and must be enabled explicitly per connection. */
fun snapshotSyncNotice(): String =
    "正文快照同步默认关闭，需按连接显式开启；开启后才会额外传输正文快照（阅读位置始终不同步）。"

/** Connection switch/authorization hint (B-07): switching keeps old queues isolated and re-verifies. */
fun connectionSwitchNotice(): String =
    "切换或新增账号会保留各连接各自的待同步队列（互不串用）；新连接需重新验证授权后才开始对账。"

fun connectionLine(connection: SyncConnection): String {
    val verified = if (connection.verifiedAt != null) "已验证" else "未验证"
    return "${connection.endpoint} · ${connection.account} · $verified"
}
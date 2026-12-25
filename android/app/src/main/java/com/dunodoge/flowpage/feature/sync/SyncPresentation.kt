package com.dunodoge.flowpage.feature.sync

import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncUiState
import com.dunodoge.flowpage.core.model.SyncResultKind
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Pure, unit-testable presentation helpers for the sync destination. */
fun syncStateLabel(state: SyncUiState): String = when (state) {
    SyncUiState.UNCONFIGURED -> "未配置同步"
    SyncUiState.OFFLINE -> "离线，稍后自动重试"
    SyncUiState.IDLE -> "空闲"
    SyncUiState.SYNCING -> "正在同步…"
    SyncUiState.PARTIAL -> "部分完成，仍有待处理项"
    SyncUiState.AUTH_FAILED -> "认证失败，请重新连接"
    SyncUiState.RATE_LIMITED -> "被限流，已降低同步速度"
    SyncUiState.SERVICE_ERROR -> "服务异常，请稍后重试"
}

/**
 * Truthful counts summary. Never renders pending/conflict/failed as success; an all-zero run is the
 * only case described as fully successful.
 */
fun syncCountsSummary(result: SyncRunResult?): String {
    if (result == null) return "尚未同步"
    val pending = result.pending + result.conflicts + result.failed
    return if (pending == 0) {
        "成功 ${result.succeeded} · 待处理 0 · 冲突 0 · 失败 0"
    } else {
        "成功 ${result.succeeded} · 待处理 ${result.pending} · 冲突 ${result.conflicts} · 失败 ${result.failed}"
    }
}

/** Localized "last synced" label; `null` means no completed attempt has been recorded yet. */
fun recentSyncLabel(epochMillis: Long?, zone: ZoneId = ZoneId.systemDefault()): String {
    if (epochMillis == null) return "尚未同步"
    val formatted = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        .withZone(zone)
        .format(Instant.ofEpochMilli(epochMillis))
    return "最近同步：$formatted"
}

/** Localized label for the persisted result kind of the last completed sync attempt. */
fun syncResultKindLabel(kind: SyncResultKind?): String = when (kind) {
    null -> "无"
    SyncResultKind.SUCCESS -> "成功"
    SyncResultKind.PARTIAL -> "部分完成"
    SyncResultKind.PENDING -> "有待处理项"
    SyncResultKind.CONFLICT -> "存在冲突"
    SyncResultKind.AUTH_FAILED -> "认证失败"
    SyncResultKind.RATE_LIMITED -> "被限流"
    SyncResultKind.SERVICE_ERROR -> "服务异常"
    SyncResultKind.OFFLINE -> "离线"
    SyncResultKind.CANCELLED -> "已取消"
    SyncResultKind.FAILED -> "失败"
}
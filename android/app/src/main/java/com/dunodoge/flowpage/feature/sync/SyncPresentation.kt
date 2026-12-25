package com.dunodoge.flowpage.feature.sync

import com.dunodoge.flowpage.core.contracts.SyncCounts
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncUiState
import com.dunodoge.flowpage.core.model.SyncResultKind
import com.dunodoge.flowpage.core.sync.SyncLocalErrors
import com.dunodoge.flowpage.core.sync.SyncStatus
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

/** The four-bucket counts carried by a completed run. */
fun SyncRunResult.toCounts(): SyncCounts = SyncCounts(
    succeeded = succeeded,
    pending = pending,
    conflicts = conflicts,
    failed = failed,
    contentTransferRequests = contentTransferRequests,
    errors = errors,
)

/** The persisted four-bucket counts, or `null` when no completed attempt has been recorded yet. */
fun SyncStatus.recordedCountsOrNull(): SyncCounts? =
    if (lastCompletedAtEpochMillis == null) {
        null
    } else {
        SyncCounts(succeeded = succeeded, pending = pending, conflicts = conflicts, failed = failed)
    }

/** Truthful counts summary for an in-memory run result; `null` means "no run this session". */
fun syncCountsSummary(result: SyncRunResult?): String = syncCountsSummary(result?.toCounts())

/**
 * Truthful counts summary. Never renders pending/conflict/failed as success; an all-zero run is the
 * only case described as fully successful, and a `null` counts value (no completed run) is "尚未同步".
 */
fun syncCountsSummary(counts: SyncCounts?): String {
    if (counts == null) return "尚未同步"
    val leftover = counts.pending + counts.conflicts + counts.failed
    return if (leftover == 0) {
        "成功 ${counts.succeeded} · 待处理 0 · 冲突 0 · 失败 0"
    } else {
        "成功 ${counts.succeeded} · 待处理 ${counts.pending} · 冲突 ${counts.conflicts} · 失败 ${counts.failed}"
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

/** Distinct notice for a local write failure (M2). Shown without changing the closed SyncUiState set. */
const val LOCAL_WRITE_ERROR_NOTICE: String = "本地保存失败，请重试。"

/**
 * Whether the last sync hit a local-write-class error, from either the current session result or the
 * persisted status (so the notice survives a process restart, M2). Remote/network failures are excluded.
 */
fun syncHasLocalError(lastResult: SyncRunResult?, status: SyncStatus): Boolean =
    status.hasLocalError || lastResult?.errors?.keys?.any { SyncLocalErrors.isLocal(it) } == true
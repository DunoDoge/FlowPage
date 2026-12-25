package com.dunodoge.flowpage.feature.sync

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncUiState
import com.dunodoge.flowpage.core.model.AppErrorCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 同步页纯展示函数测试（T22/T30）：8 类状态标签、5 类错误文案与计数摘要互不混淆。 */
class SyncPresentationTest {

    @Test
    fun allEightSyncStatesHaveExactDistinctLabels() {
        val expected = mapOf(
            SyncUiState.UNCONFIGURED to "未配置同步",
            SyncUiState.OFFLINE to "离线，联网后可重试",
            SyncUiState.IDLE to "空闲",
            SyncUiState.SYNCING to "正在同步…",
            SyncUiState.PARTIAL to "部分完成，仍有待处理项",
            SyncUiState.AUTH_FAILED to "认证失败，请重新连接",
            SyncUiState.RATE_LIMITED to "被限流，已降低同步速度",
            SyncUiState.SERVICE_ERROR to "服务异常，请稍后重试",
        )
        assertEquals(8, SyncUiState.values().size)
        assertEquals(expected.keys, SyncUiState.values().toSet())
        for ((state, label) in expected) {
            assertEquals(label, syncStateLabel(state))
        }
        assertEquals(8, SyncUiState.values().map { syncStateLabel(it) }.toSet().size)
    }

    @Test
    fun fiveSyncErrorCodesHaveNonBlankDistinctUserMessages() {
        val codes = listOf(
            AppErrorCode.OFFLINE,
            AppErrorCode.AUTHENTICATION_FAILED,
            AppErrorCode.RATE_LIMITED,
            AppErrorCode.SERVICE_UNAVAILABLE,
            AppErrorCode.LOCAL_WRITE_FAILED,
        )
        val messages = codes.map { code -> AppError(code, OperationKind.SYNC).userMessage }
        messages.forEach { message -> assertTrue(message.isNotBlank()) }
        assertEquals(5, messages.toSet().size)
    }

    @Test
    fun countsSummaryNeverShowsAllSuccessWhenLeftoversExistAndNullMeansNeverSynced() {
        val allSuccess = syncCountsSummary(SyncRunResult(succeeded = 1, pending = 0, conflicts = 0, failed = 0))
        val pendingText = syncCountsSummary(SyncRunResult(succeeded = 1, pending = 2, conflicts = 0, failed = 0))
        val conflictText = syncCountsSummary(SyncRunResult(succeeded = 1, pending = 0, conflicts = 3, failed = 0))
        val failedText = syncCountsSummary(SyncRunResult(succeeded = 1, pending = 0, conflicts = 0, failed = 4))

        assertEquals("成功 1 · 待处理 2 · 冲突 0 · 失败 0", pendingText)
        assertEquals("成功 1 · 待处理 0 · 冲突 3 · 失败 0", conflictText)
        assertEquals("成功 1 · 待处理 0 · 冲突 0 · 失败 4", failedText)
        assertNotEquals(allSuccess, pendingText)
        assertNotEquals(allSuccess, conflictText)
        assertNotEquals(allSuccess, failedText)
        assertEquals("尚未同步", syncCountsSummary(null as SyncRunResult?))
    }
}

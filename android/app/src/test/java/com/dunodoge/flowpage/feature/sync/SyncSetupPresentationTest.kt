package com.dunodoge.flowpage.feature.sync

import com.dunodoge.flowpage.core.sync.VerificationStatus

import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure presentation checks for the sync setup flow (task 9.3/9.4). */
class SyncSetupPresentationTest {

    @Test
    fun everyVerificationStatusHasDistinctNonEmptyLabel() {
        val labels = VerificationStatus.values().map { verificationStatusLabel(it) }
        assertTrue(labels.all { it.isNotBlank() })
        assertEquals(labels.size, labels.toSet().size)
    }

    @Test
    fun e2eeNoticeStatesItIsNotEndToEndEncryption() {
        val notice = e2eeBoundaryNotice()
        assertTrue(notice.contains("E2EE"))
        assertTrue(notice.contains("不等于"))
    }

    @Test
    fun snapshotNoticeStatesDefaultOff() {
        assertTrue(snapshotSyncNotice().contains("默认关闭"))
    }

    private fun assertEquals(expected: Int, actual: Int) = org.junit.Assert.assertEquals(expected.toLong(), actual.toLong())
}
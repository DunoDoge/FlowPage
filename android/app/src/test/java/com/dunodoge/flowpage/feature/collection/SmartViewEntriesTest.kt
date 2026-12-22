package com.dunodoge.flowpage.feature.collection

import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryViewCounts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure checks for the library sidebar's smart-view projection (product IA / L05). */
class SmartViewEntriesTest {

    @Test
    fun mapsEveryClosedFilterToItsLabelAndLiveCount() {
        val entries = smartViewEntries(LibraryViewCounts(all = 10, unread = 3, starred = 2, archived = 1, trash = 4))

        assertEquals(
            listOf(
                LibraryFilter.ALL,
                LibraryFilter.UNREAD,
                LibraryFilter.STARRED,
                LibraryFilter.ARCHIVED,
                LibraryFilter.TRASH,
            ),
            entries.map { it.filter },
        )
        assertEquals(listOf("全部", "未读", "星标", "归档", "回收站"), entries.map { it.label })
        assertEquals(listOf(10, 3, 2, 1, 4), entries.map { it.count })
    }

    @Test
    fun nullCountsKeepLabelsWithNullCounts() {
        val entries = smartViewEntries(null)

        assertEquals(5, entries.size)
        assertEquals("全部", entries.first().label)
        entries.forEach { assertNull(it.count) }
    }
}
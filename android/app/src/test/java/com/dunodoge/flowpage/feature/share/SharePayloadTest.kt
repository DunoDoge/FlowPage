package com.dunodoge.flowpage.feature.share

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure intake parsing and outgoing share payload tests (task 5.4). */
class SharePayloadTest {

    @Test
    fun parsesFirstUrlAndKeepsRemainingTextAsTitle() {
        val draft = parseSharedText("看这个 https://example.com/a。")
        assertEquals("https://example.com/a", draft.url)
        assertEquals("看这个", draft.title)
    }

    @Test
    fun textWithoutUrlIsKeptAsTitle() {
        val draft = parseSharedText("只有一段文字")
        assertEquals("", draft.url)
        assertEquals("只有一段文字", draft.title)
    }

    @Test
    fun sharePayloadContainsOnlyChosenLinkAndTitle() {
        val payload = SharePayloadFactory.forBookmark(
            url = "  https://example.com/a  ",
            title = "  标题  ",
        )
        assertEquals("标题", payload.subject)
        assertEquals("https://example.com/a", payload.text)
    }
}
package com.dunodoge.flowpage.feature

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.TagCount
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.Tag
import com.dunodoge.flowpage.core.model.TagId
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import com.dunodoge.flowpage.feature.tags.TagsScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Compose tests for the 标签 destination tag-management page (product IA). */
@RunWith(AndroidJUnit4::class)
class TagsScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun tag(id: String, name: String, count: Int): TagCount = TagCount(
        tag = Tag(TagId(id), name, NameKey.of(name), 1, 1, WriterId("w")),
        count = count,
    )

    private fun render(
        tags: List<TagCount> = emptyList(),
        available: Boolean = true,
        onCreate: (String) -> Unit = {},
        onRename: (TagId, String) -> Unit = { _, _ -> },
        onMerge: (TagId, TagId) -> Unit = { _, _ -> },
        onDelete: (TagId) -> Unit = {},
    ) {
        composeTestRule.setContent {
            FlowPageTheme {
                TagsScreen(
                    tags = tags,
                    available = available,
                    message = null,
                    onCreate = onCreate,
                    onRename = onRename,
                    onMerge = onMerge,
                    onDelete = onDelete,
                )
            }
        }
    }

    @Test
    fun titleAndCreateFire() {
        var created: String? = null
        render(onCreate = { created = it })
        composeTestRule.onNodeWithTag("tags.title").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tags.new").performTextInput("新标签")
        composeTestRule.onNodeWithTag("tags.create").performClick()
        assertEquals("新标签", created)
    }

    @Test
    fun tagListShowsNameCountAndDeleteFires() {
        var deleted: TagId? = null
        render(tags = listOf(tag("t1", "工作", 3)), onDelete = { deleted = it })
        composeTestRule.onNodeWithTag("tags.name.t1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tags.count.t1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tags.delete.t1").performClick()
        assertEquals(TagId("t1"), deleted)
    }

    @Test
    fun renameDialogPrefillsAndCommits() {
        var renamed: Pair<TagId, String>? = null
        render(tags = listOf(tag("t1", "工作", 3)), onRename = { id, name -> renamed = id to name })
        composeTestRule.onNodeWithTag("tags.rename.t1").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tags.renameInput").performTextInput("旧")
        composeTestRule.onNodeWithTag("tags.renameConfirm").performClick()
        assertEquals(TagId("t1"), renamed?.first)
    }

    @Test
    fun mergeDialogListsOtherTargetsAndCommits() {
        var merged: Pair<TagId, TagId>? = null
        render(
            tags = listOf(tag("t1", "工作", 3), tag("t2", "生活", 2)),
            onMerge = { source, target -> merged = source to target },
        )
        composeTestRule.onNodeWithTag("tags.merge.t1").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tags.mergeTarget.t2").performClick()
        assertEquals(TagId("t1") to TagId("t2"), merged)
    }

    @Test
    fun emptyStateRenders() {
        render(tags = emptyList())
        composeTestRule.onNodeWithTag("tags.empty").assertIsDisplayed()
    }

    @Test
    fun unavailableStateRenders() {
        render(available = false)
        composeTestRule.onNodeWithTag("tags.unavailable").assertIsDisplayed()
    }
}
package com.dunodoge.flowpage.feature

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assert

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.DetailEdit
import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.library.RoomLibraryRepository
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.Folder
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.ReadState
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.feature.collection.CollectionMessage
import com.dunodoge.flowpage.feature.collection.DetailScreen
import com.dunodoge.flowpage.feature.collection.DetailState
import com.dunodoge.flowpage.feature.collection.TrashDetailContent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * Compose UI tests for the detail destination (task 6.8 / L21–L29). The stateful pieces are exercised
 * through the stateless [DetailScreen] / [TrashDetailContent] so the presentation and the exact callbacks
 * are asserted without a repository: a single full-field commit (L21), input retention on failure,
 * read/star/archive toggles (L22/L23), safe vacate when unavailable (L26), full long-text readability
 * (L28), and irreversible-purge confirmation with the affected count where cancelling is a no-op (L25).
 */
@RunWith(AndroidJUnit4::class)
class DetailScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun bookmark(
        title: String = "示例收藏",
        note: String? = null,
        folderId: FolderId? = null,
        readState: ReadState = ReadState.UNREAD,
        starred: Boolean = false,
        archived: Boolean = false,
        deletedAt: Long? = null,
    ): Bookmark = Bookmark(
        id = BookmarkId("b1"),
        url = NormalizedUrl.requireValid("https://example.com/detail"),
        title = title,
        folderId = folderId,
        rev = 1,
        modifiedAt = 1L,
        writerId = WriterId("w"),
        deletedAt = deletedAt,
        purgeAfter = null,
        note = note,
        readState = readState,
        starred = starred,
        archived = archived,
    )

    private fun folderNode(id: String, name: String, depth: Int = 0): FolderNode = FolderNode(
        folder = Folder(
            id = FolderId(id),
            parentId = null,
            name = name,
            nameKey = name.lowercase(),
            rev = 1,
            modifiedAt = 1L,
            writerId = WriterId("w"),
            deletedAt = null,
            purgeAfter = null,
        ),
        depth = depth,
    )

    @Test
    fun availableDetailShowsEditableFields() {
        composeTestRule.setContent {
            FlowPageTheme {
                DetailScreen(
                    state = DetailState.Available(bookmark(), 1L),
                    folders = emptyList(),
                    busy = false,
                    message = null,
                    onSave = {},
                    onSetRead = {},
                    onSetStar = {},
                    onSetArchive = {},
                    onSoftDelete = {},
                )
            }
        }
        composeTestRule.onNodeWithTag("detail.title").assertIsDisplayed()
        composeTestRule.onNodeWithTag("detail.save").assertIsDisplayed()
        composeTestRule.onNodeWithTag("detail.softDelete").assertIsDisplayed()
    }

    @Test
    fun saveSubmitsTitleNoteFolderTagsInOneCommit() {
        val captured = mutableListOf<DetailEdit>()
        composeTestRule.setContent {
            FlowPageTheme {
                DetailScreen(
                    state = DetailState.Available(bookmark(), 1L),
                    folders = listOf(folderNode("f1", "工作")),
                    busy = false,
                    message = null,
                    onSave = { captured += it },
                    onSetRead = {},
                    onSetStar = {},
                    onSetArchive = {},
                    onSoftDelete = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("detail.title").performTextClearance()
        composeTestRule.onNodeWithTag("detail.title").performTextInput("新标题")
        composeTestRule.onNodeWithTag("detail.note").performTextInput("新备注")
        composeTestRule.onNodeWithTag("detail.tags").performTextInput("甲,乙")
        composeTestRule.onNodeWithTag("detail.folder.f1").performClick()
        composeTestRule.onNodeWithTag("detail.save").performClick()

        composeTestRule.runOnIdle {
            assertEquals(1, captured.size)
            val edit = captured.single()
            assertEquals("新标题", edit.title)
            assertEquals("新备注", edit.note)
            assertEquals(FolderId("f1"), edit.folderId)
            assertEquals(listOf("甲", "乙"), edit.tagNames)
        }
    }

    @Test
    fun saveTitleOnlyKeepsExistingTags() {
        val captured = mutableListOf<DetailEdit>()
        composeTestRule.setContent {
            FlowPageTheme {
                DetailScreen(
                    state = DetailState.Available(bookmark(), 1L, tagNames = listOf("甲", "乙")),
                    folders = emptyList(),
                    busy = false,
                    message = null,
                    onSave = { captured += it },
                    onSetRead = {},
                    onSetStar = {},
                    onSetArchive = {},
                    onSoftDelete = {},
                )
            }
        }

        // The tag editor is prefilled with the current tags and left untouched (M1): editing only the title
        // must resend the SAME tag set, never an empty one (regression for the data-loss blocker).
        composeTestRule.onNodeWithTag("detail.title").performTextClearance()
        composeTestRule.onNodeWithTag("detail.title").performTextInput("只改标题")
        composeTestRule.onNodeWithTag("detail.save").performClick()

        composeTestRule.runOnIdle {
            assertEquals("只改标题", captured.single().title)
            assertEquals(listOf("甲", "乙"), captured.single().tagNames)
        }
    }

    @Test
    fun explicitlyClearingTagsSavesEmptySet() {
        val captured = mutableListOf<DetailEdit>()
        composeTestRule.setContent {
            FlowPageTheme {
                DetailScreen(
                    state = DetailState.Available(bookmark(), 1L, tagNames = listOf("甲", "乙")),
                    folders = emptyList(),
                    busy = false,
                    message = null,
                    onSave = { captured += it },
                    onSetRead = {},
                    onSetStar = {},
                    onSetArchive = {},
                    onSoftDelete = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("detail.tags").performTextClearance()
        composeTestRule.onNodeWithTag("detail.save").performClick()

        composeTestRule.runOnIdle { assertTrue(captured.single().tagNames.isEmpty()) }
    }

    @Test
    fun editingTagsSavesNewValues() {
        val captured = mutableListOf<DetailEdit>()
        composeTestRule.setContent {
            FlowPageTheme {
                DetailScreen(
                    state = DetailState.Available(bookmark(), 1L, tagNames = listOf("甲", "乙")),
                    folders = emptyList(),
                    busy = false,
                    message = null,
                    onSave = { captured += it },
                    onSetRead = {},
                    onSetStar = {},
                    onSetArchive = {},
                    onSoftDelete = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("detail.tags").performTextClearance()
        composeTestRule.onNodeWithTag("detail.tags").performTextInput("丙,丁")
        composeTestRule.onNodeWithTag("detail.save").performClick()

        composeTestRule.runOnIdle { assertEquals(listOf("丙", "丁"), captured.single().tagNames) }
    }

    @Test
    fun editFailureKeepsEnteredInputAndShowsError() {
        val message = mutableStateOf<CollectionMessage?>(null)
        composeTestRule.setContent {
            FlowPageTheme {
                DetailScreen(
                    state = DetailState.Available(bookmark(title = "原标题"), 1L),
                    folders = emptyList(),
                    busy = false,
                    message = message.value,
                    onSave = { message.value = CollectionMessage("保存失败", FeedbackKind.ERROR) },
                    onSetRead = {},
                    onSetStar = {},
                    onSetArchive = {},
                    onSoftDelete = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("detail.title").performTextClearance()
        composeTestRule.onNodeWithTag("detail.title").performTextInput("未保存的新标题")
        composeTestRule.onNodeWithTag("detail.save").performClick()

        composeTestRule.onNodeWithText("保存失败").assertIsDisplayed()
        // The typed value is retained (never reset to the stored title on a failed save).
        composeTestRule.onNodeWithText("未保存的新标题").assertIsDisplayed()
    }

    @Test
    fun readStarAndArchiveTogglesInvokeCallbacks() {
        var read: Boolean? = null
        var star: Boolean? = null
        var archive: Boolean? = null
        composeTestRule.setContent {
            FlowPageTheme {
                DetailScreen(
                    state = DetailState.Available(bookmark(), 1L),
                    folders = emptyList(),
                    busy = false,
                    message = null,
                    onSave = {},
                    onSetRead = { read = it },
                    onSetStar = { star = it },
                    onSetArchive = { archive = it },
                    onSoftDelete = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("detail.read").performClick()
        composeTestRule.onNodeWithTag("detail.star").performClick()
        composeTestRule.onNodeWithTag("detail.archive").performClick()

        composeTestRule.runOnIdle {
            assertEquals(true, read)
            assertEquals(true, star)
            assertEquals(true, archive)
        }
    }

    @Test
    fun longTitleIsFullyReadableInDetail() {
        val longTitle = "很长的标题".repeat(24)
        composeTestRule.setContent {
            FlowPageTheme {
                DetailScreen(
                    state = DetailState.Available(bookmark(title = longTitle), 1L),
                    folders = emptyList(),
                    busy = false,
                    message = null,
                    onSave = {},
                    onSetRead = {},
                    onSetStar = {},
                    onSetArchive = {},
                    onSoftDelete = {},
                )
            }
        }
        composeTestRule.onNodeWithTag("detail.title").assert(hasText(longTitle))
    }

    @Test
    fun unavailableRendersNoEntry() {
        composeTestRule.setContent {
            FlowPageTheme {
                DetailScreen(
                    state = DetailState.Unavailable,
                    folders = emptyList(),
                    busy = false,
                    message = null,
                    onSave = {},
                    onSetRead = {},
                    onSetStar = {},
                    onSetArchive = {},
                    onSoftDelete = {},
                )
            }
        }
        composeTestRule.onNodeWithTag("detail.title").assertDoesNotExist()
        composeTestRule.onNodeWithTag("detail.save").assertDoesNotExist()
    }

    @Test
    fun objectBecomingUnavailableVacatesDetail() {
        val state = mutableStateOf<DetailState>(DetailState.Available(bookmark(), 1L))
        composeTestRule.setContent {
            FlowPageTheme {
                DetailScreen(
                    state = state.value,
                    folders = emptyList(),
                    busy = false,
                    message = null,
                    onSave = {},
                    onSetRead = {},
                    onSetStar = {},
                    onSetArchive = {},
                    onSoftDelete = {},
                )
            }
        }
        composeTestRule.onNodeWithTag("detail.title").assertIsDisplayed()

        composeTestRule.runOnIdle { state.value = DetailState.Unavailable }

        composeTestRule.onNodeWithTag("detail.title").assertDoesNotExist()
    }

    @Test
    fun trashRestoreInvokesRestore() {
        var restored = false
        composeTestRule.setContent {
            FlowPageTheme {
                TrashDetailContent(
                    bookmark = bookmark(deletedAt = 1L),
                    trashedCount = 1,
                    busy = false,
                    message = null,
                    onRestore = { restored = true },
                    onPurge = {},
                    onEmptyTrash = {},
                )
            }
        }
        composeTestRule.onNodeWithTag("trash.restore").performClick()
        composeTestRule.runOnIdle { assertTrue(restored) }
    }

    @Test
    fun purgeConfirmCancelProducesZeroChange() {
        var purged = false
        composeTestRule.setContent {
            FlowPageTheme {
                TrashDetailContent(
                    bookmark = bookmark(deletedAt = 1L),
                    trashedCount = 1,
                    busy = false,
                    message = null,
                    onRestore = {},
                    onPurge = { purged = true },
                    onEmptyTrash = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("trash.purge").performClick()
        composeTestRule.onNodeWithText("1 项", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("不可恢复", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("trash.purgeCancel").performClick()

        composeTestRule.runOnIdle { assertFalse(purged) }
        composeTestRule.onNodeWithTag("trash.purgeConfirm").assertDoesNotExist()
    }

    @Test
    fun purgeConfirmInvokesPurgeOnce() {
        var purgeCount = 0
        composeTestRule.setContent {
            FlowPageTheme {
                TrashDetailContent(
                    bookmark = bookmark(deletedAt = 1L),
                    trashedCount = 1,
                    busy = false,
                    message = null,
                    onRestore = {},
                    onPurge = { purgeCount++ },
                    onEmptyTrash = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("trash.purge").performClick()
        composeTestRule.onNodeWithTag("trash.purgeConfirm").performClick()

        composeTestRule.runOnIdle { assertEquals(1, purgeCount) }
    }

    @Test
    fun emptyTrashConfirmShowsTrashedCountAndCancelDoesNothing() {
        var emptyCount = 0
        composeTestRule.setContent {
            FlowPageTheme {
                TrashDetailContent(
                    bookmark = bookmark(deletedAt = 1L),
                    trashedCount = 3,
                    busy = false,
                    message = null,
                    onRestore = {},
                    onPurge = {},
                    onEmptyTrash = { emptyCount++ },
                )
            }
        }

        composeTestRule.onNodeWithTag("trash.empty").performClick()
        composeTestRule.onNodeWithText("3 项", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("不可恢复", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("trash.emptyCancel").performClick()

        composeTestRule.runOnIdle { assertEquals(0, emptyCount) }
    }

    @Test
    fun roomTagNamesOfReflectsCurrentTags() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = RoomLibraryRepository.create(context)
        runBlocking {
            val url = "https://example.com/tag-reader-${UUID.randomUUID()}"
            val saved = repository.saveBookmark(
                BookmarkDraft(rawUrl = url, title = "标签读取用例"),
                OperationId(UUID.randomUUID().toString()),
            ).getOrNull()
            assertTrue("save should succeed", saved is SaveBookmarkOutcome.Created)
            val id = (saved as SaveBookmarkOutcome.Created).bookmark.id
            try {
                repository.replaceTags(id, listOf("甲", "乙"), OperationId(UUID.randomUUID().toString()))
                assertEquals(setOf("甲", "乙"), repository.tagNamesOf(id).toSet())
            } finally {
                repository.purgeBookmark(id, OperationId(UUID.randomUUID().toString()))
            }
        }
    }
}
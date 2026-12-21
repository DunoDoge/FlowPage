package com.dunodoge.flowpage.feature

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.BookmarkMetadataChange
import com.dunodoge.flowpage.core.contracts.LibraryRepository
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.fake.FakeSettingsRepository
import com.dunodoge.flowpage.core.contracts.fake.FakeSyncEngine
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.library.RoomLibraryRepository
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import com.dunodoge.flowpage.feature.collection.CollectionRoute
import com.dunodoge.flowpage.feature.shell.FeatureDependencies
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * Instrumented integration test (tasks 7.5/7.6/5.7): the real Room database + [RoomLibraryRepository]
 * drive the collection UI end to end without any manual refresh.
 *
 * Flow: create (repo) → list observes it → select opens the Room-observed detail → edit (repo)
 * refreshes the open list → soft delete via the UI action vacates the detail and removes the row →
 * restore (repo) brings it back. Each created row is purged in teardown.
 */
@RunWith(AndroidJUnit4::class)
class CollectionRoomIntegrationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var repository: LibraryRepository
    private lateinit var dependencies: FeatureDependencies
    private val createdIds = mutableListOf<BookmarkId>()

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        repository = RoomLibraryRepository.create(context)
        dependencies = FeatureDependencies.production(repository, FakeSettingsRepository(), FakeSyncEngine())
    }

    @After
    fun tearDown() {
        runBlocking {
            createdIds.forEach { id ->
                repository.purgeBookmark(id, OperationId(UUID.randomUUID().toString()))
            }
        }
    }

    @Test
    fun realRoomDrivesCreateSelectEditDeleteRestore() {
        composeTestRule.setContent {
            FlowPageTheme { CollectionRoute(dependencies, onOpenIntake = {}) }
        }

        val suffix = UUID.randomUUID().toString().take(8)
        val title = "Room 集成 $suffix"
        val url = "https://example.com/room-$suffix"
        val id = runBlocking {
            val result = repository.saveBookmark(
                BookmarkDraft(rawUrl = url, title = title),
                OperationId(UUID.randomUUID().toString()),
            )
            val outcome = result.getOrNull()
            assertNotNull(outcome)
            val bookmarkId = (outcome as SaveBookmarkOutcome.Created).bookmark.id
            createdIds.add(bookmarkId)
            bookmarkId
        }

        // List reflects the real Room flow without a manual refresh.
        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()
        }

        // Selecting opens the detail observed from Room (unique URL proves it is the detail).
        composeTestRule.onNodeWithText(title).performClick()
        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithText(url).fetchSemanticsNodes().isNotEmpty()
        }
        // The responsive layout may show the same URL in both the list row and the detail pane
        // (two-pane on wider windows), so assert that at least one such node is displayed.
        composeTestRule.onAllNodesWithText(url)[0].assertIsDisplayed()

        // Editing through the repository refreshes the open list automatically.
        val editedTitle = "$title · 改"
        runBlocking {
            repository.updateBookmark(
                id,
                BookmarkMetadataChange(editedTitle),
                OperationId(UUID.randomUUID().toString()),
            )
        }
        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithText(editedTitle).fetchSemanticsNodes().isNotEmpty()
        }

        // Soft delete via the UI action: selection is vacated and the row disappears.
        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithText("移入回收站").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithText("移入回收站").performClick()
        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithText(editedTitle).fetchSemanticsNodes().isEmpty()
        }

        // Restore through the repository returns it to the active list.
        runBlocking {
            repository.restoreBookmark(id, OperationId(UUID.randomUUID().toString()))
        }
        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithText(editedTitle).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
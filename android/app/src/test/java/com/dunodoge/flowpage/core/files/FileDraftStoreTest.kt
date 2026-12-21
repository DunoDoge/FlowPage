package com.dunodoge.flowpage.core.files

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.contracts.IntakeDraftStatus
import com.dunodoge.flowpage.core.contracts.IntakeItem
import com.dunodoge.flowpage.core.contracts.IntakeSource
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.DraftId
import com.dunodoge.flowpage.core.model.IntakeItemId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * JVM tests for the private, bounded [FileDraftStore] (task 4.1): round-trip persistence across store
 * instances (process recovery proxy), full cleanup on delete, the three bound guards (count / age /
 * per-draft size), and the guarantee that a draft lives only under its own private directory.
 */
class FileDraftStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun okItem(itemId: String, url: String = "https://example.com/a"): IntakeItem = IntakeItem(
        itemId = IntakeItemId(itemId),
        rawText = url,
        candidateUrl = url,
        normalizedUrl = NormalizedUrl.requireValid(url),
        selected = true,
        validation = IntakeValidation.OK,
    )

    private fun draft(id: String, items: List<IntakeItem> = listOf(okItem("item-0"))): IntakeDraft =
        IntakeDraft(
            draftId = DraftId(id),
            source = IntakeSource.BATCH,
            privatePath = FileDraftStore.relativePathFor(DraftId(id)),
            items = items,
            createdAt = 1_000L,
            status = IntakeDraftStatus.READY,
        )

    private fun draftFile(id: String): File = File(tmp.root, FileDraftStore.relativePathFor(DraftId(id)))

    private fun AppResult<IntakeDraft?>.valueOrNull(): IntakeDraft? =
        (this as AppResult.Success<IntakeDraft?>).value

    @Test
    fun saveThenReloadFromFreshStoreRoundTrips() = runTest {
        val root = tmp.root
        val items = listOf(
            okItem("item-0", "https://example.com/a"),
            IntakeItem(
                itemId = IntakeItemId("item-1"),
                rawText = "pure prose",
                candidateUrl = null,
                normalizedUrl = null,
                selected = true,
                validation = IntakeValidation.NO_SAFE_URL,
                resultError = AppErrorCode.TIMEOUT,
            ),
            IntakeItem(
                itemId = IntakeItemId("item-2"),
                rawText = "https://example.com/existing",
                candidateUrl = "https://example.com/existing",
                normalizedUrl = NormalizedUrl.requireValid("https://example.com/existing"),
                selected = false,
                validation = IntakeValidation.OK,
                existingBookmarkId = BookmarkId("bm-42"),
            ),
        )
        val original = draft("d1", items)
        FileDraftStore(root).save(original)

        // A brand new store over the same directory proves the draft survives a process restart.
        val reloaded = FileDraftStore(root).load(DraftId("d1")).valueOrNull()
        assertEquals(original, reloaded)
    }

    @Test
    fun deleteRemovesDraftFileEntirely() = runTest {
        val store = FileDraftStore(tmp.root)
        store.save(draft("d1"))
        assertTrue(draftFile("d1").exists())

        store.delete(DraftId("d1"))

        assertNull(store.load(DraftId("d1")).valueOrNull())
        assertFalse(draftFile("d1").exists())
        // Deleting a missing draft is a harmless no-op (cancel is idempotent).
        assertTrue(store.delete(DraftId("d1")) is AppResult.Success)
    }

    @Test
    fun capEvictsOldestDraftsBeyondMax() = runTest {
        val store = FileDraftStore(tmp.root, maxDrafts = 2)
        val stale = System.currentTimeMillis() - 10_000_000L
        store.save(draft("d1"))
        assertTrue(draftFile("d1").setLastModified(stale + 1_000L))
        store.save(draft("d2"))
        assertTrue(draftFile("d2").setLastModified(stale + 2_000L))

        store.save(draft("d3"))

        assertNull(store.load(DraftId("d1")).valueOrNull())
        assertTrue(store.load(DraftId("d2")).valueOrNull() != null)
        assertTrue(store.load(DraftId("d3")).valueOrNull() != null)
    }

    @Test
    fun ageGuardEvictsExpiredDrafts() = runTest {
        val store = FileDraftStore(tmp.root, maxAgeMillis = 1_000L)
        store.save(draft("old"))
        assertTrue(draftFile("old").setLastModified(System.currentTimeMillis() - 5_000L))

        // Any later save prunes drafts older than the retention window.
        store.save(draft("fresh"))

        assertNull(store.load(DraftId("old")).valueOrNull())
        assertTrue(store.load(DraftId("fresh")).valueOrNull() != null)
    }

    @Test
    fun oversizeDraftIsRejectedAndNotWritten() = runTest {
        val store = FileDraftStore(tmp.root, maxDraftBytes = 300L)
        val big = draft("big", listOf(okItem("item-0", "https://example.com/" + "x".repeat(2_000))))

        val result = store.save(big)

        assertTrue(result is AppResult.Failure)
        assertFalse(draftFile("big").exists())
        assertNull(store.load(DraftId("big")).valueOrNull())
    }

    @Test
    fun draftsLiveOnlyUnderTheirPrivateDirectory() = runTest {
        val store = FileDraftStore(tmp.root)
        store.save(draft("d1"))

        val topLevelNames = tmp.root.listFiles()?.map { it.name }?.toSet().orEmpty()
        assertEquals(setOf(FileDraftStore.DRAFTS_DIR), topLevelNames)
    }
}
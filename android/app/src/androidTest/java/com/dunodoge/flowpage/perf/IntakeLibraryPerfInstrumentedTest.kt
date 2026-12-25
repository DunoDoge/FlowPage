package com.dunodoge.flowpage.perf

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.DraftStore
import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.contracts.IntakeDraftStatus
import com.dunodoge.flowpage.core.contracts.IntakeSource
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.SortCursor
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.BookmarkTagEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.database.TagEntity
import com.dunodoge.flowpage.core.intake.IntakePreviewUseCase
import com.dunodoge.flowpage.core.library.LibraryWriteCoordinator
import com.dunodoge.flowpage.core.library.RoomLibraryRepository
import com.dunodoge.flowpage.core.library.paging.RoomKeysetPageStore
import com.dunodoge.flowpage.core.model.DraftId
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device performance acceptance for the 1000-item intake + 1000-row library (§12.2, matrix I17 / L30).
 *
 * Runs against real Room/SQLite with the shared [PerformanceDataset] (management) and [IntakeDataset]
 * (intake) fixtures. The intake preview is measured through the REAL production
 * [IntakePreviewUseCase] (which now resolves duplicates in one batched lookup), so the number reflects
 * the shipped path. Every timed sub-item is measured with `System.nanoTime` per run and logged as
 * `PERF_I17` / `PERF_L30` / `PERF_PLAN` (one line per run, never averaged). Thresholds: intake preview
 * <= 2000ms/run with NEW+EXISTING+INVALID conserving 1000; filter/sort/search first screen
 * <= 1000ms/run. Also proves keyset paging has no duplicate/gap, save operation-id idempotency and
 * prints hot-query plans.
 */
@RunWith(AndroidJUnit4::class)
class IntakeLibraryPerfInstrumentedTest {

    private lateinit var database: FlowPageDatabase
    private lateinit var repository: RoomLibraryRepository
    private var seq = 0

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        seedDataset()
        val coordinator = LibraryWriteCoordinator(
            database = database,
            writerId = WriterId(PerformanceDataset.WRITER_ID),
            clock = { PerformanceDataset.BASE_MODIFIED_AT + 1_000_000L },
            idGenerator = { "perf-${seq++}" },
        )
        repository = RoomLibraryRepository(database, coordinator)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun seedDataset() {
        val folders = PerformanceDataset.folders()
        val tags = PerformanceDataset.tags()
        val bookmarks = PerformanceDataset.allBookmarks()
        database.withTransaction {
            for (f in folders) {
                database.folderDao().insert(
                    FolderEntity(
                        id = f.id, parentKey = ROOT_PARENT_KEY, name = f.name, nameKey = f.nameKey,
                        rev = 1L, modifiedAt = PerformanceDataset.BASE_MODIFIED_AT,
                        writerId = PerformanceDataset.WRITER_ID, deletedAt = null, purgeAfter = null,
                    ),
                )
            }
            for (t in tags) {
                database.tagDao().insert(
                    TagEntity(
                        id = t.id, name = t.name, nameKey = t.nameKey, rev = 1L,
                        modifiedAt = PerformanceDataset.BASE_MODIFIED_AT, writerId = PerformanceDataset.WRITER_ID,
                    ),
                )
            }
            for (b in bookmarks) {
                database.bookmarkDao().insert(
                    BookmarkEntity(
                        id = b.id, url = b.url, title = b.title, folderId = b.folderId, rev = b.rev,
                        modifiedAt = b.modifiedAt, writerId = PerformanceDataset.WRITER_ID,
                        deletedAt = b.deletedAt, purgeAfter = b.purgeAfter,
                    ),
                )
            }
            database.bookmarkTagDao().insertAll(
                bookmarks.flatMap { b -> b.tagIds.map { BookmarkTagEntity(b.id, it) } },
            )
        }
    }

    // I17 — 1000-item intake preview via the real use case: each run <= 2s, NEW+EXISTING+INVALID=1000.
    @Test
    fun intakePreview1000Under2sAndConserves() = runBlocking<Unit> {
        val draft = IntakeDraft(
            draftId = DraftId("perf-preview"),
            source = IntakeSource.BATCH,
            items = IntakeDataset.intakeItems(),
            createdAt = 0L,
            status = IntakeDraftStatus.READY,
        )
        val useCase = IntakePreviewUseCase(InMemoryDraftStore(draft), repository)
        val expectedNew = IntakeDataset.NEW_ITEMS + IntakeDataset.IN_BATCH_DUPLICATE

        val warm = runPreview(useCase, draft.draftId)
        Log.i(TAG_I17, warm.log("warmup"))
        assertConserved(warm, expectedNew)

        val runs = ArrayList<PreviewCounts>(RUNS)
        repeat(RUNS) { r ->
            val counts = runPreview(useCase, draft.draftId)
            Log.i(TAG_I17, counts.log("run=${r + 1}"))
            assertConserved(counts, expectedNew)
            runs += counts
        }
        runs.forEachIndexed { r, counts ->
            assertTrue(
                "I17 run ${r + 1} took ${counts.elapsedMs}ms (>${PREVIEW_BUDGET_MS}ms)",
                counts.elapsedMs <= PREVIEW_BUDGET_MS,
            )
        }
    }

    private suspend fun runPreview(useCase: IntakePreviewUseCase, draftId: DraftId): PreviewCounts {
        val start = System.nanoTime()
        val annotated = (useCase.preview(draftId) as AppResult.Success).value
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        var newCount = 0
        var existingCount = 0
        var invalidCount = 0
        for (item in annotated.items) {
            if (item.validation != IntakeValidation.OK || item.normalizedUrl == null) {
                invalidCount++
            } else if (item.existingBookmarkId != null) {
                existingCount++
            } else {
                newCount++
            }
        }
        return PreviewCounts(elapsedMs, newCount, existingCount, invalidCount, 0)
    }

    private fun assertConserved(counts: PreviewCounts, expectedNew: Int) {
        assertEquals("I17 outcome sum must conserve 1000", ITEMS, counts.total)
        assertEquals("I17 preview NEW", expectedNew, counts.newCount)
        assertEquals("I17 preview EXISTING", IntakeDataset.EXISTING_LIBRARY, counts.existingCount)
        assertEquals("I17 preview INVALID", IntakeDataset.INVALID_ITEMS, counts.invalidCount)
        assertEquals("I17 preview FAILED", 0, counts.failedCount)
    }

    // L30 — filter / sort / search first screen: each run <= 1s. DATA-LAYER PROXY: this times
    // `repository.observeBookmarks(query).first()` on the in-memory Room DB (query + projection), NOT a
    // pixel first frame — no Compose measure/layout/draw is measured here.
    @Test
    fun managementFirstScreenUnder1s() = runBlocking {
        val queries = listOf(
            "activeList" to LibraryQuery(),
            "titleSort" to LibraryQuery(sort = SortOrder.TITLE),
            "search" to LibraryQuery(search = "Bookmark 05"),
        )
        for ((name, query) in queries) {
            repeat(RUNS) { r ->
                val start = System.nanoTime()
                val rows = repository.observeBookmarks(query).first()
                val elapsedMs = (System.nanoTime() - start) / 1_000_000
                Log.i(TAG_L30, "PERF_L30 $name run=${r + 1} ms=$elapsedMs rows=${rows.size}")
                assertTrue("L30 $name run ${r + 1} took ${elapsedMs}ms (>1000ms)", elapsedMs <= FIRST_SCREEN_BUDGET_MS)
            }
        }
        assertEquals(
            "activeList must return the full 1000-row dataset",
            PerformanceDataset.ACTIVE_BOOKMARKS,
            repository.observeBookmarks(LibraryQuery()).first().size,
        )
    }

    // L30 — continuous keyset paging: the paged sequence equals the full ordered snapshot (no dup/gap).
    @Test
    fun keysetPagingHasNoDuplicateOrGap() = runBlocking<Unit> {
        val store = RoomKeysetPageStore(database)
        val query = LibraryQuery()
        val full = store.loadPage(query, null, PerformanceDataset.ACTIVE_BOOKMARKS + 500, false)
            .items.map { it.id.value }
        assertEquals(PerformanceDataset.ACTIVE_BOOKMARKS, full.size)

        val collected = ArrayList<String>(full.size)
        var cursor: SortCursor? = null
        var pages = 0
        while (pages < MAX_PAGES) {
            val page = store.loadPage(query, cursor, PAGE_SIZE, false)
            collected += page.items.map { it.id.value }
            val next = page.nextCursor
            if (next == null || page.items.isEmpty()) break
            cursor = next
            pages++
        }
        assertEquals("paging produced duplicates", collected.size, collected.distinct().size)
        assertEquals("paged sequence must equal the full ordered snapshot", full, collected)
        Log.i(TAG_L30, "PERF_L30 paging pages=$pages rows=${collected.size} dup=false gap=false")
    }

    // L30 — save operation-id idempotency: replay adds no row / no rev bump; duplicate URL dedups to Existing.
    @Test
    fun saveOperationIdIsIdempotent() = runBlocking<Unit> {
        val operationId = OperationId("perf-dedup-op")
        val draft = BookmarkDraft(rawUrl = "https://example.com/dedup-perf", title = "Dedup Perf")
        val beforeCount = count()

        val firstOutcome = unwrap(repository.saveBookmark(draft, operationId))
        val bookmarkId = outcomeId(firstOutcome)
        val revAfterFirst = revOf(bookmarkId)
        val countAfterFirst = count()
        assertEquals("first save adds one row", beforeCount + 1, countAfterFirst)

        val replayOutcome = unwrap(repository.saveBookmark(draft, operationId))
        assertEquals("replay must target the same bookmark", bookmarkId, outcomeId(replayOutcome))
        val countAfterReplay = count()
        assertEquals("replay must not write a second row", countAfterFirst, countAfterReplay)
        assertEquals("replay must not bump rev", revAfterFirst, revOf(bookmarkId))

        val dedupOutcome = unwrap(repository.saveBookmark(draft, OperationId("perf-dedup-op-2")))
        assertTrue("same URL under a new operation must dedup to Existing", dedupOutcome is SaveBookmarkOutcome.Existing)
        assertEquals(bookmarkId, (dedupOutcome as SaveBookmarkOutcome.Existing).bookmarkId.value)
        val countAfterDedup = count()
        assertEquals("duplicate URL must not add a row", countAfterFirst, countAfterDedup)
        assertEquals("duplicate URL must not bump rev", revAfterFirst, revOf(bookmarkId))
        Log.i(TAG_L30, "PERF_L30 saveDedup rows=$countAfterDedup rev=$revAfterFirst replayNoWrite=true urlDedup=true")
    }

    // Hot-query plans for the I17/L30 evidence bundle.
    @Test
    fun explainQueryPlans() {
        explain("activeList", "SELECT * FROM bookmarks WHERE deletedAt IS NULL ORDER BY modifiedAt DESC, id ASC")
        explain(
            "activePage",
            "SELECT * FROM bookmarks WHERE deletedAt IS NULL ORDER BY modifiedAt DESC, id ASC LIMIT 50 OFFSET 0",
        )
        explain("trashList", "SELECT * FROM bookmarks WHERE deletedAt IS NOT NULL ORDER BY modifiedAt DESC, id ASC")
        explain(
            "keysetLatest",
            "SELECT * FROM bookmarks WHERE deletedAt IS NULL ORDER BY modifiedAt DESC, id ASC LIMIT 50",
        )
    }

    private fun explain(label: String, sql: String) {
        database.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN $sql").use { cursor ->
            val detail = cursor.getColumnIndexOrThrow("detail")
            while (cursor.moveToNext()) {
                Log.i(TAG_PLAN, "PERF_PLAN $label: ${cursor.getString(detail)}")
            }
        }
    }

    private suspend fun count(): Int = repository.observeCounts().first().bookmarkCount

    private fun revOf(bookmarkId: String): Long? =
        database.openHelper.readableDatabase
            .query("SELECT rev FROM bookmarks WHERE id = ?", arrayOf(bookmarkId))
            .use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }

    private fun <T> unwrap(result: AppResult<T>): T {
        assertTrue("expected AppResult.Success but was $result", result is AppResult.Success)
        return (result as AppResult.Success).value
    }

    private fun outcomeId(outcome: SaveBookmarkOutcome): String = when (outcome) {
        is SaveBookmarkOutcome.Created -> outcome.bookmark.id.value
        is SaveBookmarkOutcome.Existing -> outcome.bookmarkId.value
    }

    private data class PreviewCounts(
        val elapsedMs: Long,
        val newCount: Int,
        val existingCount: Int,
        val invalidCount: Int,
        val failedCount: Int,
    ) {
        val total: Int get() = newCount + existingCount + invalidCount + failedCount

        fun log(label: String): String =
            "PERF_I17 $label ms=$elapsedMs new=$newCount existing=$existingCount " +
                "invalid=$invalidCount failed=$failedCount total=$total"
    }

    private class InMemoryDraftStore(private val draft: IntakeDraft) : DraftStore {
        override suspend fun save(draft: IntakeDraft): AppResult<Unit> = AppResult.Success(Unit)

        override suspend fun load(draftId: DraftId): AppResult<IntakeDraft?> = AppResult.Success(draft)

        override suspend fun delete(draftId: DraftId): AppResult<Unit> = AppResult.Success(Unit)
    }

    private companion object {
        const val TAG_I17 = "PERF_I17"
        const val TAG_L30 = "PERF_L30"
        const val TAG_PLAN = "PERF_PLAN"
        const val RUNS = 3
        const val ITEMS = 1000
        const val PAGE_SIZE = 50
        const val MAX_PAGES = 100
        const val PREVIEW_BUDGET_MS = 2_000L
        const val FIRST_SCREEN_BUDGET_MS = 1_000L
    }
}
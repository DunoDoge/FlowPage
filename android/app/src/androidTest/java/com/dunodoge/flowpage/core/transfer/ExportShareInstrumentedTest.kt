package com.dunodoge.flowpage.core.transfer

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ExportOutcome
import com.dunodoge.flowpage.core.contracts.ExportRequest
import com.dunodoge.flowpage.core.contracts.ImportRequest
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.contracts.SharePreview
import com.dunodoge.flowpage.core.contracts.ShareRequest
import com.dunodoge.flowpage.core.contracts.TransferFileFormat
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.BookmarkTagEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.database.ReadState as DbReadState
import com.dunodoge.flowpage.core.database.TagEntity
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Real-Room integration for [DefaultTransferUseCases] export/share (matrix T10/T13/T14/T16/T17/T18/T28):
 * prepareExport counts / root-fallback / expectedVersions, writeExport success + RangeChanged (bookmark
 * deleted, folder arrives), and prepareShare single/batch/trash-exclusion/deleted recheck.
 */
@RunWith(AndroidJUnit4::class)
class ExportShareInstrumentedTest {

    private lateinit var database: FlowPageDatabase
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private class FakeGateway : SafImportGateway {
        override suspend fun receive(request: ImportRequest): AppResult<ImportInput> =
            AppResult.Failure(AppError(com.dunodoge.flowpage.core.model.AppErrorCode.LOCAL_WRITE_FAILED))
    }

    private class CapturingTarget(
        override val displayName: String? = "export.html",
        private val result: AppResult<Unit> = AppResult.Success(Unit),
    ) : SafTarget {
        var calls = 0
        var bytes: ByteArray? = null
        override suspend fun write(content: ByteArray): AppResult<Unit> {
            calls += 1
            bytes = content
            return result
        }
    }

    private fun useCases(): DefaultTransferUseCases = DefaultTransferUseCases(
        gateway = FakeGateway(),
        database = database,
        writerId = WriterId("export-writer"),
        clock = { 1_700_000_000_000L },
        idGenerator = { "manifest-1" },
        authorizedConnections = { emptyList() },
        exportTempDir = { File(context.cacheDir, "test-export").apply { mkdirs() } },
    )

    private suspend fun seedFolder(id: String, parentKey: String, name: String) {
        database.folderDao().insert(
            FolderEntity(
                id = id, parentKey = parentKey, name = name, nameKey = NameKey.of(name),
                rev = 1, modifiedAt = 0, writerId = "w", deletedAt = null, purgeAfter = null,
            ),
        )
    }

    private suspend fun seedBookmark(
        id: String,
        url: String,
        title: String,
        folderId: String?,
        deletedAt: Long? = null,
        rev: Long = 1,
        modifiedAt: Long = 0,
        createdAt: Long = 0,
        summary: String? = null,
        note: String? = null,
    ) {
        database.bookmarkDao().insert(
            BookmarkEntity(
                id = id, url = url, title = title, folderId = folderId,
                rev = rev, modifiedAt = modifiedAt, writerId = "w", deletedAt = deletedAt, purgeAfter = null,
                summary = summary, note = note, createdAt = createdAt,
            ),
        )
    }

    private suspend fun seedTag(id: String, name: String) {
        database.tagDao().insert(TagEntity(id = id, name = name, nameKey = NameKey.of(name), rev = 1, modifiedAt = 0, writerId = "w"))
    }

    private suspend fun link(bookmarkId: String, tagId: String) {
        database.bookmarkTagDao().insertAll(listOf(BookmarkTagEntity(bookmarkId, tagId)))
    }

    private fun <T> AppResult<T>.valueOrThrow(): T = when (this) {
        is AppResult.Success -> value
        is AppResult.Failure -> throw AssertionError("expected success, got $error")
    }

    @Test
    fun prepareExportCountsRootFallbackAndVersions() = runBlocking {
        seedFolder("F1", ROOT_PARENT_KEY, "Folder1")
        seedFolder("F2", "F1", "Folder2")
        seedBookmark("b1", "https://example.com/1", "B1", "F1", rev = 2, modifiedAt = 10)
        seedBookmark("b2", "https://example.com/2", "B2", "ghost", rev = 1, modifiedAt = 5) // dangling
        seedBookmark("b3", "https://example.com/3", "B3", null)
        seedTag("t1", "Tag1")
        link("b1", "t1")

        val html = useCases().prepareExport(ExportRequest(TransferFileFormat.HTML)).valueOrThrow()
        assertEquals(3, html.bookmarkCount)
        assertEquals(2, html.folderCount)
        assertEquals(0, html.tagCount)
        assertEquals(1, html.rootFallbackCount)
        assertEquals(3, html.expectedVersions.size)
        assertTrue(html.defaultFileName.endsWith(".html"))
        assertEquals(2L, html.expectedVersions.getValue(BookmarkId("b1")).rev)

        val json = useCases().prepareExport(ExportRequest(TransferFileFormat.JSON)).valueOrThrow()
        assertEquals(1, json.tagCount)
        assertTrue(json.defaultFileName.endsWith(".json"))
    }

    @Test
    fun writeExportSucceedsWhenRangeUnchanged() = runBlocking {
        seedFolder("F1", ROOT_PARENT_KEY, "Folder1")
        seedBookmark("b1", "https://example.com/1", "B1", "F1")
        seedBookmark("b2", "https://example.com/2", "B2", null)

        val useCases = useCases()
        val manifest = useCases.prepareExport(ExportRequest(TransferFileFormat.HTML)).valueOrThrow()
        val target = CapturingTarget("export.html")
        val outcome = useCases.writeExport(manifest, target).valueOrThrow()

        assertTrue(outcome is ExportOutcome.Written)
        assertEquals(1, target.calls)
        val bytes = target.bytes!!
        assertTrue(bytes.isNotEmpty())
        assertEquals(bytes.size.toLong(), (outcome as ExportOutcome.Written).bytesWritten)
        val parsed = HtmlBookmarkParser.parse(bytes.toString(Charsets.UTF_8)) as HtmlParseOutcome.Parsed
        assertEquals(2, parsed.bookmarks.size)
    }

    @Test
    fun writeExportRangeChangedWhenBookmarkDeleted() = runBlocking {
        seedBookmark("b1", "https://example.com/1", "B1", null)
        seedBookmark("b2", "https://example.com/2", "B2", null)

        val useCases = useCases()
        val manifest = useCases.prepareExport(ExportRequest(TransferFileFormat.HTML)).valueOrThrow()
        database.bookmarkDao().deleteById("b1")

        val target = CapturingTarget()
        val outcome = useCases.writeExport(manifest, target).valueOrThrow()
        assertTrue(outcome is ExportOutcome.RangeChanged)
        assertEquals(0, target.calls)
    }

    @Test
    fun writeExportRangeChangedWhenFolderArrives() = runBlocking {
        seedBookmark("b1", "https://example.com/1", "B1", "ghost") // dangling -> root fallback
        val useCases = useCases()
        val manifest = useCases.prepareExport(ExportRequest(TransferFileFormat.HTML)).valueOrThrow()
        assertEquals(1, manifest.rootFallbackCount)

        seedFolder("ghost", ROOT_PARENT_KEY, "Ghost") // folder arrives -> fallback becomes 0

        val target = CapturingTarget()
        val outcome = useCases.writeExport(manifest, target).valueOrThrow()
        assertTrue(outcome is ExportOutcome.RangeChanged)
        assertEquals(0, target.calls)
    }

    @Test
    fun prepareShareSingleFallsBackToUrlAndBatchExcludesTrash() = runBlocking {
        seedBookmark("b1", "https://example.com/1", "", null) // blank title -> fallback url
        seedBookmark("b2", "https://example.com/2", "Title 2", null)
        seedBookmark("b3", "https://example.com/3", "Trashed", null, deletedAt = 99L)
        val useCases = useCases()

        val single = useCases.prepareShare(ShareRequest(setOf(BookmarkId("b1")))).valueOrThrow()
        assertTrue(single is SharePreview.Single)
        single as SharePreview.Single
        assertEquals("https://example.com/1", single.title)

        val batch = useCases.prepareShare(
            ShareRequest(setOf(BookmarkId("b1"), BookmarkId("b2"), BookmarkId("b3"))),
        ).valueOrThrow()
        assertTrue(batch is SharePreview.Batch)
        assertEquals(
            listOf("https://example.com/1", "https://example.com/2"),
            (batch as SharePreview.Batch).links.map { it.value },
        )
        // Single line, single space (no newline).
        assertTrue(!batch.aggregatedText.contains("\n"))
    }

    @Test
    fun prepareShareUnavailableForTrashedDeletedOrEmpty() = runBlocking {
        seedBookmark("b3", "https://example.com/3", "Trashed", null, deletedAt = 99L)
        val useCases = useCases()

        assertTrue(useCases.prepareShare(ShareRequest(emptySet())) is AppResult.Failure)
        assertTrue(useCases.prepareShare(ShareRequest(setOf(BookmarkId("b3")))) is AppResult.Failure)
        assertTrue(useCases.prepareShare(ShareRequest(setOf(BookmarkId("missing")))) is AppResult.Failure)
    }
}

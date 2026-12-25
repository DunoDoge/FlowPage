package com.dunodoge.flowpage.core.transfer

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.ImportItemStatus
import com.dunodoge.flowpage.core.contracts.ImportMergePolicy
import com.dunodoge.flowpage.core.contracts.ImportMetadataField
import com.dunodoge.flowpage.core.contracts.ImportPreview
import com.dunodoge.flowpage.core.contracts.TransferFileFormat
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.PreviewId
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.text.BookmarkSortKeys
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * Real Room integration for [ImportCommitCoordinator] (matrix T06/T07/T08/T28). Uses an in-memory
 * database with one authorized connection so outbox intents are actually produced, and drives the
 * coordinator directly with hand-built [ParsedImport] (bypassing parsing) to focus on commit semantics.
 */
@RunWith(AndroidJUnit4::class)
class ImportCommitCoordinatorInstrumentedTest {

    private lateinit var database: FlowPageDatabase
    private var now = 1_000L
    private val seq = AtomicInteger(0)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun coordinator(): ImportCommitCoordinator = ImportCommitCoordinator(
        database = database,
        writerId = WriterId("w"),
        clock = { now },
        idGenerator = { "gid-${seq.incrementAndGet()}" },
        authorizedConnections = { listOf(ConnectionId("c1")) },
    )

    private fun preview(id: String, count: Int): ImportPreview = ImportPreview(
        previewId = PreviewId(id),
        sourceFingerprint = "fp",
        format = TransferFileFormat.JSON,
        fileVersion = 1,
        totalCount = count,
        validCount = count,
        newCount = count,
        mergedCount = 0,
        existingCount = 0,
        skippedCount = 0,
        invalidCount = 0,
        failedCount = 0,
        folderCount = 0,
        tagCount = 0,
        ignoredSemanticMarkerCount = 0,
        folderReferenceIssues = emptyList(),
        supportedMerge = ImportMergePolicy(),
    )

    private fun parsed(
        bookmarks: List<ParsedBookmark>,
        folders: List<ParsedFolder> = emptyList(),
    ) = ParsedImport(TransferFileFormat.JSON, 1, folders, emptyList(), bookmarks, 0)

    private fun bm(
        key: String,
        url: String,
        folder: String? = null,
        tags: List<String> = emptyList(),
        createdAt: Long = 0L,
    ) = ParsedBookmark(
        itemKey = key,
        rawUrl = url,
        title = "T-$url",
        folderExternalId = folder,
        tagNames = tags,
        createdAt = createdAt,
    )

    private suspend fun activeCount(): Int = database.bookmarkDao().activePage(1000, 0).size

    private suspend fun outboxCount(): Int = database.outboxDao().all().size

    private suspend fun findByUrl(url: String): BookmarkEntity? = database.bookmarkDao().findByUrl(url)

    private suspend fun seedWithId(id: String, url: String, title: String, folderId: String?) {
        val keys = BookmarkSortKeys.of(title, url)
        database.bookmarkDao().insert(
            BookmarkEntity(
                id = id,
                url = url,
                title = title,
                folderId = folderId,
                rev = 1,
                modifiedAt = now,
                writerId = "w",
                deletedAt = null,
                purgeAfter = null,
                titleInitial = keys.titleInitial,
                titleSortKey = keys.titleSortKey,
                domainSortKey = keys.domainSortKey,
                createdAt = now,
            ),
        )
    }


    @Test
    fun samePreviewConfirmIsIdempotent() = runBlocking {
        val coordinator = coordinator()
        val data = parsed(listOf(bm("bookmark-0", "https://example.com/a")))
        val preview = preview("p1", 1)

        val first = coordinator.confirm(preview, data, ImportMergePolicy()).toList()
        assertEquals(1, first.size)
        assertEquals(ImportItemStatus.NEW, first.single().item.status)
        assertTrue(first.single().done)

        val countAfterFirst = activeCount()
        val outboxAfterFirst = outboxCount()
        val revAfterFirst = findByUrl("https://example.com/a")!!.rev

        val second = coordinator.confirm(preview, data, ImportMergePolicy()).toList()
        assertEquals(ImportItemStatus.NEW, second.single().item.status) // receipt replay
        assertEquals(countAfterFirst, activeCount())
        assertEquals(outboxAfterFirst, outboxCount())
        assertEquals(revAfterFirst, findByUrl("https://example.com/a")!!.rev)
    }

    @Test
    fun reimportingSameFileUnderNewPreviewIsExistingWithZeroWrites() = runBlocking {
        val coordinator = coordinator()
        val data = parsed(listOf(bm("bookmark-0", "https://example.com/b")))
        coordinator.confirm(preview("p1", 1), data, ImportMergePolicy()).toList()

        val revBefore = findByUrl("https://example.com/b")!!.rev
        val outboxBefore = outboxCount()

        val second = coordinator.confirm(preview("p2", 1), data, ImportMergePolicy()).toList()
        assertEquals(ImportItemStatus.EXISTING, second.single().item.status)
        assertEquals(revBefore, findByUrl("https://example.com/b")!!.rev)
        assertEquals(outboxBefore, outboxCount())
    }

    @Test
    fun mergeFolderAssignmentChangesFolderButNotTitle() = runBlocking {
        seedWithId("seed-1", "https://example.com/m", "Orig", null)
        val coordinator = coordinator()
        val data = parsed(
            listOf(bm("bookmark-0", "https://example.com/m", "F")),
            folders = listOf(ParsedFolder("F", null, "Dest")),
        )

        val result = coordinator.confirm(preview("p1", 1), data, ImportMergePolicy(mergeFolderAssignment = true)).toList()
        assertEquals(ImportItemStatus.MERGED, result.single().item.status)

        val row = findByUrl("https://example.com/m")!!
        assertEquals("Orig", row.title) // title untouched (metadata not selected)
        val dest = database.folderDao().allFolders().first { it.name == "Dest" }
        assertEquals(dest.id, row.folderId)
    }

    @Test
    fun storageFailureIsFailedAndRolledBackWhileOthersCommit() = runBlocking {
        // Occupy the first generated id so the first NEW insert violates the primary key -> FAILED.
        seedWithId("gid-1", "https://example.com/seed", "Seed", null)
        val coordinator = coordinator()
        val data = parsed(
            listOf(bm("bookmark-0", "https://example.com/f1"), bm("bookmark-1", "https://example.com/f2")),
        )

        val result = coordinator.confirm(preview("p1", 2), data, ImportMergePolicy()).toList()
        assertEquals(2, result.size)
        assertEquals(ImportItemStatus.FAILED, result[0].item.status)
        assertEquals(ImportItemStatus.NEW, result[1].item.status)
        // The failed item left NO bookmark behind; the second committed.
        assertNull(findByUrl("https://example.com/f1"))
        assertNotNull(findByUrl("https://example.com/f2"))
    }

    @Test
    fun danglingFolderSkipsNewAndKeepsExistingUnmoved() = runBlocking {
        seedWithId("seed-e", "https://example.com/e", "E", null)
        val coordinator = coordinator()
        val data = parsed(
            listOf(
                bm("bookmark-0", "https://example.com/n", "missing"),
                bm("bookmark-1", "https://example.com/e", "missing"),
            ),
        )

        val result = coordinator.confirm(preview("p1", 2), data, ImportMergePolicy()).toList()
        assertEquals(ImportItemStatus.SKIPPED, result[0].item.status)
        assertEquals(ImportItemStatus.EXISTING, result[1].item.status)
        // SKIPPED is not an error; it stays distinct from FAILED.
        assertNull(result[0].item.error)
        assertNull(result[1].item.error)
        // New dangling entry not created; existing not moved; no placeholder folder; no outbox churn.
        assertNull(findByUrl("https://example.com/n"))
        assertNull(findByUrl("https://example.com/e")!!.folderId)
        assertTrue(database.folderDao().allFolders().isEmpty())
        assertEquals(0, outboxCount())
    }

    @Test
    fun mergeMetadataFieldsChangesOnlySelectedFields() = runBlocking {
        seedWithId("seed-meta", "https://example.com/meta", "库内原标题", null)
        database.bookmarkDao().updateNote("seed-meta", "库内原备注")
        val coordinator = coordinator()
        val fileNote = "文件新备注-不应随TITLE合并覆盖"
        val fileItem = bm("bookmark-0", "https://example.com/meta").copy(
            title = "文件新标题",
            note = fileNote,
        )
        // 正控：文件标题/备注均与库内原值不同，确保观察到的保留不是值本来相同。
        assertNotEquals("库内原标题", fileItem.title)
        assertNotEquals("库内原备注", fileItem.note)

        val policy = ImportMergePolicy(
            mergeFolderAssignment = false,
            metadataFields = setOf(ImportMetadataField.TITLE),
            preserveFileCreatedAt = true,
        )
        val result = coordinator.confirm(preview("p-meta-title", 1), parsed(listOf(fileItem)), policy).toList()

        assertEquals(ImportItemStatus.MERGED, result.single().item.status)
        val row = findByUrl("https://example.com/meta")!!
        assertEquals("文件新标题", row.title)
        assertEquals("只选 TITLE 时未选中的 note 必须保持库内原值", "库内原备注", row.note)

        // 反向验证 NOTE 单选合并：标题保持库内原值（第一次已改为文件标题，第二轮换用新 previewId）。
        val policyNote = ImportMergePolicy(
            mergeFolderAssignment = false,
            metadataFields = setOf(ImportMetadataField.NOTE),
            preserveFileCreatedAt = true,
        )
        val noteFileItem = fileItem.copy(title = "另一个未选中标题", note = "第二轮新备注")
        val noteResult = coordinator.confirm(
            preview("p-meta-note", 1),
            parsed(listOf(noteFileItem)),
            policyNote,
        ).toList()

        assertEquals(ImportItemStatus.MERGED, noteResult.single().item.status)
        val rowAfterNote = findByUrl("https://example.com/meta")!!
        assertEquals("文件新标题", rowAfterNote.title)
        assertEquals("第二轮新备注", rowAfterNote.note)
    }

    @Test
    fun mergeFolderAssignmentWithDanglingTargetDoesNotMoveExisting() = runBlocking {
        // 已有书签先归入真实本地目录，确保验证的是「非空 folderId 不被移动」而非 null == null。
        database.folderDao().insert(
            FolderEntity(
                id = "keep-folder",
                parentKey = ROOT_PARENT_KEY,
                name = "保留目录",
                nameKey = NameKey.of("保留目录"),
                rev = 1,
                modifiedAt = now,
                writerId = "w",
                deletedAt = null,
                purgeAfter = null,
            ),
        )
        seedWithId("seed-dangle-e", "https://example.com/dangle-existing", "E2", "keep-folder")
        val folderCountBefore = database.folderDao().allFolders().size
        val coordinator = coordinator()

        // 文件内完全不存在 externalId = "missing-target" 的文件夹记录 -> 悬空引用。
        val data = parsed(listOf(bm("bookmark-0", "https://example.com/dangle-existing", "missing-target")))
        val policy = ImportMergePolicy(
            mergeFolderAssignment = true,
            metadataFields = emptySet(),
            preserveFileCreatedAt = true,
        )
        val result = coordinator.confirm(preview("p-dangle-folder", 1), data, policy).toList()

        // ImportCommitCoordinator.applyBookmark 契约：mergeFolderAssignment && danglingFolder -> SKIPPED（非错误、非 MERGED）。
        assertEquals(ImportItemStatus.SKIPPED, result.single().item.status)
        assertNull(result.single().item.error)
        val row = findByUrl("https://example.com/dangle-existing")!!
        assertEquals("keep-folder", row.folderId)
        // 不建占位 Folder、不产生任何 outbox 写入。
        assertEquals(folderCountBefore, database.folderDao().allFolders().size)
        assertTrue(database.folderDao().allFolders().none { it.name == "missing-target" })
        assertEquals(0, outboxCount())
    }

    @Test
    fun externalIdCollisionNeverOverwritesLocalEntityAndRemapsRelation() = runBlocking {
        // A local folder whose id equals the file's external id, but a different entity.
        database.folderDao().insert(
            FolderEntity(
                id = "F1",
                parentKey = ROOT_PARENT_KEY,
                name = "Local",
                nameKey = NameKey.of("Local"),
                rev = 1,
                modifiedAt = now,
                writerId = "w",
                deletedAt = null,
                purgeAfter = null,
            ),
        )
        val coordinator = coordinator()
        val data = parsed(
            listOf(bm("bookmark-0", "https://example.com/x", "F1")),
            folders = listOf(ParsedFolder("F1", null, "Imported")),
        )

        val result = coordinator.confirm(preview("p1", 1), data, ImportMergePolicy()).toList()
        assertEquals(ImportItemStatus.NEW, result.single().item.status)

        val folders = database.folderDao().allFolders()
        assertEquals("Local", folders.first { it.id == "F1" }.name) // local entity untouched
        val imported = folders.first { it.name == "Imported" }
        assertNotEquals("F1", imported.id) // fresh local id assigned
        assertEquals(imported.id, findByUrl("https://example.com/x")!!.folderId) // relation remapped
    }

    @Test
    fun twoItemImportConservesResultsAndEmitsDoneOnLast() = runBlocking {
        val coordinator = coordinator()
        val data = parsed(
            listOf(bm("bookmark-0", "https://example.com/1"), bm("bookmark-1", "https://example.com/2")),
        )
        val result = coordinator.confirm(preview("p1", 2), data, ImportMergePolicy()).toList()
        assertEquals(2, result.size)
        assertEquals(1, result[0].processed)
        assertEquals(false, result[0].done)
        assertEquals(2, result[1].processed)
        assertTrue(result[1].done)
    }

    @Test
    fun folderCreationFailurePropagatesAsFailedNotSkipped() = runBlocking {
        // Occupy the id the first generated folder will use so its insert violates the primary key.
        database.folderDao().insert(
            FolderEntity(
                id = "gid-1", parentKey = ROOT_PARENT_KEY, name = "Occupier",
                nameKey = NameKey.of("Occupier"), rev = 1, modifiedAt = now, writerId = "w",
                deletedAt = null, purgeAfter = null,
            ),
        )
        val coordinator = coordinator()
        val data = parsed(
            listOf(bm("bookmark-0", "https://example.com/infolder", "F")),
            folders = listOf(ParsedFolder("F", null, "NewFolder")),
        )

        val result = coordinator.confirm(preview("p1", 1), data, ImportMergePolicy()).toList()
        // A failed file folder propagates as a FAILED bookmark (storage), never as SKIPPED.
        assertEquals(ImportItemStatus.FAILED, result.single().item.status)
        assertEquals(AppErrorCode.LOCAL_WRITE_FAILED, result.single().item.error)
        assertNull(findByUrl("https://example.com/infolder"))
    }

    @Test
    fun arrivingFolderIsReusedWithoutCreatingDuplicate() = runBlocking {
        database.folderDao().insert(
            FolderEntity(
                id = "pre-dest", parentKey = ROOT_PARENT_KEY, name = "Dest",
                nameKey = NameKey.of("Dest"), rev = 1, modifiedAt = now, writerId = "w",
                deletedAt = null, purgeAfter = null,
            ),
        )
        val coordinator = coordinator()
        val data = parsed(
            listOf(bm("bookmark-0", "https://example.com/arr", "F")),
            folders = listOf(ParsedFolder("F", null, "Dest")),
        )

        val result = coordinator.confirm(preview("p1", 1), data, ImportMergePolicy()).toList()
        assertEquals(ImportItemStatus.NEW, result.single().item.status)
        assertEquals(1, database.folderDao().allFolders().size) // reused, no new folder
        assertEquals("pre-dest", findByUrl("https://example.com/arr")!!.folderId)
    }

    @Test
    fun sameTagNameReusedWithinImport() = runBlocking {
        val coordinator = coordinator()
        val data = parsed(
            listOf(
                bm("bookmark-0", "https://example.com/t1", tags = listOf("TagX")),
                bm("bookmark-1", "https://example.com/t2", tags = listOf("tagx")),
            ),
        )

        coordinator.confirm(preview("p1", 2), data, ImportMergePolicy()).toList()

        assertEquals(1, database.tagDao().observeAll().first().size) // one tag, nameKey-deduped
        val tagId = database.tagDao().findByNameKey(NameKey.of("TagX"))!!.id
        val b1 = findByUrl("https://example.com/t1")!!.id
        val b2 = findByUrl("https://example.com/t2")!!.id
        assertEquals(listOf(tagId), database.bookmarkTagDao().tagIdsOf(b1))
        assertEquals(listOf(tagId), database.bookmarkTagDao().tagIdsOf(b2))
    }

    @Test
    fun preserveFileCreatedAtHonoredWhenPolicyAllows() = runBlocking {
        val created = 1_600_000_000_000L
        val coordinator = coordinator()
        val data = parsed(listOf(bm("bookmark-0", "https://example.com/c", createdAt = created)))
        coordinator.confirm(preview("p1", 1), data, ImportMergePolicy()).toList()
        assertEquals(created, findByUrl("https://example.com/c")!!.createdAt)

        val noPreserve = parsed(listOf(bm("bookmark-0", "https://example.com/c2", createdAt = created)))
        coordinator.confirm(preview("p2", 1), noPreserve, ImportMergePolicy(preserveFileCreatedAt = false)).toList()
        assertEquals(now, findByUrl("https://example.com/c2")!!.createdAt)
    }

    @Test
    fun softDeletedHitStaysExistingAndIsNotResurrected() = runBlocking {
        val keys = BookmarkSortKeys.of("D", "https://example.com/d")
        database.bookmarkDao().insert(
            BookmarkEntity(
                id = "del-1", url = "https://example.com/d", title = "D", folderId = null,
                rev = 2, modifiedAt = now, writerId = "w",
                deletedAt = now, purgeAfter = now + 1000,
                titleInitial = keys.titleInitial, titleSortKey = keys.titleSortKey,
                domainSortKey = keys.domainSortKey, createdAt = now,
            ),
        )
        val coordinator = coordinator()
        val data = parsed(listOf(bm("bookmark-0", "https://example.com/d")))

        val result = coordinator.confirm(preview("p1", 1), data, ImportMergePolicy()).toList()
        assertEquals(ImportItemStatus.EXISTING, result.single().item.status)
        val row = findByUrl("https://example.com/d")!!
        assertNotNull(row.deletedAt) // still soft-deleted, not resurrected
        assertEquals(2L, row.rev) // no write occurred
    }

    @Test
    fun samePreviewWithChangedPolicyFailsWithConflictNotStaleReplay() = runBlocking {
        val coordinator = coordinator()
        val data = parsed(listOf(bm("bookmark-0", "https://example.com/p")))
        coordinator.confirm(preview("p1", 1), data, ImportMergePolicy()).toList()

        // Same previewId + itemKey but a different policy => fingerprint mismatch => FAILED conflict.
        val changed = coordinator.confirm(preview("p1", 1), data, ImportMergePolicy(mergeFolderAssignment = true)).toList()
        assertEquals(ImportItemStatus.FAILED, changed.single().item.status)
        assertEquals(AppErrorCode.OPERATION_ID_CONFLICT, changed.single().item.error)
    }
}

package com.dunodoge.flowpage.core.transfer

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ExportOutcome
import com.dunodoge.flowpage.core.contracts.ExportRequest
import com.dunodoge.flowpage.core.contracts.ImportItemStatus
import com.dunodoge.flowpage.core.contracts.ImportMergePolicy
import com.dunodoge.flowpage.core.contracts.ImportRequest
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.contracts.TransferFileFormat
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.BookmarkTagEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.database.ReadState as DbReadState
import com.dunodoge.flowpage.core.database.TagEntity
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * T12/T15(JSON) 全链路设备往返测试：真实 Room 源库 -> [DefaultTransferUseCases.prepareExport]/[DefaultTransferUseCases.writeExport]
 * -> 真实 [JsonBookmarkParser] 解析 -> 目标空库 [DefaultTransferUseCases.prepareImport] + [DefaultTransferUseCases.confirmImport]
 * （内部走真实 JsonBookmarkParser 与真实 ImportCommitCoordinator）落库字段逐一比对。
 */
@RunWith(AndroidJUnit4::class)
class JsonExportRoundTripInstrumentedTest {

    private val createdTempDirs = mutableListOf<File>()
    private val openedDatabases = mutableListOf<FlowPageDatabase>()

    @org.junit.After
    fun tearDown() {
        openedDatabases.forEach { runCatching { it.close() } }
        createdTempDirs.forEach { dir -> runCatching { dir.deleteRecursively() } }
    }

    private class RecordingSafTarget(
        override val displayName: String? = "roundtrip.json",
    ) : SafTarget {
        var bytes: ByteArray? = null
        var calls: Int = 0

        override suspend fun write(content: ByteArray): AppResult<Unit> {
            calls += 1
            bytes = content
            return AppResult.Success(Unit)
        }
    }

    /**
     * 私有临时文件网关：把已导出的真实字节写入隔离私有文件并做真实内容嗅探与 SHA-256 指纹。
     * 说明：生产 AndroidSafImportGateway 依赖 contentResolver 读取外部 content:// Uri，测试环境不伪造外部 ContentProvider；
     * 这里仅承担「把已交付字节落到私有文件」的网关职责，后续解析/预览/提交全部走真实生产实现。
     */
    private class PrivateFileGateway(
        private val payload: ByteArray,
        private val stagingDir: File,
    ) : SafImportGateway {
        override suspend fun receive(request: ImportRequest): AppResult<ImportInput> {
            if (!stagingDir.exists() && !stagingDir.mkdirs()) {
                return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED))
            }
            val target = File(stagingDir, "delivered-${UUID.randomUUID()}.json")
            target.writeBytes(payload)
            val head = payload.copyOf(minOf(payload.size, ImportLimits.SNIFF_BYTES))
            val format = ImportFormatSniffer.sniff(head)
                ?: return AppResult.Failure(AppError(AppErrorCode.IMPORT_UNSUPPORTED))
            val digest = MessageDigest.getInstance("SHA-256").digest(payload)
                .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
            return AppResult.Success(
                ImportInput(
                    privatePath = target.absolutePath,
                    sizeBytes = target.length(),
                    displayName = "roundtrip.json",
                    format = format,
                    sourceFingerprint = digest,
                ),
            )
        }
    }

    private fun newTempDir(label: String): File {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(context.cacheDir, "json-rt-$label-${UUID.randomUUID()}").apply { mkdirs() }
        createdTempDirs.add(dir)
        return dir
    }

    private fun newDatabase(): FlowPageDatabase {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        openedDatabases.add(db)
        return db
    }

    private fun useCases(
        database: FlowPageDatabase,
        gateway: SafImportGateway,
        clock: () -> Long,
    ): DefaultTransferUseCases = DefaultTransferUseCases(
        gateway = gateway,
        database = database,
        writerId = WriterId("transfer-rt-writer"),
        clock = clock,
        // 导入的 folder/bookmark/tag 与 previewId 都经 idGenerator 生成，必须每次唯一。
        idGenerator = { UUID.randomUUID().toString() },
        authorizedConnections = { emptyList() },
        exportTempDir = { newTempDir("export-tmp") },
    )

    private fun unsupportedGateway(): SafImportGateway = object : SafImportGateway {
        override suspend fun receive(request: ImportRequest): AppResult<ImportInput> =
            AppResult.Failure(AppError(AppErrorCode.IMPORT_UNSUPPORTED))
    }

    private suspend fun seedFolder(db: FlowPageDatabase, id: String, parentKey: String, name: String) {
        db.folderDao().insert(
            FolderEntity(
                id = id, parentKey = parentKey, name = name, nameKey = NameKey.of(name),
                rev = 1, modifiedAt = 0, writerId = "source-w", deletedAt = null, purgeAfter = null,
            ),
        )
    }

    private suspend fun seedTag(db: FlowPageDatabase, id: String, name: String) {
        db.tagDao().insert(
            TagEntity(id = id, name = name, nameKey = NameKey.of(name), rev = 1, modifiedAt = 0, writerId = "source-w"),
        )
    }

    private fun <T> AppResult<T>.valueOrThrow(): T = when (this) {
        is AppResult.Success -> value
        is AppResult.Failure -> throw AssertionError("expected success, got $error")
    }

    @Test
    fun jsonExportParseAndImportRoundTripPreservesTreeNoteStateAndTags() = runBlocking {
        val sourceDb = newDatabase()
        val targetDb = newDatabase()
        // 两个相互独立的全新内存库：目标库在导入前必须完全为空（正控）。
        assertTrue(targetDb.bookmarkDao().observeAll().first().isEmpty())
        assertTrue(targetDb.folderDao().allFolders().isEmpty())

        // 三级文件夹树 A -> B -> C。
        val nameA = "一级目录A"
        val nameB = "二级目录B"
        val nameC = "三级目录C"
        seedFolder(sourceDb, "folder-a", ROOT_PARENT_KEY, nameA)
        seedFolder(sourceDb, "folder-b", "folder-a", nameB)
        seedFolder(sourceDb, "folder-c", "folder-b", nameC)

        // 中文与普通标签共 3 个。
        seedTag(sourceDb, "tag-zh", "中文标签")
        seedTag(sourceDb, "tag-dev", "dev-tools")
        seedTag(sourceDb, "tag-later", "稍后精读")

        val note1 = "第一行\n第二行 \"引号\" <b>标记</b> & 中文😀"
        val longTitle1 = "深层书签-" + "长".repeat(600) + "尾"
        val url1 = "https://example.com/article/deep-1"
        val url2 = "https://example.com/root-page"
        val url3 = "https://example.com/other-folder"
        val created1 = 1_700_111_222_000L
        val created2 = 1_700_222_333_000L
        val created3 = 1_700_333_444_000L

        // 书签1：最深文件夹 C，多标签、星标、归档、已读、特殊字符含真实换行 note、长标题、非零 createdAt、本机 summary。
        sourceDb.bookmarkDao().insert(
            BookmarkEntity(
                id = "bm-one", url = url1, title = longTitle1, folderId = "folder-c",
                rev = 3L, modifiedAt = created1 + 500L, writerId = "source-w",
                deletedAt = null, purgeAfter = null,
                // summary 属本机字段，不在声明的 JSON 导出契约里（导入侧 insertNew 也置 null），此处只播种不纳入往返断言。
                summary = "本机专属摘要-不在JSON契约范围",
                note = note1, readState = DbReadState.READ, starred = true, archived = true, createdAt = created1,
            ),
        )
        sourceDb.bookmarkTagDao().insertAll(
            listOf(BookmarkTagEntity("bm-one", "tag-zh"), BookmarkTagEntity("bm-one", "tag-dev")),
        )
        // 书签2：根级 folderId = null、无标签、未星标/未归档/未读。
        sourceDb.bookmarkDao().insert(
            BookmarkEntity(
                id = "bm-two", url = url2, title = "根级书签", folderId = null,
                rev = 1L, modifiedAt = created2 + 500L, writerId = "source-w",
                deletedAt = null, purgeAfter = null,
                summary = null, note = null, readState = DbReadState.UNREAD, starred = false, archived = false,
                createdAt = created2,
            ),
        )
        // 书签3：另一个文件夹 B 下，不同标签，未星标/未归档/未读，短备注含换行。
        val note3 = "普通备注\n第二行"
        sourceDb.bookmarkDao().insert(
            BookmarkEntity(
                id = "bm-three", url = url3, title = "B目录书签", folderId = "folder-b",
                rev = 2L, modifiedAt = created3 + 500L, writerId = "source-w",
                deletedAt = null, purgeAfter = null,
                summary = null, note = note3, readState = DbReadState.UNREAD, starred = false, archived = false,
                createdAt = created3,
            ),
        )
        sourceDb.bookmarkTagDao().insertAll(listOf(BookmarkTagEntity("bm-three", "tag-later")))

        val fixedClockMillis = Instant.parse("2026-12-25T12:00:00Z").toEpochMilli() // 中午 UTC 远离午夜边界，用于默认文件名断言
        var sourceNow = fixedClockMillis
        val sourceUseCases = useCases(sourceDb, unsupportedGateway(), clock = { sourceNow++ })

        // 1) 真实导出 manifest + writeExport。
        val manifest = sourceUseCases.prepareExport(ExportRequest(TransferFileFormat.JSON)).valueOrThrow()
        assertEquals(3, manifest.bookmarkCount)
        assertEquals(3, manifest.folderCount)
        assertEquals(3, manifest.tagCount)
        assertEquals(0, manifest.rootFallbackCount)
        val expectedDate = Instant.ofEpochMilli(fixedClockMillis)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .format(DateTimeFormatter.BASIC_ISO_DATE)
        assertEquals("flowpage-bookmarks-$expectedDate.json", manifest.defaultFileName)

        val target = RecordingSafTarget()
        val outcome = sourceUseCases.writeExport(manifest, target).valueOrThrow()
        assertTrue(outcome is ExportOutcome.Written)
        assertEquals(1, target.calls)
        val exportedBytes = requireNotNull(target.bytes)
        assertEquals(exportedBytes.size.toLong(), (outcome as ExportOutcome.Written).bytesWritten)
        val jsonText = exportedBytes.toString(Charsets.UTF_8)
        assertTrue(jsonText.contains("\"version\""))

        // 导出 JSON 不含凭据、诊断、阅读位置、本机摘要字段名或测试凭据假串。
        for (forbidden in listOf("password", "credential", "diagnostic", "readingPosition", "reading_position", "本机专属摘要")) {
            assertFalse("导出 JSON 不得包含 $forbidden", jsonText.contains(forbidden, ignoreCase = true))
        }

        // 2) 直接用真实 JsonBookmarkParser 解析导出的 JSON 流（非 EMPTY、非 Rejected）。
        val directParse = ByteArrayInputStream(exportedBytes).reader(Charsets.UTF_8).use { reader ->
            JsonBookmarkParser.parse(reader)
        }
        assertTrue("真实 JsonBookmarkParser 必须解析成功而非 Rejected/EMPTY", directParse is JsonParseOutcome.Parsed)
        val parsedDirect = directParse as JsonParseOutcome.Parsed
        assertEquals(3, parsedDirect.folders.size)
        assertEquals(3, parsedDirect.tags.size)
        assertEquals(3, parsedDirect.bookmarks.size)
        assertEquals(note1, parsedDirect.bookmarks.first { it.rawUrl == url1 }.note)

        // 3) 完整 prepareImport + confirmImport 导入到全新空目标库（默认 ImportMergePolicy：preserveFileCreatedAt = true）。
        val importGateway = PrivateFileGateway(exportedBytes, newTempDir("import-staging"))
        val importUseCases = useCases(targetDb, importGateway, clock = { sourceNow++ })
        val preview = importUseCases.prepareImport(
            ImportRequest(
                sourceFormatHint = TransferFileFormat.JSON,
                sizeBytes = exportedBytes.size.toLong(),
            ),
        ).valueOrThrow()
        assertEquals(3, preview.totalCount)
        assertEquals(3, preview.validCount)
        assertEquals(3, preview.newCount)

        val progress = importUseCases.confirmImport(preview.previewId, ImportMergePolicy()).toList()
        assertEquals(3, progress.size)
        assertTrue(progress.last().done)
        progress.forEach { assertEquals(ImportItemStatus.NEW, it.item.status) }

        // 4) 目标库落库字段逐项精确比对（按 URL 定位）。
        val targetBookmarks = targetDb.bookmarkDao().observeAll().first().filter { it.deletedAt == null }
        assertEquals(3, targetBookmarks.size)
        val targetFolders = targetDb.folderDao().allFolders().filter { it.deletedAt == null }
        assertEquals(3, targetFolders.size)

        val folderA = targetFolders.first { it.name == nameA }
        val folderB = targetFolders.first { it.name == nameB }
        val folderC = targetFolders.first { it.name == nameC }
        // 父子关系完整还原（根目录 parentKey 为 ROOT_PARENT_KEY，B 父为 A.id，C 父为 B.id），且使用重新映射后的本地 id。
        assertEquals(ROOT_PARENT_KEY, folderA.parentKey)
        assertEquals(folderA.id, folderB.parentKey)
        assertEquals(folderB.id, folderC.parentKey)
        assertFalse("导入文件夹使用新本地 id 而非文件外部 id", folderC.id == "folder-c")

        suspend fun tagNamesOf(bookmarkRowId: String): Set<String> =
            targetDb.bookmarkTagDao().tagIdsOf(bookmarkRowId)
                .map { tagId -> targetDb.tagDao().findById(tagId)?.name ?: error("missing tag $tagId") }
                .toSet()

        val row1 = targetBookmarks.first { it.url == url1 }
        assertEquals(folderC.id, row1.folderId)
        assertEquals(longTitle1, row1.title)
        assertEquals(note1, row1.note)
        assertEquals(note1.length, row1.note!!.length)
        assertEquals(DbReadState.READ, row1.readState)
        assertTrue(row1.starred)
        assertTrue(row1.archived)
        // ImportMergePolicy.preserveFileCreatedAt 默认 true 且 createdAt > 0，契约保留文件创建时间。
        assertEquals(created1, row1.createdAt)
        assertEquals(setOf("中文标签", "dev-tools"), tagNamesOf(row1.id))

        val row2 = targetBookmarks.first { it.url == url2 }
        assertNull(row2.folderId)
        assertEquals("根级书签", row2.title)
        assertNull(row2.note)
        assertEquals(DbReadState.UNREAD, row2.readState)
        assertFalse(row2.starred)
        assertFalse(row2.archived)
        assertEquals(created2, row2.createdAt)
        assertTrue(tagNamesOf(row2.id).isEmpty())

        val row3 = targetBookmarks.first { it.url == url3 }
        assertEquals(folderB.id, row3.folderId)
        assertEquals(note3, row3.note)
        assertEquals(DbReadState.UNREAD, row3.readState)
        assertFalse(row3.starred)
        assertFalse(row3.archived)
        assertEquals(created3, row3.createdAt)
        assertEquals(setOf("稍后精读"), tagNamesOf(row3.id))

        // 5) 同一 JSON 以全新 previewId 再导入同一目标库一次：URL 去重，书签/文件夹/标签均不翻倍。
        val secondImportUseCases = useCases(
            targetDb,
            PrivateFileGateway(exportedBytes, newTempDir("import-staging-2")),
            clock = { sourceNow++ },
        )
        val secondPreview = secondImportUseCases.prepareImport(
            ImportRequest(sourceFormatHint = TransferFileFormat.JSON, sizeBytes = exportedBytes.size.toLong()),
        ).valueOrThrow()
        val secondProgress = secondImportUseCases.confirmImport(secondPreview.previewId, ImportMergePolicy()).toList()
        assertTrue(secondProgress.all { it.item.status == ImportItemStatus.EXISTING })
        assertEquals(3, targetDb.bookmarkDao().observeAll().first().filter { it.deletedAt == null }.size)
        assertEquals(3, targetDb.folderDao().allFolders().filter { it.deletedAt == null }.size)
        assertEquals(3, targetDb.tagDao().observeAll().first().size)
        assertNotNull(targetDb.bookmarkDao().findById(row1.id))
    }
}

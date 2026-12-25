package com.dunodoge.flowpage.core.library

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.contracts.DataWipeConfirmation
import com.dunodoge.flowpage.core.contracts.DataWipeOutcome
import com.dunodoge.flowpage.core.contracts.SnapshotWrite
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncTrigger
import com.dunodoge.flowpage.core.contracts.SyncUiState
import com.dunodoge.flowpage.core.contracts.WipeScope
import com.dunodoge.flowpage.core.contracts.fake.FakeCredentialStore
import com.dunodoge.flowpage.core.contracts.fake.FakeSettingsRepository
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.BookmarkTagEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.OutboxEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.database.SyncConnectionEntity
import com.dunodoge.flowpage.core.database.TagEntity
import com.dunodoge.flowpage.core.database.WipePhase
import com.dunodoge.flowpage.core.diagnostics.FileDiagnosticsRepository
import com.dunodoge.flowpage.core.files.RoomSnapshotStore
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.LocatorType
import com.dunodoge.flowpage.core.sync.DefaultSyncEngine
import com.dunodoge.flowpage.core.sync.SyncConnectionStore
import com.dunodoge.flowpage.core.sync.SyncStatusStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * T25/T27 补强设备测试：在真实 context.filesDir 下验证临时文件回收与清缓存保护面，
 * 并用真实 POSIX 目录权限注入（零 mock）验证全量清理删除失败不误报 Completed 且可恢复。
 */
@RunWith(AndroidJUnit4::class)
class SnapshotTempAndWipeRecoveryInstrumentedTest {

    private lateinit var database: FlowPageDatabase
    private val createdFiles = mutableListOf<File>()
    private val tempRoots = mutableListOf<File>()
    private val createdBookmarkIds = mutableListOf<String>()
    private val createdFolderIds = mutableListOf<String>()
    private val createdTagIds = mutableListOf<String>()
    private val createdOutboxKeys = mutableListOf<Pair<String, String>>()
    private val createdReadingIds = mutableListOf<String>()
    private var datastoreScope: CoroutineScope? = null

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        // 先恢复所有临时目录的可写权限再删除，避免权限注入残留导致清理失败。
        tempRoots.forEach { root ->
            runCatching { root.walkTopDown().forEach { it.setWritable(true, true) } }
            runCatching { root.deleteRecursively() }
        }
        // 真实 filesDir/cacheDir 下只删本测试显式登记的文件/子目录，绝不动共享根目录。
        createdFiles.asReversed().forEach { file ->
            runCatching { file.deleteRecursively() }
        }
        // 只删本测试播种的 DB 行（每个测试使用独立内存库，close 后亦全部释放）。
        createdOutboxKeys.forEach { (opId, connId) ->
            runCatching {
                database.openHelper.writableDatabase.execSQL(
                    "DELETE FROM outbox WHERE operationId = ? AND connectionId = ?",
                    arrayOf<Any>(opId, connId),
                )
            }
        }
        createdReadingIds.forEach { id ->
            runCatching {
                database.openHelper.writableDatabase.execSQL(
                    "DELETE FROM reading_positions WHERE bookmarkId = ?",
                    arrayOf<Any>(id),
                )
            }
        }
        runBlocking {
            createdBookmarkIds.forEach { id -> runCatching { database.bookmarkDao().deleteById(id) } }
            createdTagIds.forEach { id -> runCatching { database.tagDao().deleteById(id) } }
            createdFolderIds.forEach { id -> runCatching { database.folderDao().deleteById(id) } }
        }
        datastoreScope?.cancel()
        runCatching { database.close() }
    }

    @Test
    fun removeTempFilesReclaimsDotTmpUnderRealFilesDirAndClearCacheProtectsUserData() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var now = 10_000L
        // 与生产 LocalDataModule.create 第 99–100 行一致：filesDir 用真实应用 filesDir。
        val store = RoomSnapshotStore(database.articleSnapshotMetaDao(), context.filesDir) { now++ }
        val maintenance = LocalDataMaintenance(database, store, context.cacheDir)

        val snapDir = File(context.filesDir, "snapshots")
        assertEquals(File(context.filesDir, "snapshots").canonicalPath, snapDir.canonicalPath)
        assertTrue(snapDir.canonicalPath.startsWith(context.filesDir.canonicalPath + File.separator))
        assertTrue(snapDir.exists() || snapDir.mkdirs())

        val bmA = UUID.randomUUID().toString()
        val bmB = UUID.randomUUID().toString()
        val folderId = "folder-$bmA"
        val tagId = "tag-$bmA"
        insertParent(bmB, folderId = null)

        // folder / tag / outbox / 阅读位置播种，验证 clearCache 完全不碰用户数据与同步意图。
        database.folderDao().insert(
            FolderEntity(
                id = folderId,
                parentKey = ROOT_PARENT_KEY,
                name = "测试目录-$folderId",
                nameKey = "测试目录-$folderId",
                rev = 1L,
                modifiedAt = now++,
                writerId = "w-test",
                deletedAt = null,
                purgeAfter = null,
            ),
        )
        createdFolderIds.add(folderId)
        // 让 bmA 归属到 folderId，验证收藏行及目录归属保留。
        insertParent(bmA, folderId = folderId)
        database.tagDao().insert(TagEntity(tagId, "测试标签-$tagId", "测试标签-$tagId", 1L, now++, "w-test"))
        createdTagIds.add(tagId)
        database.bookmarkTagDao().insertAll(listOf(BookmarkTagEntity(bmA, tagId)))

        val outboxOpId = "op-$bmA"
        val outboxConnId = "conn-$bmA"
        database.outboxDao().insert(
            OutboxEntity(
                operationId = outboxOpId,
                connectionId = outboxConnId,
                entityType = "BOOKMARK",
                entityId = bmA,
                kind = "UPSERT",
                targetModifiedAt = 1_000L,
                targetRev = 1L,
                targetWriterId = "w-test",
                baseModifiedAt = null,
                baseRev = null,
                baseWriterId = null,
                enqueuedAt = now++,
                status = "PENDING",
                lastError = null,
                completedAt = null,
            ),
        )
        createdOutboxKeys.add(outboxOpId to outboxConnId)

        val reading = ReadingPositionRepository(database.readingPositionDao()) { now++ }
        assertTrue(reading.save(BookmarkId(bmA), LocatorType.UNSPECIFIED, "0.66") is AppResult.Success)
        createdReadingIds.add(bmA)

        val bodyA = "正文快照A".toByteArray()
        val bodyB = "正文快照B".toByteArray()
        assertTrue(store.write(SnapshotWrite(BookmarkId(bmA), 4, bodyA)) is AppResult.Success)
        assertTrue(store.write(SnapshotWrite(BookmarkId(bmB), 4, bodyB)) is AppResult.Success)
        track(File(snapDir, "$bmA.txt"))
        track(File(snapDir, "$bmB.txt"))

        val tempA = track(File(snapDir, "$bmA.tmp-${UUID.randomUUID()}").apply { writeText("tmp-a") })
        val tempB = track(File(snapDir, "$bmB.tmp-${UUID.randomUUID()}").apply { writeText("tmp-b") })
        val tempStale = track(File(snapDir, "stale-${UUID.randomUUID()}.tmp").apply { writeText("tmp-stale") })
        val orphan = track(File(snapDir, "orphan-keep-${UUID.randomUUID()}.txt").apply { writeText("orphan") })

        val expectedTemp = snapDir.listFiles()!!
            .count { it.isFile && (it.name.contains(".tmp-") || it.name.endsWith(".tmp")) }
        val removed = store.removeTempFiles()

        assertEquals(expectedTemp, removed)
        assertFalse(tempA.exists())
        assertFalse(tempB.exists())
        assertFalse(tempStale.exists())
        assertEquals(0, store.removeTempFiles())
        assertTrue(File(snapDir, "$bmA.txt").exists())
        assertTrue(File(snapDir, "$bmB.txt").exists())
        assertTrue(orphan.exists())

        val openedA = store.open(BookmarkId(bmA))
        assertTrue(openedA is AppResult.Success)
        val handleA = (openedA as AppResult.Success).value
        assertEquals(bodyA.size.toLong(), handleA.byteCount)
        assertTrue(File(context.filesDir, handleA.relativePath).readBytes().contentEquals(bodyA))
        assertNotNull(database.articleSnapshotMetaDao().findById(bmA))
        assertNotNull(database.articleSnapshotMetaDao().findById(bmB))

        // T25 clearCache 保护面验证。
        val mediaSubDir = track(File(File(context.cacheDir, CacheCleanupPolicy.IMAGES_CACHE_DIR), "sub-$bmA"))
        assertTrue(mediaSubDir.mkdirs())
        val imgFile = track(File(mediaSubDir, "a.img").apply { writeText("cached-image") })
        val exportFile = track(File(context.cacheDir, "${CacheCleanupPolicy.EXPORT_TEMP_PREFIX}$bmA.html").apply { writeText("<html/>") })
        val otherKeep = track(File(context.cacheDir, "other-keep-$bmA.bin").apply { writeText("keep-bin") })
        val cacheTemp1 = track(File(snapDir, "${bmA}.tmp-${UUID.randomUUID()}").apply { writeText("c1") })
        val cacheTemp2 = track(File(snapDir, "after-$bmA.tmp").apply { writeText("c2") })

        val result = maintenance.clearCache().getOrNull()!!

        assertTrue(result.removedImages >= 1)
        assertTrue(result.removedTempFiles >= 2)
        assertFalse(imgFile.exists())
        assertTrue(File(context.cacheDir, CacheCleanupPolicy.IMAGES_CACHE_DIR).listFiles().isNullOrEmpty())
        assertFalse(exportFile.exists())
        assertFalse(cacheTemp1.exists())
        assertFalse(cacheTemp2.exists())
        // 非白名单 cache 文件与所有正式快照、孤儿 .txt 全部保留。
        assertTrue(otherKeep.exists())
        assertTrue(File(snapDir, "$bmA.txt").exists())
        assertTrue(File(snapDir, "$bmB.txt").exists())
        assertTrue(orphan.exists())
        assertNotNull(database.articleSnapshotMetaDao().findById(bmA))
        assertNotNull(database.articleSnapshotMetaDao().findById(bmB))
        // outbox、阅读位置、书签与 folder 归属全部保留。
        assertNotNull(database.outboxDao().findByOperation(outboxOpId, outboxConnId))
        assertNotNull(database.readingPositionDao().findById(bmA))
        assertEquals("0.66", reading.get(BookmarkId(bmA))?.locatorValue)
        assertEquals(folderId, database.bookmarkDao().findById(bmA)?.folderId)
        assertNotNull(database.bookmarkDao().findById(bmB))
        assertNotNull(database.folderDao().findById(folderId))
        assertNotNull(database.tagDao().findById(tagId))
    }

    @Test
    fun realOsPermissionFailureProducesIncompleteWithSurvivingJournalThenResumeCompletes() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val nano = System.nanoTime()
        // 全量清理是破坏性操作，必须使用独立 filesRoot/cacheDir，绝不直接对共享 context.filesDir 根目录 wipe。
        val filesRoot = File(context.cacheDir, "os-fault-f-$nano").apply { mkdirs() }
        val cacheDir = File(context.cacheDir, "os-fault-c-$nano").apply { mkdirs() }
        tempRoots.add(filesRoot)
        tempRoots.add(cacheDir)

        val store = RoomSnapshotStore(database.articleSnapshotMetaDao(), filesRoot) { System.currentTimeMillis() }
        val settingsRepository = FakeSettingsRepository()
        val credentialStore = FakeCredentialStore()
        val syncConnectionStore = SyncConnectionStore(database, credentialStore)
        val diagnosticsRepository = FileDiagnosticsRepository(File(filesRoot, "diagnostics.jsonl"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        datastoreScope = scope
        val statusDataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { File(filesRoot, "sync_status.preferences_pb") },
        )
        val syncStatusStore = SyncStatusStore(statusDataStore)
        val journalStore = RoomWipeJournalStore(database.wipeJournalDao())
        val realScopeStore = RoomWipeScopeStore(
            database = database,
            snapshotStore = store,
            diagnosticsRepository = diagnosticsRepository,
            settingsRepository = settingsRepository,
            credentialStore = credentialStore,
            syncConnectionStore = syncConnectionStore,
            cacheDir = cacheDir,
            syncStatusStore = syncStatusStore,
        )
        val wiper = DefaultLocalDataWiper(journalStore, realScopeStore, awaitSafeBoundary = { true })

        // 播种连接、凭据、正式快照与媒体缓存。
        val bmId = "wipe-bm-${UUID.randomUUID()}"
        insertParent(bmId, folderId = null)
        val connectionId = ConnectionId("conn-$bmId")
        database.syncConnectionDao().upsert(
            SyncConnectionEntity(
                id = connectionId.value,
                provider = "JIANGUO_WEBDAV",
                endpoint = "https://dav.example.com/dav",
                account = "user",
                credentialAlias = connectionId.value,
                verifiedAt = 1L,
            ),
        )
        syncConnectionStore.warmUp()
        assertNotNull(syncConnectionStore.cachedActiveId)
        credentialStore.replace(connectionId, CredentialMaterial.of("secret"))
        assertTrue(store.write(SnapshotWrite(BookmarkId(bmId), 4, "正文快照".toByteArray())) is AppResult.Success)
        val snapDir = File(filesRoot, "snapshots")
        track(File(snapDir, "$bmId.txt"))
        val tmpLeftover = File(snapDir, "leftover.tmp-${UUID.randomUUID()}").apply { writeText("tmp") }
        assertTrue(tmpLeftover.exists())
        val subDir = File(cacheDir, "reader_images/sub").apply { mkdirs() }
        val imgFile = File(subDir, "img.bin").apply { writeText("img") }
        assertTrue(imgFile.exists())

        // 真实 OS POSIX 权限注入：目录不可写导致内部文件 unlink 失败，deleteRecursively 返回 false。
        assertTrue(snapDir.setWritable(false, false))
        assertTrue(subDir.setWritable(false, false))

        try {
            val executed = wiper.execute(DataWipeConfirmation("confirm"))
            assertTrue(executed is AppResult.Success)
            val outcome = (executed as AppResult.Success).value
            assertTrue("真实删除失败必须返回 Incomplete，绝不能误报 Completed", outcome is DataWipeOutcome.Incomplete)
            val incomplete = outcome as DataWipeOutcome.Incomplete
            assertTrue(WipeScope.SNAPSHOTS in incomplete.remainingScopes)
            assertTrue(WipeScope.MEDIA in incomplete.remainingScopes)
            assertEquals(AppErrorCode.LOCAL_WRITE_FAILED, incomplete.lastError)

            // 真实残留文件仍在；wipe_journal 保留 FAILED 记录且包含 SNAPSHOTS 与 MEDIA。
            assertTrue(File(snapDir, "$bmId.txt").exists())
            assertTrue(imgFile.exists())
            val unfinished = journalStore.findUnfinished()
            assertTrue(unfinished.isNotEmpty())
            assertTrue(
                unfinished.any {
                    it.phase == WipePhase.FAILED &&
                        WipeScope.SNAPSHOTS in it.remainingScopes &&
                        WipeScope.MEDIA in it.remainingScopes
                },
            )

            // 同步已在清数据前断开，手动触发也不会发起任何网络轮次。
            assertTrue(database.syncConnectionDao().all().isEmpty())
            assertNull(syncConnectionStore.cachedActiveId)
            var roundRan = false
            val engine = DefaultSyncEngine(
                configuredConnection = { syncConnectionStore.cachedActiveId },
                online = { true },
                round = { roundRan = true; AppResult.Success(SyncRunResult(0, 0, 0, 0)) },
            )
            engine.requestSync(SyncTrigger.MANUAL)
            assertEquals(SyncUiState.UNCONFIGURED, engine.state.value)
            assertFalse(roundRan)
        } finally {
            assertTrue(snapDir.setWritable(true, true))
            assertTrue(subDir.setWritable(true, true))
        }

        // 恢复可写后 resume 不再重复等待边界，清完剩余范围并完成、移除 journal。
        val resumed = wiper.resumeIncomplete()
        assertTrue(resumed is AppResult.Success)
        assertTrue((resumed as AppResult.Success).value is DataWipeOutcome.Completed)
        assertTrue(snapDir.listFiles().isNullOrEmpty())
        val imagesDir = File(cacheDir, "reader_images")
        assertTrue(!imagesDir.exists() || imagesDir.listFiles().isNullOrEmpty())
        assertTrue(journalStore.findUnfinished().isEmpty())
    }

    @Test
    fun clearAllReturnsFailureWhenSnapshotDirNotWritable() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val filesRoot = File(context.cacheDir, "clearall-os-${System.nanoTime()}").apply { mkdirs() }
        tempRoots.add(filesRoot)
        val store = RoomSnapshotStore(database.articleSnapshotMetaDao(), filesRoot) { System.currentTimeMillis() }
        val bmId = "clearall-bm-${UUID.randomUUID()}"
        insertParent(bmId, folderId = null)
        assertTrue(store.write(SnapshotWrite(BookmarkId(bmId), 4, "snapshot-body".toByteArray())) is AppResult.Success)
        val snapDir = File(filesRoot, "snapshots")
        val bodyFile = File(snapDir, "$bmId.txt")
        assertTrue(bodyFile.exists())

        assertTrue(snapDir.setWritable(false, false))
        try {
            val result = store.clearAll()
            assertTrue(result is AppResult.Failure)
            assertEquals(AppErrorCode.LOCAL_WRITE_FAILED, (result as AppResult.Failure).error.code)
            assertTrue(bodyFile.exists())
        } finally {
            snapDir.setWritable(true, true)
        }
    }

    private fun track(file: File): File {
        createdFiles.add(file)
        return file
    }

    private suspend fun insertParent(id: String, folderId: String?) {
        database.bookmarkDao().insert(
            BookmarkEntity(
                id = id,
                url = "https://example.com/$id",
                title = "title-$id",
                folderId = folderId,
                rev = 1L,
                modifiedAt = 1_000L,
                writerId = "w-test",
                deletedAt = null,
                purgeAfter = null,
            ),
        )
        if (id !in createdBookmarkIds) createdBookmarkIds.add(id)
    }
}

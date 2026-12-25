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
import com.dunodoge.flowpage.core.datastore.PreferencesSettingsRepository
import com.dunodoge.flowpage.core.diagnostics.FileDiagnosticsRepository
import com.dunodoge.flowpage.core.files.RoomSnapshotStore
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.DisplaySettings
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.model.LocatorType
import com.dunodoge.flowpage.core.sync.DefaultSyncEngine
import com.dunodoge.flowpage.core.sync.SyncConnectionStore
import com.dunodoge.flowpage.core.sync.SyncStatusStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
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
    private val datastoreScopes = mutableListOf<CoroutineScope>()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        datastoreScopes.forEach { scope -> runCatching { scope.cancel() } }
        // 先父后子恢复所有临时目录的可读、可写权限再删除，避免权限注入残留导致清理失败。
        tempRoots.forEach { root ->
            runCatching { root.setReadable(true, true) }
            runCatching { root.setWritable(true, true) }
            runCatching {
                root.walkTopDown().forEach { entry ->
                    entry.setReadable(true, true)
                    entry.setWritable(true, true)
                }
            }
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
        assertEquals(listOf(tagId), database.bookmarkTagDao().tagIdsOf(bmA))
    }

    @Test
    fun realOsPermissionFailureProducesIncompleteWithSurvivingJournalThenResumeCompletes() = runBlocking {
        val fixture = createWipeFixture()
        val filesRoot = fixture.filesRoot
        val store = fixture.store
        val journalStore = fixture.journalStore
        val syncConnectionStore = fixture.syncConnectionStore
        val wiper = fixture.wiper

        // 播种连接、凭据与正式快照；本用例只对快照目录注入权限故障。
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
        fixture.credentialStore.replace(connectionId, CredentialMaterial.of("secret"))
        assertTrue(store.write(SnapshotWrite(BookmarkId(bmId), 4, "正文快照".toByteArray())) is AppResult.Success)
        val snapDir = File(filesRoot, "snapshots")
        track(File(snapDir, "$bmId.txt"))
        val tmpLeftover = File(snapDir, "leftover.tmp-${UUID.randomUUID()}").apply { writeText("tmp") }
        assertTrue(tmpLeftover.exists())

        // 真实 OS POSIX 权限注入：snapDir 不可写导致内部文件 unlink 失败，deleteRecursively 返回 false。
        assertTrue(snapDir.setWritable(false, false))

        try {
            val executed = wiper.execute(DataWipeConfirmation("confirm"))
            assertTrue(executed is AppResult.Success)
            val outcome = (executed as AppResult.Success).value
            assertTrue("真实删除失败必须返回 Incomplete，绝不能误报 Completed", outcome is DataWipeOutcome.Incomplete)
            val incomplete = outcome as DataWipeOutcome.Incomplete
            assertTrue(WipeScope.SNAPSHOTS in incomplete.remainingScopes)
            assertTrue(WipeScope.ROOM_USER_DATA !in incomplete.remainingScopes)
            // SNAPSHOTS fail-fast 后后续未执行 scope（如 MEDIA）只是留在 remaining 中，并未执行删除；
            // 这里不断言任何 MEDIA 失败结论，MEDIA 删除失败由 mediaDeleteRealOsPermissionFailure... 单独因果验证。
            assertEquals(AppErrorCode.LOCAL_WRITE_FAILED, incomplete.lastError)

            // 真实残留文件仍在；wipe_journal 保留 FAILED 记录且包含 SNAPSHOTS、前序 ROOM_USER_DATA 已移除。
            assertTrue(File(snapDir, "$bmId.txt").exists())
            assertTrue(tmpLeftover.exists())
            assertTrue(database.wipeDao().countBookmarks() == 0)
            val unfinished = journalStore.findUnfinished()
            assertTrue(unfinished.isNotEmpty())
            assertTrue(
                unfinished.any {
                    it.phase == WipePhase.FAILED &&
                        WipeScope.SNAPSHOTS in it.remainingScopes &&
                        WipeScope.ROOM_USER_DATA !in it.remainingScopes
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
        }

        // 恢复可写后 resume 不再重复等待边界，清完剩余范围并完成、移除 journal。
        val resumed = wiper.resumeIncomplete()
        assertTrue(resumed is AppResult.Success)
        assertTrue((resumed as AppResult.Success).value is DataWipeOutcome.Completed)
        assertTrue(snapDir.listFiles().isNullOrEmpty())
        assertTrue(journalStore.findUnfinished().isEmpty())
    }

    @Test
    fun mediaDeleteRealOsPermissionFailureIsDetectedThenResumeCompletes() = runBlocking {
        val fixture = createWipeFixture()
        val cacheDir = fixture.cacheDir
        val store = fixture.store
        val journalStore = fixture.journalStore
        val wiper = fixture.wiper

        // 播种正式快照（snapDir 保持正常可写可删，绝不改权限）与媒体缓存。
        val bmId = "media-bm-${UUID.randomUUID()}"
        insertParent(bmId, folderId = null)
        assertTrue(store.write(SnapshotWrite(BookmarkId(bmId), 4, "media-scope-body".toByteArray())) is AppResult.Success)
        val snapDir = File(fixture.filesRoot, "snapshots")
        val snapshotBodyFile = File(snapDir, "$bmId.txt")
        assertTrue(snapshotBodyFile.exists())

        val readerImagesDir = File(cacheDir, "reader_images")
        val subDir = File(readerImagesDir, "sub").apply { mkdirs() }
        val imgFile = File(subDir, "img.bin").apply { writeText("img") }
        assertTrue(imgFile.exists())

        // 只对 reader_images/sub 与 reader_images 根目录两层设只读（先子后父）：
        // img.bin 的 unlink 和 sub 的 rmdir 都因父目录不可写而 EACCES 失败，mediaDir.deleteRecursively() 必返回 false。
        assertTrue(subDir.setWritable(false, false))
        assertTrue(readerImagesDir.setWritable(false, false))

        try {
            val executed = wiper.execute(DataWipeConfirmation("confirm"))
            assertTrue(executed is AppResult.Success)
            val outcome = (executed as AppResult.Success).value
            assertTrue("MEDIA 真实删除失败必须返回 Incomplete", outcome is DataWipeOutcome.Incomplete)
            val incomplete = outcome as DataWipeOutcome.Incomplete
            assertTrue(WipeScope.MEDIA in incomplete.remainingScopes)
            // 因果正控：前序 ROOM_USER_DATA 与 SNAPSHOTS 已成功完成并从 remaining 移除，证明失败确实发生在 clear(MEDIA)。
            assertTrue(WipeScope.ROOM_USER_DATA !in incomplete.remainingScopes)
            assertTrue(WipeScope.SNAPSHOTS !in incomplete.remainingScopes)
            assertEquals(AppErrorCode.LOCAL_WRITE_FAILED, incomplete.lastError)
            // 双重正控：前序快照 .txt 文件与快照 meta 确实已被真实删除，而媒体文件因权限仍在磁盘残留。
            assertFalse(snapshotBodyFile.exists())
            assertNull(database.articleSnapshotMetaDao().findById(bmId))
            assertEquals(0, database.wipeDao().countBookmarks())
            assertTrue(imgFile.exists())

            // journal 行级因果断言：FAILED 行 remainingScopes 含 MEDIA 且不含 SNAPSHOTS。
            val unfinished = journalStore.findUnfinished()
            assertTrue(unfinished.isNotEmpty())
            assertTrue(
                unfinished.any { entry ->
                    entry.phase == WipePhase.FAILED &&
                        WipeScope.MEDIA in entry.remainingScopes &&
                        WipeScope.SNAPSHOTS !in entry.remainingScopes &&
                        WipeScope.ROOM_USER_DATA !in entry.remainingScopes
                },
            )
        } finally {
            // 先恢复父目录再恢复子目录可写权限。
            assertTrue(readerImagesDir.setWritable(true, true))
            assertTrue(subDir.setWritable(true, true))
        }

        val resumed = wiper.resumeIncomplete()
        assertTrue(resumed is AppResult.Success)
        assertTrue((resumed as AppResult.Success).value is DataWipeOutcome.Completed)
        assertTrue(!readerImagesDir.exists() || readerImagesDir.listFiles().isNullOrEmpty())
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

    @Test
    fun clearAllReturnsFailureWhenSnapshotDirNotListable() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val filesRoot = File(context.cacheDir, "clearall-nolist-${System.nanoTime()}").apply { mkdirs() }
        tempRoots.add(filesRoot)
        val store = RoomSnapshotStore(database.articleSnapshotMetaDao(), filesRoot) { System.currentTimeMillis() }
        val bmId = "nolist-bm-${UUID.randomUUID()}"
        insertParent(bmId, folderId = null)
        assertTrue(store.write(SnapshotWrite(BookmarkId(bmId), 4, "nolist-body".toByteArray())) is AppResult.Success)
        val snapDir = File(filesRoot, "snapshots")
        val bodyFile = File(snapDir, "$bmId.txt")
        assertTrue(bodyFile.exists())

        // 只去 r 权限保留 w 权限：exists() 仍为 true 但 listFiles() 返回 null（无读权限）。
        assertTrue(snapDir.setReadable(false, false))
        try {
            assertTrue(snapDir.exists())
            assertTrue("非 root app uid 下无 r 权限目录 listFiles() 必须为 null", snapDir.listFiles() == null)
            val result = store.clearAll()
            assertTrue(result is AppResult.Failure)
            assertEquals(AppErrorCode.LOCAL_WRITE_FAILED, (result as AppResult.Failure).error.code)
            assertTrue(bodyFile.exists())
        } finally {
            snapDir.setReadable(true, true)
            snapDir.setWritable(true, true)
        }
        // 恢复可读后再确认文件确实还在，且后续可正常清空。
        assertTrue(bodyFile.exists())
        assertTrue(store.clearAll() is AppResult.Success)
    }

    @Test
    fun clearCachePreservesDataStoreSettingsAndTagLinks() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dsDir = File(context.cacheDir, "t25-settings-${UUID.randomUUID()}").apply { mkdirs() }
        tempRoots.add(dsDir)
        val settingsDataStore = PreferenceDataStoreFactory.create(
            scope = newDataStoreScope(),
            produceFile = { File(dsDir, "settings.preferences_pb") },
        )
        val settingsRepository = PreferencesSettingsRepository(settingsDataStore)
        assertTrue(settingsRepository.updateDisplay(DisplaySettings(darkTheme = true)) is AppResult.Success)
        val before = settingsRepository.settings.first()
        assertTrue("正控：持久化设置确实不是默认值", before != LocalSettings())
        assertEquals(true, before.display.darkTheme)

        // 播种文件夹、标签及 BookmarkTag 关联，跑真实 clearCache 验证关联行保留。
        val bmId = "t25-bm-${UUID.randomUUID()}"
        val folderId = "t25-folder-$bmId"
        val tagId = "t25-tag-$bmId"
        database.folderDao().insert(
            FolderEntity(folderId, ROOT_PARENT_KEY, "t25-$folderId", "t25-$folderId", 1L, 1_000L, "w", null, null),
        )
        createdFolderIds.add(folderId)
        insertParent(bmId, folderId = folderId)
        database.tagDao().insert(TagEntity(tagId, "t25-$tagId", "t25-$tagId", 1L, 1_000L, "w"))
        createdTagIds.add(tagId)
        database.bookmarkTagDao().insertAll(listOf(BookmarkTagEntity(bmId, tagId)))

        val store = RoomSnapshotStore(database.articleSnapshotMetaDao(), File(dsDir, "files")) { System.currentTimeMillis() }
        val maintenance = LocalDataMaintenance(database, store, context.cacheDir)
        assertTrue(maintenance.clearCache() is AppResult.Success)

        val after = settingsRepository.settings.first()
        assertEquals("clearCache 不得改动任何 DataStore 设置", before, after)
        assertEquals(true, after.display.darkTheme)
        assertEquals(listOf(tagId), database.bookmarkTagDao().tagIdsOf(bmId))
        assertEquals(folderId, database.bookmarkDao().findById(bmId)?.folderId)
    }

    private data class WipeFixture(
        val filesRoot: File,
        val cacheDir: File,
        val store: RoomSnapshotStore,
        val credentialStore: FakeCredentialStore,
        val syncConnectionStore: SyncConnectionStore,
        val journalStore: RoomWipeJournalStore,
        val wiper: DefaultLocalDataWiper,
    )

    private fun newDataStoreScope(): CoroutineScope {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        datastoreScopes.add(scope)
        return scope
    }

    private fun createWipeFixture(): WipeFixture {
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
        val statusDataStore = PreferenceDataStoreFactory.create(
            scope = newDataStoreScope(),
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
        return WipeFixture(
            filesRoot = filesRoot,
            cacheDir = cacheDir,
            store = store,
            credentialStore = credentialStore,
            syncConnectionStore = syncConnectionStore,
            journalStore = journalStore,
            wiper = DefaultLocalDataWiper(journalStore, realScopeStore, awaitSafeBoundary = { true }),
        )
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

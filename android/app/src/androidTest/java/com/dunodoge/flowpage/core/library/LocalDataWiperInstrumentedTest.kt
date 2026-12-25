package com.dunodoge.flowpage.core.library

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.contracts.DataWipeConfirmation
import com.dunodoge.flowpage.core.contracts.DataWipeOutcome
import com.dunodoge.flowpage.core.contracts.WipeScope
import com.dunodoge.flowpage.core.contracts.fake.FakeCredentialStore
import com.dunodoge.flowpage.core.contracts.fake.FakeSettingsRepository
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.SyncConnectionEntity
import com.dunodoge.flowpage.core.diagnostics.FileDiagnosticsRepository
import com.dunodoge.flowpage.core.files.RoomSnapshotStore
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.DisplaySettings
import com.dunodoge.flowpage.core.model.SyncResultKind
import com.dunodoge.flowpage.core.model.SyncDiagnostic
import com.dunodoge.flowpage.core.sync.DefaultSyncEngine
import com.dunodoge.flowpage.core.sync.SyncConnectionStore
import com.dunodoge.flowpage.core.sync.SyncStatus
import com.dunodoge.flowpage.core.sync.SyncStatusStore
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncTrigger
import com.dunodoge.flowpage.core.contracts.SyncUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/**
 * Full local-data wipe over a REAL in-memory Room DB + temp dirs (T26/T27 / task 11.4). Verifies the
 * fault-injected partial wipe reports Incomplete with real residue, the journal row survives, sync is
 * disconnected (engine UNCONFIGURED, no pull-back), and a restart resume clears the rest and completes.
 */
@RunWith(AndroidJUnit4::class)
class LocalDataWiperInstrumentedTest {

    private lateinit var database: FlowPageDatabase
    private lateinit var snapshotStore: RoomSnapshotStore
    private lateinit var settingsRepository: FakeSettingsRepository
    private lateinit var credentialStore: FakeCredentialStore
    private lateinit var syncConnectionStore: SyncConnectionStore
    private lateinit var diagnosticsRepository: FileDiagnosticsRepository
    private lateinit var journalStore: RoomWipeJournalStore
    private lateinit var realScopeStore: RoomWipeScopeStore
    private lateinit var syncStatusStore: SyncStatusStore
    private lateinit var filesDir: File
    private lateinit var cacheDir: File
    private val datastoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val connectionId = ConnectionId("conn-1")

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java).build()
        val base = File(context.cacheDir, "wipe-test-${System.nanoTime()}")
        filesDir = File(base, "files").apply { mkdirs() }
        cacheDir = File(base, "cache").apply { mkdirs() }
        snapshotStore = RoomSnapshotStore(database.articleSnapshotMetaDao(), filesDir) { System.currentTimeMillis() }
        settingsRepository = FakeSettingsRepository()
        credentialStore = FakeCredentialStore()
        syncConnectionStore = SyncConnectionStore(database, credentialStore)
        diagnosticsRepository = FileDiagnosticsRepository(File(filesDir, "diagnostics.jsonl"))
        val statusDataStore = PreferenceDataStoreFactory.create(
            scope = datastoreScope,
            produceFile = { File(base, "sync_status.preferences_pb") },
        )
        syncStatusStore = SyncStatusStore(statusDataStore)
        journalStore = RoomWipeJournalStore(database.wipeJournalDao())
        realScopeStore = RoomWipeScopeStore(
            database = database,
            snapshotStore = snapshotStore,
            diagnosticsRepository = diagnosticsRepository,
            settingsRepository = settingsRepository,
            credentialStore = credentialStore,
            syncConnectionStore = syncConnectionStore,
            cacheDir = cacheDir,
            syncStatusStore = syncStatusStore,
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun faultInjectedWipeIsIncompleteThenResumeCompletesAndNeverPullsBack() = runBlocking {
        seedDeviceData()
        // Snapshot scope clear fails -> the wipe must stop honestly with real residue.
        val failingScope = object : WipeScopeStore {
            override suspend fun count(scope: WipeScope): Int = realScopeStore.count(scope)
            override suspend fun clear(scope: WipeScope) {
                if (scope == WipeScope.SNAPSHOTS) throw IOException("injected snapshot failure")
                realScopeStore.clear(scope)
            }
        }
        val wiper = DefaultLocalDataWiper(journalStore, failingScope, awaitSafeBoundary = { true })

        val outcome = (wiper.execute(DataWipeConfirmation("confirm")) as AppResult.Success).value

        assertTrue(outcome is DataWipeOutcome.Incomplete)
        val incomplete = outcome as DataWipeOutcome.Incomplete
        assertTrue(incomplete.remainingScopes.contains(WipeScope.SNAPSHOTS))
        // Sync disconnected first: no connections, cached id null, credentials gone.
        assertTrue(database.syncConnectionDao().all().isEmpty())
        assertNull(syncConnectionStore.cachedActiveId)
        assertEquals(0, credentialStore.storedCount())
        // Pre-failure scope already cleared; the journal row survives for resume.
        assertEquals(0, database.wipeDao().countBookmarks())
        assertTrue("wipe_journal must survive the user-data cleanup", journalStore.findUnfinished().isNotEmpty())

        // Engine stays UNCONFIGURED and never dispatches a round (no remote pull-back).
        var roundRan = false
        val engine = DefaultSyncEngine(
            configuredConnection = { syncConnectionStore.cachedActiveId },
            online = { true },
            round = { roundRan = true; AppResult.Success(SyncRunResult(0, 0, 0, 0)) },
        )
        assertTrue(engine.requestSync(SyncTrigger.MANUAL) is AppResult.Success)
        assertFalse("no network round may run after the wipe disconnected sync", roundRan)
        assertEquals(SyncUiState.UNCONFIGURED, engine.state.value)

        // Restart: a fresh wiper with the real (non-failing) scope store resumes and completes.
        val restarted = DefaultLocalDataWiper(journalStore, realScopeStore, awaitSafeBoundary = { true })
        val resumed = (restarted.resumeIncomplete() as AppResult.Success).value
        assertTrue(resumed is DataWipeOutcome.Completed)
        assertTrue(journalStore.findUnfinished().isEmpty())
        assertTrue(diagnosticsRepository.observe().first().isEmpty())
        assertEquals(com.dunodoge.flowpage.core.model.LocalSettings(), settingsRepository.settings.first())
        // Resume also finishes the MEDIA + PREFERENCES scopes that the first (failed) pass never reached.
        assertTrue("media cache cleared on resume", File(cacheDir, "reader_images").listFiles().isNullOrEmpty())
        assertNull(syncStatusStore.status.first().lastCompletedAtEpochMillis)
    }

    @Test
    fun fullWipeClearsEveryScopeAndCompletes() = runBlocking {
        seedDeviceData()
        val wiper = DefaultLocalDataWiper(journalStore, realScopeStore, awaitSafeBoundary = { true })

        // Preview reflects the seeded MEDIA file count and the non-default PREFERENCES (settings + last-sync).
        val preview = (wiper.preview() as AppResult.Success).value
        assertEquals(1, preview.scopeCounts[WipeScope.MEDIA])
        assertEquals(1, preview.scopeCounts[WipeScope.PREFERENCES])

        val outcome = (wiper.execute(DataWipeConfirmation("confirm")) as AppResult.Success).value

        assertTrue(outcome is DataWipeOutcome.Completed)
        assertEquals(WipeScope.values().toSet(), (outcome as DataWipeOutcome.Completed).clearedScopes)
        assertEquals(0, database.wipeDao().countBookmarks())
        assertTrue(database.syncConnectionDao().all().isEmpty())
        assertNull(syncConnectionStore.cachedActiveId)
        assertEquals(0, credentialStore.storedCount())
        assertTrue(diagnosticsRepository.observe().first().isEmpty())
        assertEquals(com.dunodoge.flowpage.core.model.LocalSettings(), settingsRepository.settings.first())
        // MEDIA scope: the rebuildable reader-image cache is gone; preview count returns to 0.
        assertTrue("reader_images cache cleared", File(cacheDir, "reader_images").listFiles().isNullOrEmpty())
        assertEquals(0, wiper.let { (it.preview() as AppResult.Success).value.scopeCounts[WipeScope.MEDIA] })
        // The persisted last-sync summary is wiped so the sync page shows no stale "last synced".
        assertNull(syncStatusStore.status.first().lastCompletedAtEpochMillis)
        assertTrue("completed wipe removes its journal row", journalStore.findUnfinished().isEmpty())
    }

    private suspend fun seedDeviceData() {
        database.bookmarkDao().insert(
            BookmarkEntity(
                id = "b1",
                url = "https://example.com/a",
                title = "A",
                folderId = null,
                rev = 1L,
                modifiedAt = 1_000L,
                writerId = "w",
                deletedAt = null,
                purgeAfter = null,
            ),
        )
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
        credentialStore.replace(connectionId, CredentialMaterial.of("secret"))
        settingsRepository.updateDisplay(DisplaySettings(darkTheme = true))
        syncStatusStore.recordCompleted(
            SyncStatus(lastCompletedAtEpochMillis = 9_000L, lastResultKind = SyncResultKind.SUCCESS, succeeded = 2),
        )
        diagnosticsRepository.record(SyncDiagnostic(SyncResultKind.SUCCESS, 5L, null, 2))
        File(filesDir, "snapshots").mkdirs()
        File(File(filesDir, "snapshots"), "b1.txt").writeText("body")
        File(cacheDir, "reader_images").mkdirs()
        File(File(cacheDir, "reader_images"), "img.bin").writeText("img")
    }
}
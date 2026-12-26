package com.dunodoge.flowpage.app

import android.app.Application
import android.content.Context
import androidx.core.net.toUri

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BatchWriteRepository
import com.dunodoge.flowpage.core.contracts.CaptureUseCase
import com.dunodoge.flowpage.core.contracts.DataWipeOutcome
import com.dunodoge.flowpage.core.contracts.DetailWriteRepository
import com.dunodoge.flowpage.core.contracts.DiagnosticsRepository
import com.dunodoge.flowpage.core.contracts.DraftStore
import com.dunodoge.flowpage.core.contracts.ExternalContentNavigator
import com.dunodoge.flowpage.core.contracts.ImageRepository
import com.dunodoge.flowpage.core.contracts.IntakeUseCases
import com.dunodoge.flowpage.core.contracts.LibraryRepository
import com.dunodoge.flowpage.core.contracts.LocalDataWiper
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.OrganizerRepository
import com.dunodoge.flowpage.core.contracts.ReaderRepository
import com.dunodoge.flowpage.core.contracts.SettingsRepository
import com.dunodoge.flowpage.core.contracts.SyncEngine
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncUiState
import com.dunodoge.flowpage.core.contracts.TransferUseCases
import com.dunodoge.flowpage.core.transfer.AndroidSafImportGateway
import com.dunodoge.flowpage.core.transfer.DefaultTransferUseCases
import com.dunodoge.flowpage.core.transfer.ImportSourceHolder
import com.dunodoge.flowpage.core.transfer.SafExportTarget
import com.dunodoge.flowpage.feature.transfer.AndroidShareLauncher
import com.dunodoge.flowpage.core.datastore.PreferencesSettingsRepository
import com.dunodoge.flowpage.core.diagnostics.FileDiagnosticsRepository
import com.dunodoge.flowpage.core.files.FileDraftStore
import com.dunodoge.flowpage.core.intake.ConfirmIntakeUseCase
import com.dunodoge.flowpage.core.intake.DefaultCaptureUseCase
import com.dunodoge.flowpage.core.intake.DefaultIntakeUseCases
import com.dunodoge.flowpage.core.intake.ExplicitHttpLinkExtractor
import com.dunodoge.flowpage.core.intake.ExtractionProviderRegistry
import com.dunodoge.flowpage.core.intake.HttpPageMetadataFetcher
import com.dunodoge.flowpage.core.intake.IntakePreviewUseCase
import com.dunodoge.flowpage.core.intake.PageMetadataFetcher
import com.dunodoge.flowpage.core.intake.PrepareIntakeUseCase
import com.dunodoge.flowpage.core.library.CaptureBookmarkStore
import com.dunodoge.flowpage.core.library.DefaultLocalDataWiper
import com.dunodoge.flowpage.core.library.LocalDataModule
import com.dunodoge.flowpage.core.library.RoomCaptureBookmarkStore
import com.dunodoge.flowpage.core.media.AndroidExternalLauncher
import com.dunodoge.flowpage.core.media.AndroidSchemeLauncher
import com.dunodoge.flowpage.core.media.CoilImageRepository
import com.dunodoge.flowpage.core.media.CoilReaderImageLoader
import com.dunodoge.flowpage.core.media.DefaultExternalContentNavigator
import com.dunodoge.flowpage.core.media.MediaSessionController
import com.dunodoge.flowpage.core.media.createReaderImageLoader
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.network.HttpTransport
import com.dunodoge.flowpage.core.network.HttpTransportConfig
import com.dunodoge.flowpage.core.network.OkHttpTransport
import com.dunodoge.flowpage.core.reader.ArticleFetchUseCase
import com.dunodoge.flowpage.core.reader.ReaderCapabilitySource
import com.dunodoge.flowpage.core.security.KeystoreCredentialStore
import com.dunodoge.flowpage.core.sync.DefaultSyncEngine
import com.dunodoge.flowpage.core.sync.RoomSyncLocalSource
import com.dunodoge.flowpage.core.sync.RoomSyncLocalStore
import com.dunodoge.flowpage.core.sync.SyncConnectionStore
import com.dunodoge.flowpage.core.sync.SyncDiagnosticRecorder
import com.dunodoge.flowpage.core.sync.SyncStatusFactory
import com.dunodoge.flowpage.core.sync.SyncStatusStore
import com.dunodoge.flowpage.core.sync.WebDavClientFactory
import com.dunodoge.flowpage.core.sync.WebDavSyncRoundExecutor
import com.dunodoge.flowpage.core.sync.SyncCollectionProvisioner
import com.dunodoge.flowpage.core.sync.authorizedConnectionsFor
import com.dunodoge.flowpage.core.contracts.TransportResult
import com.dunodoge.flowpage.feature.shell.FeatureDependencies
import com.dunodoge.flowpage.feature.shell.ReleaseFeatureGates
import com.dunodoge.flowpage.feature.sync.SyncTriggers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Manual dependency-injection composition root (design D06 / D13 / B-07). Owns the local data stack,
 * the settings DataStore, the Keystore credential store, the persisted sync-connection registry, and
 * the foreground sync coordinator.
 *
 * The engine's configured-connection gate reads [SyncConnectionStore.cachedActiveId], which is only
 * non-null for a verified connection; with no verified connection the engine stays `UNCONFIGURED` and
 * performs zero network work. A configured+verified connection runs real WebDAV reconciliation via
 * [WebDavSyncRoundExecutor].
 */
class AppContainer(application: Application) {

    private val application: Application = application
    private val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * False until startup has resolved any unfinished full wipe (task 11.4). While false the engine gate
     * reports no active connection, so a first foreground auto-sync can never re-hydrate remote data
     * before an interrupted wipe has finished disconnecting and clearing the device.
     */
    @Volatile
    private var wipeSettled: Boolean = false

    /** Application context for framework-level assembly (database paths, DataStore, files, etc.). */
    val applicationContext: Context = application.applicationContext

    /**
     * Verified extraction-provider registry (task 4.5). Empty in production until B-05 verifies a
     * provider for a content-matrix row; an empty registry exposes no extraction (ARTICLE capture is
     * Unsupported) rather than faking success.
     */
    val extractionProviderRegistry: ExtractionProviderRegistry by lazy {
        ExtractionProviderRegistry(providers = emptyList())
    }

    /**
     * Reader body-fetch capability port (task 7.3 / R27): the reader offers FETCH_SNAPSHOT only when the
     * SAME verified registry used by capture covers the bookmark host. With the production empty registry
     * every bookmark keeps OPEN_ORIGINAL only, so an unregistered source never shows an extraction entry.
     */
    private val readerCapabilitySource: ReaderCapabilitySource by lazy {
        val registry = extractionProviderRegistry
        ReaderCapabilitySource { url ->
            // A stored link that no longer parses cannot be fetched; answer false instead of throwing
            // inside the reader's state resolution.
            val normalized = runCatching { NormalizedUrl.requireValid(url) }.getOrNull()
            normalized != null && registry.supports(normalized)
        }
    }

    /** Real local data stack: Room database + library repository + snapshot store + reader + maintenance. */
    val localData: LocalDataModule by lazy {
        LocalDataModule.create(
            applicationContext,
            readerCapabilities = readerCapabilitySource,
            // Outbox gate: a production saveBookmark on a verified connection must enqueue a sync
            // intent. Previously this defaulted to emptyList(), so local writes never entered the
            // outbox (no sync). Only the verified active connection authorizes enqueue.
            authorizedConnections = { authorizedConnectionsFor(syncConnectionStore.cachedActiveId) },
        )
    }

    /** Real Room-backed library repository (single owner of the on-device database). */
    val libraryRepository: LibraryRepository by lazy { localData.libraryRepository }

    /** Batch write surface for the collection multi-select toolbar (task 6.6 / L14 / L15). */
    val batchRepository: BatchWriteRepository by lazy { localData.batchRepository }

    /** Organizer data surface for the folder-tree/tag screens (task 6.7 / L16-L19). */
    val organizerRepository: OrganizerRepository by lazy { localData.organizerRepository }

    /** Detail read/write surface for the bookmark detail screen (task 6.8 / L21-L26). */
    val detailRepository: DetailWriteRepository by lazy {
        localData.libraryRepository as DetailWriteRepository
    }

    /** Reader observation + local reading-position surface (task 7.2 / R05/R08/R09/R10/R11). */
    val readerRepository: ReaderRepository by lazy { localData.readerRepository }

    /**
     * Private, bounded intake draft store (task 4.1). Local-only: never synced, exported or diagnosed,
     * and it never writes a Bookmark/outbox (a draft is not a collection fact).
     */
    val draftStore: DraftStore by lazy { FileDraftStore(applicationContext.filesDir) }

    /** Prepares recoverable intake drafts for all six entry points (task 4.1); committing is 4.4. */
    val prepareIntakeUseCase: PrepareIntakeUseCase by lazy {
        PrepareIntakeUseCase(draftStore = draftStore, extractor = ExplicitHttpLinkExtractor())
    }

    /** Commits a prepared draft per item in independent transactions (task 4.4). */
    val confirmIntakeUseCase: ConfirmIntakeUseCase by lazy {
        ConfirmIntakeUseCase(draftStore = draftStore, repository = libraryRepository)
    }

    /**
     * Unified intake use cases consumed by the intake UI (tasks 4.6/4.7): prepare + remove + confirm +
     * cancel over one draft store. Nothing here is a collection fact until [IntakeUseCases.confirm].
     */
    val intakeUseCases: IntakeUseCases by lazy {
        DefaultIntakeUseCases(prepareUseCase = prepareIntakeUseCase, confirmUseCase = confirmIntakeUseCase)
    }

    /**
     * Read-only preview duplicate detection for the intake screen (task 4.3/4.6): annotates each OK
     * item with the current location of an already-existing bookmark. Confirmation re-reads Room, so
     * this annotation is a preview only and never used to write.
     */
    val intakePreviewUseCase: IntakePreviewUseCase by lazy {
        IntakePreviewUseCase(draftStore = draftStore, repository = libraryRepository)
    }

    /**
     * Credential-free HTTP transport for fetching ordinary public web pages (metadata capture, task
     * 4.5). It follows redirects, installs no Authorization and no same-origin guard, and applies a
     * bounded response size. It MUST NOT be the WebDAV client — that one carries credentials and is
     * forbidden from following redirects, so it can neither fetch arbitrary pages nor safely be reused.
     */
    private val pageFetchTransport: HttpTransport by lazy {
        OkHttpTransport.createForPageFetch(
            config = HttpTransportConfig(
                connectTimeoutMillis = 15_000L,
                readTimeoutMillis = 30_000L,
                maxResponseBytes = 8L * 1024L * 1024L,
            ),
        )
    }

    /** Generic page metadata reader (title/description) over [pageFetchTransport]. */
    val pageMetadataFetcher: PageMetadataFetcher by lazy { HttpPageMetadataFetcher(pageFetchTransport) }

    /** Capture store sharing the local database + snapshot store through the single write coordinator. */
    private val captureBookmarkStore: CaptureBookmarkStore by lazy {
        RoomCaptureBookmarkStore.create(
            database = localData.database,
            writerId = WriterId("app-capture-writer"),
            snapshotStore = localData.snapshotStore,
        )
    }

    /** Post-commit metadata/article capture (task 4.5); enriches an already-saved bookmark, never rolls it back. */
    val captureUseCase: CaptureUseCase by lazy {
        DefaultCaptureUseCase(
            store = captureBookmarkStore,
            metadataFetcher = pageMetadataFetcher,
            providers = extractionProviderRegistry,
        )
    }

    /**
     * Reader body fetch for an already-saved bookmark (task 7.3 / R02 / R03): reads the live bookmark
     * version, then reuses [captureUseCase]'s version-guarded ARTICLE capture. Unsupported/Pending/Failed/
     * Rejected are returned as-is and this use case never modifies the bookmark directly.
     */
    val articleFetch: ArticleFetchUseCase by lazy {
        ArticleFetchUseCase(versionSource = localData.bookmarkVersionSource, capture = captureUseCase)
    }

    /** Real DataStore-backed settings repository (single source of device preferences). */
    val settingsRepository: SettingsRepository by lazy { PreferencesSettingsRepository.create(applicationContext) }

    /** Single Coil loader shared by the reader image pipeline (decode + in-memory cache), task 8.1. */
    private val readerImageLoader: coil3.ImageLoader by lazy { createReaderImageLoader(applicationContext) }

    /**
     * Reader image repository (tasks 8.1 / R12-R15): visible-only, switch-gated, rebuildable file cache.
     * It shares the credential-free page transport; it is never called for off-screen images.
     */
    /**
     * Strongly typed external open strategy (tasks 8.2 / R22-R24): Custom Tabs first, system web fallback,
     * honest Cancelled/Unsupported/Failed outcomes, never a bookmark write.
     */
    val externalNavigator: ExternalContentNavigator by lazy {
        DefaultExternalContentNavigator(AndroidExternalLauncher(applicationContext))
    }

    /** Single-instance media lifecycle manager shared by every reader route (tasks 8.3 / R20 / R21). */
    val mediaSessionController: MediaSessionController by lazy { MediaSessionController() }

    /** Confirmed non-HTTP scheme delivery (task 8.5 / R23). */
    private val schemeLauncher: com.dunodoge.flowpage.core.media.SchemeLauncher by lazy {
        AndroidSchemeLauncher(applicationContext)
    }

    /** Thread-safe holder for the single import URI currently being prepared (task 9.5). */
    val importSourceHolder: ImportSourceHolder = ImportSourceHolder()

    /**
     * Import/export/share use cases (tasks 9.5/9.6). The SAF gateway resolves the delivered URI lazily
     * from [importSourceHolder]; import is a local operation so no sync connection is required.
     */
    val transferUseCases: TransferUseCases by lazy {
        DefaultTransferUseCases(
            gateway = AndroidSafImportGateway(applicationContext) {
                importSourceHolder.peek()?.let { value -> value.toUri() }
            },
            database = localData.database,
            exportTempDir = { applicationContext.cacheDir },
        )
    }

    val imageRepository: ImageRepository by lazy {
        CoilImageRepository(
            loader = CoilReaderImageLoader(
                context = applicationContext,
                imageLoader = readerImageLoader,
                transport = pageFetchTransport,
            ),
            settingsRepository = settingsRepository,
        )
    }

    /** Keystore-backed credential store (ciphertext only; password never persisted in plaintext). */
    val credentialStore: KeystoreCredentialStore by lazy { KeystoreCredentialStore(applicationContext) }

    /** Persisted sync-connection registry (Room `sync_connections` + credential wiring). */
    val syncConnectionStore: SyncConnectionStore by lazy {
        SyncConnectionStore(localData.database, credentialStore)
    }

    /**
     * Bounded, local-only sync diagnostics store (task 11.2 / T23). The composition root records one
     * four-field [com.dunodoge.flowpage.core.model.SyncDiagnostic] per dispatched sync round here; there
     * is no upload channel. The sync page reads it through [FeatureDependencies].
     */
    val diagnosticsRepository: DiagnosticsRepository by lazy {
        FileDiagnosticsRepository.create(applicationContext)
    }

    /**
     * Last-completed sync timestamp store (task 11.5 / T21). Separate from the settings contract because
     * "when did sync last finish" is operational state, not a user preference.
     */
    val syncStatusStore: SyncStatusStore by lazy { SyncStatusStore.create(applicationContext) }

    /** Foreground sync coordinator with a real reconciliation round for the active connection. */
    val syncEngine: SyncEngine by lazy {
        DefaultSyncEngine(
            configuredConnection = { if (wipeSettled) syncConnectionStore.cachedActiveId else null },
            online = { true },
            round = { connectionId ->
                val startedAt = System.currentTimeMillis()
                val result = runSyncRound(connectionId)
                val completedAt = System.currentTimeMillis()
                val durationMillis = completedAt - startedAt
                // Record one diagnostic per REAL dispatched round off the critical path; recording
                // failures must never change the sync outcome (fire-and-forget, results ignored).
                val diagnostic = SyncDiagnosticRecorder.record(result, durationMillis)
                // SINGLE writer for the persisted last-sync summary (manual + automatic share this path):
                // time, result kind, truthful four-bucket counts and the local-write-error flag (M1/M2).
                val status = SyncStatusFactory.fromCompletion(completedAt, result)
                appScope.launch {
                    runCatching { diagnosticsRepository.record(diagnostic) }
                    runCatching { syncStatusStore.recordCompleted(status) }
                }
                result
            },
        )
    }

    /**
     * Runs the actual WebDAV reconciliation for [connectionId]. Returns a credential-unavailable failure
     * when the configured id no longer resolves to a saved connection (never silently "succeeds").
     */
    private suspend fun runSyncRound(connectionId: ConnectionId): AppResult<SyncRunResult> {
        val connection = syncConnectionStore.get(connectionId)
            ?: return AppResult.Failure(AppError(AppErrorCode.CREDENTIAL_UNAVAILABLE, OperationKind.SYNC))
        val client = WebDavClientFactory.create(connection, credentialStore)
        return WebDavSyncRoundExecutor(
            client = client,
            store = RoomSyncLocalStore(localData.database),
            source = RoomSyncLocalSource(localData.database),
            snapshotSyncEnabled = { false },
            clock = { System.currentTimeMillis() },
            writerId = WriterId("app-writer"),
            // G1: provision the sync collections (MKCOL bookmarks/folders/tombstones) before any
            // read/write. 坚果云 rejects root-level writes, so sub-path PUT requires the collections to
            // exist; without this every fresh-remote round would fail REMOTE_PROTOCOL_ERROR.
            collectionProvisioner = SyncCollectionProvisioner { collection ->
                client.ensureCollection(collection) is TransportResult.Success
            },
        ).run(connectionId)
    }

    /**
     * Polls the engine until it is no longer SYNCING (bounded). Returns true at a safe boundary, false
     * on timeout so the wipe performs no destructive deletion mid-sync (task 11.4 design D21).
     */
    private suspend fun awaitSyncSafeBoundary(timeoutMillis: Long = 5_000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (syncEngine.state.value == SyncUiState.SYNCING) {
            if (System.currentTimeMillis() >= deadline) return false
            delay(50L)
        }
        return true
    }

    /**
     * Full local-data wipe (task 11.4). Writes a WipeJournal row, disconnects/disables sync first, waits
     * for a safe boundary, then clears every scope; remote data is never touched. An interrupted wipe is
     * resumed at startup, keeping sync disconnected.
     */
    val localDataWiper: LocalDataWiper by lazy {
        DefaultLocalDataWiper.create(
            database = localData.database,
            snapshotStore = localData.roomSnapshotStore,
            diagnosticsRepository = diagnosticsRepository,
            settingsRepository = settingsRepository,
            credentialStore = credentialStore,
            syncConnectionStore = syncConnectionStore,
            syncStatusStore = syncStatusStore,
            cacheDir = applicationContext.cacheDir,
            awaitSafeBoundary = { awaitSyncSafeBoundary() },
        )
    }

    /** UI shell dependencies wired to the real repositories and the foreground sync coordinator. */
    val featureDependencies: FeatureDependencies by lazy {
        FeatureDependencies.production(
            libraryRepository = libraryRepository,
            settingsRepository = settingsRepository,
            localData = localData,
            localDataWiper = localDataWiper,
            syncEngine = syncEngine,
            syncConnectionStore = syncConnectionStore,
            intakeUseCases = intakeUseCases,
            intakePreviewUseCase = intakePreviewUseCase,
            captureUseCase = captureUseCase,
            libraryPagingFeed = localData.libraryFeed,
            batchRepository = batchRepository,
            organizerRepository = organizerRepository,
            detailRepository = detailRepository,
            readerRepository = readerRepository,
            articleFetch = articleFetch,
            imageRepository = imageRepository,
            externalNavigator = externalNavigator,
            mediaSessionController = mediaSessionController,
            schemeLauncher = schemeLauncher,
            transferUseCases = transferUseCases,
            importSourceHolder = importSourceHolder,
            createExportTarget = { uriString -> SafExportTarget(applicationContext, uriString.toUri()) },
            shareLauncher = AndroidShareLauncher(applicationContext),
            diagnosticsRepository = diagnosticsRepository,
            syncStatusStore = syncStatusStore,
            releasedGroups = ReleaseFeatureGates.released,
        )
    }

    init {
        // Startup order matters: resolve any unfinished full wipe (which disconnects sync and clears the
        // device) BEFORE the wipeSettled gate opens, so a first foreground auto-sync can never pull the
        // old remote library back into a device that was meant to be cleared.
        appScope.launch {
            runCatching { syncConnectionStore.warmUp() }
            val resumeOutcome = runCatching { localDataWiper.resumeIncomplete() }.getOrNull()
            wipeSettled = when (resumeOutcome) {
                is AppResult.Success -> resumeOutcome.value !is DataWipeOutcome.Incomplete
                is AppResult.Failure -> false
                null -> false
            }
        }
        // Fire-and-forget derived sort-key backfill (task 5.2): keys fill in after first paint so the
        // determininistic A–Z/#/domain order is correct for pre-existing (v2) rows without blocking boot.
        appScope.launch { runCatching { localData.backfillDerivedSortKeys() } }
        SyncTriggers(syncEngine).start(application)
    }
}
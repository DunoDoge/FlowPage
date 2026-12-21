package com.dunodoge.flowpage.app

import android.app.Application
import android.content.Context
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.DraftStore
import com.dunodoge.flowpage.core.contracts.IntakeUseCases
import com.dunodoge.flowpage.core.contracts.LibraryRepository
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.SettingsRepository
import com.dunodoge.flowpage.core.contracts.SyncEngine
import com.dunodoge.flowpage.core.datastore.PreferencesSettingsRepository
import com.dunodoge.flowpage.core.files.FileDraftStore
import com.dunodoge.flowpage.core.intake.ConfirmIntakeUseCase
import com.dunodoge.flowpage.core.intake.DefaultIntakeUseCases
import com.dunodoge.flowpage.core.intake.ExplicitHttpLinkExtractor
import com.dunodoge.flowpage.core.intake.PrepareIntakeUseCase
import com.dunodoge.flowpage.core.library.LocalDataModule
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.security.KeystoreCredentialStore
import com.dunodoge.flowpage.core.sync.DefaultSyncEngine
import com.dunodoge.flowpage.core.sync.RoomSyncLocalSource
import com.dunodoge.flowpage.core.sync.RoomSyncLocalStore
import com.dunodoge.flowpage.core.sync.SyncConnectionStore
import com.dunodoge.flowpage.core.sync.WebDavClientFactory
import com.dunodoge.flowpage.core.sync.WebDavSyncRoundExecutor
import com.dunodoge.flowpage.feature.shell.FeatureDependencies
import com.dunodoge.flowpage.feature.sync.SyncTriggers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

    /** Application context for framework-level assembly (database paths, DataStore, files, etc.). */
    val applicationContext: Context = application.applicationContext

    /** Real local data stack: Room database + library repository + snapshot store + maintenance. */
    val localData: LocalDataModule by lazy { LocalDataModule.create(applicationContext) }

    /** Real Room-backed library repository (single owner of the on-device database). */
    val libraryRepository: LibraryRepository by lazy { localData.libraryRepository }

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

    /** Real DataStore-backed settings repository (single source of device preferences). */
    val settingsRepository: SettingsRepository by lazy { PreferencesSettingsRepository.create(applicationContext) }

    /** Keystore-backed credential store (ciphertext only; password never persisted in plaintext). */
    val credentialStore: KeystoreCredentialStore by lazy { KeystoreCredentialStore(applicationContext) }

    /** Persisted sync-connection registry (Room `sync_connections` + credential wiring). */
    val syncConnectionStore: SyncConnectionStore by lazy {
        SyncConnectionStore(localData.database, credentialStore)
    }

    /** Foreground sync coordinator with a real reconciliation round for the active connection. */
    val syncEngine: SyncEngine by lazy {
        DefaultSyncEngine(
            configuredConnection = { syncConnectionStore.cachedActiveId },
            online = { true },
            round = { connectionId ->
                val connection = syncConnectionStore.get(connectionId)
                if (connection == null) {
                    AppResult.Failure(AppError(AppErrorCode.CREDENTIAL_UNAVAILABLE, OperationKind.SYNC))
                } else {
                    val client = WebDavClientFactory.create(connection, credentialStore)
                    WebDavSyncRoundExecutor(
                        client = client,
                        store = RoomSyncLocalStore(localData.database),
                        source = RoomSyncLocalSource(localData.database),
                        snapshotSyncEnabled = { false },
                        clock = { System.currentTimeMillis() },
                        writerId = WriterId("app-writer"),
                    ).run(connectionId)
                }
            },
        )
    }

    /** UI shell dependencies wired to the real repositories and the foreground sync coordinator. */
    val featureDependencies: FeatureDependencies by lazy {
        FeatureDependencies.production(
            libraryRepository = libraryRepository,
            settingsRepository = settingsRepository,
            localData = localData,
            syncEngine = syncEngine,
            syncConnectionStore = syncConnectionStore,
        )
    }

    init {
        appScope.launch { syncConnectionStore.warmUp() }
        SyncTriggers(syncEngine).start(application)
    }
}
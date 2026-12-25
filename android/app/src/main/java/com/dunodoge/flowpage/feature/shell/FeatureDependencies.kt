package com.dunodoge.flowpage.feature.shell

import com.dunodoge.flowpage.core.contracts.CaptureUseCase
import com.dunodoge.flowpage.core.contracts.BatchWriteRepository
import com.dunodoge.flowpage.core.contracts.Connectivity
import com.dunodoge.flowpage.core.contracts.DetailWriteRepository
import com.dunodoge.flowpage.core.contracts.DiagnosticsRepository
import com.dunodoge.flowpage.core.contracts.ExternalContentNavigator
import com.dunodoge.flowpage.core.contracts.ImageRepository
import com.dunodoge.flowpage.core.media.MediaSessionController
import com.dunodoge.flowpage.core.media.SchemeLauncher
import com.dunodoge.flowpage.core.contracts.IntakeUseCases
import com.dunodoge.flowpage.core.contracts.LibraryRepository
import com.dunodoge.flowpage.core.contracts.LocalDataWiper
import com.dunodoge.flowpage.core.contracts.OrganizerRepository
import com.dunodoge.flowpage.core.contracts.ReaderRepository
import com.dunodoge.flowpage.core.contracts.SettingsRepository
import com.dunodoge.flowpage.core.contracts.SyncEngine
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.contracts.TransferUseCases
import com.dunodoge.flowpage.core.transfer.ImportSourceHolder
import com.dunodoge.flowpage.feature.transfer.ShareLauncher
import com.dunodoge.flowpage.core.intake.IntakePreviewUseCase
import com.dunodoge.flowpage.core.library.LibraryPagingFeed
import com.dunodoge.flowpage.core.library.LocalDataModule
import com.dunodoge.flowpage.core.reader.ArticleFetchUseCase
import com.dunodoge.flowpage.core.sync.SyncConnectionStore
import com.dunodoge.flowpage.core.sync.SyncStatusStore
import com.dunodoge.flowpage.feature.common.MutableConnectivitySource
import com.dunodoge.flowpage.feature.permission.PermissionGateway

/**
 * Dependencies for the UI shell. Constructed once in the composition root and passed down.
 *
 * [production] wires the real [LibraryRepository] / [SettingsRepository] and the caller-supplied,
 * real [SyncEngine] (built in the composition root). Test doubles live only in the test source set
 * (`src/sharedTest/.../core/contracts/fake`), so a release build never links fake services or debug
 * backdoors (task 15.1).
 *
 * [localData] (snapshot store + reading positions + lifecycle maintenance) is optional so pure UI /
 * in-memory tests can omit it; the settings page hides snapshot/maintenance actions when it is null.
 */
class FeatureDependencies(
    val libraryRepository: LibraryRepository,
    val settingsRepository: SettingsRepository,
    val syncEngine: SyncEngine,
    val connectivity: MutableConnectivitySource,
    val permissionGateway: PermissionGateway,
    val localData: LocalDataModule? = null,
    /**
     * Full local-data wipe use case (task 11.7 / §11.4). Null in in-memory UI tests where the data-control
     * page hides the "clear all" entry entirely (no placeholder); production supplies the assembled wiper.
     */
    val localDataWiper: LocalDataWiper? = null,
    /**
     * Persisted sync-connection registry used by the sync-setup surface (task 9.2/9.3/9.4). Null in
     * in-memory UI tests where the settings page hides the setup section; the production composition
     * root always supplies the real store.
     */
    val syncConnectionStore: SyncConnectionStore? = null,
    /**
     * Unified intake use cases (prepare/remove/confirm/cancel) consumed by the intake screen (tasks
     * 4.6/4.7). Null only for in-memory UI tests that never navigate to the intake screen; the
     * production composition root always supplies the real use cases.
     */
    val intakeUseCases: IntakeUseCases? = null,
    /** Read-only preview duplicate detection used by the intake screen (task 4.3/4.6). */
    val intakePreviewUseCase: IntakePreviewUseCase? = null,
    /**
     * Post-commit metadata capture wired into the intake confirm flow (task 4.10 / I12/I13). Null in pure
     * UI tests; the production composition root always supplies the real use case so a saved bookmark can
     * be enriched (or honestly left PENDING offline) without ever rolling back.
     */
    val captureUseCase: CaptureUseCase? = null,
    /**
     * Keyset paging + live view counts for the collection list (tasks 5.4–5.6). In production this is the
     * same Room-backed store as [libraryRepository] (design: one source of truth). Null in pure in-memory
     * UI tests, where the list falls back to a plain non-paged read instead of faking pages.
     */
    val libraryPagingFeed: LibraryPagingFeed? = null,
    /**
     * Batch write surface for the multi-select toolbar (task 6.6 / L14 / L15 / L31). Null in pure in-memory
     * UI tests, where the collection screen hides the batch entry (no placeholder action bar).
     */
    val batchRepository: BatchWriteRepository? = null,
    /**
     * Organizer data surface for the folder-tree/tag screens (task 6.7 / L16-L19). Null in pure in-memory
     * UI tests, where the organizer screens hide their entry.
     */
    val organizerRepository: OrganizerRepository? = null,
    /**
     * Detail read/write surface for the bookmark detail screen (task 6.8 / L21 / L22 / L23 / L26). In
     * production this is the same Room-backed store as [libraryRepository]; null in pure in-memory UI
     * tests where the detail screen is not assembled.
     */
    val detailRepository: DetailWriteRepository? = null,
    /**
     * Reader observation + local reading-position surface (tasks 7.2/7.4/7.5). Null in pure in-memory UI
     * tests: the detail screen then hides the "阅读正文" entry entirely instead of opening a fake reader
     * (R27 — no placeholder entry).
     */
    val readerRepository: ReaderRepository? = null,
    /**
     * Reader body-fetch use case (tasks 7.3/7.5). Wired together with [readerRepository]; the fetch
     * action is only offered when both are present.
     */
    val articleFetch: ArticleFetchUseCase? = null,
    /**
     * Reader image pipeline (tasks 8.1 / R12-R15). Null in pure in-memory UI tests: image blocks then keep
     * their static placeholder and load nothing (never a fabricated image).
     */
    val imageRepository: ImageRepository? = null,
    /**
     * Strongly typed external open strategy (tasks 8.2 / R22-R24). Null in pure UI tests: the reader keeps
     * its legacy in-route web fallback and never fakes an external open.
     */
    val externalNavigator: ExternalContentNavigator? = null,
    /**
     * Single-instance media lifecycle manager (tasks 8.3 / R20 / R21). Null in pure UI tests: the external
     * layer then has no player to stop and simply allows no embedded playback.
     */
    val mediaSessionController: MediaSessionController? = null,
    /** Confirmed non-HTTP scheme delivery port (task 8.5 / R23). Null in pure UI tests. */
    val schemeLauncher: SchemeLauncher? = null,
    /**
     * Import/export/share use cases consumed by the import screen (tasks 9.5/9.6). Null in pure UI tests
     * that never open import; the production composition root always supplies the real use cases.
     */
    val transferUseCases: TransferUseCases? = null,
    /** Thread-safe holder of the pending import URI (task 9.5); production wires the shared instance. */
    val importSourceHolder: ImportSourceHolder? = null,
    /** SAF write-target factory for export (task 10.5); production wires SafExportTarget. Null in UI tests. */
    val createExportTarget: ((String) -> SafTarget)? = null,
    /** System sharesheet launcher (task 10.6); production wires AndroidShareLauncher. Null in UI tests. */
    val shareLauncher: ShareLauncher? = null,
    /**
     * Local, bounded sync diagnostics store (task 11.2 / T23). Null in pure UI tests; the production
     * composition root always supplies the real file-backed repository. Read-only here: the recording
     * writer lives in the sync round wiring.
     */
    val diagnosticsRepository: DiagnosticsRepository? = null,
    /**
     * Last-completed sync timestamp store shared with the sync page (task 11.5 / T21). Null in pure UI
     * tests where the sync page shows "尚未同步"; production supplies the real DataStore-backed store.
     */
    val syncStatusStore: SyncStatusStore? = null,
) {
    companion object {
        /** Real assembly: real repositories + the caller-supplied real sync engine. */
        fun production(
            libraryRepository: LibraryRepository,
            settingsRepository: SettingsRepository,
            syncEngine: SyncEngine,
            localData: LocalDataModule? = null,
            localDataWiper: LocalDataWiper? = null,
            syncConnectionStore: SyncConnectionStore? = null,
            intakeUseCases: IntakeUseCases? = null,
            intakePreviewUseCase: IntakePreviewUseCase? = null,
            captureUseCase: CaptureUseCase? = null,
            libraryPagingFeed: LibraryPagingFeed? = null,
            batchRepository: BatchWriteRepository? = null,
            organizerRepository: OrganizerRepository? = null,
            detailRepository: DetailWriteRepository? = null,
            readerRepository: ReaderRepository? = null,
            articleFetch: ArticleFetchUseCase? = null,
            imageRepository: ImageRepository? = null,
            externalNavigator: ExternalContentNavigator? = null,
            mediaSessionController: MediaSessionController? = null,
            schemeLauncher: SchemeLauncher? = null,
            transferUseCases: TransferUseCases? = null,
            importSourceHolder: ImportSourceHolder? = null,
            createExportTarget: ((String) -> SafTarget)? = null,
            shareLauncher: ShareLauncher? = null,
            diagnosticsRepository: DiagnosticsRepository? = null,
            syncStatusStore: SyncStatusStore? = null,
            /**
             * Groups released in this build (§12.6). Default [FeatureGroup.ALL] keeps every verified
             * entry; an absent group has its entries hidden (its deps are nulled), never a placeholder.
             * Rollback = drop a group token from the release list only; schema/data are untouched.
             */
            releasedGroups: Set<FeatureGroup> = FeatureGroup.ALL,
        ): FeatureDependencies = FeatureDependencies(
            // Base-shell data source for the home stream (read-only list). ALWAYS required, NOT gated by
            // the LIBRARY group: a LIBRARY rollback hides only management surfaces (paging/batch/organizer/
            // detail) while the main list stays readable. Rollback never empties the app or data.
            libraryRepository = libraryRepository,
            settingsRepository = settingsRepository,
            syncEngine = syncEngine,
            connectivity = MutableConnectivitySource(Connectivity.ONLINE),
            permissionGateway = PermissionGateway.foundation(),
            localData = localData,
            localDataWiper = localDataWiper,
            syncConnectionStore = syncConnectionStore,
            intakeUseCases = intakeUseCases.takeIf { FeatureGroup.INTAKE in releasedGroups },
            intakePreviewUseCase = intakePreviewUseCase.takeIf { FeatureGroup.INTAKE in releasedGroups },
            captureUseCase = captureUseCase.takeIf { FeatureGroup.INTAKE in releasedGroups },
            // When the injected repository is the Room-backed store it already provides paging; otherwise
            // (pure fakes) the feed stays null and the list degrades to a plain read. Never fake pages.
            libraryPagingFeed = if (FeatureGroup.LIBRARY in releasedGroups) {
                libraryPagingFeed ?: (libraryRepository as? LibraryPagingFeed)
            } else {
                null
            },
            batchRepository = batchRepository.takeIf { FeatureGroup.LIBRARY in releasedGroups },
            organizerRepository = organizerRepository.takeIf { FeatureGroup.LIBRARY in releasedGroups },
            // The Room-backed library store also implements the detail write surface; deriving it keeps
            // existing production() callers (real repository) working without an extra argument.
            detailRepository = if (FeatureGroup.LIBRARY in releasedGroups) {
                detailRepository ?: (libraryRepository as? DetailWriteRepository)
            } else {
                null
            },
            readerRepository = readerRepository.takeIf { FeatureGroup.READER in releasedGroups },
            articleFetch = articleFetch.takeIf { FeatureGroup.READER in releasedGroups },
            imageRepository = imageRepository.takeIf { FeatureGroup.READER in releasedGroups },
            externalNavigator = externalNavigator.takeIf { FeatureGroup.READER in releasedGroups },
            mediaSessionController = mediaSessionController.takeIf { FeatureGroup.READER in releasedGroups },
            schemeLauncher = schemeLauncher.takeIf { FeatureGroup.READER in releasedGroups },
            transferUseCases = transferUseCases.takeIf { FeatureGroup.TRANSFER in releasedGroups },
            importSourceHolder = importSourceHolder.takeIf { FeatureGroup.TRANSFER in releasedGroups },
            createExportTarget = createExportTarget.takeIf { FeatureGroup.TRANSFER in releasedGroups },
            shareLauncher = shareLauncher.takeIf { FeatureGroup.TRANSFER in releasedGroups },
            diagnosticsRepository = diagnosticsRepository,
            syncStatusStore = syncStatusStore,
        )
    }
}
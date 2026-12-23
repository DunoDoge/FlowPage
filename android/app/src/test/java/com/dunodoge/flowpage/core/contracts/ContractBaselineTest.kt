package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.contracts.fake.FakeCredentialStore
import com.dunodoge.flowpage.core.contracts.fake.FakeDiagnosticsRepository
import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository
import com.dunodoge.flowpage.core.contracts.fake.FakeSettingsRepository
import com.dunodoge.flowpage.core.contracts.fake.FakeSnapshotStore
import com.dunodoge.flowpage.core.contracts.fake.FakeSyncEngine
import com.dunodoge.flowpage.core.contracts.fake.FakeSyncLocalStore
import com.dunodoge.flowpage.core.contracts.fake.FakeWebDavClient
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.SyncEnvelope
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Minimal compatibility-baseline assertions for contract-baseline v1: the wire schema version is
 * frozen, every production-semantics fake is substitutable for its interface, and the closed error
 * and operation sets do not drift.
 */
class ContractBaselineTest {

    @Test
    fun wireSchemaVersionIsFrozenAtOne() {
        assertEquals(1, SyncEnvelope.CURRENT_SCHEMA_VERSION)
    }

    @Test
    @Suppress("USELESS_IS_CHECK")
    fun everyFakeIsSubstitutableForItsContract() {
        assertTrue(FakeLibraryRepository() is LibraryRepository)
        assertTrue(FakeSettingsRepository() is SettingsRepository)
        assertTrue(FakeSnapshotStore() is SnapshotStore)
        assertTrue(FakeSyncEngine() is SyncEngine)
        assertTrue(FakeSyncLocalStore() is SyncLocalStore)
        assertTrue(FakeWebDavClient() is WebDavClient)
        assertTrue(FakeCredentialStore() is CredentialStore)
        assertTrue(FakeDiagnosticsRepository() is DiagnosticsRepository)
    }

    @Test
    fun appErrorCodeClosedSetIsFrozen() {
        val expected = setOf(
            AppErrorCode.OFFLINE,
            AppErrorCode.NETWORK_INTERRUPTED,
            AppErrorCode.TIMEOUT,
            AppErrorCode.AUTHENTICATION_FAILED,
            AppErrorCode.PERMISSION_DENIED,
            AppErrorCode.CONDITION_CONFLICT,
            AppErrorCode.RATE_LIMITED,
            AppErrorCode.SERVICE_UNAVAILABLE,
            AppErrorCode.REMOTE_PROTOCOL_ERROR,
            AppErrorCode.UNSUPPORTED_SCHEMA,
            AppErrorCode.FOLDER_NAME_CONFLICT,
            AppErrorCode.FOLDER_CYCLE,
            AppErrorCode.TAG_NAME_CONFLICT,
            AppErrorCode.LOCAL_WRITE_FAILED,
            AppErrorCode.SNAPSHOT_MISSING,
            AppErrorCode.SNAPSHOT_CORRUPT,
            AppErrorCode.CREDENTIAL_UNAVAILABLE,
            AppErrorCode.CANCELLED,
            AppErrorCode.OPERATION_ID_CONFLICT,
            // Added for the typed external-open strategy (task 8.2): an http target with no handler.
            AppErrorCode.EXTERNAL_APP_MISSING,
            // Added by the SAF/HTML/JSON import gate (collection 9.x / design 4.5).
            AppErrorCode.IMPORT_UNSUPPORTED,
            AppErrorCode.IMPORT_TOO_LARGE,
            AppErrorCode.IMPORT_EMPTY,
            AppErrorCode.IMPORT_STRUCTURE_INVALID,
            AppErrorCode.IMPORT_ITEM_INVALID,
        )
        assertEquals(expected, AppErrorCode.values().toSet())
    }

    @Test
    fun operationKindClosedSetIsFrozen() {
        val expected = setOf(
            OperationKind.SAVE_BOOKMARK,
            OperationKind.UPDATE_BOOKMARK,
            OperationKind.MOVE_BOOKMARK,
            OperationKind.REPLACE_TAGS,
            OperationKind.SOFT_DELETE_BOOKMARK,
            OperationKind.RESTORE_BOOKMARK,
            OperationKind.PURGE_BOOKMARK,
            OperationKind.CREATE_FOLDER,
            OperationKind.RENAME_FOLDER,
            OperationKind.MOVE_FOLDER,
            OperationKind.SOFT_DELETE_FOLDER,
            OperationKind.RESTORE_FOLDER,
            OperationKind.CREATE_TAG,
            OperationKind.RENAME_TAG,
            OperationKind.MERGE_TAG,
            OperationKind.DELETE_TAG,
            OperationKind.SYNC,
            OperationKind.SNAPSHOT,
            OperationKind.CREDENTIAL,
            OperationKind.SETTINGS,
            OperationKind.UNKNOWN,
        )
        assertEquals(expected, OperationKind.values().toSet())
    }

    @Test
    fun versionStampTotalOrderContract() {
        val a = VersionStamp(1_000L, 1L, WriterId("a"))
        val b = VersionStamp(1_000L, 1L, WriterId("b"))
        val c = VersionStamp(2_000L, 0L, WriterId("a"))
        assertTrue(a < b)
        assertTrue(b < c)
        assertTrue(a < c)
    }
}
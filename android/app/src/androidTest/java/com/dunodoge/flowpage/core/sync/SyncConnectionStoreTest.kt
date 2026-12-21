package com.dunodoge.flowpage.core.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.fake.FakeCredentialStore
import com.dunodoge.flowpage.core.contracts.fake.FakeWebDavClient
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device test for [SyncConnectionStore]: verification persists only on success, credential stays
 * ciphertext-only (via CredentialStore fake here), failed verification clears the credential and never
 * marks a connection verified (task 9.2/9.3).
 */
@RunWith(AndroidJUnit4::class)
class SyncConnectionStoreTest {

    private lateinit var database: FlowPageDatabase
    private lateinit var credentials: FakeCredentialStore
    private lateinit var webDav: FakeWebDavClient
    private lateinit var store: SyncConnectionStore
    private val endpoint = "https://dav.jianguoyun.com/dav/"

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            FlowPageDatabase::class.java,
        ).allowMainThreadQueries().build()
        credentials = FakeCredentialStore()
        webDav = FakeWebDavClient()
        store = SyncConnectionStore(
            database = database,
            credentialStore = credentials,
            clock = { 1_000L },
            idGenerator = { "conn-1" },
            clientFactory = { webDav },
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun verifySuccessPersistsVerifiedAndActivates() = runBlocking {
        val outcome = store.verifyAndSave(endpoint, "alice@example.com", CredentialMaterial.of("app-pass"))

        assertEquals(VerificationStatus.SUCCESS, outcome.status)
        val connections = store.list()
        assertEquals(1, connections.size)
        assertEquals(1_000L, connections[0].verifiedAt)
        assertEquals(ConnectionId("conn-1"), store.cachedActiveId)
        assertTrue(credentials.hasUsableCredentials(ConnectionId("conn-1")))
    }

    @Test
    fun invalidCredentialsClearsSecretAndDoesNotPersist() = runBlocking {
        webDav.failNext = AppError(AppErrorCode.AUTHENTICATION_FAILED, OperationKind.SYNC)

        val outcome = store.verifyAndSave(endpoint, "alice@example.com", CredentialMaterial.of("wrong"))

        assertEquals(VerificationStatus.INVALID_CREDENTIALS, outcome.status)
        assertTrue(store.list().isEmpty())
        assertNull(store.cachedActiveId)
        assertFalse(credentials.hasUsableCredentials(ConnectionId("conn-1")))
    }

    @Test
    fun unreachableServerClassifiedAndNotPersisted() = runBlocking {
        webDav.failNext = AppError(AppErrorCode.OFFLINE, OperationKind.SYNC)

        val outcome = store.verifyAndSave(endpoint, "alice@example.com", CredentialMaterial.of("app-pass"))

        assertEquals(VerificationStatus.UNREACHABLE, outcome.status)
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun nonHttpsEndpointIsProtocolErrorAndNotPersisted() = runBlocking {
        val outcome = store.verifyAndSave("http://dav.example.com/dav/", "alice", CredentialMaterial.of("x"))

        assertEquals(VerificationStatus.PROTOCOL_ERROR, outcome.status)
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun removeDeletesConnectionAndSecret() = runBlocking {
        store.verifyAndSave(endpoint, "alice@example.com", CredentialMaterial.of("app-pass"))

        store.remove(ConnectionId("conn-1"))

        assertTrue(store.list().isEmpty())
        assertNull(store.cachedActiveId)
        assertFalse(credentials.hasUsableCredentials(ConnectionId("conn-1")))
    }
}
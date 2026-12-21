package com.dunodoge.flowpage.feature.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.fake.FakeCredentialStore
import com.dunodoge.flowpage.core.contracts.fake.FakeSettingsRepository
import com.dunodoge.flowpage.core.contracts.fake.FakeWebDavClient
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.sync.SyncConnectionStore
import com.dunodoge.flowpage.core.sync.VerificationStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device test for the sync-setup wiring (task 16.1): the [SyncSetupViewModel] drives a real
 * [SyncConnectionStore] (in-memory Room + contract credential/WebDAV fakes) so a successful verify
 * persists exactly one verified connection and exposes SUCCESS, while a rejected verify persists
 * nothing and never marks a connection verified.
 */
@RunWith(AndroidJUnit4::class)
class SyncSetupViewModelTest {

    private lateinit var database: FlowPageDatabase
    private lateinit var credentials: FakeCredentialStore
    private lateinit var webDav: FakeWebDavClient
    private lateinit var store: SyncConnectionStore
    private lateinit var viewModel: SyncSetupViewModel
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
        viewModel = SyncSetupViewModel(store, FakeSettingsRepository())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun verifySuccessPersistsAndExposesSuccess() = runBlocking {
        val status = viewModel.verify(endpoint, "alice@example.com", "app-pass")

        assertEquals(VerificationStatus.SUCCESS, status)
        assertEquals(VerificationStatus.SUCCESS, viewModel.status.value)
        assertEquals(1, viewModel.connections.value.size)
        assertTrue(viewModel.connections.value.single().verifiedAt != null)
    }

    @Test
    fun verifyRejectedDoesNotPersistNorMarkVerified() = runBlocking {
        webDav.failNext = AppError(AppErrorCode.AUTHENTICATION_FAILED, OperationKind.SYNC)

        val status = viewModel.verify(endpoint, "alice@example.com", "wrong")

        assertEquals(VerificationStatus.INVALID_CREDENTIALS, status)
        assertEquals(VerificationStatus.INVALID_CREDENTIALS, viewModel.status.value)
        assertTrue(viewModel.connections.value.isEmpty())
    }
}
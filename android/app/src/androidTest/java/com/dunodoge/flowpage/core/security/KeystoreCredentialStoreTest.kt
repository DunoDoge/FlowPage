package com.dunodoge.flowpage.core.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device test for the Android Keystore-backed [KeystoreCredentialStore] (design D18). Needs a real
 * Keystore, so it runs on an emulator/device; the JVM suite covers the boundary contract via fakes.
 */
@RunWith(AndroidJUnit4::class)
class KeystoreCredentialStoreTest {

    private lateinit var store: KeystoreCredentialStore
    private val connectionId = ConnectionId("keystore-test")

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        store = KeystoreCredentialStore(context)
        runBlocking { store.clear(connectionId) }
    }

    @After
    fun tearDown() {
        runBlocking { store.clear(connectionId) }
    }

    @Test
    fun replaceThenReadRoundTripsSecret() = runTest {
        assertTrue(store.replace(connectionId, CredentialMaterial.of("pa55w0rd")) is AppResult.Success)
        assertTrue(store.hasUsableCredentials(connectionId))

        val material = (store.readForAuthentication(connectionId) as AppResult.Success).value
        var observed: String? = null
        material.useSecret { observed = String(it) }
        assertEquals("pa55w0rd", observed)
    }

    @Test
    fun missingCredentialIsCredentialUnavailable() = runTest {
        val result = store.readForAuthentication(ConnectionId("absent-connection"))

        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.CREDENTIAL_UNAVAILABLE, (result as AppResult.Failure).error.code)
    }

    @Test
    fun clearRemovesCredential() = runTest {
        store.replace(connectionId, CredentialMaterial.of("x"))

        store.clear(connectionId)

        assertFalse(store.hasUsableCredentials(connectionId))
    }

    @Test
    fun materialToStringNeverLeaksSecret() = runTest {
        assertFalse(CredentialMaterial.of("super-secret").toString().contains("super-secret"))
    }
}
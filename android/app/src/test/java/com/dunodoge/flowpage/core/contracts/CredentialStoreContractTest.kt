package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.contracts.fake.FakeCredentialStore
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNCHECKED_CAST")
private fun <T> AppResult<T>.requireSuccess(): T = (this as AppResult.Success<T>).value

/** [CredentialStore] contract: secret never leaks via toString, stays in memory, decrypt failure needs re-auth. */
class CredentialStoreContractTest {

    @Test
    fun materialToStringRedactsSecret() {
        val material = CredentialMaterial.of("s3cr3t-value")
        val rendered = material.toString()

        assertFalse(rendered.contains("s3cr3t"))
        assertEquals("CredentialMaterial(redacted)", rendered)
    }

    @Test
    fun replaceThenReadRoundTripsInMemory() = runTest {
        val store = FakeCredentialStore()
        val connectionId = ConnectionId("c")
        assertFalse(store.hasUsableCredentials(connectionId))

        store.replace(connectionId, CredentialMaterial.of("secret")).requireSuccess()
        assertTrue(store.hasUsableCredentials(connectionId))

        val material = store.readForAuthentication(connectionId).requireSuccess()
        var observed: String? = null
        material.useSecret { observed = String(it) }
        assertEquals("secret", observed)
    }

    @Test
    fun missingCredentialIsCredentialUnavailable() = runTest {
        val store = FakeCredentialStore()

        val result = store.readForAuthentication(ConnectionId("missing"))

        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.CREDENTIAL_UNAVAILABLE, (result as AppResult.Failure).error.code)
    }

    @Test
    fun decryptFailureSurfacesCredentialUnavailable() = runTest {
        val store = FakeCredentialStore()
        val connectionId = ConnectionId("c")
        store.replace(connectionId, CredentialMaterial.of("secret")).requireSuccess()
        store.failReadWith = AppError(AppErrorCode.CREDENTIAL_UNAVAILABLE, OperationKind.CREDENTIAL)

        val result = store.readForAuthentication(connectionId)

        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.CREDENTIAL_UNAVAILABLE, (result as AppResult.Failure).error.code)
    }

    @Test
    fun clearRemovesCredential() = runTest {
        val store = FakeCredentialStore()
        val connectionId = ConnectionId("c")
        store.replace(connectionId, CredentialMaterial.of("secret")).requireSuccess()

        store.clear(connectionId).requireSuccess()

        assertFalse(store.hasUsableCredentials(connectionId))
        assertEquals(0, store.storedCount())
    }

    @Test
    fun clearAllRemovesEveryCredential() = runTest {
        val store = FakeCredentialStore()
        store.replace(ConnectionId("a"), CredentialMaterial.of("s1")).requireSuccess()
        store.replace(ConnectionId("b"), CredentialMaterial.of("s2")).requireSuccess()
        assertEquals(2, store.storedCount())

        store.clearAll().requireSuccess()

        assertEquals(0, store.storedCount())
        assertFalse(store.hasUsableCredentials(ConnectionId("a")))
        assertFalse(store.hasUsableCredentials(ConnectionId("b")))
    }
}
package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.contracts.CredentialStore
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId

/**
 * In-memory [CredentialStore] fake. Holds the material only in memory (never persists plaintext to
 * disk/fixtures) and supports injected failures so decryption failure can be simulated.
 */
class FakeCredentialStore : CredentialStore {

    private val store = HashMap<ConnectionId, CredentialMaterial>()

    /** Set to make the next write/clear return this failure. */
    var failNext: AppError? = null

    /** Set to make [readForAuthentication] return this (e.g. decryption failure). */
    var failReadWith: AppError? = null

    private fun consumeFailure(): AppError? {
        val failure = failNext
        failNext = null
        return failure
    }

    override suspend fun hasUsableCredentials(connectionId: ConnectionId): Boolean = store.containsKey(connectionId)

    override suspend fun replace(connectionId: ConnectionId, material: CredentialMaterial): AppResult<Unit> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        store[connectionId] = material
        return AppResult.Success(Unit)
    }

    override suspend fun readForAuthentication(connectionId: ConnectionId): AppResult<CredentialMaterial> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        failReadWith?.let { return AppResult.Failure(it) }
        val material = store[connectionId]
            ?: return AppResult.Failure(AppError(AppErrorCode.CREDENTIAL_UNAVAILABLE, OperationKind.CREDENTIAL))
        return AppResult.Success(material)
    }

    override suspend fun clear(connectionId: ConnectionId): AppResult<Unit> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        store.remove(connectionId)
        return AppResult.Success(Unit)
    }

    override suspend fun clearAll(): AppResult<Unit> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        store.clear()
        return AppResult.Success(Unit)
    }

    /** Test helper: number of connections with a stored (in-memory) credential. */
    fun storedCount(): Int = store.size
}
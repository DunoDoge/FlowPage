package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.contracts.CredentialStore
import com.dunodoge.flowpage.core.contracts.TransportResult
import com.dunodoge.flowpage.core.contracts.WebDavClient
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.SyncConnectionEntity
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.SyncConnection
import com.dunodoge.flowpage.core.model.SyncProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

/** Classified result of an endpoint/credential verification (task 9.3 presentation categories). */
enum class VerificationStatus {
    SUCCESS,
    UNREACHABLE,
    INVALID_CREDENTIALS,
    PERMISSION_DENIED,
    PROTOCOL_ERROR,
}

/** Outcome of [SyncConnectionStore.verifyAndSave]. [connection] is non-null only on success. */
data class VerificationOutcome(val status: VerificationStatus, val connection: SyncConnection?)

/**
 * Persists sync connections (Room `sync_connections`) and wires credentials through [CredentialStore]
 * (ciphertext only — never the password). [verifyAndSave] performs a read-only Depth:0 verification
 * via [WebDavClient] before persisting, so a failed verification never marks the connection verified
 * and never triggers any upload. Connection switching keeps every connection's outbox isolated by id
 * (B-07); adding an account reuses the same library but requires a fresh verify+authorize.
 */
class SyncConnectionStore(
    private val database: FlowPageDatabase,
    private val credentialStore: CredentialStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val clientFactory: (SyncConnection) -> WebDavClient = { WebDavClientFactory.create(it, credentialStore) },
) {

    /** Cached active (verified) connection id for the synchronous engine gate; refreshed on changes. */
    @Volatile
    var cachedActiveId: ConnectionId? = null
        private set

    suspend fun list(): List<SyncConnection> = database.syncConnectionDao().all().map { it.toModel() }

    /**
     * Observable connection registry: re-emits whenever a connection is added, updated or removed, so
     * reactive surfaces (e.g. the settings page's per-connection switches) reflect live add/remove
     * instead of a one-shot snapshot. Callers that only want verified connections filter on [verifiedAt].
     */
    fun observeConnections(): Flow<List<SyncConnection>> =
        database.syncConnectionDao().observeAll().map { rows -> rows.map { it.toModel() } }

    suspend fun get(id: ConnectionId): SyncConnection? =
        database.syncConnectionDao().findById(id.value)?.toModel()

    /** Loads the active verified connection into [cachedActiveId] (call on startup). */
    suspend fun warmUp() {
        cachedActiveId = database.syncConnectionDao().all()
            .firstOrNull { it.verifiedAt != null }
            ?.let { ConnectionId(it.id) }
    }

    suspend fun verifyAndSave(
        endpoint: String,
        account: String,
        secret: CredentialMaterial,
        existingId: ConnectionId? = null,
    ): VerificationOutcome {
        val id = existingId ?: ConnectionId(idGenerator())
        val draft = SyncConnection(
            id = id,
            provider = SyncProvider.JIANGUO_WEBDAV,
            endpoint = endpoint.trim(),
            account = account.trim(),
            credentialAlias = id.value,
            verifiedAt = null,
        )
        val normalized = try {
            WebDavClientFactory.normalizedBaseUrl(draft.endpoint)
        } catch (e: IllegalArgumentException) {
            return VerificationOutcome(VerificationStatus.PROTOCOL_ERROR, null)
        }
        // Store the credential (ciphertext) under this connection id before the authorized verify call.
        when (credentialStore.replace(id, secret)) {
            is AppResult.Failure -> return VerificationOutcome(VerificationStatus.PROTOCOL_ERROR, null)
            is AppResult.Success -> Unit
        }
        val client = try {
            clientFactory(draft.copy(endpoint = normalized.toString()))
        } catch (e: IllegalArgumentException) {
            credentialStore.clear(id)
            return VerificationOutcome(VerificationStatus.PROTOCOL_ERROR, null)
        }
        return when (val result = client.verifyConnection()) {
            is TransportResult.Failure -> {
                credentialStore.clear(id) // Never retain an unverified credential.
                VerificationOutcome(classify(result.error), null)
            }
            is TransportResult.Success -> {
                val verifiedAt = clock()
                database.syncConnectionDao().upsert(draft.toEntity(verifiedAt, normalized.toString()))
                cachedActiveId = id
                VerificationOutcome(VerificationStatus.SUCCESS, draft.copy(verifiedAt = verifiedAt))
            }
        }
    }

    suspend fun remove(id: ConnectionId) {
        database.syncConnectionDao().deleteById(id.value)
        credentialStore.clear(id)
        if (cachedActiveId == id) {
            warmUp()
        }
    }

    /**
     * Deletes every persisted connection and clears the cached active id (full local-data wipe
     * SYNC_CONNECTIONS scope, task 11.4). Credentials are cleared separately by the CREDENTIALS scope.
     * After this the engine gate resolves no active connection, so it stays UNCONFIGURED (zero network).
     */
    suspend fun disableAll() {
        val dao = database.syncConnectionDao()
        dao.all().forEach { dao.deleteById(it.id) }
        cachedActiveId = null
    }

    private fun classify(error: AppError): VerificationStatus = when (error.code) {
        AppErrorCode.AUTHENTICATION_FAILED -> VerificationStatus.INVALID_CREDENTIALS
        AppErrorCode.PERMISSION_DENIED -> VerificationStatus.PERMISSION_DENIED
        AppErrorCode.OFFLINE,
        AppErrorCode.TIMEOUT,
        AppErrorCode.NETWORK_INTERRUPTED,
        AppErrorCode.SERVICE_UNAVAILABLE,
        -> VerificationStatus.UNREACHABLE
        AppErrorCode.REMOTE_PROTOCOL_ERROR,
        AppErrorCode.UNSUPPORTED_SCHEMA,
        -> VerificationStatus.PROTOCOL_ERROR
        else -> VerificationStatus.PROTOCOL_ERROR
    }
}

private fun SyncConnectionEntity.toModel(): SyncConnection = SyncConnection(
    id = ConnectionId(id),
    provider = runCatching { SyncProvider.valueOf(provider) }.getOrDefault(SyncProvider.JIANGUO_WEBDAV),
    endpoint = endpoint,
    account = account,
    credentialAlias = credentialAlias,
    verifiedAt = verifiedAt,
)

private fun SyncConnection.toEntity(verifiedAt: Long?, endpointOverride: String? = null): SyncConnectionEntity =
    SyncConnectionEntity(
        id = id.value,
        provider = provider.name,
        endpoint = endpointOverride ?: endpoint,
        account = account,
        credentialAlias = credentialAlias,
        verifiedAt = verifiedAt,
    )
package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.model.ConnectionId

/**
 * Sensitive credential material (design D18). This type exists ONLY in memory: it must never be
 * logged, serialized, placed in entities, diagnostics, fixtures, share payloads or UI state. Its
 * [toString] is redacted so accidental interpolation cannot leak the secret.
 */
class CredentialMaterial private constructor(private val secret: CharArray) {

    /** Runs [block] with a copy of the secret; the caller must not retain it beyond the call. */
    fun useSecret(block: (CharArray) -> Unit) {
        block(secret.copyOf())
    }

    val isPresent: Boolean get() = secret.isNotEmpty()

    override fun toString(): String = "CredentialMaterial(redacted)"

    companion object {
        /** Builds material from a raw secret; the source string is copied to a char array and not retained. */
        fun of(raw: String): CredentialMaterial = CredentialMaterial(raw.toCharArray())
    }
}

/**
 * Credential storage contract (design 2.2 / D18). Secrets live only in memory or ciphertext.
 *
 * Postconditions:
 * - [replace] stores the secret as ciphertext (production: Android Keystore-backed); the UI never
 *   reads the raw password except via [readForAuthentication] for the auth provider.
 * - [readForAuthentication] failure (e.g. key invalidated) returns CREDENTIAL_UNAVAILABLE and only
 *   asks for re-authentication; it never clears local library data.
 * - [clear] removes the stored credential for a connection.
 */
interface CredentialStore {

    suspend fun hasUsableCredentials(connectionId: ConnectionId): Boolean

    suspend fun replace(connectionId: ConnectionId, material: CredentialMaterial): AppResult<Unit>

    suspend fun readForAuthentication(connectionId: ConnectionId): AppResult<CredentialMaterial>

    suspend fun clear(connectionId: ConnectionId): AppResult<Unit>

    /**
     * Removes ALL stored credentials at once (full local-data wipe CREDENTIALS scope, task 11.4). Used
     * after connections are deleted, so it must not depend on any connection id still existing.
     */
    suspend fun clearAll(): AppResult<Unit>
}
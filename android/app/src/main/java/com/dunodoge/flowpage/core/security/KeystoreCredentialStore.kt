package com.dunodoge.flowpage.core.security

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.core.content.edit
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.contracts.CredentialStore
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore-backed [CredentialStore] (design D18). Only ciphertext, IV, keyVersion and the key
 * alias are persisted, in private [SharedPreferences]; the AES/GCM key itself never leaves the
 * Keystore. A key invalidation or decryption failure surfaces CREDENTIAL_UNAVAILABLE and never
 * clears the local library, outbox or conflicts — the caller is merely asked to re-authenticate.
 */
class KeystoreCredentialStore(
    context: Context,
    private val keyProvider: KeystoreKeyProvider = KeystoreKeyProvider(),
) : CredentialStore {

    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    override suspend fun hasUsableCredentials(connectionId: ConnectionId): Boolean {
        val prefix = prefixOf(connectionId)
        return preferences.contains(prefix + SUFFIX_CIPHER) && preferences.contains(prefix + SUFFIX_IV)
    }

    override suspend fun replace(connectionId: ConnectionId, material: CredentialMaterial): AppResult<Unit> {
        return try {
            var plain: ByteArray? = null
            material.useSecret { chars -> plain = String(chars).toByteArray(Charsets.UTF_8) }
            val secretBytes = plain
                ?: return AppResult.Failure(AppError.of(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.CREDENTIAL))
            val secretKey = keyProvider.getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val ciphertext = cipher.doFinal(secretBytes)
            val prefix = prefixOf(connectionId)
            preferences.edit()
                .putString(prefix + SUFFIX_CIPHER, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
                .putString(prefix + SUFFIX_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .putInt(prefix + SUFFIX_KEY_VERSION, KeystoreKeyProvider.KEY_VERSION)
                .putString(prefix + SUFFIX_ALIAS, keyProvider.alias)
                .apply()
            AppResult.Success(Unit)
        } catch (e: GeneralSecurityException) {
            AppResult.Failure(AppError.of(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.CREDENTIAL))
        } catch (e: IllegalArgumentException) {
            AppResult.Failure(AppError.of(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.CREDENTIAL))
        }
    }

    override suspend fun readForAuthentication(connectionId: ConnectionId): AppResult<CredentialMaterial> {
        val prefix = prefixOf(connectionId)
        val cipherText = preferences.getString(prefix + SUFFIX_CIPHER, null) ?: return unavailable()
        val ivText = preferences.getString(prefix + SUFFIX_IV, null) ?: return unavailable()
        val keyVersion = preferences.getInt(prefix + SUFFIX_KEY_VERSION, 0)
        if (keyVersion != KeystoreKeyProvider.KEY_VERSION) return unavailable()
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                keyProvider.getOrCreateKey(),
                GCMParameterSpec(GCM_TAG_BITS, Base64.decode(ivText, Base64.NO_WRAP)),
            )
            val plain = cipher.doFinal(Base64.decode(cipherText, Base64.NO_WRAP))
            AppResult.Success(CredentialMaterial.of(String(plain, Charsets.UTF_8)))
        } catch (e: GeneralSecurityException) {
            unavailable()
        } catch (e: IllegalArgumentException) {
            unavailable()
        }
    }

    override suspend fun clear(connectionId: ConnectionId): AppResult<Unit> {
        val prefix = prefixOf(connectionId)
        preferences.edit()
            .remove(prefix + SUFFIX_CIPHER)
            .remove(prefix + SUFFIX_IV)
            .remove(prefix + SUFFIX_KEY_VERSION)
            .remove(prefix + SUFFIX_ALIAS)
            .apply()
        return AppResult.Success(Unit)
    }

    /** Removes every stored credential ciphertext (full-wipe CREDENTIALS scope, task 11.4). */
    override suspend fun clearAll(): AppResult<Unit> {
        preferences.edit { clear() }
        return AppResult.Success(Unit)
    }

    private fun unavailable(): AppResult<CredentialMaterial> =
        AppResult.Failure(AppError.of(AppErrorCode.CREDENTIAL_UNAVAILABLE, OperationKind.CREDENTIAL))

    private fun prefixOf(connectionId: ConnectionId): String = connectionId.value + "."

    private companion object {
        const val PREFERENCES_NAME = "flowpage_credentials"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val SUFFIX_CIPHER = "cipher"
        const val SUFFIX_IV = "iv"
        const val SUFFIX_KEY_VERSION = "keyVersion"
        const val SUFFIX_ALIAS = "alias"
    }
}
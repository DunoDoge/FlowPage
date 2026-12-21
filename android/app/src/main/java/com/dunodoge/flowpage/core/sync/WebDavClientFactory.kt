package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.contracts.CredentialStore
import com.dunodoge.flowpage.core.model.SyncConnection
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Builds a real [OkHttpWebDavClient] for a persisted [SyncConnection] (design D11/D14). Endpoint must
 * be an HTTPS base URL; a trailing slash is added so collection/resource paths resolve beneath it.
 * The credential is read from the [CredentialStore] at request time (never stored here).
 */
object WebDavClientFactory {

    fun create(connection: SyncConnection, credentialStore: CredentialStore): OkHttpWebDavClient {
        val baseUrl = normalizedBaseUrl(connection.endpoint)
        return OkHttpWebDavClient.create(
            config = WebDavConfig(
                baseUrl = baseUrl,
                account = connection.account,
                connectionId = connection.id,
            ),
            credentialStore = credentialStore,
        )
    }

    /** Normalizes a Jianguo/WebDAV endpoint into an HTTPS base URL with a trailing slash. */
    fun normalizedBaseUrl(endpoint: String): HttpUrl {
        var trimmed = endpoint.trim()
        require(trimmed.isNotEmpty()) { "endpoint is blank" }
        if (!trimmed.endsWith("/")) trimmed += "/"
        val url = trimmed.toHttpUrl()
        require(url.isHttps) { "endpoint must be https" }
        return url
    }
}
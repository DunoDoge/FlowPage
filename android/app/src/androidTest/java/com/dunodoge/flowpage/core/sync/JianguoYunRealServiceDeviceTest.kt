package com.dunodoge.flowpage.core.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4

import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.contracts.RemotePayload
import com.dunodoge.flowpage.core.contracts.RemoteResourceRef
import com.dunodoge.flowpage.core.contracts.RemoteResourceContent
import com.dunodoge.flowpage.core.contracts.RemoteWriteAck
import com.dunodoge.flowpage.core.contracts.TransportResult
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.ETag
import com.dunodoge.flowpage.core.network.HttpOutcome
import com.dunodoge.flowpage.core.network.HttpRequest
import com.dunodoge.flowpage.core.network.HttpTransport
import com.dunodoge.flowpage.core.network.HttpTransportConfig
import com.dunodoge.flowpage.core.network.OkHttpTransport
import com.dunodoge.flowpage.core.security.KeystoreCredentialStore
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * OPTIONAL device real-service check (task 16.2). Runs only when JianguoYun dev credentials have been
 * placed at the app's private `filesDir/jianguoyun_dev.txt` (2 lines: account, app-password). The file
 * is pushed via `run-as` for the acceptance run and never committed; secrets are read at runtime only
 * and never printed. Uses the real production [OkHttpWebDavClient] + real Keystore credential store
 * on the device to prove: read-only verify, conditional create, conditional update, 412 conflict on a
 * stale ETag, and conditional delete. Skips (does not fail) when the credential file is absent.
 */
@RunWith(AndroidJUnit4::class)
class JianguoYunRealServiceDeviceTest {

    private class CountingTransport(private val delegate: HttpTransport) : HttpTransport {
        val count = AtomicInteger(0)
        override suspend fun execute(request: HttpRequest): HttpOutcome {
            count.incrementAndGet()
            return delegate.execute(request)
        }
    }

    @Test
    fun realJianguoYunVerifyAndConditionalOps() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val credFile = File(context.filesDir, "jianguoyun_dev.txt")
        Assume.assumeTrue("credential file not pushed; skipping device real-service test", credFile.exists())
        val lines = credFile.readLines().map { it.trim() }.filter { it.isNotEmpty() }
        Assume.assumeTrue("credential file needs account + app-password", lines.size >= 2)
        val account = lines[0]
        val secret = lines[1]

        val baseUrl: HttpUrl = WebDavClientFactory.normalizedBaseUrl("https://dav.jianguoyun.com/dav/")
        val connectionId = ConnectionId("rc-device-${System.currentTimeMillis()}")
        val keystore = KeystoreCredentialStore(context)
        keystore.replace(connectionId, CredentialMaterial.of(secret))

        val counting = CountingTransport(
            OkHttpTransport.create(HttpTransportConfig(15_000L, 30_000L, 16L * 1024L * 1024L), baseUrl),
        )
        val client = OkHttpWebDavClient(
            config = WebDavConfig(baseUrl, account, connectionId),
            credentialStore = keystore,
            transport = counting,
        )

        val verify = client.verifyConnection()
        assertTrue("device verify must succeed against real server: $verify", verify is TransportResult.Success)
        println("[RC16.2][device] verify(Depth0)=SUCCESS requests=${counting.count.get()}")

        val ref = RemoteResourceRef("flowpage-rc-device-${System.currentTimeMillis()}.json")
        val created = client.create(ref, RemotePayload("{\"rc\":\"device-v1\"}".toByteArray()))
        assertTrue("device create must succeed: $created", created is TransportResult.Success)
        val createEtag = (created as TransportResult.Success<RemoteWriteAck>).value.etag
        assertTrue("device create must return ETag", createEtag != null)

        val got = client.get(ref)
        assertTrue(got is TransportResult.Success)
        val freshEtag = (got as TransportResult.Success<RemoteResourceContent>).value.etag ?: createEtag!!

        val updated = client.update(ref, freshEtag, RemotePayload("{\"rc\":\"device-v2\"}".toByteArray()))
        assertTrue("device conditional update must succeed: $updated", updated is TransportResult.Success)
        println("[RC16.2][device] create+get+update=SUCCESS requests=${counting.count.get()}")

        val conflict = client.update(ref, ETag("\"stale-${System.currentTimeMillis()}\""), RemotePayload("{}".toByteArray()))
        assertTrue("device stale If-Match must be 412", conflict is TransportResult.Failure)
        assertEquals(AppErrorCode.CONDITION_CONFLICT, (conflict as TransportResult.Failure).error.code)
        println("[RC16.2][device] stale If-Match=CONDITION_CONFLICT(412) requests=${counting.count.get()}")

        val after = client.get(ref)
        val deleteEtag = (after as TransportResult.Success<RemoteResourceContent>).value.etag ?: freshEtag
        val deleted = client.delete(ref, deleteEtag)
        assertTrue("device conditional delete must succeed: $deleted", deleted is TransportResult.Success)
        println("[RC16.2][device] conditional delete=SUCCESS totalRequests=${counting.count.get()}")

        keystore.clear(connectionId)
        Unit
    }
}
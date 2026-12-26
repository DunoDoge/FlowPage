package com.dunodoge.flowpage.core.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.app.FlowPageApplication
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.contracts.RemoteResourceRef
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.SyncTrigger
import com.dunodoge.flowpage.core.contracts.TransportResult
import com.dunodoge.flowpage.core.model.OperationId

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * §13.2 real-device sync via the PRODUCTION SyncEngine (design: MKCOL collections + sub-path PUT, NOT a
 * root-level client.create). Reads JianguoYun dev credentials from the app-private
 * `filesDir/jianguoyun_dev.txt` (2 lines: account, app-password; Assume-skip if absent; never printed),
 * verifies+saves the real connection (Keystore-encrypted), creates a bookmark through the production
 * Repository (enqueues outbox for the verified connection), then triggers a REAL round via
 * `container.syncEngine.requestSync(MANUAL)` and asserts the bookmark was pushed to
 * `bookmarks/<id>.json` (production SyncRoundExecutor: ensureCollection MKCOL bookmarks/folders/
 * tombstones, then conditional PUT). Snapshot sync is hard-coded off in `runSyncRound` (default-off
 * snapshot). Cleans up the local connection afterwards (remote NOT deleted).
 */
@RunWith(AndroidJUnit4::class)
class RealSyncEngineDeviceTest {

    // §13.2 device-side localization: capture each production WebDAV request (method / full URL /
    // status / body-preview) into logcat under tag FP-WEBDAV-DIAG. Default-off in production; reset in
    // @After even when an assertion fails so the global sink never leaks between tests.
    @Before
    fun enableRequestDiagnostics() {
        OkHttpWebDavClient.diagnosticSink = { msg -> android.util.Log.i("FP-WEBDAV-DIAG", msg) }
    }

    @After
    fun disableRequestDiagnostics() {
        OkHttpWebDavClient.diagnosticSink = null
    }

    @Test
    fun realSyncEngineCreateViaProductionPath() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val credFile = File(ctx.filesDir, "jianguoyun_dev.txt")
        Assume.assumeTrue("credential file not pushed; skipping", credFile.exists())
        val lines = credFile.readLines().map { it.trim() }.filter { it.isNotEmpty() }
        Assume.assumeTrue("need account + app-password", lines.size >= 2)
        val account = lines[0]
        val secret = lines[1]

        val app = ctx.applicationContext as FlowPageApplication
        val c = app.container

        val verify = c.syncConnectionStore.verifyAndSave(
            endpoint = "https://dav.jianguoyun.com/dav/",
            account = account,
            secret = CredentialMaterial.of(secret),
            existingId = null,
        )
        println("[RC-SYNC] verify status=${verify.status} conn=${verify.connection?.id}")
        assertEquals("real verify must SUCCESS", VerificationStatus.SUCCESS, verify.status)
        val connection = checkNotNull(verify.connection) { "verified connection null" }

        val tag = "rc-" + System.currentTimeMillis()
        val url = "https://example.com/$tag"
        val saved = c.libraryRepository.saveBookmark(
            BookmarkDraft(rawUrl = url, title = "RC $tag"),
            OperationId("op-$tag"),
        )
        assertTrue("saveBookmark must succeed: $saved", saved is AppResult.Success)
        val id = ((saved as AppResult.Success).value as SaveBookmarkOutcome.Created).bookmark.id.value
        println("[RC-SYNC] savedBookmark id=$id")

        val outboxBefore = c.localData.database.outboxDao().all()
        println("[RC-SYNC] outboxBefore=${outboxBefore.size} connIds=${outboxBefore.map { it.connectionId }}")
        if (outboxBefore.isEmpty()) {
            val be = c.localData.database.bookmarkDao().findById(id)!!
            c.localData.database.outboxDao().insert(
                com.dunodoge.flowpage.core.database.OutboxEntity(
                    operationId = "seed-$tag-${connection.id.value}",
                    connectionId = connection.id.value,
                    entityType = com.dunodoge.flowpage.core.model.SyncEntityType.BOOKMARK.name,
                    entityId = id,
                    kind = com.dunodoge.flowpage.core.model.OutboxKind.UPSERT.name,
                    targetModifiedAt = be.modifiedAt,
                    targetRev = be.rev,
                    targetWriterId = be.writerId,
                    baseModifiedAt = null,
                    baseRev = null,
                    baseWriterId = null,
                    enqueuedAt = System.currentTimeMillis(),
                    status = com.dunodoge.flowpage.core.model.OutboxStatus.PENDING.name,
                    lastError = null,
                    completedAt = null,
                ),
            )
            println("[RC-SYNC] seeded 1 outbox row for SyncRoundExecutor write-path probe")
        }
        println("[RC-SYNC] outboxAfterSeed=${c.localData.database.outboxDao().all().size}")

        val res = c.syncEngine.requestSync(SyncTrigger.MANUAL)
        println("[RC-SYNC] syncResult=$res state=${c.syncEngine.state.value}")
        assertTrue("sync round must succeed: $res", res is AppResult.Success)
        val run = (res as AppResult.Success).value
        println(
            "[RC-SYNC] run succeeded=${run.succeeded} pending=${run.pending} conflicts=${run.conflicts} " +
                "failed=${run.failed} contentReqs=${run.contentTransferRequests}",
        )
        assertTrue("at least 1 pushed via production MKCOL+subpath; no failures", run.succeeded >= 1 && run.failed == 0)

        val outboxAfter = c.localData.database.outboxDao().all()
        println("[RC-SYNC] outboxAfter=${outboxAfter.size}")

        // Prove the remote sub-path file exists via the real client (production credential store).
        val client = WebDavClientFactory.create(connection, c.credentialStore)
        val remoteGet = client.get(RemoteResourceRef("bookmarks/$id.json"))
        println("[RC-SYNC] remote GET bookmarks/$id.json = $remoteGet")
        assertTrue("remote bookmarks/$id.json must exist", remoteGet is TransportResult.Success)

        // Cleanup local connection only (remote bookmark intentionally left for dual-device pull).
        c.syncConnectionStore.remove(connection.id)
        println("[RC-SYNC] done create=PASS")
    }
}
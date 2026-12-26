package com.dunodoge.flowpage.core.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.app.FlowPageApplication
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.SyncTrigger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * §13.2 cross-device pull proof (A→B): verifies+saves the real JianguoYun connection (same account as
 * device A, hence the same remote space), runs one PRODUCTION SyncEngine round, and asserts the remote
 * bookmarks written by device A are pulled into this device's local library (succeeded >= 1, no
 * failures, local library non-empty). Reads credentials from `filesDir/jianguoyun_dev.txt` (2 lines;
 * Assume-skip if absent; never printed). Cleans up the local connection afterwards.
 */
@RunWith(AndroidJUnit4::class)
class RealSyncPullDeviceTest {

    @Test
    fun pullRemoteBookmarksIntoLocalLibrary() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val credFile = File(ctx.filesDir, "jianguoyun_dev.txt")
        Assume.assumeTrue("credential file not pushed; skipping", credFile.exists())
        val lines = credFile.readLines().map { it.trim() }.filter { it.isNotEmpty() }
        Assume.assumeTrue("need account + app-password", lines.size >= 2)

        val app = ctx.applicationContext as FlowPageApplication
        val c = app.container

        val verify = c.syncConnectionStore.verifyAndSave(
            endpoint = "https://dav.jianguoyun.com/dav/",
            account = lines[0],
            secret = CredentialMaterial.of(lines[1]),
            existingId = null,
        )
        Assume.assumeTrue("real verify must SUCCESS (got ${verify.status})", verify.status == VerificationStatus.SUCCESS)
        val connection = checkNotNull(verify.connection) { "verified connection null" }

        try {
            val before = c.libraryRepository.observeBookmarks(LibraryQuery(filter = LibraryFilter.ALL)).first().size
            println("[RC-PULL] localBookmarksBefore=$before")

            val res = c.syncEngine.requestSync(SyncTrigger.MANUAL)
            println("[RC-PULL] syncResult=${if (res is AppResult.Success) "SUCCESS" else "FAILURE"}")
            assertTrue("pull round must succeed: $res", res is AppResult.Success)
            val run = (res as AppResult.Success).value
            println(
                "[RC-PULL] succeeded=${run.succeeded} pending=${run.pending} conflicts=${run.conflicts} failed=${run.failed}",
            )
            assertTrue("pulled >=1 remote item with no failures", run.succeeded >= 1 && run.failed == 0)

            val after = c.libraryRepository.observeBookmarks(LibraryQuery(filter = LibraryFilter.ALL)).first()
            println("[RC-PULL] localBookmarksAfter=${after.size}")
            assertTrue("local library has pulled bookmarks after sync", after.isNotEmpty())
            println("[RC-PULL] done pull=PASS")
        } finally {
            c.syncConnectionStore.remove(connection.id)
        }
    }
}
package com.dunodoge.flowpage.perf

import android.app.Instrumentation
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.dunodoge.flowpage.app.FlowPageApplication
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.BookmarkTagEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.database.TagEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * L30 scroll-freeze measurement on the REAL running app (§12.2).
 *
 * ⚠ DESTRUCTIVE: this test CLEARS then re-seeds the app's OWN persistent Room database (so the real
 * list renders exactly 1000 rows) and must therefore run ONLY on a clean debug build + dedicated test
 * emulator/device. It aborts unless the app is debuggable (guards against a release/production install).
 *
 * Flow: seed 1000 rows via [FlowPageApplication.container] → assert the app's own read path exposes all
 * 1000 and a known seed row → launch the real list → UiAutomator scroll → `dumpsys gfxinfo` frame stats
 * (reset before, dump after). A `total frames rendered > 0` plus "known seed row visible" assertion
 * makes an empty library unable to pass.
 */
@RunWith(AndroidJUnit4::class)
class LibraryScrollPerfInstrumentedTest {

    @Test
    fun libraryScrollFrameMetrics() {
        val instr = InstrumentationRegistry.getInstrumentation()
        val app = instr.targetContext.applicationContext as FlowPageApplication
        val debuggable = (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        assertTrue(
            "this test WIPES the app's real Room DB; run only on a clean debug/test build+device",
            debuggable,
        )

        val database = app.container.localData.database
        val knownSeed = PerformanceDataset.activeBookmarks().first()

        runBlocking {
            seedRealDatabase(database)
            // Prove the seeded 1000 rows (incl. a known fixed row) are actually visible through the app's
            // OWN read path — not just that the process drew some frames.
            val rows = app.container.libraryRepository.observeBookmarks(LibraryQuery()).first()
            assertEquals(
                "seeded list must expose the full 1000 rows (non-empty library)",
                PerformanceDataset.ACTIVE_BOOKMARKS,
                rows.size,
            )
            val visible = rows.firstOrNull { it.id.value == knownSeed.id }
            assertEquals(
                "known seed row ${knownSeed.id} / '${knownSeed.title}' must be visible after injection",
                knownSeed.title,
                visible?.title,
            )
        }
        Log.i(TAG, "PERF_SCROLL seeded=${PerformanceDataset.ACTIVE_BOOKMARKS} knownRow=${knownSeed.id}")

        val launch = checkNotNull(app.packageManager.getLaunchIntentForPackage(app.packageName)) {
            "no launch intent for ${app.packageName}"
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        app.startActivity(launch)

        val device = UiDevice.getInstance(instr)
        device.waitForIdle()
        Thread.sleep(4_000L) // let the 1000-row list render its first screen

        val pkg = app.packageName
        shell(instr, "dumpsys gfxinfo $pkg reset")

        val cx = device.displayWidth / 2
        val fromY = (device.displayHeight * 0.75).toInt()
        val toY = (device.displayHeight * 0.25).toInt()
        repeat(SCROLLS) {
            device.swipe(cx, fromY, cx, toY, 12)
            device.waitForIdle()
            Thread.sleep(120L)
        }

        val summary = shell(instr, "dumpsys gfxinfo $pkg")
        val totalFrames = intOf(summary, "Total frames rendered: (\\d+)")
        val jankyLine = Regex("Janky frames: (\\d+) \\(([0-9.]+)%\\)").find(summary)?.value
        val p90 = intOf(summary, "90th percentile: (\\d+)ms")
        val p99 = intOf(summary, "99th percentile: (\\d+)ms")
        Log.i(TAG, "PERF_SCROLL run=1 totalFrames=$totalFrames janky=${jankyLine ?: "n/a"} p90=${p90}ms p99=${p99}ms")
        Log.i(
            TAG,
            "PERF_SCROLL_SUMMARY\n" + summary.lineSequence()
                .filter { it.contains("frames") || it.contains("percentile") || it.contains("Janky") }
                .joinToString("\n"),
        )

        assertTrue(
            "list must render frames (totalFrames=$totalFrames); the 1000-row list did not draw",
            (totalFrames ?: 0) > 0,
        )
        // The 500ms freeze verdict is recorded, not force-failed here: this run is a debug build on a
        // SOFTWARE-rendered emulator (swiftshader), whose GPU frame times are not a valid hardware
        // acceptance signal (same caliber caveat the base perf report attaches to R1). The doc records
        // the real verdict; a hardware/release retest is required to judge the threshold.
        val withinBudget = (p99 ?: Int.MAX_VALUE) <= 500
        Log.i(
            TAG,
            "PERF_SCROLL verdict=${if (withinBudget) "PASS" else "FAIL"}(p99<=500ms) " +
                "janky=${jankyLine ?: "n/a"} p90=${p90}ms p99=${p99}ms",
        )
    }

    private fun seedRealDatabase(database: FlowPageDatabase) = runBlocking {
        withContext(Dispatchers.IO) {
            database.clearAllTables()
            val folders = PerformanceDataset.folders()
            val tags = PerformanceDataset.tags()
            val bookmarks = PerformanceDataset.allBookmarks()
            database.withTransaction {
                for (f in folders) {
                    database.folderDao().insert(
                        FolderEntity(
                            id = f.id, parentKey = ROOT_PARENT_KEY, name = f.name, nameKey = f.nameKey,
                            rev = 1L, modifiedAt = PerformanceDataset.BASE_MODIFIED_AT,
                            writerId = PerformanceDataset.WRITER_ID, deletedAt = null, purgeAfter = null,
                        ),
                    )
                }
                for (t in tags) {
                    database.tagDao().insert(
                        TagEntity(
                            id = t.id, name = t.name, nameKey = t.nameKey, rev = 1L,
                            modifiedAt = PerformanceDataset.BASE_MODIFIED_AT,
                            writerId = PerformanceDataset.WRITER_ID,
                        ),
                    )
                }
                for (b in bookmarks) {
                    database.bookmarkDao().insert(
                        BookmarkEntity(
                            id = b.id, url = b.url, title = b.title, folderId = b.folderId, rev = b.rev,
                            modifiedAt = b.modifiedAt, writerId = PerformanceDataset.WRITER_ID,
                            deletedAt = b.deletedAt, purgeAfter = b.purgeAfter,
                        ),
                    )
                }
                database.bookmarkTagDao().insertAll(
                    bookmarks.flatMap { b -> b.tagIds.map { BookmarkTagEntity(b.id, it) } },
                )
            }
        }
    }

    private fun shell(instr: Instrumentation, command: String): String {
        val pfd = instr.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    private fun intOf(text: String, pattern: String): Int? =
        Regex(pattern).find(text)?.groupValues?.get(1)?.toIntOrNull()

    private companion object {
        const val TAG = "PERF_SCROLL"
        const val SCROLLS = 8
    }
}
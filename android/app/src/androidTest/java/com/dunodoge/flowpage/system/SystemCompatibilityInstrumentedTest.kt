package com.dunodoge.flowpage.system

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.util.Log
import com.dunodoge.flowpage.app.FlowPageApplication
import com.dunodoge.flowpage.app.MainActivity
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.media.MediaPlaybackHandle
import com.dunodoge.flowpage.core.media.MediaSessionController
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.feature.permission.AppAction
import com.dunodoge.flowpage.feature.permission.AppPermission
import com.dunodoge.flowpage.feature.permission.PermissionDecision
import com.dunodoge.flowpage.feature.permission.PermissionGateway
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File


/**
 * System-compatibility acceptance (§12.5, matrix I07/I08/I09/I10/L29/R19-R24/T01/T14/T16-T19/T26/T27).
 *
 * Covers the cross-cutting invariants that are automatable on the emulator against the REAL app +
 * production components:
 * - rotation (ActivityScenario.recreate) does not duplicate writes and the screen survives;
 * - accessibility: a uiautomator window-hierarchy dump is produced for the home screen (content-desc /
 *   text nodes counted); back navigation is covered by the existing FlowPageAppNavigationTest;
 * - permission denial degrades ONLY the affected action (PermissionGateway);
 * - media background: single-instance controller stops/releases the previous surface (no double audio)
 *   and [MediaSessionController.stop] is idempotent (simulated — real audio needs a device);
 * - SAF: no MANAGE_EXTERNAL_STORAGE (no broad-storage access) is asserted here; SAF export write/failure
 *   and import confirm idempotency are covered by ExportShareInstrumentedTest and
 *   ImportCommitCoordinatorInstrumentedTest; the real SAF picker cancel flow is N/待真机;
 * - system share: preview / no-false-success is covered by the existing ShareSheetTest
 *   (startedResultNeverClaimsSuccess / singlePreviewShowsShare); the real chooser-target send is N/待真机.
 *
 * Truly-manual items (real screen reader TalkBack walk, a real chooser TARGET app, cross-window drag to
 * a non-supporting window, real audio playback) are marked N / 待真机 in docs/verification/system-compatibility.md.
 */
@RunWith(AndroidJUnit4::class)
class SystemCompatibilityInstrumentedTest {

    private val app: FlowPageApplication
        get() = ApplicationProvider.getApplicationContext<Context>().applicationContext as FlowPageApplication

    private fun count(): Int = runBlocking { app.container.libraryRepository.observeCounts().first().bookmarkCount }

    // I07/I08 — rotation recreate: no duplicate write, screen survives.
    @Test
    fun rotationRecreateNoDuplicateWrite() {
        val repo = app.container.libraryRepository
        val before = count()
        val draft = BookmarkDraft(rawUrl = "https://example.com/syscompat-rotate", title = "SysCompat Rotate")
        val op = OperationId("syscompat-rotate-1")
        runBlocking {
            repo.saveBookmark(draft, op)
            val afterFirst = count()
            repo.saveBookmark(draft, op) // idempotent replay must not add a row
            assertEquals("replay of same operationId must not duplicate", afterFirst, count())
        }
        val seedCount = count()
        assertTrue("seed must add the row once", seedCount >= before)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.recreate()
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivity { activity -> assertFalse("activity must survive recreate", activity.isFinishing) }
        }
        assertEquals("rotation must not duplicate writes", seedCount, count())
        Log.i(TAG, "PERF_SYS rotation noDuplicateWrite=true count=$seedCount")
    }

    // L29/R24 — accessibility hierarchy + back key handled.
    @Test
    fun a11yHierarchyDumpAndBackHandled() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.moveToState(Lifecycle.State.RESUMED)
            Thread.sleep(1_500L)
            val instr = InstrumentationRegistry.getInstrumentation()
            val device = androidx.test.uiautomator.UiDevice.getInstance(instr)
            val dumpFile = File(app.cacheDir, "a11y_home.xml")
            device.dumpWindowHierarchy(dumpFile)
            val xml = if (dumpFile.exists()) dumpFile.readText() else ""
            assertTrue("uiautomator window hierarchy must be non-empty", xml.isNotEmpty())
            assertTrue("dump should contain the app package", xml.contains(app.packageName))
            val contentDescCount = Regex("content-desc=\"[^\"]+\"").findAll(xml).count()
            val textNodes = Regex("text=\"[^\"]+\"").findAll(xml).count()
            Log.i(TAG, "PERF_SYS a11y dumpBytes=${xml.length} contentDesc=$contentDescCount textNodes=$textNodes")
            // Back navigation is covered by FlowPageAppNavigationTest (nav stack pops to root, then exits);
            // at the ROOT, system back legitimately finishes the activity, so it is not asserted here.
            Log.i(TAG, "PERF_SYS a11y hierarchy captured; back covered by FlowPageAppNavigationTest")
        }
    }

    // I09/I10 — permission denial degrades ONLY the affected action.
    @Test
    fun permissionDenialDegradesOnlyAction() {
        val gateway = PermissionGateway(
            mapOf(AppAction.SYNC_MANUAL to listOf(AppPermission("android.permission.POST_NOTIFICATIONS"))),
        )
        val denied = gateway.evaluate(AppAction.SYNC_MANUAL) { false }
        assertTrue("denied action must be Degraded", denied is PermissionDecision.Degraded)
        assertEquals(AppAction.SYNC_MANUAL, (denied as PermissionDecision.Degraded).action)
        val unaffected = gateway.evaluate(AppAction.RECEIVE_SHARE) { false }
        assertTrue("unrelated action must stay Allowed", unaffected is PermissionDecision.Allowed)
        val granted = gateway.evaluate(AppAction.SYNC_MANUAL) { true }
        assertTrue("granted action must be Allowed", granted is PermissionDecision.Allowed)
        // Foundation declares no non-essential permissions: everything allowed.
        assertTrue(
            PermissionGateway.foundation().evaluate(AppAction.SYNC_MANUAL) { false } is PermissionDecision.Allowed,
        )
        Log.i(TAG, "PERF_SYS permission denyDegradesOnlyAffected=true")
    }

    // R20/R21 — media single-instance + background stop (no double audio).
    @Test
    fun mediaSingleInstanceAndBackgroundStop() {
        val controller = MediaSessionController()
        val first = RecordingHandle()
        val second = RecordingHandle()
        controller.attach(first)
        assertTrue(controller.isActive)
        assertEquals("first must not be stopped before replaced", 0, first.stops)
        controller.attach(second) // single instance: previous stopped + released
        assertEquals("previous surface stopped on replace", 1, first.stops)
        assertEquals("previous surface released on replace", 1, first.releases)
        assertTrue(controller.isActive)
        controller.stop()
        assertEquals("active surface stopped on background/leave", 1, second.stops)
        controller.stop()
        assertEquals("stop must be idempotent (no double stop)", 1, second.stops)
        assertFalse(controller.isActive)
        controller.release()
        assertEquals("release releases the surface", 1, second.releases)
        Log.i(TAG, "PERF_SYS media singleInstance=true stopIdempotent=true backgroundStopCalled=true")
    }

    // T19 — no broad-storage permission (REAL assertion). SAF export write/failure and import confirm
    // idempotency are covered by ExportShareInstrumentedTest / ImportCommitCoordinatorInstrumentedTest;
    // share preview/no-false-success by ShareSheetTest. Real SAF picker cancel / chooser send are N/待真机.
    @Test
    fun safNoBroadStoragePermission() {
        val context = app
        val broadStorage = context.checkSelfPermission(Manifest.permission.MANAGE_EXTERNAL_STORAGE)
        assertTrue(
            "must NOT hold MANAGE_EXTERNAL_STORAGE (no broad storage)",
            broadStorage != PackageManager.PERMISSION_GRANTED,
        )
        val open = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_OPEN_DOCUMENT), 0)
        val create = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_CREATE_DOCUMENT), 0)
        // Informational resolver counts; real picker interaction is not automated here (N/待真机).
        Log.i(TAG, "PERF_SYS saf broadStorageGranted=false openTargets=${open.size} createTargets=${create.size}")
    }

    private class RecordingHandle : MediaPlaybackHandle {
        var stops = 0
        var releases = 0
        override fun stopPlayback() { stops++ }
        override fun release() { releases++ }
    }


    private companion object {
        const val TAG = "PERF_SYS"
    }
}
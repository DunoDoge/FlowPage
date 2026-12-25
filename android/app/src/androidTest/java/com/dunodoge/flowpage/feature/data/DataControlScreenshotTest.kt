package com.dunodoge.flowpage.feature.data

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dunodoge.flowpage.core.contracts.DataWipePreview
import com.dunodoge.flowpage.core.contracts.WipeScope
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Renders the data-control screen in its key states on a real device and writes PNGs to the app's
 * external files dir (`.../files/verify/`) for human visual inspection (task 11.7 evidence). Not part of
 * the assertion gate; it only captures pixels.
 *
 * NOTE (m5): `getExternalFilesDir` is under the app package and is removed when the app is uninstalled,
 * so it is NOT reliable when run via `connectedDebugAndroidTest` (which uninstalls afterwards). To pull the
 * images, install the APKs manually and run `adb shell am instrument ...` so the app stays installed, then
 * pull from `/sdcard/Android/data/com.dunodoge.flowpage/files/verify/`. Treat this as a manual/device-only
 * evidence step, not a CI artifact.
 */
@RunWith(AndroidJUnit4::class)
class DataControlScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun captureIdle() {
        render(cacheState = CacheUiState.Idle, wipeState = WipeUiState.Idle)
        capture("data_control_idle.png")
    }

    @Test
    fun capturePreviewConfirming() {
        val preview = DataWipePreview(
            scopeCounts = WipeScope.values().associateWith { (it.ordinal + 1) },
            irrecoverable = true,
            remoteDeleted = false,
        )
        render(cacheState = CacheUiState.Idle, wipeState = WipeUiState.Confirming(preview))
        capture("data_control_preview.png")
    }

    @Test
    fun captureIncomplete() {
        render(
            cacheState = CacheUiState.Idle,
            wipeState = WipeUiState.Incomplete(
                remainingScopes = setOf(WipeScope.SNAPSHOTS, WipeScope.MEDIA),
                errorCode = AppErrorCode.LOCAL_WRITE_FAILED,
            ),
        )
        capture("data_control_incomplete.png")
    }

    private fun render(cacheState: CacheUiState, wipeState: WipeUiState) {
        composeRule.setContent {
            FlowPageTheme {
                DataControlScreen(
                    cacheAvailable = true,
                    wipeAvailable = true,
                    cacheState = cacheState,
                    wipeState = wipeState,
                    onBack = {},
                    onRequestClearCache = {},
                    onCancelClearCache = {},
                    onConfirmClearCache = {},
                    onResetCache = {},
                    onStartWipePreview = {},
                    onCancelWipePreview = {},
                    onConfirmWipe = {},
                    onRetryWipe = {},
                    onResetWipe = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun capture(name: String) {
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.getExternalFilesDir(null), "verify").apply { mkdirs() }
        FileOutputStream(File(dir, name)).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }
}
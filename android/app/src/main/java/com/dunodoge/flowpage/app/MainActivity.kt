package com.dunodoge.flowpage.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import com.dunodoge.flowpage.feature.intake.IntakeLaunch
import com.dunodoge.flowpage.feature.intake.IntakeLaunchParser
import com.dunodoge.flowpage.feature.shell.FlowPageApp
import com.dunodoge.flowpage.feature.transfer.ImportLaunch

/**
 * Single-activity host (design D04). Renders the Compose shell backed by the real composition root
 * ([FlowPageApplication.container]) and captures Android system entries:
 * - `ACTION_SEND` text/plain (a link or free text possibly containing several links) and `ACTION_VIEW`
 *   http(s) link delivery -> the intake preview (tasks 4.8);
 * - `ACTION_VIEW` / `ACTION_SEND` of a bookmark FILE (HTML/JSON) -> the import preview (task 9.5),
 *   only when the delivered URI is a `content://` / `file://` stream.
 *
 * Nothing is written until the user confirms in the respective preview.
 */
class MainActivity : ComponentActivity() {

    private val pendingLaunch = mutableStateOf<IntakeLaunch?>(null)
    private val pendingImport = mutableStateOf<ImportLaunch?>(null)
    private var launchCounter = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as FlowPageApplication).container
        if (savedInstanceState == null) {
            dispatchIncoming(intent)
        }
        setContent {
            FlowPageApp(
                dependencies = container.featureDependencies,
                initialLaunch = pendingLaunch.value,
                initialImport = pendingImport.value,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dispatchIncoming(intent)
    }

    private fun nextToken(): Long = ++launchCounter

    /** Prefer a delivered FILE (import) over a text/link intake delivery for the same intent. */
    private fun dispatchIncoming(intent: Intent?) {
        val fileUri = importUriFromIntent(intent)
        if (fileUri != null) {
            pendingImport.value = ImportLaunch(fileUri.toString(), nextToken())
            return
        }
        intakeLaunchFromIntent(intent)?.let { pendingLaunch.value = it }
    }

    private fun importUriFromIntent(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            // A plain web link arrives via the http(s) VIEW filter and is handled by intake, so only
            // content:// or file:// VIEW deliveries are treated as file imports.
            Intent.ACTION_VIEW -> intent.data?.takeIf { it.scheme == "content" || it.scheme == "file" }
            // A delivered file stream (EXTRA_STREAM / clip uri) always wins over text, so a text/plain share
            // that also carries a file is imported (not treated as pasted text). Pure text (no stream) falls
            // through to the intake pipeline below.
            Intent.ACTION_SEND -> streamUri(intent)
            else -> null
        }
    }

    @Suppress("DEPRECATION")
    private fun streamUri(intent: Intent): Uri? {
        val direct: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
        }
        return direct ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
    }

    private fun intakeLaunchFromIntent(intent: Intent?): IntakeLaunch? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                if (intent.type?.startsWith("text/") != true) {
                    null
                } else {
                    IntakeLaunchParser.fromSharedText(
                        text = intent.getStringExtra(Intent.EXTRA_TEXT),
                        token = nextToken(),
                    )
                }
            }

            Intent.ACTION_VIEW -> IntakeLaunchParser.fromExternalUrl(
                url = intent.dataString,
                token = nextToken(),
            )

            else -> null
        }
    }
}
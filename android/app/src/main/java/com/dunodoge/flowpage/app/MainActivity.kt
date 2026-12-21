package com.dunodoge.flowpage.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import com.dunodoge.flowpage.feature.intake.IntakeLaunch
import com.dunodoge.flowpage.feature.intake.IntakeLaunchParser
import com.dunodoge.flowpage.feature.shell.FlowPageApp

/**
 * Single-activity host (design D04). Renders the Compose shell backed by the real composition root
 * ([FlowPageApplication.container]) and captures Android system entries (tasks 4.8):
 * - `ACTION_SEND` text/plain (a link or free text possibly containing several links);
 * - `ACTION_VIEW` http(s) link delivery.
 *
 * Both are turned into an [IntakeLaunch] that opens the shared intake preview — never a direct save.
 *
 * Lifecycle notes:
 * - A system entry is only captured on a *fresh* launch (`savedInstanceState == null`); after a
 *   configuration change / process restore, the restored navigation state keeps the user where they
 *   were instead of re-triggering a draft.
 * - A newly arriving intent while running is handled by [onNewIntent] and re-triggers the preview via
 *   a monotonically increasing [IntakeLaunch.token], so a repeated delivery of the same text works.
 */
class MainActivity : ComponentActivity() {

    private val pendingLaunch = mutableStateOf<IntakeLaunch?>(null)
    private var launchCounter = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            pendingLaunch.value = intakeLaunchFromIntent(intent)
        }
        val dependencies = (application as FlowPageApplication).container.featureDependencies
        setContent {
            FlowPageApp(
                dependencies = dependencies,
                initialLaunch = pendingLaunch.value,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intakeLaunchFromIntent(intent)?.let { pendingLaunch.value = it }
    }

    private fun nextToken(): Long = ++launchCounter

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
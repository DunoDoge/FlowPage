package com.dunodoge.flowpage.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import com.dunodoge.flowpage.feature.shell.FlowPageApp

/**
 * Single-activity host (design D04). Renders the Compose shell backed by the real composition root
 * ([FlowPageApplication.container]) and receives Android text/link shares (`ACTION_SEND`).
 *
 * Lifecycle notes (task 5.7):
 * - The shared text is only captured on a *fresh* launch (`savedInstanceState == null`); after a
 *   configuration change or process restore the navigation state (including any share screen the user
 *   was on) is restored by Navigation Compose, so the draft is never re-triggered automatically.
 * - A newly arriving share while running is handled by [onNewIntent].
 */
class MainActivity : ComponentActivity() {

    private val pendingSharedText = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            pendingSharedText.value = sharedTextFromIntent(intent)
        }
        val dependencies = (application as FlowPageApplication).container.featureDependencies
        setContent {
            FlowPageApp(
                dependencies = dependencies,
                initialSharedText = pendingSharedText.value,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        sharedTextFromIntent(intent)?.let { pendingSharedText.value = it }
    }

    private fun sharedTextFromIntent(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val type = intent.type ?: return null
        if (!type.startsWith("text/")) return null
        return intent.getStringExtra(Intent.EXTRA_TEXT)
    }
}
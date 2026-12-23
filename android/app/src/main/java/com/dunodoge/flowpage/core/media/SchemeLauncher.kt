package com.dunodoge.flowpage.core.media

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

/**
 * Delivers a non-HTTP scheme after the user explicitly confirmed it (task 8.5 / R23). The navigator never
 * launches these silently; this port is only called from the confirmation dialog's positive action.
 */
fun interface SchemeLauncher {
    /** Returns true when the system accepted the intent; false when nothing could handle it. */
    fun launch(schemeUri: String): Boolean
}

/** Android [SchemeLauncher] over a plain `ACTION_VIEW` intent. */
class AndroidSchemeLauncher(private val context: Context) : SchemeLauncher {

    override fun launch(schemeUri: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, schemeUri.toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }
}
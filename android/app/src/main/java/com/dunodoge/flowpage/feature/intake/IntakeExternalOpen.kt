package com.dunodoge.flowpage.feature.intake

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

/**
 * Opens a saved bookmark's normalized http(s) URL in the system browser ("打开原文", I13). The URL is
 * only ever a plain server-normalized link, so no intent chooser or custom scheme is involved; a missing
 * handler is swallowed rather than crashing the intake screen, and the bookmark stays saved regardless.
 */
fun openInBrowser(context: Context, url: String) {
    if (url.isBlank()) return
    val intent = Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
package com.dunodoge.flowpage.feature.intake

import android.content.ClipboardManager
import android.content.Context

/**
 * One-shot clipboard text reader for the paste entry (task 4.9 / matrix I08).
 *
 * It is only called when the user explicitly taps the paste action; the app never registers a
 * clipboard listener and never reads the clipboard in the background. Returns null when the clipboard
 * is empty, unavailable or holds no text, so a failed/empty read writes nothing.
 */
fun readClipboardText(context: Context): String? {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = manager.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    val item = clip.getItemAt(0) ?: return null
    val text = item.text?.toString() ?: item.coerceToText(context)?.toString()
    return text?.takeIf { it.isNotBlank() }
}
package com.dunodoge.flowpage.core.media

/**
 * One running media surface (an embedded WebView player, a video view, ...). The controller only needs to
 * be able to stop its audio and release its resources; the concrete implementation owns the platform
 * details (§8.5 creates the WebView-backed handle).
 */
interface MediaPlaybackHandle {

    /** Pause/stop audio immediately and cancel any in-flight load, without tearing the surface down. */
    fun stopPlayback()

    /** Release every resource (WebView destroy / player release). Must be safe after [stopPlayback]. */
    fun release()
}

/**
 * Single-instance media lifecycle manager (task 8.3 / design D17 / R20 / R21).
 *
 * Only one surface may be active at a time: [attach] tears down any previous handle before accepting the
 * new one, so two players can never sound at once. [stop] is idempotent (no duplicate stop calls for the
 * same session), and [release] stops-then-releases and clears the slot. The reader calls [release] when
 * the playback layer closes, the reader is left, or the app goes to the background, so nothing keeps
 * playing behind the UI; playback only restarts on an explicit user action (which attaches a new handle).
 */
class MediaSessionController {

    private var handle: MediaPlaybackHandle? = null
    private var stopped = true

    val isActive: Boolean get() = handle != null && !stopped

    /**
     * Makes [next] the active surface. Any existing surface is stopped and released first (single
     * instance, no double audio).
     */
    fun attach(next: MediaPlaybackHandle) {
        handle?.let { previous ->
            if (!stopped) previous.stopPlayback()
            previous.release()
        }
        handle = next
        stopped = false
    }

    /** Stops the active surface's audio/load; repeat calls are no-ops. */
    fun stop() {
        val current = handle ?: return
        if (stopped) return
        current.stopPlayback()
        stopped = true
    }

    /** Stops (if needed) and releases the active surface, clearing the slot. Safe to call repeatedly. */
    fun release() {
        val current = handle ?: return
        if (!stopped) current.stopPlayback()
        current.release()
        handle = null
        stopped = true
    }
}
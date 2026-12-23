package com.dunodoge.flowpage.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [MediaSessionController] lifecycle (task 8.3 / R20 / R21): one active surface only, previous surface is
 * stopped+released before a new one attaches (no double audio), stop is idempotent, and release stops then
 * releases exactly once.
 */
class MediaSessionControllerTest {

    private class FakeHandle : MediaPlaybackHandle {
        var stops = 0
        var releases = 0

        override fun stopPlayback() {
            stops += 1
        }

        override fun release() {
            releases += 1
        }
    }

    private val controller = MediaSessionController()

    @Test
    fun attachingNewSurfaceStopsAndReleasesPrevious() {
        val first = FakeHandle()
        val second = FakeHandle()

        controller.attach(first)
        assertTrue(controller.isActive)
        controller.attach(second)

        assertEquals("previous surface must stop before the new one plays", 1, first.stops)
        assertEquals(1, first.releases)
        assertEquals(0, second.stops)
        assertTrue(controller.isActive)
    }

    @Test
    fun stopIsIdempotent() {
        val handle = FakeHandle()
        controller.attach(handle)

        controller.stop()
        controller.stop()

        assertEquals(1, handle.stops)
        assertFalse(controller.isActive)
    }

    @Test
    fun releaseStopsThenReleasesOnce() {
        val handle = FakeHandle()
        controller.attach(handle)

        controller.release()
        controller.release()

        assertEquals(1, handle.stops)
        assertEquals(1, handle.releases)
        assertFalse(controller.isActive)
    }

    @Test
    fun releaseAfterStopDoesNotStopTwice() {
        val handle = FakeHandle()
        controller.attach(handle)

        controller.stop()
        controller.release()

        assertEquals(1, handle.stops)
        assertEquals(1, handle.releases)
    }

    @Test
    fun callsWithoutAnAttachedSurfaceAreSafe() {
        controller.stop()
        controller.release()

        assertFalse(controller.isActive)
    }
}
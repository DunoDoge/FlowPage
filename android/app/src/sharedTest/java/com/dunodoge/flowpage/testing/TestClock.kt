package com.dunodoge.flowpage.testing

/**
 * Injectable wall-clock abstraction.
 *
 * Production code depends on [Clock] instead of reading the system clock directly, so that
 * time-dependent logic (retry backoff, LWW timestamps, expiry, debouncing) is deterministic under
 * test. The composition root supplies a system-backed implementation; tests substitute [TestClock]
 * (or any [Clock] fake). A fake MUST implement this same contract and preserve production
 * post-conditions — it must never turn a real failure into an artificial success.
 */
fun interface Clock {
    /** Current time in epoch milliseconds. */
    fun nowMillis(): Long
}

/**
 * Manually advanced [Clock] for deterministic tests. Time never moves on its own; call
 * [advanceBy] or [setTo] to move it. Rewinding is rejected so tests cannot silently depend on
 * decreasing time.
 */
class TestClock(startMillis: Long = 0L) : Clock {

    private var currentMillis: Long = startMillis.also {
        require(it >= 0L) { "TestClock start must be non-negative: startMillis=$it" }
    }

    override fun nowMillis(): Long = currentMillis

    /** Moves the clock forward by [deltaMillis]. Negative deltas are rejected. */
    fun advanceBy(deltaMillis: Long) {
        require(deltaMillis >= 0L) { "TestClock cannot move backwards: deltaMillis=$deltaMillis" }
        currentMillis += deltaMillis
    }

    /** Sets the clock to an absolute epoch-millisecond [millis] value. */
    fun setTo(millis: Long) {
        require(millis >= 0L) { "TestClock time must be non-negative: millis=$millis" }
        currentMillis = millis
    }
}
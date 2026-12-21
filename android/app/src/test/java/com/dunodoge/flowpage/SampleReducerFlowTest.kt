package com.dunodoge.flowpage

import app.cash.turbine.test
import com.dunodoge.flowpage.testing.TestClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Example JVM unit test that wires the baseline stack end to end:
 * JUnit4 + kotlinx-coroutines-test (`runTest`) + Turbine (`.test { ... }`).
 *
 * The reducer below is throwaway scaffolding that exists only to exercise the harness. Real
 * reducers live in production code and are verified with the same pattern.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SampleReducerFlowTest {

    private data class CounterState(val count: Int = 0)

    private sealed interface CounterEvent {
        data object Increment : CounterEvent
        data object Reset : CounterEvent
    }

    private fun reduce(state: CounterState, event: CounterEvent): CounterState = when (event) {
        CounterEvent.Increment -> state.copy(count = state.count + 1)
        CounterEvent.Reset -> CounterState()
    }

    @Test
    fun `reducer emits a deterministic state sequence through turbine`() = runTest {
        val events = listOf(
            CounterEvent.Increment,
            CounterEvent.Increment,
            CounterEvent.Reset,
        )

        val states = flow {
            var state = CounterState()
            emit(state)
            for (event in events) {
                state = reduce(state, event)
                emit(state)
            }
        }

        states.test {
            assertEquals(CounterState(count = 0), awaitItem())
            assertEquals(CounterState(count = 1), awaitItem())
            assertEquals(CounterState(count = 2), awaitItem())
            assertEquals(CounterState(count = 0), awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `test clock only moves forward when advanced explicitly`() {
        val clock = TestClock(startMillis = 1_700_000_000_000L)
        assertEquals(1_700_000_000_000L, clock.nowMillis())

        clock.advanceBy(1_500L)
        assertEquals(1_700_000_001_500L, clock.nowMillis())

        clock.setTo(42L)
        assertEquals(42L, clock.nowMillis())
    }
}
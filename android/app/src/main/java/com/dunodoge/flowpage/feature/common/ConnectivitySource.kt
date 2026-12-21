package com.dunodoge.flowpage.feature.common

import com.dunodoge.flowpage.core.contracts.Connectivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Source of the device connectivity flag used to render non-blocking offline states (design D05 /
 * task 5.3). Production will back this with the platform connectivity observer; the foundation binds
 * an in-memory [MutableConnectivitySource] so pages can be driven and asserted deterministically.
 */
interface ConnectivitySource {
    val connectivity: StateFlow<Connectivity>
}

/** Manually toggleable [ConnectivitySource] for the foundation and tests. */
class MutableConnectivitySource(
    initial: Connectivity = Connectivity.ONLINE,
) : ConnectivitySource {

    private val state = MutableStateFlow(initial)
    override val connectivity: StateFlow<Connectivity> = state.asStateFlow()

    fun set(value: Connectivity) {
        state.value = value
    }

    fun toggle() {
        state.value = if (state.value == Connectivity.ONLINE) Connectivity.OFFLINE else Connectivity.ONLINE
    }
}
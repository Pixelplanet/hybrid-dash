package com.tomwi.hybriddash.core.domain.repository

import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Single source of truth shared by the phone UI, Android Auto and the trip logger. */
class TelemetryRepository {
    private val _state = MutableStateFlow(HybridTelemetryState())
    val state: StateFlow<HybridTelemetryState> = _state.asStateFlow()

    fun publish(state: HybridTelemetryState) {
        _state.value = state
    }
}

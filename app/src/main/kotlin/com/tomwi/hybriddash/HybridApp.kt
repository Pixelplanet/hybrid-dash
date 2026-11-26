package com.tomwi.hybriddash

import android.app.Application
import com.tomwi.hybriddash.core.domain.TelemetrySession
import com.tomwi.hybriddash.core.domain.repository.TelemetryRepository
import com.tomwi.hybriddash.core.obd.sim.MockElmAdapter
import com.tomwi.hybriddash.core.obd.signals.VehicleProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class HybridApp : Application() {
    val repository = TelemetryRepository()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var session: Job? = null

    /** Starts the telemetry session once; the phone UI and Android Auto both call this. */
    @Synchronized
    fun ensureSessionRunning() {
        if (session?.isActive == true) return
        val profile = VehicleProfile.load()
        session = scope.launch { TelemetrySession(MockElmAdapter(profile), profile, repository).run() }
    }
}

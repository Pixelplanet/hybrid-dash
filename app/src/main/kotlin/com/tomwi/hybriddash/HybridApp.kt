package com.tomwi.hybriddash

import android.app.Application
import com.tomwi.hybriddash.core.domain.repository.TelemetryRepository
import com.tomwi.hybriddash.data.TripDatabase
import com.tomwi.hybriddash.obd.ObdForegroundService
import com.tomwi.hybriddash.obd.ObdSettings

class HybridApp : Application() {
    val repository = TelemetryRepository()
    val settings: ObdSettings by lazy { ObdSettings(this) }
    val tripDatabase: TripDatabase by lazy { TripDatabase(this) }

    /** Starts the telemetry foreground service if not already active. */
    fun ensureSessionRunning() {
        ObdForegroundService.start(this, restart = false)
    }

    fun restartSession() {
        ObdForegroundService.start(this, restart = true)
    }

    fun stopSession() {
        ObdForegroundService.stop(this)
    }
}

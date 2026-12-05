package com.tomwi.hybriddash

import android.app.Application
import com.tomwi.hybriddash.core.domain.repository.TelemetryRepository
import com.tomwi.hybriddash.data.TripDatabase
import com.tomwi.hybriddash.obd.ObdForegroundService
import com.tomwi.hybriddash.obd.ObdSettings
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

enum class TripRecordingPhase { IDLE, RECORDING, PAUSED_CAR_OFF }

data class TripRecordingStatus(
    val phase: TripRecordingPhase = TripRecordingPhase.IDLE,
    val tripId: Long? = null,
    val pendingContinueTripId: Long? = null,
    val sampleCount: Int = 0,
)

sealed interface TripRecorderCommand {
    data class ContinueTrip(val tripId: Long) : TripRecorderCommand
    data object StartNewTrip : TripRecorderCommand
}

class HybridApp : Application() {
    val repository = TelemetryRepository()
    val settings: ObdSettings by lazy { ObdSettings(this) }
    val tripDatabase: TripDatabase by lazy { TripDatabase(this) }
    val tripStatus = MutableStateFlow(TripRecordingStatus())
    val tripCommands = MutableSharedFlow<TripRecorderCommand>(extraBufferCapacity = 4)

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

    fun requestContinueTrip(tripId: Long) {
        tripStatus.value = tripStatus.value.copy(pendingContinueTripId = tripId)
        tripCommands.tryEmit(TripRecorderCommand.ContinueTrip(tripId))
    }

    fun requestStartNewTrip() {
        tripStatus.value = tripStatus.value.copy(pendingContinueTripId = null)
        tripCommands.tryEmit(TripRecorderCommand.StartNewTrip)
    }
}

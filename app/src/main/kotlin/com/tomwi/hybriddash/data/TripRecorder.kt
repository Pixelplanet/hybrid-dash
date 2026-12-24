package com.tomwi.hybriddash.data

import android.content.Context
import com.tomwi.hybriddash.TripRecorderCommand
import com.tomwi.hybriddash.TripRecordingPhase
import com.tomwi.hybriddash.TripRecordingStatus
import com.tomwi.hybriddash.core.domain.model.BrakeEvent
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Determines whether a telemetry snapshot represents a live powered-on vehicle worth logging.
 * Filters out ECU-sleep silence, disconnected states, and car Power-Off windows where only the
 * 12 V bus (12.2–12.5 V) still answers while HV/powertrain ECUs have already shut down.
 */
internal fun isRecordableState(state: HybridTelemetryState): Boolean {
    if (state.link != LinkState.LIVE) return false
    val hasPowertrainData = state.speedKmh != null ||
        state.iceRpm != null ||
        state.hvKw != null ||
        state.socPct != null
    if (!hasPowertrainData) return false

    val speed = state.speedKmh ?: 0.0
    val stationary = speed < 0.5
    val lowOrLatchedSpeed = speed < 10.0
    val iceOff = (state.iceRpm ?: 0.0) < 50.0
    val dcdcOff = state.dcdcActive == false || (state.auxVolts != null && state.auxVolts!! < 12.8)
    val hvDead = state.hvKw == null && state.socPct == null
    val hvOpen = state.hvKw == null || kotlin.math.abs(state.hvKw!!) < 0.1

    if (stationary && iceOff && (dcdcOff || hvDead)) return false
    if (lowOrLatchedSpeed && iceOff && ((dcdcOff && hvOpen) || hvDead)) return false
    return true
}

/** Tracks monotonic counter across multiple driving legs when a session resets to zero on reconnect. */
internal class LegCounter(
    initialBase: Double = 0.0,
    private val resetTolerance: Double,
) {
    var base: Double = initialBase
        private set
    private var prevSessionVal: Double = 0.0

    fun reset(initialBase: Double = 0.0) {
        base = initialBase
        prevSessionVal = 0.0
    }

    fun addSample(sessionValue: Double): Double {
        if (sessionValue + resetTolerance < prevSessionVal) {
            base += prevSessionVal
        }
        prevSessionVal = sessionValue
        return base + sessionValue
    }

    val total: Double get() = base + prevSessionVal
}

/** Merges session-relative totals (distance, fuel, regen Wh, engine charge Wh) across trip legs. */
internal class TripLegAccumulator {
    private val dist = LegCounter(resetTolerance = 0.01)
    private val fuel = LegCounter(resetTolerance = 0.002)
    private val regen = LegCounter(resetTolerance = 0.5)
    private val engineCharge = LegCounter(resetTolerance = 0.5)

    val distanceKm: Double get() = dist.total
    val fuelL: Double get() = fuel.total
    val regenBrakeWh: Double get() = regen.total
    val engineChargeWh: Double get() = engineCharge.total
    val avgL100: Double? get() = if (distanceKm > 0.05) fuelL / distanceKm * 100.0 else null

    fun resetFresh() {
        dist.reset(0.0)
        fuel.reset(0.0)
        regen.reset(0.0)
        engineCharge.reset(0.0)
    }

    fun seedFromSummary(summary: TripSummary) {
        dist.reset(summary.distanceKm)
        fuel.reset(summary.fuelL)
        regen.reset(summary.regenBrakeWh)
        engineCharge.reset(summary.engineChargeWh)
    }

    fun updateFromSessionState(state: HybridTelemetryState) {
        dist.addSample(state.tripKm)
        fuel.addSample(state.tripFuelL)
        regen.addSample(state.regenBrakeWh)
        engineCharge.addSample(state.engineChargeWh)
    }
}

/**
 * Records live telemetry samples (1 Hz), GPS coordinates, energy totals, and brake events into [TripDatabase].
 * Automatically pauses recording when the car powers off or OBD data stops (avoiding empty idle points),
 * finalizes and backs up trips after 30 s of silence, and supports continuing trips across reconnects.
 */
class TripRecorder(
    private val db: TripDatabase,
    private val context: Context? = null,
    private val continueAlways: () -> Boolean = { false },
    private val initialPendingContinueTripId: () -> Long? = { null },
    private val onStatusChanged: (TripRecordingStatus) -> Unit = {},
    private val commands: Flow<TripRecorderCommand>? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val mutex = Mutex()
    private val legTotals = TripLegAccumulator()

    private var activeTripId: Long? = null
    private var activeSource: String? = null
    private var pausedSinceMs: Long? = null
    private var lastSampleMs = 0L
    private var lastValidDataMs = 0L
    private var lastFinalizedTripId: Long? = null
    private var lastFinalizedAtMs = 0L
    private var pendingContinueTripId: Long? = initialPendingContinueTripId()

    private var prevBrakeHistory: List<BrakeEvent> = emptyList()
    private var maxSpeedKmh = 0.0
    private var maxIceKw = 0.0
    private var brakeCount = 0
    private var regenShareSum = 0.0
    private var avgIceEffPct: Double? = null
    private var avgHybridEffPct: Double? = null
    private var odometerStartKm: Double? = null
    private var odometerEndKm: Double? = null
    private var sampleCount = 0

    suspend fun observe(states: Flow<HybridTelemetryState>) = withContext(Dispatchers.IO) {
        try {
            publishStatus()
            coroutineScope {
                if (commands != null) {
                    launch {
                        commands.collect { cmd ->
                            mutex.withLock { handleCommand(cmd) }
                        }
                    }
                }
                launch {
                    while (isActive) {
                        delay(WATCHDOG_INTERVAL_MS)
                        mutex.withLock { checkPauseTimeout() }
                    }
                }
                states.collect { state ->
                    mutex.withLock { onState(state) }
                }
            }
        } finally {
            withContext(NonCancellable) {
                mutex.withLock { finalizeActiveTrip() }
            }
        }
    }

    private fun handleCommand(cmd: TripRecorderCommand) {
        when (cmd) {
            is TripRecorderCommand.ContinueTrip -> {
                pendingContinueTripId = cmd.tripId
                publishStatus()
            }
            TripRecorderCommand.StartNewTrip -> {
                pendingContinueTripId = null
                lastFinalizedTripId = null
                finalizeActiveTrip()
                publishStatus()
            }
        }
    }

    private fun checkPauseTimeout() {
        val pausedAt = pausedSinceMs ?: return
        if (activeTripId != null && clockMs() - pausedAt >= CAR_OFF_FINALIZE_MS) {
            finalizeActiveTrip()
        }
    }

    private fun onState(state: HybridTelemetryState) {
        val now = clockMs()
        if (!isRecordableState(state)) {
            if (activeTripId != null) {
                if (pausedSinceMs == null) {
                    pausedSinceMs = now
                } else if (now - pausedSinceMs!! >= CAR_OFF_FINALIZE_MS) {
                    finalizeActiveTrip()
                    return
                }
                publishStatus()
            } else {
                publishStatus()
            }
            return
        }

        // Recordable live powertrain telemetry arrived
        pausedSinceMs = null
        val src = state.source.ifBlank { "Unknown" }

        if (activeTripId != null && activeSource != src) {
            finalizeActiveTrip()
        }

        if (activeTripId == null) {
            startOrResumeTrip(src, now, state.brakeHistory)
        }

        val tripId = activeTripId ?: return
        lastValidDataMs = now
        state.speedKmh?.let { if (it > maxSpeedKmh) maxSpeedKmh = it }
        state.iceKw?.let { if (it > maxIceKw) maxIceKw = it }
        state.odometerKm?.let { odo ->
            if (odometerStartKm == null) odometerStartKm = odo
            odometerEndKm = odo
        }
        legTotals.updateFromSessionState(state)
        avgIceEffPct = state.tripIceThermalEffPct ?: avgIceEffPct
        avgHybridEffPct = state.tripHybridThermalEffPct ?: avgHybridEffPct

        val newEvents = diffNewBrakeEvents(prevBrakeHistory, state.brakeHistory)
        for (event in newEvents) {
            db.insertBrakeEvent(
                tripId,
                RecordedBrakeEvent(
                    timestampMs = now,
                    startSpeedKmh = event.startSpeedKmh,
                    durationMs = event.durationMs,
                    regenShare = event.regenShare,
                ),
            )
            brakeCount++
            regenShareSum += event.regenShare
        }
        prevBrakeHistory = state.brakeHistory

        if (now - lastSampleMs >= SAMPLE_INTERVAL_MS) {
            lastSampleMs = now
            sampleCount++
            db.insertSample(
                tripId,
                TripSample(
                    timestampMs = now,
                    speedKmh = state.speedKmh,
                    iceRpm = state.iceRpm,
                    iceKw = state.iceKw,
                    hvKw = state.hvKw,
                    socPct = state.socPct,
                    bsfc = state.bsfcGkWh,
                    coolantC = state.temps.coolantC,
                    oilC = state.temps.oilC,
                    hvMaxC = state.temps.hvMaxC,
                    auxV = state.auxVolts,
                    auxA = state.auxCurrentA,
                    brake = state.brake.name,
                    gpsLat = state.gpsLat,
                    gpsLon = state.gpsLon,
                    gpsAltM = state.gpsAltM,
                    gpsSpeedKmh = state.gpsSpeedKmh,
                    iceEffPct = state.iceThermalEffPct,
                    hybridEffPct = state.hybridThermalEffPct,
                    regenBrakeWh = legTotals.regenBrakeWh,
                    engineChargeWh = legTotals.engineChargeWh,
                    catalystC = state.temps.catalystC,
                    warmupStage = state.warmup?.name,
                    fuelLevelL = state.fuelLevelL,
                    fuelLevelRawL = state.fuelLevelRawL,
                    fuelReliable = state.fuelLevelReliable,
                    lateralG = state.lateralG,
                    longitudinalG = state.longitudinalG,
                    hvBoostVlV = state.hvBoostVlV,
                    hvBoostVhV = state.hvBoostVhV,
                    acKw = state.acKw,
                    ambientC = state.temps.ambientC,
                    cabinC = state.temps.cabinC,
                    hvWinKw = state.hvBattery.maxChargeKw,
                    hvWoutKw = state.hvBattery.maxDischargeKw,
                    hvDeltaV = state.hvBattery.deltaV,
                    hvMaxRMOhm = state.hvBattery.maxResistanceMOhm,
                    hvIntakeC = state.hvBattery.intakeAirC,
                    hvFanPct = state.hvFanPct,
                    tpmsP1Bar = state.tpms.tires.getOrNull(0)?.pressureBar,
                    tpmsP2Bar = state.tpms.tires.getOrNull(1)?.pressureBar,
                    tpmsP3Bar = state.tpms.tires.getOrNull(2)?.pressureBar,
                    tpmsP4Bar = state.tpms.tires.getOrNull(3)?.pressureBar,
                    tpmsT1C = state.tpms.tires.getOrNull(0)?.tempC,
                    tpmsT2C = state.tpms.tires.getOrNull(1)?.tempC,
                    tpmsT3C = state.tpms.tires.getOrNull(2)?.tempC,
                    tpmsT4C = state.tpms.tires.getOrNull(3)?.tempC,
                ),
            )
            db.updateTripTotals(
                tripId = tripId,
                endedMs = null,
                distanceKm = legTotals.distanceKm,
                fuelL = legTotals.fuelL,
                avgL100 = legTotals.avgL100,
                maxSpeedKmh = maxSpeedKmh,
                maxIceKw = maxIceKw,
                brakeEvents = brakeCount,
                avgRegenShare = if (brakeCount > 0) regenShareSum / brakeCount else null,
                regenBrakeWh = legTotals.regenBrakeWh,
                engineChargeWh = legTotals.engineChargeWh,
                avgIceEffPct = avgIceEffPct,
                avgHybridEffPct = avgHybridEffPct,
                odometerStartKm = odometerStartKm,
                odometerEndKm = odometerEndKm,
            )
            publishStatus()
        }
    }

    private fun startOrResumeTrip(src: String, now: Long, initialBrakes: List<BrakeEvent>) {
        val candidateId = pendingContinueTripId
            ?: lastFinalizedTripId?.takeIf {
                continueAlways() || (now - lastFinalizedAtMs <= AUTO_RESUME_WINDOW_MS)
            }
        val existingSummary = candidateId?.let { runCatching { db.getTripSummary(it) }.getOrNull() }
        if (existingSummary != null && (existingSummary.source == src || pendingContinueTripId == existingSummary.id)) {
            db.reopenTrip(existingSummary.id)
            activeTripId = existingSummary.id
            activeSource = existingSummary.source
            pendingContinueTripId = null
            lastSampleMs = 0L
            lastValidDataMs = now
            prevBrakeHistory = initialBrakes
            legTotals.seedFromSummary(existingSummary)
            maxSpeedKmh = existingSummary.maxSpeedKmh
            maxIceKw = existingSummary.maxIceKw
            brakeCount = existingSummary.brakeEvents
            regenShareSum = (existingSummary.avgRegenShare ?: 0.0) * existingSummary.brakeEvents
            avgIceEffPct = existingSummary.avgIceEffPct
            avgHybridEffPct = existingSummary.avgHybridEffPct
            odometerStartKm = existingSummary.odometerStartKm
            odometerEndKm = existingSummary.odometerEndKm
            sampleCount = db.getSamples(existingSummary.id).size
        } else {
            pendingContinueTripId = null
            activeTripId = db.startTrip(src, now)
            activeSource = src
            lastSampleMs = 0L
            lastValidDataMs = now
            prevBrakeHistory = initialBrakes
            legTotals.resetFresh()
            maxSpeedKmh = 0.0
            maxIceKw = 0.0
            brakeCount = 0
            regenShareSum = 0.0
            avgIceEffPct = null
            avgHybridEffPct = null
            odometerStartKm = null
            odometerEndKm = null
            sampleCount = 0
        }
        publishStatus()
    }

    private fun finalizeActiveTrip() {
        val tripId = activeTripId ?: return
        activeTripId = null
        activeSource = null
        pausedSinceMs = null
        val endMs = if (lastValidDataMs > 0L) lastValidDataMs else clockMs()
        db.updateTripTotals(
            tripId = tripId,
            endedMs = endMs,
            distanceKm = legTotals.distanceKm,
            fuelL = legTotals.fuelL,
            avgL100 = legTotals.avgL100,
            maxSpeedKmh = maxSpeedKmh,
            maxIceKw = maxIceKw,
            brakeEvents = brakeCount,
            avgRegenShare = if (brakeCount > 0) regenShareSum / brakeCount else null,
            regenBrakeWh = legTotals.regenBrakeWh,
            engineChargeWh = legTotals.engineChargeWh,
            avgIceEffPct = avgIceEffPct,
            avgHybridEffPct = avgHybridEffPct,
            odometerStartKm = odometerStartKm,
            odometerEndKm = odometerEndKm,
        )
        val hasMeaningfulData = legTotals.distanceKm > 0.05 || brakeCount > 0 || sampleCount >= 5
        if (hasMeaningfulData) {
            lastFinalizedTripId = tripId
            lastFinalizedAtMs = clockMs()
            val ctx = context
            if (ctx != null) {
                runCatching {
                    val tripJson = db.exportTripJsonText(tripId)
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(endMs))
                    TripBackupStore.saveBackupFile(
                        context = ctx,
                        fileName = "hybriddash-trip-$tripId-$stamp.json",
                        mimeType = "application/json",
                        content = tripJson,
                    )
                    TripBackupStore.saveBackupFile(
                        context = ctx,
                        fileName = TripBackupStore.ALL_TRIPS_FILE,
                        mimeType = "application/json",
                        content = db.exportAllTripsBackupJson(),
                    )
                }
            }
        }
        publishStatus()
    }

    private fun publishStatus() {
        val phase = when {
            activeTripId == null -> TripRecordingPhase.IDLE
            pausedSinceMs != null -> TripRecordingPhase.PAUSED_CAR_OFF
            else -> TripRecordingPhase.RECORDING
        }
        onStatusChanged(
            TripRecordingStatus(
                phase = phase,
                tripId = activeTripId,
                pendingContinueTripId = pendingContinueTripId,
                sampleCount = sampleCount,
            ),
        )
    }

    companion object {
        private const val SAMPLE_INTERVAL_MS = 1000L
        private const val WATCHDOG_INTERVAL_MS = 1000L
        internal const val CAR_OFF_FINALIZE_MS = 30_000L
        internal const val AUTO_RESUME_WINDOW_MS = 5 * 60_000L

        internal fun diffNewBrakeEvents(prev: List<BrakeEvent>, next: List<BrakeEvent>): List<BrakeEvent> {
            if (next.isEmpty()) return emptyList()
            if (prev.isEmpty()) return next
            val maxOverlap = minOf(prev.size, next.size)
            for (overlap in maxOverlap downTo 1) {
                if (prev.subList(prev.size - overlap, prev.size) == next.subList(0, overlap)) {
                    return next.subList(overlap, next.size)
                }
            }
            return next
        }
    }
}

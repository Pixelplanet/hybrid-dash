package com.tomwi.hybriddash.data

import android.content.Context
import com.tomwi.hybriddash.core.domain.model.BrakeEvent
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Records live telemetry samples (1 Hz), GPS coordinates, energy totals, and brake events into [TripDatabase].
 * Brief reconnects (`LinkState.ERROR`) keep the current trip open until stopped or disconnected.
 * When finished, non-empty trips are backed up automatically to shared `Documents/HybridDash/`.
 */
class TripRecorder(
    private val db: TripDatabase,
    private val context: Context? = null,
) {
    private var activeTripId: Long? = null
    private var activeSource: String? = null
    private var lastSampleMs = 0L
    private var lastLiveMs = 0L
    private var prevBrakeHistory: List<BrakeEvent> = emptyList()
    private var maxSpeedKmh = 0.0
    private var maxIceKw = 0.0
    private var brakeCount = 0
    private var regenShareSum = 0.0
    private var distanceKm = 0.0
    private var fuelL = 0.0
    private var avgL100: Double? = null
    private var regenBrakeWh = 0.0
    private var engineChargeWh = 0.0
    private var avgIceEffPct: Double? = null
    private var avgHybridEffPct: Double? = null
    private var odometerStartKm: Double? = null
    private var odometerEndKm: Double? = null
    private var sampleCount = 0

    suspend fun observe(states: Flow<HybridTelemetryState>) = withContext(Dispatchers.IO) {
        try {
            states.collect { state -> onState(state) }
        } finally {
            withContext(NonCancellable) { finalizeActiveTrip() }
        }
    }

    private fun onState(state: HybridTelemetryState) {
        when (state.link) {
            LinkState.LIVE -> {
                val now = System.currentTimeMillis()
                if (activeTripId == null || activeSource != state.source) {
                    finalizeActiveTrip()
                    activeTripId = db.startTrip(state.source.ifBlank { "Unknown" }, now)
                    activeSource = state.source
                    lastSampleMs = 0L
                    lastLiveMs = now
                    prevBrakeHistory = state.brakeHistory
                    maxSpeedKmh = 0.0
                    maxIceKw = 0.0
                    brakeCount = 0
                    regenShareSum = 0.0
                    distanceKm = 0.0
                    fuelL = 0.0
                    avgL100 = null
                    regenBrakeWh = 0.0
                    engineChargeWh = 0.0
                    avgIceEffPct = null
                    avgHybridEffPct = null
                    odometerStartKm = null
                    odometerEndKm = null
                    sampleCount = 0
                }

                val tripId = activeTripId ?: return
                lastLiveMs = now
                state.speedKmh?.let { if (it > maxSpeedKmh) maxSpeedKmh = it }
                state.iceKw?.let { if (it > maxIceKw) maxIceKw = it }
                state.odometerKm?.let { odo ->
                    if (odometerStartKm == null) odometerStartKm = odo
                    odometerEndKm = odo
                }
                distanceKm = state.tripKm
                fuelL = state.tripFuelL
                avgL100 = state.avgL100
                regenBrakeWh = state.regenBrakeWh
                engineChargeWh = state.engineChargeWh
                avgIceEffPct = state.tripIceThermalEffPct
                avgHybridEffPct = state.tripHybridThermalEffPct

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
                            regenBrakeWh = state.regenBrakeWh,
                            engineChargeWh = state.engineChargeWh,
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
                        distanceKm = distanceKm,
                        fuelL = fuelL,
                        avgL100 = avgL100,
                        maxSpeedKmh = maxSpeedKmh,
                        maxIceKw = maxIceKw,
                        brakeEvents = brakeCount,
                        avgRegenShare = if (brakeCount > 0) regenShareSum / brakeCount else null,
                        regenBrakeWh = regenBrakeWh,
                        engineChargeWh = engineChargeWh,
                        avgIceEffPct = avgIceEffPct,
                        avgHybridEffPct = avgHybridEffPct,
                        odometerStartKm = odometerStartKm,
                        odometerEndKm = odometerEndKm,
                    )
                }
            }
            LinkState.DISCONNECTED -> finalizeActiveTrip()
            LinkState.CONNECTING, LinkState.ERROR -> Unit
        }
    }

    private fun finalizeActiveTrip() {
        val tripId = activeTripId ?: return
        activeTripId = null
        activeSource = null
        val endMs = maxOf(lastLiveMs, System.currentTimeMillis())
        db.updateTripTotals(
            tripId = tripId,
            endedMs = endMs,
            distanceKm = distanceKm,
            fuelL = fuelL,
            avgL100 = avgL100,
            maxSpeedKmh = maxSpeedKmh,
            maxIceKw = maxIceKw,
            brakeEvents = brakeCount,
            avgRegenShare = if (brakeCount > 0) regenShareSum / brakeCount else null,
            regenBrakeWh = regenBrakeWh,
            engineChargeWh = engineChargeWh,
            avgIceEffPct = avgIceEffPct,
            avgHybridEffPct = avgHybridEffPct,
            odometerStartKm = odometerStartKm,
            odometerEndKm = odometerEndKm,
        )
        val ctx = context
        if (ctx != null && (distanceKm > 0.05 || brakeCount > 0 || sampleCount >= 5)) {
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

    companion object {
        private const val SAMPLE_INTERVAL_MS = 1000L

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

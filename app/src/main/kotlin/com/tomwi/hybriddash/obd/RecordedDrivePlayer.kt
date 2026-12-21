package com.tomwi.hybriddash.obd

import android.content.Context
import com.tomwi.hybriddash.R
import com.tomwi.hybriddash.core.domain.calculator.BsfcCalculator
import com.tomwi.hybriddash.core.domain.model.BrakeEvent
import com.tomwi.hybriddash.core.domain.model.BrakeState
import com.tomwi.hybriddash.core.domain.model.DiagnosticExtras
import com.tomwi.hybriddash.core.domain.model.HvBatteryBlock
import com.tomwi.hybriddash.core.domain.model.HvBatteryHealth
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import com.tomwi.hybriddash.core.domain.model.PowerFlow
import com.tomwi.hybriddash.core.domain.model.PowerMode
import com.tomwi.hybriddash.core.domain.model.Temperatures
import com.tomwi.hybriddash.core.domain.model.TpmsState
import com.tomwi.hybriddash.core.domain.model.TpmsTire
import com.tomwi.hybriddash.core.domain.model.WarmupStage
import com.tomwi.hybriddash.core.domain.repository.TelemetryRepository
import com.tomwi.hybriddash.data.TripBackupCodec
import com.tomwi.hybriddash.data.TripBundleEntry
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.delay

/**
 * Replays the bundled Dec 4 18.54 km MY2022 Corolla Hybrid real drive (1,222 real samples,
 * 1,090 GPS fixes, 37 brake events, HV battery limits/deltaV, odometer, and Dec 4 TPMS readings)
 * directly to [TelemetryRepository] without writing duplicate entries into [TripDatabase].
 */
class RecordedDrivePlayer(private val context: Context) {
    suspend fun run(repository: TelemetryRepository) {
        val entry = loadBundledTripEntry(context)
        val samples = entry.samples
        if (samples.isEmpty()) {
            repository.publish(HybridTelemetryState(link = LinkState.DISCONNECTED, source = "Recorded Drive empty"))
            return
        }

        val summary = entry.summary
        val odoStart = summary.odometerStartKm
        val odoEnd = summary.odometerEndKm
        val baseStartMs = samples.first().timestampMs
        val maxSpanMs = (samples.last().timestampMs - baseStartMs).coerceAtLeast(1L)

        var idx = 0
        var prevLat: Double? = null
        var prevLon: Double? = null
        var cumDistanceKm = 0.0
        var cumEvDistKm = 0.0
        var cumTimeHours = 0.0
        var cumEvTimeHours = 0.0
        var prevSampleMs = baseStartMs
        var prevIceKw = 0.0
        var estFuelL = 0.0

        while (true) {
            val s = samples[idx]
            if (idx == 0) {
                cumDistanceKm = 0.0
                cumEvDistKm = 0.0
                cumTimeHours = 0.0
                cumEvTimeHours = 0.0
                estFuelL = 0.0
                prevLat = s.gpsLat
                prevLon = s.gpsLon
                prevSampleMs = s.timestampMs
            } else {
                val dtHours = ((s.timestampMs - prevSampleMs).coerceIn(200L, 5_000L)) / 3600_000.0
                val spd = s.speedKmh ?: s.gpsSpeedKmh ?: 0.0
                cumDistanceKm += spd * dtHours
                cumTimeHours += dtHours
                if ((s.iceRpm ?: 0.0) < 50.0) {
                    cumEvDistKm += spd * dtHours
                    cumEvTimeHours += dtHours
                }
                val ice = s.iceKw ?: prevIceKw
                val bsfc = s.bsfc ?: 228.0
                if (ice > 0.2) {
                    estFuelL += (ice * bsfc * dtHours) / 745.0
                }
                prevSampleMs = s.timestampMs
                if (s.gpsLat != null && s.gpsLon != null) {
                    prevLat = s.gpsLat
                    prevLon = s.gpsLon
                }
            }
            prevIceKw = s.iceKw ?: 0.0

            val progress = ((s.timestampMs - baseStartMs).toDouble() / maxSpanMs).coerceIn(0.0, 1.0)
            val odo = if (odoStart != null && odoEnd != null) {
                odoStart + (odoEnd - odoStart) * progress
            } else {
                summary.odometerStartKm
            }
            val recentBrakes = entry.brakeEvents
                .filter { it.timestampMs <= s.timestampMs }
                .takeLast(5)
                .map { BrakeEvent(it.startSpeedKmh, it.durationMs, it.regenShare) }

            val brakeState = runCatching { BrakeState.valueOf(s.brake) }.getOrDefault(BrakeState.NONE)
            val warmupStage = s.warmupStage?.let { name -> runCatching { WarmupStage.valueOf(name) }.getOrNull() }
            val spd = s.speedKmh ?: 0.0
            val rpm = s.iceRpm ?: 0.0
            val iceKw = s.iceKw ?: 0.0
            val hvKw = s.hvKw ?: 0.0
            val flow = buildPowerFlow(iceKw, hvKw, spd, brakeState)
            val winKw = s.hvWinKw ?: -26.9
            val woutKw = s.hvWoutKw ?: 21.5
            val hvDeltaV = s.hvDeltaV ?: 0.09
            val maxR = s.hvMaxRMOhm ?: 22.0
            val soc = s.socPct ?: 55.0
            val base12 = (242.0 + (soc - 50.0) * 0.45) / 15.0
            val blocks = buildSyntheticBlocks(base12, hvDeltaV, maxR)

            val tpms = TpmsState(
                tires = listOf(
                    TpmsTire(1, "FL (S1)", s.tpmsP1Bar ?: 2.293, s.tpmsT1C ?: 17.0, 1.914),
                    TpmsTire(2, "FR (S2)", s.tpmsP2Bar ?: 2.276, s.tpmsT2C ?: 16.0, 1.914),
                    TpmsTire(3, "RL (S4)", s.tpmsP4Bar ?: 2.034, s.tpmsT4C ?: 14.0, 1.914),
                    TpmsTire(4, "RR (S3)", s.tpmsP3Bar ?: 2.276, s.tpmsT3C ?: 14.0, 1.914),
                ),
            )

            val avgL100 = if (cumDistanceKm > 0.25) (estFuelL / cumDistanceKm) * 100.0 else summary.avgL100
            val instantL100 = if (iceKw > 0.2 && spd >= 5.0) {
                ((iceKw * (s.bsfc ?: 228.0)) / 745.0) / spd * 100.0
            } else if (spd >= 3.0) {
                0.0
            } else {
                null
            }
            val fuelLph = if (iceKw > 0.2) (iceKw * (s.bsfc ?: 228.0)) / 745.0 else 0.0
            val auxA = s.auxA
            val auxV = s.auxV

            repository.publish(
                HybridTelemetryState(
                    link = LinkState.LIVE,
                    source = "Recorded Drive (Dec 4, 18.5 km)",
                    timestampMs = System.currentTimeMillis(),
                    speedKmh = s.speedKmh,
                    iceRpm = s.iceRpm,
                    iceKw = s.iceKw,
                    hvVoltage = 240.0 + (soc - 50.0) * 0.45,
                    hvCurrentA = s.hvKw?.let { (it * 1000.0) / 245.0 },
                    hvKw = s.hvKw,
                    socPct = s.socPct,
                    evMode = (s.iceRpm ?: 0.0) < 50 && spd > 1.0,
                    powerFlow = flow,
                    fuelLph = fuelLph,
                    bsfcGkWh = s.bsfc,
                    bsfcBand = s.bsfc?.let(BsfcCalculator::band),
                    iceThermalEffPct = s.iceEffPct,
                    tripIceThermalEffPct = summary.avgIceEffPct,
                    hybridThermalEffPct = s.hybridEffPct,
                    tripHybridThermalEffPct = summary.avgHybridEffPct,
                    regenBrakeWh = s.regenBrakeWh ?: 0.0,
                    engineChargeWh = s.engineChargeWh ?: 0.0,
                    instantL100 = instantL100,
                    avgL100 = avgL100,
                    tripKm = cumDistanceKm,
                    tripFuelL = estFuelL,
                    evDistancePct = if (cumDistanceKm > 0.05) (cumEvDistKm / cumDistanceKm * 100.0).coerceIn(0.0, 100.0) else null,
                    evTimePct = if (cumTimeHours > 10.0 / 3600.0) (cumEvTimeHours / cumTimeHours * 100.0).coerceIn(0.0, 100.0) else null,
                    estimatedRangeKm = s.fuelLevelL?.let { fl -> avgL100?.takeIf { it > 0.5 }?.let { fl / it * 100.0 } },
                    warmup = warmupStage,
                    brake = brakeState,
                    brakeHistory = recentBrakes,
                    acKw = s.acKw,
                    auxVolts = auxV,
                    auxCurrentA = auxA,
                    auxPowerW = if (auxV != null && auxA != null) auxV * auxA else null,
                    dcdcActive = auxV != null && auxV > 13.0,
                    hvBoostVlV = s.hvBoostVlV,
                    hvBoostVhV = s.hvBoostVhV,
                    fuelLevelL = s.fuelLevelL,
                    fuelLevelRawL = s.fuelLevelRawL,
                    fuelLevelReliable = s.fuelReliable == true,
                    lateralG = s.lateralG,
                    longitudinalG = s.longitudinalG,
                    odometerKm = odo,
                    shiftGear = if (spd > 0.5) "D" else "P",
                    auxCapacityAh = 45.0,
                    auxAhIn = 1514.4,
                    auxAhOut = 114.8,
                    readyHours = 93.0,
                    hvFanPct = s.hvFanPct,
                    hvBattery = HvBatteryHealth(
                        blocks = blocks,
                        totalCells = 180,
                        minBlockIndex = 6,
                        maxBlockIndex = 5,
                        minNorm12CellV = blocks.minOfOrNull { it.normalized12CellV },
                        maxNorm12CellV = blocks.maxOfOrNull { it.normalized12CellV },
                        deltaV = hvDeltaV,
                        avgResistanceMOhm = maxR - 0.6,
                        maxResistanceMOhm = maxR,
                        maxChargeKw = winKw,
                        maxDischargeKw = woutKw,
                        socMinPct = 46.5,
                        socMaxPct = 62.5,
                        intakeAirC = s.hvIntakeC,
                        packTemp1C = s.hvMaxC?.minus(1.5),
                        packTemp2C = s.hvMaxC,
                        packTemp3C = s.hvMaxC?.minus(1.5),
                        dischargeLimited = woutKw > 0.5 && hvKw >= woutKw * 0.85,
                        chargeLimited = winKw < -0.5 && hvKw <= winKw * 0.85,
                    ),
                    tpms = tpms,
                    diagnostics = DiagnosticExtras(
                        steeringAngleDeg = ((s.lateralG ?: 0.0) * 180.0).coerceIn(-450.0, 450.0),
                        yawRateDps = ((s.lateralG ?: 0.0) * 35.0),
                        knockLearnedDeg = 19.0,
                        knockFeedbackDeg = -3.0,
                        misfireTotal = 0,
                        misfireCyl1 = 0,
                        misfireCyl2 = 0,
                        misfireCyl3 = 0,
                        misfireCyl4 = 0,
                        wheelSpeedFlKmh = spd,
                        wheelSpeedFrKmh = spd,
                        wheelSpeedRlKmh = spd,
                        wheelSpeedRrKmh = spd,
                        ewpTargetRpm = if (rpm > 50.0) 2200.0 else 1975.0,
                        ewpActualRpm = if (rpm > 50.0) 2180.0 else 1975.0,
                        radFanDutyPct = 0.0,
                        hfpTargetKpa = if (rpm > 50.0) 14200.0 else 430.0,
                        hfpActualKpa = if (rpm > 50.0) 14300.0 else 430.0,
                        lfpKpa = 430.0,
                        vvtIntakeDeg = if (rpm > 50.0) 10.5 else 9.9,
                        vvtExhaustDeg = 26.3,
                        gpfDiffPKpa = if (rpm > 50.0) 0.67 else 0.05,
                        catalystB1S2C = s.catalystC?.times(0.58),
                        distSince12vResetKm = 10690.0,
                        hvacBlowerLevel = 4.0,
                        hvacCompRpm = if ((s.acKw ?: 0.0) > 0.05) 1100.0 else 0.0,
                        hvacEvapC = 15.1,
                    ),
                    temps = Temperatures(
                        coolantC = s.coolantC,
                        catalystC = s.catalystC,
                        ambientC = s.ambientC,
                        oilC = s.oilC,
                        cabinC = s.cabinC,
                        auxBatteryC = s.ambientC?.plus(2.0),
                        hvIntakeC = s.hvIntakeC,
                        hvMaxC = s.hvMaxC,
                        hvMinC = s.hvMaxC?.minus(2.5),
                    ),
                    gpsLat = s.gpsLat ?: prevLat,
                    gpsLon = s.gpsLon ?: prevLon,
                    gpsAltM = s.gpsAltM,
                    gpsSpeedKmh = s.gpsSpeedKmh,
                    speedDeltaKmh = if (s.speedKmh != null && s.gpsSpeedKmh != null) s.speedKmh - s.gpsSpeedKmh else null,
                    requestsPerSecond = 14.0,
                    disabledCommands = 0,
                ),
            )

            idx = (idx + 1) % samples.size
            delay(1_000L)
        }
    }

    private fun buildPowerFlow(iceKw: Double, hvKw: Double, speedKmh: Double, brake: BrakeState): PowerFlow {
        val ice = iceKw.coerceAtLeast(0.0)
        if (speedKmh < 0.5) {
            val iceToHv = if (ice > 0.3 && hvKw < -0.3) (-hvKw).coerceAtMost(ice) else 0.0
            return PowerFlow(
                mode = if (iceToHv > 0.3) PowerMode.ICE_CHARGE else PowerMode.IDLE,
                iceToWheelsKw = 0.0,
                iceToHvKw = iceToHv,
                hvToWheelsKw = 0.0,
                wheelsToHvKw = 0.0,
                totalWheelKw = 0.0,
            )
        }
        val total = ice + hvKw
        val mode = when {
            brake != BrakeState.NONE && hvKw < -0.3 -> PowerMode.REGEN
            ice > 0.3 && hvKw < -0.3 -> PowerMode.ICE_CHARGE
            ice <= 0.3 && hvKw > 0.3 && speedKmh > 0.5 -> PowerMode.EV
            ice > 0.3 && hvKw > 0.3 -> PowerMode.HYBRID_ASSIST
            ice > 0.3 -> PowerMode.ICE_CRUISE
            hvKw < -0.3 -> PowerMode.REGEN
            else -> PowerMode.IDLE
        }
        return PowerFlow(
            mode = mode,
            iceToWheelsKw = if (ice > 0.3 && speedKmh > 0.5) (ice + hvKw.coerceAtMost(0.0)).coerceAtLeast(0.0) else 0.0,
            iceToHvKw = if (ice > 0.3 && hvKw < -0.3) (-hvKw).coerceAtMost(ice) else 0.0,
            hvToWheelsKw = if (hvKw > 0.3 && speedKmh > 0.5) hvKw else 0.0,
            wheelsToHvKw = if (ice <= 0.3 && hvKw < -0.3) -hvKw else 0.0,
            totalWheelKw = if (speedKmh > 0.5) total.coerceAtLeast(0.0) else 0.0,
        )
    }

    private fun buildSyntheticBlocks(base12V: Double, deltaV: Double, maxR: Double): List<HvBatteryBlock> {
        val frac = doubleArrayOf(0.45, 0.25, 0.55, 0.70, 1.00, 0.00, 0.50, 0.35, 0.65, 0.85)
        val is24 = booleanArrayOf(false, false, true, true, true, true, true, false, false, false)
        return List(10) { idx ->
            val norm12 = base12V + (frac[idx] - 0.5) * deltaV
            val cells = if (is24[idx]) 24 else 12
            HvBatteryBlock(
                index = idx + 1,
                cellCount = cells,
                voltageV = norm12 * (if (is24[idx]) 2.0 else 1.0),
                perCellV = norm12 / 12.0,
                normalized12CellV = norm12,
                resistanceMOhm = if (idx == 0 || idx >= 8) maxR else (maxR - 1.0).coerceAtLeast(18.0),
            )
        }
    }

    companion object {
        fun loadBundledTripJson(context: Context): String =
            context.resources.openRawResource(R.raw.recorded_drive_20261204).use { raw ->
                GZIPInputStream(raw).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }

        fun loadBundledTripEntry(context: Context): TripBundleEntry =
            TripBackupCodec.decodeTripsFromJson(loadBundledTripJson(context)).first()
    }
}

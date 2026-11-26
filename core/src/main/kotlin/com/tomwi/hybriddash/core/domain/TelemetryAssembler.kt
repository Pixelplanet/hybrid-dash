package com.tomwi.hybriddash.core.domain

import com.tomwi.hybriddash.core.domain.calculator.BrakeCoachAnalyzer
import com.tomwi.hybriddash.core.domain.calculator.BsfcCalculator
import com.tomwi.hybriddash.core.domain.calculator.FuelCalculator
import com.tomwi.hybriddash.core.domain.calculator.PowerCalculator
import com.tomwi.hybriddash.core.domain.calculator.WarmupStageDetector
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import com.tomwi.hybriddash.core.domain.model.Temperatures
import com.tomwi.hybriddash.core.obd.polling.PollStats
import com.tomwi.hybriddash.core.obd.signals.SignalRole
import com.tomwi.hybriddash.core.obd.signals.SignalRole.*

/** Turns raw role values from the poller into the derived state the UIs render. */
class TelemetryAssembler(
    private val source: String,
    private val staleAfterMs: Long = 15_000,
    private val warmup: WarmupStageDetector = WarmupStageDetector(),
    private val brakes: BrakeCoachAnalyzer = BrakeCoachAnalyzer(),
) {
    private class Sample(val value: Double, val atMs: Long)

    private val latest = HashMap<SignalRole, Sample>()
    private var lastUpdateMs: Long? = null
    private var lastSpeed: Sample? = null
    private var accel: Double? = null
    private var tripKm = 0.0
    private var tripFuelL = 0.0

    fun update(values: Map<SignalRole, Double>, nowMs: Long, stats: PollStats): HybridTelemetryState {
        for ((role, value) in values) latest[role] = Sample(value, nowMs)
        fun get(role: SignalRole): Double? = latest[role]?.takeIf { nowMs - it.atMs <= staleAfterMs }?.value

        val speed = get(SPEED_KMH)
        val rpm = get(ICE_RPM)
        val torque = get(ICE_TORQUE_NM) ?: get(ICE_TORQUE_PCT)?.let { pct -> get(ICE_TORQUE_REF_NM)?.let { pct / 100.0 * it } }
        val iceKw = if (torque != null && rpm != null) PowerCalculator.iceKw(torque, rpm).coerceAtLeast(0.0) else null
        val volts = get(HV_VOLTAGE)
        val amps = get(HV_CURRENT)
        val fuelGs = get(FUEL_RATE_GS) ?: get(MAF_GS)?.takeIf { (rpm ?: 0.0) > 50 }?.let(FuelCalculator::gramsPerSecondFromMaf)
        val fuelLph = fuelGs?.let(FuelCalculator::litresPerHour)
        val bsfc = if (fuelGs != null && iceKw != null) BsfcCalculator.bsfc(fuelGs, iceKw) else null

        values[SPEED_KMH]?.let { v ->
            lastSpeed?.let { prev ->
                val dt = (nowMs - prev.atMs) / 1000.0
                if (dt in 0.05..3.0) accel = (accel ?: 0.0) * 0.6 + (v - prev.value) / dt * 0.4
            }
            lastSpeed = Sample(v, nowMs)
        }
        val dtHours = lastUpdateMs?.let { (nowMs - it).coerceIn(0, 2000) / 3_600_000.0 } ?: 0.0
        lastUpdateMs = nowMs
        tripKm += (speed ?: 0.0) * dtHours
        tripFuelL += (fuelLph ?: 0.0) * dtHours

        val coolant = get(COOLANT_C)
        val brake = brakes.update(
            stopLight = get(STOP_LIGHT)?.let { it > 0.5 },
            pressureV = get(BRAKE_PRESSURE_V),
            regenNm = get(REGEN_TORQUE_NM),
            speedKmh = speed,
            nowMs = nowMs,
            slaMa = get(BRAKE_SLA_MA),
            slrMa = get(BRAKE_SLR_MA),
            regenCoop = get(REGEN_COOPERATION)?.let { it > 0.5 },
        )
        val auxVolts = get(AUX_V)
        val hvTemps = listOfNotNull(get(HV_TEMP_1_C), get(HV_TEMP_2_C), get(HV_TEMP_3_C))
        return HybridTelemetryState(
            link = LinkState.LIVE,
            source = source,
            timestampMs = nowMs,
            speedKmh = speed,
            accelKmhPerS = accel.takeIf { speed != null },
            iceRpm = rpm,
            iceTorqueNm = torque,
            iceKw = iceKw,
            hvVoltage = volts,
            hvCurrentA = amps,
            hvKw = if (volts != null && amps != null) PowerCalculator.hvKw(volts, amps) else null,
            socPct = get(HV_SOC),
            evMode = rpm != null && rpm < 50 && (speed ?: 0.0) > 1,
            fuelRateGs = fuelGs,
            fuelLph = fuelLph,
            bsfcGkWh = bsfc,
            bsfcBand = bsfc?.let(BsfcCalculator::band),
            instantL100 = if (fuelLph != null && speed != null) FuelCalculator.litresPer100Km(fuelLph, speed) else null,
            avgL100 = if (tripKm > 0.05) tripFuelL / tripKm * 100.0 else null,
            tripKm = tripKm,
            tripFuelL = tripFuelL,
            warmup = warmup.update(coolant, rpm, nowMs),
            brake = brake,
            brakeHistory = brakes.history,
            accelPedalPct = get(ACCEL_PEDAL),
            mg2Rpm = get(MG2_RPM),
            mg2TorqueNm = get(MG2_TORQUE_NM),
            acKw = get(AC_KW),
            auxVolts = auxVolts,
            auxCurrentA = get(AUX_CURRENT_A),
            dcdcActive = get(READY_STATE)?.let { it > 0.5 } ?: auxVolts?.let { it >= 13.3 },
            fuelLevelL = get(FUEL_LEVEL_L),
            hvFanPct = get(HV_FAN_PCT),
            temps = Temperatures(
                coolantC = coolant, catalystC = get(CATALYST_C), ambientC = get(AMBIENT_C), oilC = get(OIL_C),
                hvMaxC = hvTemps.maxOrNull() ?: get(HV_TEMP_MAX_C),
                hvMinC = hvTemps.minOrNull() ?: get(HV_TEMP_MIN_C),
                inverterMotorC = get(INV_MOTOR_C), inverterGeneratorC = get(INV_GEN_C), boostConverterC = get(BOOST_CONV_C),
                inverterCoolantC = get(INV_COOLANT_C), transaxleOilC = get(TRANSAXLE_OIL_C),
            ),
            requestsPerSecond = stats.requestsPerSecond,
            disabledCommands = stats.disabled.size,
        )
    }
}

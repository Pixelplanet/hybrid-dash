package com.tomwi.hybriddash.core.domain

import com.tomwi.hybriddash.core.domain.calculator.BrakeCoachAnalyzer
import com.tomwi.hybriddash.core.domain.calculator.BsfcCalculator
import com.tomwi.hybriddash.core.domain.calculator.EfficiencyCalculator
import com.tomwi.hybriddash.core.domain.calculator.FuelCalculator
import com.tomwi.hybriddash.core.domain.calculator.FuelLevelFilter
import com.tomwi.hybriddash.core.domain.calculator.PowerCalculator
import com.tomwi.hybriddash.core.domain.calculator.WarmupStageDetector
import com.tomwi.hybriddash.core.domain.model.BrakeState
import com.tomwi.hybriddash.core.domain.model.DiagnosticExtras
import com.tomwi.hybriddash.core.domain.model.GpsFix
import com.tomwi.hybriddash.core.domain.model.HvBatteryBlock
import com.tomwi.hybriddash.core.domain.model.HvBatteryHealth
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import com.tomwi.hybriddash.core.domain.model.PowerFlow
import com.tomwi.hybriddash.core.domain.model.PowerMode
import com.tomwi.hybriddash.core.domain.model.Temperatures
import com.tomwi.hybriddash.core.domain.model.TpmsState
import com.tomwi.hybriddash.core.domain.model.TpmsTire
import com.tomwi.hybriddash.core.obd.polling.PollStats
import com.tomwi.hybriddash.core.obd.signals.SignalRole
import com.tomwi.hybriddash.core.obd.signals.SignalRole.*

/** Turns raw role values from the poller into the derived state the UIs render. */
class TelemetryAssembler(
    private val source: String,
    private val staleAfterMs: Long = 15_000,
    private val slowStaleAfterMs: Long = 120_000,
    private val warmup: WarmupStageDetector = WarmupStageDetector(),
    private val brakes: BrakeCoachAnalyzer = BrakeCoachAnalyzer(),
    private val fuelFilter: FuelLevelFilter = FuelLevelFilter(),
) {
    private class Sample(val value: Double, val atMs: Long)

    private val latest = HashMap<SignalRole, Sample>()
    private var lastUpdateMs: Long? = null
    private var lastSpeed: Sample? = null
    private var accel: Double? = null
    private var tripKm = 0.0
    private var tripTimeHours = 0.0
    private var evTripKm = 0.0
    private var evTripTimeHours = 0.0
    private var tripFuelL = 0.0
    private var tripIceOutputWh = 0.0
    private var tripFuelEnergyWh = 0.0
    private var tripDriveOutputWh = 0.0
    private var regenBrakeWh = 0.0
    private var engineChargeWh = 0.0
    private var hvDischargeWh = 0.0

    fun update(
        values: Map<SignalRole, Double>,
        nowMs: Long,
        stats: PollStats,
        gps: GpsFix? = null,
    ): HybridTelemetryState {
        for ((role, value) in values) latest[role] = Sample(value, nowMs)
        fun get(role: SignalRole): Double? {
            val ttl = if (role in FAST_MEDIUM_ROLES) staleAfterMs else slowStaleAfterMs
            return latest[role]?.takeIf { nowMs - it.atMs <= ttl }?.value
        }

        val speed = get(SPEED_KMH)
        val rpm = get(ICE_RPM)
        val torque = get(ICE_TORQUE_NM) ?: get(ICE_TORQUE_PCT)?.let { pct -> get(ICE_TORQUE_REF_NM)?.let { pct / 100.0 * it } }
        val iceKw = if (torque != null && rpm != null) PowerCalculator.iceKw(torque, rpm).coerceAtLeast(0.0) else null
        val volts = get(HV_VOLTAGE)
        val amps = get(HV_CURRENT)
        val hvKw = if (volts != null && amps != null) PowerCalculator.hvKw(volts, amps) else null
        val fuelGs = get(FUEL_RATE_GS) ?: get(MAF_GS)?.takeIf { (rpm ?: 0.0) > 50 }?.let(FuelCalculator::gramsPerSecondFromMaf)
        val fuelLph = fuelGs?.let(FuelCalculator::litresPerHour)
        val bsfc = if (fuelGs != null && iceKw != null) BsfcCalculator.bsfc(fuelGs, iceKw) else null
        val iceEff = if (fuelGs != null && iceKw != null) EfficiencyCalculator.iceThermalEffPct(fuelGs, iceKw) else null
        val accelPedal = get(ACCEL_PEDAL)
        val shiftGear = get(SHIFT_GEAR)?.toInt()?.let { code ->
            when (code) {
                0 -> "P"
                2 -> "R"
                4 -> "N"
                6 -> "D"
                8 -> "B"
                else -> code.toString()
            }
        }

        values[SPEED_KMH]?.let { v ->
            lastSpeed?.let { prev ->
                val dt = (nowMs - prev.atMs) / 1000.0
                if (dt in 0.05..3.0) accel = (accel ?: 0.0) * 0.6 + (v - prev.value) / dt * 0.4
            }
            lastSpeed = Sample(v, nowMs)
        }
        val dtHours = lastUpdateMs?.let { (nowMs - it).coerceIn(0, 2000) / 3_600_000.0 } ?: 0.0
        lastUpdateMs = nowMs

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
        val canDrive = canDriveWheels(shiftGear, speed, accelPedal, brake)
        val hybridEff = if (fuelGs != null && iceKw != null) {
            EfficiencyCalculator.hybridInstantEffPct(fuelGs, iceKw, hvKw, canDriveWheels = canDrive)
        } else {
            null
        }

        val auxVolts = get(AUX_V)
        val auxCurrentA = get(AUX_CURRENT_A)
        val auxPowerW = if (auxVolts != null && auxCurrentA != null) auxVolts * auxCurrentA else null
        val dcdcActive = when {
            auxVolts != null && auxVolts < 12.8 -> false
            else -> get(READY_STATE)?.let { it > 0.5 } ?: auxVolts?.let { it >= 13.3 }
        }

        val iceOff = rpm != null && rpm < 50.0
        val carPoweredOff = iceOff && (speed ?: 0.0) < 10.0 && (
            (dcdcActive == false && (hvKw == null || kotlin.math.abs(hvKw) < 0.1)) ||
                (hvKw == null && get(HV_SOC) == null)
            )
        val stepKm = if (carPoweredOff) 0.0 else (speed ?: 0.0) * dtHours
        val stepFuelL = (fuelLph ?: 0.0) * dtHours
        tripKm += stepKm
        if (!carPoweredOff) {
            tripTimeHours += dtHours
            if (iceOff) {
                evTripKm += stepKm
                evTripTimeHours += dtHours
            }
        }
        tripFuelL += stepFuelL

        val powerFlow = computePowerFlow(
            iceKw = iceKw,
            hvKw = hvKw,
            speedKmh = speed,
            accelPedalPct = accelPedal,
            brake = brake,
            evMode = iceOff && (speed ?: 0.0) > 1.0,
            shiftGear = shiftGear,
        )

        if (dtHours > 0.0) {
            tripIceOutputWh += (iceKw ?: 0.0) * dtHours * 1000.0
            val fuelKw = fuelGs?.takeIf { it > 0.0 }?.let(EfficiencyCalculator::fuelInputKw) ?: 0.0
            tripFuelEnergyWh += fuelKw * dtHours * 1000.0
            val driveKw = powerFlow.totalWheelKw.coerceAtLeast(0.0)
            tripDriveOutputWh += driveKw * EfficiencyCalculator.DRIVELINE_EFF * dtHours * 1000.0

            if (hvKw != null) {
                if (hvKw > 0.05) {
                    hvDischargeWh += hvKw * dtHours * 1000.0
                } else if (hvKw < -0.05) {
                    val chargeKw = -hvKw
                    val chargeWh = chargeKw * dtHours * 1000.0
                    val moving = (speed ?: 0.0) >= 2.0
                    val ice = iceKw ?: 0.0
                    val coasting = moving && (accelPedal?.let { it <= 1.5 } ?: (ice < 1.0))
                    if (moving && (brake != BrakeState.NONE || coasting)) {
                        if (brake != BrakeState.NONE || ice < 1.0) {
                            regenBrakeWh += chargeWh
                        } else {
                            val fromIceKw = (ice * 0.85).coerceAtMost(chargeKw)
                            val fromIceWh = fromIceKw * dtHours * 1000.0
                            engineChargeWh += fromIceWh
                            regenBrakeWh += (chargeWh - fromIceWh).coerceAtLeast(0.0)
                        }
                    } else {
                        engineChargeWh += chargeWh
                    }
                }
            }
        }

        val tripIceEff = if (tripFuelEnergyWh >= 50.0) {
            (tripIceOutputWh / tripFuelEnergyWh * 100.0).coerceIn(0.0, 60.0)
        } else {
            null
        }
        val tripHybridEff = if (tripFuelEnergyWh >= 50.0) {
            val netStoredWh = (regenBrakeWh + engineChargeWh - hvDischargeWh) * 0.90
            val netHybridUsefulWh = (tripDriveOutputWh + netStoredWh).coerceAtLeast(0.0)
            (netHybridUsefulWh / tripFuelEnergyWh * 100.0).coerceIn(0.0, 65.0)
        } else {
            null
        }

        val gpsSpeed = gps?.speedKmh
        val speedDelta = if (speed != null && gpsSpeed != null && (speed >= 3.0 || gpsSpeed >= 3.0)) {
            speed - gpsSpeed
        } else {
            null
        }

        val avgL100 = if (tripKm > 0.05) tripFuelL / tripKm * 100.0 else null
        val latG = get(LATERAL_G)
        val lngG = get(LONGITUDINAL_G)
        val fuelLevelL = fuelFilter.update(
            rawFloatL = values[FUEL_LEVEL_L],
            fuelBurnedL = stepFuelL,
            speedKmh = speed,
            accelKmhPerS = accel,
            nowMs = nowMs,
            dtSeconds = dtHours * 3600.0,
            lateralG = latG,
            longitudinalG = lngG,
        )
        val fuelLevelRawL = fuelFilter.lastRawL ?: get(FUEL_LEVEL_L)
        val fuelLevelReliable = fuelFilter.levelSampleCount > 0 && fuelFilter.lastSampleLevel != false
        val estimatedRangeKm = if (fuelLevelL != null && avgL100 != null && tripKm >= 0.3 && avgL100 in 1.5..25.0) {
            (fuelLevelL / avgL100) * 100.0
        } else {
            null
        }

        val acKw = get(AC_KW)
        val idleDcdcEstW = if ((speed ?: 0.0) < 1.0 && iceOff && dcdcActive == true && hvKw != null && hvKw > 0.0) {
            ((hvKw - (acKw ?: 0.0)).coerceAtLeast(0.0)) * 1000.0
        } else {
            null
        }

        val hvTemp1 = get(HV_TEMP_1_C)
        val hvTemp2 = get(HV_TEMP_2_C)
        val hvTemp3 = get(HV_TEMP_3_C)
        val hvIntake = get(HV_INTAKE_C)
        val hvTemps = listOfNotNull(hvTemp1, hvTemp2, hvTemp3)

        val blkVoltageRoles = listOf(
            HV_BLK_V_1, HV_BLK_V_2, HV_BLK_V_3, HV_BLK_V_4, HV_BLK_V_5,
            HV_BLK_V_6, HV_BLK_V_7, HV_BLK_V_8, HV_BLK_V_9, HV_BLK_V_10,
        )
        val blkResistRoles = listOf(
            HV_BLK_R_1, HV_BLK_R_2, HV_BLK_R_3, HV_BLK_R_4, HV_BLK_R_5,
            HV_BLK_R_6, HV_BLK_R_7, HV_BLK_R_8, HV_BLK_R_9, HV_BLK_R_10,
        )
        val blocks = blkVoltageRoles.mapIndexedNotNull { idx, vRole ->
            val v = get(vRole) ?: return@mapIndexedNotNull null
            val cells = if (v > 25.0) 24 else 12
            val perCell = v / cells
            HvBatteryBlock(
                index = idx + 1,
                cellCount = cells,
                voltageV = v,
                perCellV = perCell,
                normalized12CellV = perCell * 12.0,
                resistanceMOhm = get(blkResistRoles[idx]),
            )
        }
        val resistances = blkResistRoles.mapNotNull(::get)
        val totalCells = if (blocks.isNotEmpty()) blocks.sumOf { it.cellCount } else 180
        val minNormV = get(HV_BLK_MIN_V) ?: blocks.minOfOrNull { it.normalized12CellV }
        val maxNormV = get(HV_BLK_MAX_V) ?: blocks.maxOfOrNull { it.normalized12CellV }
        val deltaV = if (minNormV != null && maxNormV != null) (maxNormV - minNormV).coerceAtLeast(0.0) else null
        val minBlkIdx = get(HV_BLK_MIN_IDX)?.let { it.toInt() + 1 }
            ?: blocks.minByOrNull { it.normalized12CellV }?.index
        val maxBlkIdx = get(HV_BLK_MAX_IDX)?.let { it.toInt() + 1 }
            ?: blocks.maxByOrNull { it.normalized12CellV }?.index
        val winKw = get(HV_WIN_KW)
        val woutKw = get(HV_WOUT_KW)
        val dischargeLimited = hvKw != null && woutKw != null && woutKw > 0.5 && hvKw >= woutKw * 0.85
        val chargeLimited = hvKw != null && winKw != null && winKw < -0.5 && hvKw <= winKw * 0.85

        val hvBatteryHealth = HvBatteryHealth(
            blocks = blocks,
            totalCells = totalCells,
            minBlockIndex = minBlkIdx,
            maxBlockIndex = maxBlkIdx,
            minNorm12CellV = minNormV,
            maxNorm12CellV = maxNormV,
            deltaV = deltaV,
            avgResistanceMOhm = if (resistances.isNotEmpty()) resistances.average() else null,
            maxResistanceMOhm = resistances.maxOrNull(),
            maxChargeKw = winKw,
            maxDischargeKw = woutKw,
            socMinPct = get(HV_SOC_MIN),
            socMaxPct = get(HV_SOC_MAX),
            intakeAirC = hvIntake,
            packTemp1C = hvTemp1,
            packTemp2C = hvTemp2,
            packTemp3C = hvTemp3,
            dischargeLimited = dischargeLimited,
            chargeLimited = chargeLimited,
        )

        val tpmsState = TpmsState(
            tires = listOf(
                TpmsTire(1, "FL (S1)", get(TPMS_PRESSURE_1_BAR), get(TPMS_TEMP_1_C), get(TPMS_THRESHOLD_1_BAR)),
                TpmsTire(2, "FR (S2)", get(TPMS_PRESSURE_2_BAR), get(TPMS_TEMP_2_C), get(TPMS_THRESHOLD_2_BAR)),
                TpmsTire(3, "RL (S4)", get(TPMS_PRESSURE_4_BAR), get(TPMS_TEMP_4_C), get(TPMS_THRESHOLD_4_BAR)),
                TpmsTire(4, "RR (S3)", get(TPMS_PRESSURE_3_BAR), get(TPMS_TEMP_3_C), get(TPMS_THRESHOLD_3_BAR)),
            ),
        )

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
            hvKw = hvKw,
            socPct = get(HV_SOC),
            evMode = iceOff && (speed ?: 0.0) > 1,
            powerFlow = powerFlow,
            fuelRateGs = fuelGs,
            fuelLph = fuelLph,
            bsfcGkWh = bsfc,
            bsfcBand = bsfc?.let(BsfcCalculator::band),
            iceThermalEffPct = iceEff,
            tripIceThermalEffPct = tripIceEff,
            hybridThermalEffPct = hybridEff,
            tripHybridThermalEffPct = tripHybridEff,
            regenBrakeWh = regenBrakeWh,
            engineChargeWh = engineChargeWh,
            hvDischargeWh = hvDischargeWh,
            instantL100 = if (fuelLph != null && speed != null) FuelCalculator.litresPer100Km(fuelLph, speed) else null,
            avgL100 = avgL100,
            tripKm = tripKm,
            tripFuelL = tripFuelL,
            evDistancePct = if (tripKm > 0.05) (evTripKm / tripKm * 100.0).coerceIn(0.0, 100.0) else null,
            evTimePct = if (tripTimeHours > 10.0 / 3600.0) (evTripTimeHours / tripTimeHours * 100.0).coerceIn(0.0, 100.0) else null,
            estimatedRangeKm = estimatedRangeKm,
            warmup = warmup.update(coolant, rpm, nowMs),
            brake = brake,
            brakeHistory = brakes.history,
            accelPedalPct = accelPedal,
            mg2Rpm = get(MG2_RPM),
            mg2TorqueNm = get(MG2_TORQUE_NM),
            acKw = acKw,
            auxVolts = auxVolts,
            auxCurrentA = auxCurrentA,
            auxPowerW = auxPowerW,
            dcdcActive = dcdcActive,
            idleDcdcEstW = idleDcdcEstW,
            hvBoostVlV = get(HV_BOOST_VL_V),
            hvBoostVhV = get(HV_BOOST_VH_V),
            oilPressureKpa = get(OIL_PRESSURE_KPA),
            fuelLevelL = fuelLevelL,
            fuelLevelRawL = fuelLevelRawL,
            fuelLevelReliable = fuelLevelReliable,
            lateralG = latG,
            longitudinalG = lngG,
            odometerKm = get(ODOMETER_KM),
            shiftGear = shiftGear,
            auxCapacityAh = get(AUX_CAPACITY_AH),
            auxAhIn = get(AUX_AH_IN),
            auxAhOut = get(AUX_AH_OUT),
            readyHours = get(READY_HOURS),
            hvFanPct = get(HV_FAN_PCT),
            hvBattery = hvBatteryHealth,
            tpms = tpmsState,
            diagnostics = DiagnosticExtras(
                steeringAngleDeg = get(STEER_ANGLE_DEG),
                yawRateDps = get(YAW_RATE_DPS),
                knockLearnedDeg = get(KNOCK_LEARNED_DEG),
                knockFeedbackDeg = get(KNOCK_FEEDBACK_DEG),
                misfireTotal = get(MISFIRE_TOTAL)?.toInt(),
                misfireCyl1 = get(MISFIRE_CYL_1)?.toInt(),
                misfireCyl2 = get(MISFIRE_CYL_2)?.toInt(),
                misfireCyl3 = get(MISFIRE_CYL_3)?.toInt(),
                misfireCyl4 = get(MISFIRE_CYL_4)?.toInt(),
                wheelSpeedFlKmh = get(WHEEL_SPEED_FL_KMH),
                wheelSpeedFrKmh = get(WHEEL_SPEED_FR_KMH),
                wheelSpeedRlKmh = get(WHEEL_SPEED_RL_KMH),
                wheelSpeedRrKmh = get(WHEEL_SPEED_RR_KMH),
                ewpTargetRpm = get(EWP_TARGET_RPM),
                ewpActualRpm = get(EWP_ACTUAL_RPM),
                radFanDutyPct = get(RAD_FAN_DUTY_PCT),
                hfpTargetKpa = get(HFP_TARGET_KPA),
                hfpActualKpa = get(HFP_ACTUAL_KPA),
                lfpKpa = get(LFP_KPA),
                vvtIntakeDeg = get(VVT_INTAKE_DEG),
                vvtExhaustDeg = get(VVT_EXHAUST_DEG),
                gpfDiffPKpa = get(GPF_DIFF_P_KPA),
                catalystB1S2C = get(CATALYST_B1S2_C),
                distSince12vResetKm = get(DIST_SINCE_12V_RESET_KM),
                hvacBlowerLevel = get(HVAC_BLOWER_LEVEL),
                hvacCompRpm = get(HVAC_COMP_RPM),
                hvacEvapC = get(HVAC_EVAP_C),
            ),
            temps = Temperatures(
                coolantC = coolant,
                catalystC = get(CATALYST_C),
                ambientC = get(AMBIENT_C),
                oilC = get(OIL_C),
                cabinC = get(CABIN_C),
                auxBatteryC = get(AUX_TEMP_C),
                hvIntakeC = hvIntake,
                hvMaxC = hvTemps.maxOrNull() ?: get(HV_TEMP_MAX_C),
                hvMinC = hvTemps.minOrNull() ?: get(HV_TEMP_MIN_C),
                inverterMotorC = get(INV_MOTOR_C),
                inverterGeneratorC = get(INV_GEN_C),
                boostConverterC = get(BOOST_CONV_C),
                inverterCoolantC = get(INV_COOLANT_C),
                transaxleOilC = get(TRANSAXLE_OIL_C),
            ),
            gpsLat = gps?.latitude,
            gpsLon = gps?.longitude,
            gpsAltM = gps?.altitudeM,
            gpsSpeedKmh = gpsSpeed,
            gpsAccuracyM = gps?.accuracyM,
            speedDeltaKmh = speedDelta,
            requestsPerSecond = stats.requestsPerSecond,
            disabledCommands = stats.disabled.size,
        )
    }

    private fun canDriveWheels(
        shiftGear: String?,
        speedKmh: Double?,
        accelPedalPct: Double?,
        brake: BrakeState,
    ): Boolean {
        val inParkOrNeutral = shiftGear == "P" || shiftGear == "N"
        val stationary = (speedKmh ?: 0.0) < 0.5
        val launching = shiftGear != null && !inParkOrNeutral && brake == BrakeState.NONE && (accelPedalPct ?: 0.0) > 18.0
        return !inParkOrNeutral && (!stationary || launching)
    }

    private fun computePowerFlow(
        iceKw: Double?,
        hvKw: Double?,
        speedKmh: Double?,
        accelPedalPct: Double?,
        brake: BrakeState,
        evMode: Boolean,
        shiftGear: String? = null,
    ): PowerFlow {
        val ice = (iceKw ?: 0.0).coerceAtLeast(0.0)
        val hv = hvKw ?: 0.0
        if (!canDriveWheels(shiftGear, speedKmh, accelPedalPct, brake)) {
            val iceToHv = if (hv < -0.15) -hv else 0.0
            val mode = if (ice >= 0.8 && iceToHv >= 0.3) PowerMode.ICE_CHARGE else PowerMode.IDLE
            return PowerFlow(
                mode = mode,
                totalWheelKw = 0.0,
                iceToWheelsKw = 0.0,
                iceToHvKw = iceToHv,
                hvToWheelsKw = 0.0,
                wheelsToHvKw = 0.0,
            )
        }
        val moving = (speedKmh ?: 0.0) >= 2.0
        val coasting = moving && (accelPedalPct?.let { it <= 1.5 } ?: (ice < 1.0))

        var iceToHv = 0.0
        var wheelsToHv = 0.0
        if (hv < -0.15) {
            val chargeKw = -hv
            if (moving && (brake != BrakeState.NONE || coasting)) {
                if (brake != BrakeState.NONE || ice < 1.0) {
                    wheelsToHv = chargeKw
                } else {
                    iceToHv = (ice * 0.85).coerceAtMost(chargeKw)
                    wheelsToHv = (chargeKw - iceToHv).coerceAtLeast(0.0)
                }
            } else {
                iceToHv = chargeKw
            }
        }

        val hvToWheels = if (hv > 0.15 && (moving || ice > 0.5 || (accelPedalPct ?: 0.0) > 1.0)) hv else 0.0
        val iceToWheels = (ice - iceToHv).coerceAtLeast(0.0)
        val totalWheelKw = iceToWheels + hvToWheels - wheelsToHv
        val mode = when {
            wheelsToHv >= 0.5 -> PowerMode.REGEN
            ice >= 0.8 && hvToWheels >= 0.8 -> PowerMode.HYBRID_ASSIST
            ice >= 0.8 && iceToHv >= 0.8 -> PowerMode.ICE_CHARGE
            ice >= 0.8 -> PowerMode.ICE_CRUISE
            (moving && hvToWheels >= 0.3) || evMode -> PowerMode.EV
            else -> PowerMode.IDLE
        }
        return PowerFlow(
            mode = mode,
            totalWheelKw = totalWheelKw,
            iceToWheelsKw = iceToWheels,
            iceToHvKw = iceToHv,
            hvToWheelsKw = hvToWheels,
            wheelsToHvKw = wheelsToHv,
        )
    }

    private companion object {
        val FAST_MEDIUM_ROLES = setOf(
            SPEED_KMH, ICE_RPM, ICE_TORQUE_PCT, ICE_TORQUE_NM, FUEL_RATE_GS,
            HV_VOLTAGE, HV_CURRENT, HV_SOC, ACCEL_PEDAL, MG2_RPM, MG2_TORQUE_NM,
            BRAKE_PRESSURE_V, BRAKE_SLA_MA, BRAKE_SLR_MA, REGEN_TORQUE_NM, REGEN_COOPERATION, STOP_LIGHT,
            LATERAL_G, LONGITUDINAL_G, YAW_RATE_DPS, STEER_ANGLE_DEG,
            WHEEL_SPEED_FL_KMH, WHEEL_SPEED_FR_KMH, WHEEL_SPEED_RL_KMH, WHEEL_SPEED_RR_KMH,
            AUX_V, AUX_CURRENT_A, READY_STATE, AC_KW, SHIFT_GEAR, HV_WIN_KW, HV_WOUT_KW,
        )
    }
}

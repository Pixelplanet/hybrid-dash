package com.tomwi.hybriddash.core.obd.sim

import com.tomwi.hybriddash.core.obd.signals.SignalRole
import com.tomwi.hybriddash.core.obd.signals.SignalRole.*
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow

/**
 * A small longitudinal model of a Corolla 2.0L hybrid driving a looping route: cold start, ICE acceleration,
 * cruise, regenerative slowing, a hard friction stop and an EV crawl. Values are plausible, not calibrated.
 */
class DriveSimulator(private val ambientC: Double = 20.0) {
    private val route = listOf(
        0.0 to 0.0, 8.0 to 0.0, 18.0 to 50.0, 33.0 to 50.0, 45.0 to 90.0, 65.0 to 90.0, 75.0 to 62.0,
        90.0 to 45.0, 95.0 to 0.0, 101.0 to 0.0, 109.0 to 30.0, 119.0 to 30.0, 127.0 to 0.0, 132.0 to 0.0,
    )
    private val loopS = route.last().first

    private var t = 0.0
    private var kmh = 0.0
    private var soc = 55.0
    private var coolant = ambientC
    private var catalyst = ambientC
    private var inverter = ambientC + 10
    private var hvTemp = ambientC + 6
    private var iceOn = false
    private var iceKw = 0.0
    private var rpm = 0.0
    private var torque = 0.0
    private var fuelGs = 0.0
    private var hvKw = 0.0
    private var volts = 216.0
    private var amps = 0.0
    private var pedal = 0.0
    private var frictionN = 0.0
    private var regenN = 0.0
    private var stopLight = false
    private var lastAccelG = 0.0

    private fun speedAt(time: Double): Double {
        val x = time % loopS
        val i = route.indexOfLast { it.first <= x }.coerceAtMost(route.size - 2)
        val (t0, v0) = route[i]
        val (t1, v1) = route[i + 1]
        return v0 + (v1 - v0) * (x - t0) / (t1 - t0)
    }

    fun advance(seconds: Double) {
        var left = seconds.coerceIn(0.0, 10.0)
        while (left > 1e-6) {
            val dt = min(left, 0.1)
            step(dt)
            left -= dt
        }
    }

    private fun step(dt: Double) {
        kmh = speedAt(t)
        val v = kmh / 3.6
        val a = if ((t % loopS) + dt >= loopS) 0.0 else (speedAt(t + dt) / 3.6 - v) / dt
        lastAccelG = (a / 9.81).coerceIn(-1.0, 1.0)
        t += dt
        val resistN = if (v > 0.1) 0.01 * MASS_KG * 9.81 + 0.39 * v * v else 0.0
        val forceN = MASS_KG * a + resistN
        val cold = coolant < 40
        if (forceN >= 0) {
            val demand = forceN * v / 1000 / 0.9 + ACCESSORY_KW
            iceOn = cold || soc < 42 || demand > (if (iceOn) 4.0 else 10.0)
            iceKw = if (iceOn) maxOf(demand + ((55 - soc) * 0.4).coerceIn(0.0, 6.0), 4.0) else 0.0
            hvKw = demand - iceKw
            regenN = 0.0
            frictionN = 0.0
            pedal = (demand / 60 * 100).coerceIn(0.0, 100.0)
        } else {
            val capN = if (v > 0.1) 25_000 / v else 0.0
            regenN = min(-forceN, capN) * ((kmh - 6) / 8).coerceIn(0.0, 1.0)
            frictionN = -forceN - regenN
            iceOn = cold
            iceKw = if (iceOn) 4.0 else 0.0
            hvKw = ACCESSORY_KW - regenN * v / 1000 * 0.85 - iceKw * 0.9
            pedal = 0.0
        }
        stopLight = v > 0.3 && (a < -0.5 || frictionN > 50)
        rpm = if (iceOn) (1000 + iceKw * 38).coerceAtMost(5000.0) else 0.0
        torque = if (iceOn) iceKw * 9549 / rpm else 0.0
        fuelGs = iceKw * (212 + ((torque - 150) / 150).pow(2) * 90 + (if (cold) 25 else 0)) / 3600
        val openCircuit = 258 + (soc - 50) * 0.5
        amps = hvKw * 1000 / openCircuit
        volts = openCircuit - amps * 0.12
        soc = (soc - amps * dt / 3600 / PACK_AH * 100).coerceIn(30.0, 80.0)
        coolant = (coolant + (iceKw * 0.035 - (coolant - ambientC) * 0.002) * dt).coerceAtMost(90.0)
        catalyst += ((if (iceOn) 650.0 else maxOf(ambientC, min(catalyst, 350.0))) - catalyst) * 0.02 * dt
        inverter += (ambientC + 20 + abs(hvKw) * 0.8 - inverter) * 0.05 * dt
        hvTemp += (amps * amps * 2e-6 - (hvTemp - ambientC - 6) * 0.0005) * dt
    }

    /** Current value of every signal role the car could report. */
    fun values(): Map<SignalRole, Double> {
        val base12 = (volts / 15.0) // 180 total cells = 15 x 12-cell units across 10 blocks
        val offsets12 = doubleArrayOf(0.01, -0.02, 0.00, 0.03, -0.06, 0.05, -0.01, -0.03, 0.01, 0.02)
        val is24 = booleanArrayOf(false, false, true, true, true, true, true, false, false, false)
        val norm12s = DoubleArray(10) { i -> base12 + offsets12[i] }
        val minIdx = norm12s.indices.minByOrNull { norm12s[it] } ?: 4
        val maxIdx = norm12s.indices.maxByOrNull { norm12s[it] } ?: 5
        val tempScale = ((hvTemp - 0.0) / 20.0).coerceIn(0.45, 1.0)
        val winLimit = -(28.0 * tempScale * ((85.0 - soc) / 30.0).coerceIn(0.35, 1.0))
        val woutLimit = 27.0 * tempScale * ((soc - 25.0) / 30.0).coerceIn(0.35, 1.0)

        return mapOf(
            ICE_RPM to rpm, SPEED_KMH to kmh, ICE_TORQUE_PCT to torque / TORQUE_REF_NM * 100, ICE_TORQUE_REF_NM to TORQUE_REF_NM,
            ICE_TORQUE_NM to torque, FUEL_RATE_GS to fuelGs, MAF_GS to fuelGs * 14.7,
            HV_VOLTAGE to volts, HV_CURRENT to amps, HV_SOC to soc, ACCEL_PEDAL to pedal,
            MG2_RPM to kmh * 72, MG2_TORQUE_NM to hvKw * 0.9 * 9549 / maxOf(kmh * 72, 300.0),
            BRAKE_PRESSURE_V to (0.5 + frictionN / 1500).coerceAtMost(4.5),
            BRAKE_SLA_MA to if (frictionN > 50) 55.0 else 0.0,
            BRAKE_SLR_MA to when {
                frictionN > 50 -> 127.0
                regenN > 10 -> 35.0
                else -> 0.0
            },
            REGEN_TORQUE_NM to regenN * 0.32,
            REGEN_COOPERATION to if (regenN > 10) 1.0 else 0.0,
            STOP_LIGHT to if (stopLight) 1.0 else 0.0,
            LATERAL_G to 0.0,
            LONGITUDINAL_G to lastAccelG,
            COOLANT_C to coolant, CATALYST_C to catalyst, AMBIENT_C to ambientC, OIL_C to coolant - 3,
            OIL_PRESSURE_KPA to if (iceOn) 180.0 + rpm * 0.04 else 0.0,
            CABIN_C to 21.5,
            HV_TEMP_MAX_C to hvTemp + 1, HV_TEMP_MIN_C to hvTemp - 1,
            HV_TEMP_1_C to hvTemp - 0.5, HV_TEMP_2_C to hvTemp + 1.0, HV_TEMP_3_C to hvTemp - 1.0,
            HV_INTAKE_C to hvTemp - 1.5,
            HV_FAN_PCT to if (hvTemp > 35) 30.0 else 0.0,
            HV_WIN_KW to winLimit,
            HV_WOUT_KW to woutLimit,
            HV_BLK_MIN_IDX to minIdx.toDouble(),
            HV_BLK_MAX_IDX to maxIdx.toDouble(),
            HV_BLK_MIN_V to norm12s[minIdx],
            HV_BLK_MAX_V to norm12s[maxIdx],
            HV_BLK_V_1 to norm12s[0] * (if (is24[0]) 2.0 else 1.0),
            HV_BLK_V_2 to norm12s[1] * (if (is24[1]) 2.0 else 1.0),
            HV_BLK_V_3 to norm12s[2] * (if (is24[2]) 2.0 else 1.0),
            HV_BLK_V_4 to norm12s[3] * (if (is24[3]) 2.0 else 1.0),
            HV_BLK_V_5 to norm12s[4] * (if (is24[4]) 2.0 else 1.0),
            HV_BLK_V_6 to norm12s[5] * (if (is24[5]) 2.0 else 1.0),
            HV_BLK_V_7 to norm12s[6] * (if (is24[6]) 2.0 else 1.0),
            HV_BLK_V_8 to norm12s[7] * (if (is24[7]) 2.0 else 1.0),
            HV_BLK_V_9 to norm12s[8] * (if (is24[8]) 2.0 else 1.0),
            HV_BLK_V_10 to norm12s[9] * (if (is24[9]) 2.0 else 1.0),
            HV_BLK_R_1 to 23.0, HV_BLK_R_2 to 22.0, HV_BLK_R_3 to 22.0, HV_BLK_R_4 to 22.0, HV_BLK_R_5 to 23.0,
            HV_BLK_R_6 to 22.0, HV_BLK_R_7 to 22.0, HV_BLK_R_8 to 22.0, HV_BLK_R_9 to 23.0, HV_BLK_R_10 to 23.0,
            INV_GEN_C to inverter - 2, INV_MOTOR_C to inverter, BOOST_CONV_C to inverter - 4, INV_COOLANT_C to inverter - 8,
            TRANSAXLE_OIL_C to inverter + 5,
            HV_BOOST_VL_V to volts,
            HV_BOOST_VH_V to (if (abs(hvKw) > 10.0) 580.0 else 400.0),
            AC_KW to 0.4, AUX_V to 14.3, AUX_CURRENT_A to 1.8, AUX_TEMP_C to ambientC + 2.0,
            READY_STATE to 1.0, FUEL_LEVEL_L to 31.5,
            ODOMETER_KM to 26888.2 + t / 3600.0 * 50.0,
            SHIFT_GEAR to if (kmh > 0.5) 6.0 else 0.0,
            HV_SOC_MIN to 42.0,
            HV_SOC_MAX to 72.0,
            AUX_CAPACITY_AH to 45.0,
            AUX_AH_IN to 1514.4,
            AUX_AH_OUT to 114.8,
            READY_HOURS to 93.0,
            TPMS_PRESSURE_1_BAR to 2.29,
            TPMS_PRESSURE_2_BAR to 2.28,
            TPMS_PRESSURE_3_BAR to 2.28,
            TPMS_PRESSURE_4_BAR to 2.25,
            TPMS_TEMP_1_C to ambientC + 3.0,
            TPMS_TEMP_2_C to ambientC + 3.0,
            TPMS_TEMP_3_C to ambientC + 2.0,
            TPMS_TEMP_4_C to ambientC + 2.0,
            TPMS_THRESHOLD_1_BAR to 1.91,
            TPMS_THRESHOLD_2_BAR to 1.91,
            TPMS_THRESHOLD_3_BAR to 1.91,
            TPMS_THRESHOLD_4_BAR to 1.91,
            YAW_RATE_DPS to 0.0,
            STEER_ANGLE_DEG to 0.0,
            KNOCK_LEARNED_DEG to 19.0,
            KNOCK_FEEDBACK_DEG to -3.0,
            MISFIRE_TOTAL to 0.0,
            MISFIRE_CYL_1 to 0.0,
            MISFIRE_CYL_2 to 0.0,
            MISFIRE_CYL_3 to 0.0,
            MISFIRE_CYL_4 to 0.0,
            WHEEL_SPEED_FL_KMH to kmh,
            WHEEL_SPEED_FR_KMH to kmh,
            WHEEL_SPEED_RL_KMH to kmh,
            WHEEL_SPEED_RR_KMH to kmh,
            EWP_TARGET_RPM to if (iceOn) 2400.0 else 1975.0,
            EWP_ACTUAL_RPM to if (iceOn) 2375.0 else 1975.0,
            RAD_FAN_DUTY_PCT to if (coolant > 96.0) 35.0 else 0.0,
            HFP_TARGET_KPA to if (iceOn) 14200.0 else 430.0,
            HFP_ACTUAL_KPA to if (iceOn) 14330.0 else 430.0,
            LFP_KPA to 430.0,
            VVT_INTAKE_DEG to if (iceOn) 12.0 else 9.9,
            VVT_EXHAUST_DEG to if (iceOn) 22.0 else 26.3,
            GPF_DIFF_P_KPA to if (iceOn) 0.67 else 0.0,
            CATALYST_B1S2_C to (catalyst * 0.55).coerceAtLeast(ambientC),
            DIST_SINCE_12V_RESET_KM to 10690.0,
            HVAC_BLOWER_LEVEL to 4.0,
            HVAC_COMP_RPM to 900.0,
            HVAC_EVAP_C to 15.1,
        )
    }

    private companion object {
        const val MASS_KG = 1500.0
        const val ACCESSORY_KW = 0.5
        const val PACK_AH = 6.5
        const val TORQUE_REF_NM = 238.0
    }
}

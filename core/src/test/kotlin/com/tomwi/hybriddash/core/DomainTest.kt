package com.tomwi.hybriddash.core

import com.tomwi.hybriddash.core.domain.TelemetryAssembler
import com.tomwi.hybriddash.core.domain.calculator.BrakeCoachAnalyzer
import com.tomwi.hybriddash.core.domain.calculator.BsfcCalculator
import com.tomwi.hybriddash.core.domain.calculator.EfficiencyCalculator
import com.tomwi.hybriddash.core.domain.calculator.FuelCalculator
import com.tomwi.hybriddash.core.domain.calculator.FuelLevelFilter
import com.tomwi.hybriddash.core.domain.calculator.PowerCalculator
import com.tomwi.hybriddash.core.domain.calculator.WarmupStageDetector
import com.tomwi.hybriddash.core.domain.model.BrakeState
import com.tomwi.hybriddash.core.domain.model.BsfcBand
import com.tomwi.hybriddash.core.domain.model.GpsFix
import com.tomwi.hybriddash.core.domain.model.PowerMode
import com.tomwi.hybriddash.core.domain.model.WarmupStage
import com.tomwi.hybriddash.core.obd.polling.PollStats
import com.tomwi.hybriddash.core.obd.signals.SignalRole
import com.tomwi.hybriddash.core.obd.signals.SignalRole.*
import com.tomwi.hybriddash.core.obd.sim.SyntheticGpsTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainTest {
    @Test fun `power and efficiency maths`() {
        assertEquals(31.4, PowerCalculator.iceKw(120.0, 2500.0), 0.05)
        assertEquals(0.0, PowerCalculator.iceKw(120.0, 0.0), 0.0)
        assertEquals(-3.636, PowerCalculator.hvKw(202.0, -18.0), 0.001)
        assertEquals(216.0, BsfcCalculator.bsfc(1.8, 30.0)!!, 0.001)
        assertNull(BsfcCalculator.bsfc(0.3, 0.5))
        assertEquals(BsfcBand.OPTIMAL, BsfcCalculator.band(216.0))
        assertEquals(BsfcBand.POOR, BsfcCalculator.band(300.0))
        val lph = FuelCalculator.litresPerHour(1.0)
        assertEquals(4.832, lph, 0.001)
        assertEquals(5.369, FuelCalculator.litresPer100Km(lph, 90.0)!!, 0.001)
        assertNull(FuelCalculator.litresPer100Km(lph, 0.0))
    }

    @Test fun `warm-up walks S1a to S4`() {
        val d = WarmupStageDetector()
        assertNull(d.update(null, 1200.0, 0))
        assertEquals(WarmupStage.S1A, d.update(20.0, 1200.0, 0))
        assertEquals(WarmupStage.S1B, d.update(35.0, 1200.0, 60_000))
        assertEquals(WarmupStage.S2, d.update(55.0, 1500.0, 120_000))
        assertEquals(WarmupStage.S3, d.update(75.0, 1500.0, 200_000))
        assertEquals(WarmupStage.S4, d.update(76.0, 0.0, 210_000))
        assertEquals("S4 holds through small coolant dips", WarmupStage.S4, d.update(68.0, 1400.0, 300_000))
        assertEquals(WarmupStage.S2, d.update(60.0, 1400.0, 400_000))
    }

    @Test fun `brake coach scores regen versus friction`() {
        val coach = BrakeCoachAnalyzer()
        var now = 0L
        fun feed(times: Int, pressure: Double, regen: Double, speed: Double): BrakeState {
            var s = BrakeState.NONE
            repeat(times) { s = coach.update(regen > 0 || pressure > 0.8, pressure, regen, speed, now); now += 200 }
            return s
        }
        assertEquals(BrakeState.NONE, feed(5, 0.5, 0.0, 60.0))
        assertEquals(BrakeState.REGEN, feed(10, 0.5, 80.0, 50.0))
        feed(2, 0.5, 0.0, 30.0)
        assertEquals(1.0, coach.history.single().regenShare, 0.001)

        feed(5, 0.5, 80.0, 50.0)
        assertEquals(BrakeState.FRICTION, feed(5, 2.0, 80.0, 30.0))
        feed(2, 0.5, 0.0, 0.0)
        assertEquals(2, coach.history.size)
        assertEquals(0.44, coach.history.last().regenShare, 0.02)

        repeat(6) { feed(6, 0.5, 80.0, 40.0); feed(1, 0.5, 0.0, 40.0) }
        assertEquals(5, coach.history.size)
    }

    @Test fun `brake coach classifies MY2022 solenoid currents and regen cooperation`() {
        val coach = BrakeCoachAnalyzer()
        // Pure regen: stopLight=true, regenCoop=true, SLA=0, SLR=36
        assertEquals(BrakeState.REGEN, coach.update(true, null, 19.0, 50.0, 0L, slaMa = 0.0, slrMa = 36.0, regenCoop = true))
        // Blended friction: SLA jumps to 58 mA
        assertEquals(BrakeState.FRICTION, coach.update(true, null, 11.0, 45.0, 200L, slaMa = 58.0, slrMa = 127.0, regenCoop = true))
        // Low-speed friction-only stop: regenCoop=false, SLR=127 mA
        assertEquals(BrakeState.FRICTION, coach.update(true, null, 0.0, 15.0, 400L, slaMa = 55.0, slrMa = 127.0, regenCoop = false))
    }

    @Test fun `efficiency calculator computes ICE and hybrid thermal efficiency`() {
        // 204 g/kWh at 30 kW == 1.70 g/s -> ~41.0% thermal efficiency
        assertEquals(41.04, EfficiencyCalculator.iceThermalEffPct(1.70, 30.0)!!, 0.2)
        // 225 g/kWh at 30 kW == 1.875 g/s -> ~37.2%
        assertEquals(37.21, EfficiencyCalculator.iceThermalEffPct(1.875, 30.0)!!, 0.2)
        assertNull(EfficiencyCalculator.iceThermalEffPct(0.5, 1.0))

        val hybridChg = EfficiencyCalculator.hybridInstantEffPct(1.70, 30.0, -10.0)!!
        assertEquals(37.76, hybridChg, 0.25)

        // While parked, only HV battery charging counts as useful hybrid output (no false wheel work)
        val parkedChargeEff = EfficiencyCalculator.hybridInstantEffPct(1.00, 5.51, -3.10, canDriveWheels = false)!!
        assertEquals(6.34, parkedChargeEff, 0.2)
        val parkedNoChargeEff = EfficiencyCalculator.hybridInstantEffPct(1.00, 4.0, 0.5, canDriveWheels = false)!!
        assertEquals(0.0, parkedNoChargeEff, 0.01)
    }

    @Test fun `assembler separates brake regen from engine charge and compares GPS speed`() {
        val asm = TelemetryAssembler("Test")
        val stats = PollStats(requestsPerSecond = 15.0)
        // 1) Engine driving + charging battery while pressing accelerator
        for (sec in 0..30) {
            asm.update(
                mapOf(
                    SPEED_KMH to 60.0,
                    ICE_RPM to 2400.0,
                    ICE_TORQUE_NM to 125.0, // ~31.4 kW
                    FUEL_RATE_GS to 1.90,
                    HV_VOLTAGE to 220.0,
                    HV_CURRENT to -36.36, // ~ -8.0 kW (charging)
                    ACCEL_PEDAL to 28.0,
                ),
                nowMs = sec * 1_000L,
                stats = stats,
                gps = GpsFix(48.77, 9.18, speedKmh = 57.0, timestampMs = sec * 1_000L),
            )
        }
        val mid = asm.update(
            mapOf(SPEED_KMH to 60.0),
            nowMs = 31_000L,
            stats = stats,
            gps = GpsFix(48.77, 9.18, speedKmh = 57.0, timestampMs = 31_000L),
        )
        assertTrue("Expected engine charging Wh > 0", mid.engineChargeWh > 50.0)
        assertEquals(0.0, mid.regenBrakeWh, 0.01)
        assertEquals(3.0, mid.speedDeltaKmh!!, 0.01)
        assertTrue((mid.tripIceThermalEffPct ?: 0.0) in 35.0..42.0)
        assertTrue((mid.tripHybridThermalEffPct ?: 0.0) in 25.0..45.0)

        // 2) Pure regenerative braking event
        val end = asm.update(
            mapOf(
                SPEED_KMH to 42.0,
                ICE_RPM to 0.0,
                ICE_TORQUE_NM to 0.0,
                FUEL_RATE_GS to 0.0,
                HV_VOLTAGE to 220.0,
                HV_CURRENT to -54.5, // ~ -12.0 kW regen
                ACCEL_PEDAL to 0.0,
                STOP_LIGHT to 1.0,
                BRAKE_SLA_MA to 0.0,
                BRAKE_SLR_MA to 36.0,
                REGEN_COOPERATION to 1.0,
            ),
            nowMs = 33_000L,
            stats = stats,
            gps = GpsFix(48.78, 9.19, speedKmh = 40.5, timestampMs = 33_000L),
        )
        assertTrue("Expected brake regen Wh > 0", end.regenBrakeWh > 3.0)
    }

    @Test fun `synthetic gps track advances position with realistic speed delta`() {
        val track = SyntheticGpsTrack()
        val p0 = track.update(82.0, 0L)
        val p1 = track.update(82.0, 20_000L)
        assertTrue(p1.latitude != p0.latitude || p1.longitude != p0.longitude)
        assertEquals(82.0 / 1.035, p1.speedKmh!!, 0.05)
    }

    @Test fun `assembler computes power flow, ev share, fuel range, and 12v power`() {
        val asm = TelemetryAssembler("Test")
        val stats = PollStats(requestsPerSecond = 14.0)
        // 1) Hybrid assist driving (ICE + HV both pushing wheels)
        for (sec in 0..20) {
            asm.update(
                mapOf(
                    SPEED_KMH to 72.0,
                    ICE_RPM to 2200.0,
                    ICE_TORQUE_NM to 110.0, // ~25.3 kW
                    FUEL_RATE_GS to 1.65,
                    HV_VOLTAGE to 250.0,
                    HV_CURRENT to 20.0, // +5.0 kW discharge
                    FUEL_LEVEL_L to 30.0,
                    AUX_V to 14.3,
                    AUX_CURRENT_A to 1.8,
                    READY_STATE to 1.0,
                ),
                nowMs = sec * 1_000L,
                stats = stats,
            )
        }
        val assist = asm.update(mapOf(SPEED_KMH to 72.0), nowMs = 21_000L, stats = stats)
        assertEquals(PowerMode.HYBRID_ASSIST, assist.powerFlow.mode)
        assertTrue(assist.powerFlow.iceToWheelsKw > 20.0)
        assertEquals(5.0, assist.powerFlow.hvToWheelsKw, 0.1)
        assertTrue((assist.estimatedRangeKm ?: 0.0) in 250.0..700.0)
        assertEquals(25.74, assist.auxPowerW!!, 0.2)
        assertNull(assist.idleDcdcEstW)

        // 2) EV driving builds EV distance & time share
        for (sec in 22..32) {
            asm.update(
                mapOf(
                    SPEED_KMH to 45.0,
                    ICE_RPM to 0.0,
                    ICE_TORQUE_NM to 0.0,
                    FUEL_RATE_GS to 0.0,
                    HV_VOLTAGE to 255.0,
                    HV_CURRENT to 24.0,
                    ACCEL_PEDAL to 20.0,
                ),
                nowMs = sec * 1_000L,
                stats = stats,
            )
        }
        val evState = asm.update(mapOf(SPEED_KMH to 45.0, ICE_RPM to 0.0), nowMs = 33_000L, stats = stats)
        assertEquals(PowerMode.EV, evState.powerFlow.mode)
        assertTrue((evState.evDistancePct ?: 0.0) in 15.0..45.0)
        assertTrue((evState.evTimePct ?: 0.0) in 20.0..50.0)

        // 3) Parked READY EV estimates idle DC-DC + standby draw
        val parked = asm.update(
            mapOf(
                SPEED_KMH to 0.0,
                ICE_RPM to 0.0,
                HV_VOLTAGE to 260.0,
                HV_CURRENT to 3.0, // 780 W HV draw
                AC_KW to 0.3, // 300 W A/C -> 480 W idle DC-DC est
                AUX_V to 14.3,
                AUX_CURRENT_A to 1.8,
                READY_STATE to 1.0,
            ),
            nowMs = 35_000L,
            stats = stats,
        )
        assertEquals(480.0, parked.idleDcdcEstW!!, 1.0)
    }

    @Test fun `fuel level filter damps slosh spikes and snaps on sustained parked refuel`() {
        val filter = FuelLevelFilter()
        // Initial parked reading settles at 45.0 L
        assertEquals(45.0, filter.update(45.0, 0.0, 0.0, 0.0, 0L, 1.0)!!, 0.01)

        // While moving at 70 km/h, a sudden -12 L slosh reading should only nudge gently (~0.5 L max)
        val afterSlosh = filter.update(33.0, 0.01, 70.0, 0.4, 30_000L, 1.0)!!
        assertTrue("Expected heavy anti-slosh damping, got $afterSlosh", afterSlosh in 44.3..45.0)
        assertEquals(33.0, filter.lastRawL!!, 0.01)

        // Hard braking ignores float entirely and only subtracts fuel burned
        val afterHardBrake = filter.update(30.0, 0.02, 50.0, -3.5, 32_000L, 2.0)!!
        assertEquals(afterSlosh - 0.02, afterHardBrake, 0.001)

        // Sustained parked refuel (+10 L jump held >= 15s) snaps cleanly
        val fLow = FuelLevelFilter()
        fLow.update(20.0, 0.0, 0.0, 0.0, 0L, 1.0)
        assertTrue(fLow.update(35.0, 0.0, 0.0, 0.0, 5_000L, 1.0)!! < 22.0)
        assertEquals(35.0, fLow.update(35.0, 0.0, 0.0, 0.0, 22_000L, 1.0)!!, 0.01)

        // Tilt / cornering G-sensor gating:
        // Initial tilted reading (latG=0.14) does not lock; first level reading snaps cleanly,
        // and subsequent tilted readings are ignored while level readings blend normally.
        val fTilt = FuelLevelFilter()
        assertEquals(34.0, fTilt.update(34.0, 0.0, 0.0, 0.0, 0L, 1.0, lateralG = 0.14, longitudinalG = 0.0)!!, 0.01)
        assertEquals(0, fTilt.levelSampleCount)
        assertEquals(false, fTilt.lastSampleLevel)

        // First level reading snaps immediately to true level value
        assertEquals(41.2, fTilt.update(41.2, 0.0, 0.0, 0.0, 2_000L, 2.0, lateralG = 0.0, longitudinalG = 0.02)!!, 0.01)
        assertEquals(1, fTilt.levelSampleCount)
        assertEquals(true, fTilt.lastSampleLevel)

        // Cornering sample with |latG| = 0.14 is completely ignored (only fuel burn subtracted)
        val afterCorner = fTilt.update(32.5, 0.05, 68.0, 0.2, 10_000L, 8.0, lateralG = 0.14, longitudinalG = -0.02)!!
        assertEquals(41.15, afterCorner, 0.001)
        assertEquals(false, fTilt.lastSampleLevel)
    }

    @Test fun `assembler builds 10-block HV battery health and detects Win and Wout power limits`() {
        val assembler = TelemetryAssembler("test")
        val vals = mutableMapOf(
            SignalRole.HV_VOLTAGE to 260.0,
            SignalRole.HV_CURRENT to 50.0, // +13.0 kW (>= 85% of +14.7 kW Wout -> dischargeLimited)
            SignalRole.HV_SOC to 55.0,
            SignalRole.HV_WIN_KW to -26.55,
            SignalRole.HV_WOUT_KW to 14.70,
            SignalRole.HV_SOC_MIN to 58.0,
            SignalRole.HV_SOC_MAX to 68.0,
            SignalRole.SHIFT_GEAR to 0.0,
            SignalRole.ODOMETER_KM to 26888.2,
            SignalRole.AUX_CAPACITY_AH to 45.0,
            SignalRole.AUX_AH_IN to 1514.4,
            SignalRole.AUX_AH_OUT to 114.8,
            SignalRole.READY_HOURS to 93.0,
            SignalRole.TPMS_PRESSURE_1_BAR to 2.29,
            SignalRole.TPMS_PRESSURE_2_BAR to 2.28,
            SignalRole.TPMS_PRESSURE_3_BAR to 2.28,
            SignalRole.TPMS_PRESSURE_4_BAR to 2.03,
            SignalRole.TPMS_TEMP_1_C to 17.0,
            SignalRole.TPMS_TEMP_4_C to 14.0,
            SignalRole.TPMS_THRESHOLD_4_BAR to 1.91,
            SignalRole.HV_INTAKE_C to 7.77,
            SignalRole.HV_BLK_MIN_IDX to 4.0,
            SignalRole.HV_BLK_MAX_IDX to 9.0,
            SignalRole.HV_BLK_MIN_V to 17.250,
            SignalRole.HV_BLK_MAX_V to 17.369,
            SignalRole.HV_BLK_V_1 to 17.319, SignalRole.HV_BLK_V_2 to 17.289,
            SignalRole.HV_BLK_V_3 to 34.600, SignalRole.HV_BLK_V_4 to 34.650, SignalRole.HV_BLK_V_5 to 34.500,
            SignalRole.HV_BLK_V_6 to 34.700, SignalRole.HV_BLK_V_7 to 34.600,
            SignalRole.HV_BLK_V_8 to 17.269, SignalRole.HV_BLK_V_9 to 17.319, SignalRole.HV_BLK_V_10 to 17.369,
            SignalRole.HV_BLK_R_1 to 23.0, SignalRole.HV_BLK_R_2 to 22.0, SignalRole.HV_BLK_R_3 to 22.0,
            SignalRole.HV_BLK_R_4 to 22.0, SignalRole.HV_BLK_R_5 to 22.0, SignalRole.HV_BLK_R_6 to 22.0,
            SignalRole.HV_BLK_R_7 to 22.0, SignalRole.HV_BLK_R_8 to 22.0, SignalRole.HV_BLK_R_9 to 23.0,
            SignalRole.HV_BLK_R_10 to 23.0,
        )
        val dischargeState = assembler.update(vals, 1_000L, PollStats())
        val hb = dischargeState.hvBattery
        assertEquals(10, hb.blocks.size)
        assertEquals(180, hb.totalCells)
        assertEquals(5, hb.minBlockIndex)
        assertEquals(10, hb.maxBlockIndex)
        assertEquals(0.119, hb.deltaV!!, 0.005)
        assertEquals(23.0, hb.maxResistanceMOhm!!, 0.01)
        assertEquals(7.77, hb.intakeAirC!!, 0.01)
        assertEquals(58.0, hb.socMinPct!!, 0.01)
        assertEquals(68.0, hb.socMaxPct!!, 0.01)
        assertEquals("P", dischargeState.shiftGear)
        assertEquals(26888.2, dischargeState.odometerKm!!, 0.1)
        assertEquals(45.0, dischargeState.auxCapacityAh!!, 0.01)
        assertEquals(1514.4, dischargeState.auxAhIn!!, 0.1)
        assertEquals(114.8, dischargeState.auxAhOut!!, 0.1)
        assertEquals(93.0, dischargeState.readyHours!!, 0.1)
        assertTrue(dischargeState.tpms.hasData)
        assertEquals("FL (S1)", dischargeState.tpms.tires[0].label)
        assertEquals("FR (S2)", dischargeState.tpms.tires[1].label)
        assertEquals("RL (S4)", dischargeState.tpms.tires[2].label)
        assertEquals(2.03, dischargeState.tpms.tires[2].pressureBar!!, 0.01)
        assertEquals(14.0, dischargeState.tpms.tires[2].tempC!!, 0.01)
        assertEquals(1.91, dischargeState.tpms.tires[2].thresholdBar!!, 0.01)
        assertEquals("RR (S3)", dischargeState.tpms.tires[3].label)
        assertEquals(2.28, dischargeState.tpms.tires[3].pressureBar!!, 0.01)
        assertEquals(2.03, dischargeState.tpms.minPressureBar!!, 0.01)
        assertTrue(dischargeState.tpms.lowPressureAlert)
        assertTrue(hb.dischargeLimited)
        assertFalse(hb.chargeLimited)

        vals[SignalRole.HV_CURRENT] = -95.0 // -24.7 kW (<= 85% of -26.55 kW Win -> chargeLimited)
        val regenState = assembler.update(vals, 2_000L, PollStats())
        assertFalse(regenState.hvBattery.dischargeLimited)
        assertTrue(regenState.hvBattery.chargeLimited)
    }

    @Test fun `assembler blocks wheel power flow while parked or stationary`() {
        val assembler = TelemetryAssembler("test")
        val stats = PollStats()

        // 1) Cold-start warm-up in Park with ICE charging battery (~5.5 kW ICE, ~3.1 kW to HV)
        val parkCharge = assembler.update(
            mapOf(
                SHIFT_GEAR to 0.0, // P
                SPEED_KMH to 0.0,
                ICE_RPM to 1350.0,
                ICE_TORQUE_NM to 39.0, // ~5.51 kW
                FUEL_RATE_GS to 1.0, // 43.0 kW fuel -> ~12.8% ICE eff, ~6.3% hybrid eff
                HV_VOLTAGE to 260.0,
                HV_CURRENT to -11.9, // ~ -3.094 kW
            ),
            nowMs = 1_000L,
            stats = stats,
        )
        assertEquals(PowerMode.ICE_CHARGE, parkCharge.powerFlow.mode)
        assertEquals(0.0, parkCharge.powerFlow.iceToWheelsKw, 0.001)
        assertEquals(0.0, parkCharge.powerFlow.hvToWheelsKw, 0.001)
        assertEquals(0.0, parkCharge.powerFlow.wheelsToHvKw, 0.001)
        assertEquals(0.0, parkCharge.powerFlow.totalWheelKw, 0.001)
        assertEquals(3.094, parkCharge.powerFlow.iceToHvKw, 0.01)
        assertEquals(12.8, parkCharge.iceThermalEffPct!!, 0.3)
        assertTrue("Expected parked hybrid efficiency < 7.5%, got ${parkCharge.hybridThermalEffPct}", parkCharge.hybridThermalEffPct!! < 7.5)

        // 2) Warm-up in Park with positive HV draw and pedal pressed -> still zero wheel flow
        val parkDraw = assembler.update(
            mapOf(
                SHIFT_GEAR to 0.0, // P
                SPEED_KMH to 0.0,
                ACCEL_PEDAL to 20.0,
                ICE_RPM to 1200.0,
                ICE_TORQUE_NM to 32.0,
                HV_VOLTAGE to 260.0,
                HV_CURRENT to 3.0, // +0.78 kW
            ),
            nowMs = 2_000L,
            stats = stats,
        )
        assertEquals(PowerMode.IDLE, parkDraw.powerFlow.mode)
        assertEquals(0.0, parkDraw.powerFlow.iceToWheelsKw, 0.001)
        assertEquals(0.0, parkDraw.powerFlow.hvToWheelsKw, 0.001)
        assertEquals(0.0, parkDraw.powerFlow.totalWheelKw, 0.001)

        // 3) Stationary with shiftGear absent (null) and Toyota resting pedal (~16% APP_D) -> zero wheel flow & parked hybrid eff
        val stationaryUnknownGear = TelemetryAssembler("test").update(
            mapOf(
                SPEED_KMH to 0.0,
                ACCEL_PEDAL to 16.0,
                ICE_RPM to 1350.0,
                ICE_TORQUE_NM to 39.0,
                FUEL_RATE_GS to 1.0,
                HV_VOLTAGE to 260.0,
                HV_CURRENT to -5.0,
            ),
            nowMs = 1_000L,
            stats = stats,
        )
        assertEquals(PowerMode.ICE_CHARGE, stationaryUnknownGear.powerFlow.mode)
        assertEquals(0.0, stationaryUnknownGear.powerFlow.iceToWheelsKw, 0.001)
        assertEquals(0.0, stationaryUnknownGear.powerFlow.hvToWheelsKw, 0.001)
        assertEquals(0.0, stationaryUnknownGear.powerFlow.totalWheelKw, 0.001)
        assertTrue(stationaryUnknownGear.hybridThermalEffPct!! < 7.5)

        // 4) Launching from standstill in Drive (D) with accelerator pressed (>18% APP_D) -> EV launch power allowed
        val driveLaunch = assembler.update(
            mapOf(
                SHIFT_GEAR to 6.0, // D
                SPEED_KMH to 0.0,
                ACCEL_PEDAL to 25.0,
                ICE_RPM to 0.0,
                ICE_TORQUE_NM to 0.0,
                HV_VOLTAGE to 260.0,
                HV_CURRENT to 30.0, // +7.8 kW
            ),
            nowMs = 3_000L,
            stats = stats,
        )
        assertEquals(7.8, driveLaunch.powerFlow.hvToWheelsKw, 0.05)
        assertEquals(7.8, driveLaunch.powerFlow.totalWheelKw, 0.05)
    }

    @Test fun `low 12V immediately clears dcdcActive and blocks latched car-off speed distance`() {
        val assembler = TelemetryAssembler("test")
        val stats = PollStats()

        // Active driving approaching pump
        val active = assembler.update(
            mapOf(
                READY_STATE to 1.0,
                AUX_V to 14.3,
                SPEED_KMH to 10.0,
                ICE_RPM to 0.0,
                HV_VOLTAGE to 250.0,
                HV_CURRENT to 4.0,
                HV_SOC to 54.0,
            ),
            nowMs = 1_000L,
            stats = stats,
        )
        assertEquals(true, active.dcdcActive)

        // 1 s later (within 15 s READY_STATE TTL): car turned OFF, 12 V drops below 12.8 V,
        // HV current hits 0, and 7E8 latches 01 0D speed at 3.0 km/h
        val shutdown = assembler.update(
            mapOf(
                AUX_V to 12.27,
                SPEED_KMH to 3.0,
                ICE_RPM to 0.0,
                HV_VOLTAGE to 250.0,
                HV_CURRENT to 0.0,
            ),
            nowMs = 2_000L,
            stats = stats,
        )
        assertEquals(false, shutdown.dcdcActive)
        val kmBefore = shutdown.tripKm

        // Subsequent latched 3.0 km/h samples while powered off add zero phantom distance
        val latched = assembler.update(
            mapOf(
                AUX_V to 12.16,
                SPEED_KMH to 3.0,
                ICE_RPM to 0.0,
                HV_VOLTAGE to 250.0,
                HV_CURRENT to 0.0,
            ),
            nowMs = 4_000L,
            stats = stats,
        )
        assertEquals(false, latched.dcdcActive)
        assertEquals(kmBefore, latched.tripKm, 0.0)

        // Smart-charge float (13.5 V) with READY_STATE=1 keeps dcdcActive true
        val smartFloat = assembler.update(
            mapOf(
                READY_STATE to 1.0,
                AUX_V to 13.5,
                SPEED_KMH to 0.0,
                ICE_RPM to 0.0,
                HV_VOLTAGE to 250.0,
                HV_CURRENT to 1.5,
            ),
            nowMs = 5_000L,
            stats = stats,
        )
        assertEquals(true, smartFloat.dcdcActive)
    }
}

package com.tomwi.hybriddash.core

import com.tomwi.hybriddash.core.domain.calculator.BrakeCoachAnalyzer
import com.tomwi.hybriddash.core.domain.calculator.BsfcCalculator
import com.tomwi.hybriddash.core.domain.calculator.FuelCalculator
import com.tomwi.hybriddash.core.domain.calculator.PowerCalculator
import com.tomwi.hybriddash.core.domain.calculator.WarmupStageDetector
import com.tomwi.hybriddash.core.domain.model.BrakeState
import com.tomwi.hybriddash.core.domain.model.BsfcBand
import com.tomwi.hybriddash.core.domain.model.WarmupStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}

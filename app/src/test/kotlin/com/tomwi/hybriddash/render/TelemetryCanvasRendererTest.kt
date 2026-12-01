package com.tomwi.hybriddash.render

import android.graphics.Canvas
import com.tomwi.hybriddash.core.domain.model.BrakeEvent
import com.tomwi.hybriddash.core.domain.model.BrakeState
import com.tomwi.hybriddash.core.domain.model.BsfcBand
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import com.tomwi.hybriddash.core.domain.model.PowerFlow
import com.tomwi.hybriddash.core.domain.model.PowerMode
import com.tomwi.hybriddash.core.domain.model.Temperatures
import com.tomwi.hybriddash.core.domain.model.WarmupStage
import com.tomwi.hybriddash.obd.DriveHeroMode
import org.junit.Assert.assertEquals
import org.junit.Test

class TelemetryCanvasRendererTest {
    @Test fun `chooseLayout picks WIDE on head units and COMPACT on split-screen or narrow bounds`() {
        assertEquals(LayoutMode.WIDE, TelemetryCanvasRenderer.chooseLayout(1280f, 720f))
        assertEquals(LayoutMode.WIDE, TelemetryCanvasRenderer.chooseLayout(800f, 480f))
        assertEquals(LayoutMode.COMPACT, TelemetryCanvasRenderer.chooseLayout(480f, 480f))
        assertEquals(LayoutMode.COMPACT, TelemetryCanvasRenderer.chooseLayout(400f, 480f))
        assertEquals(LayoutMode.COMPACT, TelemetryCanvasRenderer.chooseLayout(360f, 640f))
    }

    @Test fun `drawInBounds renders empty and populated states across all viewports without throwing`() {
        val renderer = TelemetryCanvasRenderer()
        val canvas = Canvas()
        val populated = HybridTelemetryState(
            link = LinkState.LIVE,
            source = "MY2022 Drive Replay",
            speedKmh = 82.0,
            iceRpm = 1850.0,
            iceKw = 24.5,
            hvKw = -6.2,
            socPct = 58.0,
            evMode = false,
            powerFlow = PowerFlow(
                mode = PowerMode.ICE_CHARGE,
                totalWheelKw = 18.3,
                iceToWheelsKw = 18.3,
                iceToHvKw = 6.2,
            ),
            evDistancePct = 54.0,
            evTimePct = 61.0,
            estimatedRangeKm = 610.0,
            fuelLevelL = 31.5,
            auxPowerW = 25.7,
            hvBoostVlV = 256.0,
            hvBoostVhV = 450.0,
            oilPressureKpa = 240.0,
            bsfcGkWh = 224.0,
            bsfcBand = BsfcBand.OPTIMAL,
            iceThermalEffPct = 37.4,
            tripIceThermalEffPct = 35.8,
            hybridThermalEffPct = 36.2,
            tripHybridThermalEffPct = 40.5,
            regenBrakeWh = 245.0,
            engineChargeWh = 180.0,
            instantL100 = 4.6,
            avgL100 = 4.9,
            gpsLat = 48.7758,
            gpsLon = 9.1829,
            gpsSpeedKmh = 79.2,
            speedDeltaKmh = 2.8,
            warmup = WarmupStage.S4,
            brake = BrakeState.REGEN,
            brakeHistory = listOf(
                BrakeEvent(60.0, 2100L, 1.0),
                BrakeEvent(72.0, 3400L, 0.72),
                BrakeEvent(45.0, 1800L, 0.40),
            ),
            auxVolts = 14.3,
            auxCurrentA = 1.8,
            dcdcActive = true,
            hvFanPct = 20.0,
            temps = Temperatures(
                coolantC = 87.0,
                oilC = 92.0,
                catalystC = 540.0,
                transaxleOilC = 64.0,
                inverterMotorC = 48.0,
                inverterGeneratorC = 45.0,
                boostConverterC = 51.0,
                inverterCoolantC = 41.0,
                hvMaxC = 21.0,
                hvMinC = 18.0,
            ),
            requestsPerSecond = 14.2,
        )
        val viewports = listOf(
            0f to 0f to (1280f to 720f),
            0f to 0f to (480f to 480f),
            0f to 0f to (360f to 640f),
            0f to 0f to (50f to 50f),
        )
        for (state in listOf(HybridTelemetryState(), populated)) {
            for ((origin, size) in viewports) {
                for (view in DashView.entries) {
                    for (heroMode in DriveHeroMode.entries) {
                        for (dark in listOf(true, false)) {
                            renderer.drawInBounds(
                                canvas = canvas,
                                left = origin.first,
                                top = origin.second,
                                right = size.first,
                                bottom = size.second,
                                state = state,
                                view = view,
                                dark = dark,
                                heroMode = heroMode,
                            )
                        }
                    }
                }
            }
        }
    }
}

package com.tomwi.hybriddash.data

import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripRecorderPolicyTest {
    @Test fun `isRecordableState rejects car power-off, silent ECUs, and non-LIVE links`() {
        val driving = HybridTelemetryState(
            link = LinkState.LIVE,
            speedKmh = 42.0,
            iceRpm = 0.0,
            hvKw = 12.0,
            socPct = 55.0,
            dcdcActive = true,
        )
        assertTrue(isRecordableState(driving))

        val parkedReady = HybridTelemetryState(
            link = LinkState.LIVE,
            speedKmh = 0.0,
            iceRpm = 0.0,
            hvKw = 0.5,
            socPct = 55.0,
            dcdcActive = true,
        )
        assertTrue(isRecordableState(parkedReady))

        // Typical Toyota shutdown sequence: parked, ICE off, 12V dropped to ~12.3V (DC-DC off)
        val carOffWith12V = HybridTelemetryState(
            link = LinkState.LIVE,
            speedKmh = 0.0,
            iceRpm = 0.0,
            hvKw = 0.0,
            socPct = 57.0,
            auxVolts = 12.30,
            dcdcActive = false,
            gpsLat = 50.1,
            gpsLon = 8.6,
        )
        assertFalse(isRecordableState(carOffWith12V))

        // Door opened / ECUs asleep: all OBD PIDs null even if GPS is still live
        val silentEcus = HybridTelemetryState(
            link = LinkState.LIVE,
            gpsLat = 50.1,
            gpsLon = 8.6,
        )
        assertFalse(isRecordableState(silentEcus))

        // Standby / error / disconnected
        assertFalse(isRecordableState(driving.copy(link = LinkState.CONNECTING)))
        assertFalse(isRecordableState(driving.copy(link = LinkState.ERROR)))
        assertFalse(isRecordableState(driving.copy(link = LinkState.DISCONNECTED)))
    }

    @Test fun `TripLegAccumulator preserves and merges totals across reconnect resets`() {
        val acc = TripLegAccumulator()
        acc.updateFromSessionState(
            HybridTelemetryState(
                tripKm = 12.5,
                tripFuelL = 0.60,
                regenBrakeWh = 420.0,
                engineChargeWh = 310.0,
            ),
        )
        assertEquals(12.5, acc.distanceKm, 0.001)
        assertEquals(0.60, acc.fuelL, 0.001)

        // Car restarts and new TelemetrySession begins from 0.0 km / 0.0 L
        acc.updateFromSessionState(
            HybridTelemetryState(
                tripKm = 0.4,
                tripFuelL = 0.02,
                regenBrakeWh = 25.0,
                engineChargeWh = 10.0,
            ),
        )
        assertEquals(12.9, acc.distanceKm, 0.001)
        assertEquals(0.62, acc.fuelL, 0.001)
        assertEquals(445.0, acc.regenBrakeWh, 0.1)
        assertEquals(320.0, acc.engineChargeWh, 0.1)
        assertEquals(0.62 / 12.9 * 100.0, acc.avgL100!!, 0.01)

        // Short reopened empty leg should return null avgL100 below threshold
        acc.resetFresh()
        assertNull(acc.avgL100)
    }
}

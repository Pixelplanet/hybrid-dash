package com.tomwi.hybriddash.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TripBackupCodecTest {
    @Test fun `round-trips multi-trip backup bundle and legacy single-trip JSON`() {
        val summary = TripSummary(
            id = 42L,
            startedMs = 1_733_000_000_000L,
            endedMs = 1_733_001_200_000L,
            source = "OBDLink LX",
            distanceKm = 14.35,
            fuelL = 0.61,
            avgL100 = 4.25,
            maxSpeedKmh = 104.0,
            maxIceKw = 68.5,
            brakeEvents = 1,
            avgRegenShare = 0.94,
            regenBrakeWh = 285.0,
            engineChargeWh = 120.0,
            avgIceEffPct = 36.2,
            avgHybridEffPct = 41.1,
            odometerStartKm = 26880.0,
            odometerEndKm = 26894.4,
        )
        val sample = TripSample(
            timestampMs = 1_733_000_001_000L,
            speedKmh = 52.0,
            iceRpm = 1450.0,
            iceKw = 14.2,
            hvKw = -3.5,
            socPct = 61.5,
            bsfc = 224.0,
            coolantC = 86.0,
            oilC = 84.0,
            hvMaxC = 22.0,
            auxV = 14.3,
            auxA = 1.8,
            brake = "REGEN",
            gpsLat = 50.1109,
            gpsLon = 8.6821,
            gpsAltM = 118.0,
            gpsSpeedKmh = 50.2,
            iceEffPct = 37.1,
            hybridEffPct = 42.0,
            regenBrakeWh = 25.0,
            engineChargeWh = 12.0,
            hvWinKw = -26.5,
            hvWoutKw = 21.0,
            hvDeltaV = 0.11,
            hvMaxRMOhm = 22.0,
            hvIntakeC = 15.0,
            hvFanPct = 0.0,
            tpmsP1Bar = 2.29,
            tpmsP4Bar = 2.03,
            tpmsT1C = 17.0,
            tpmsT4C = 14.0,
        )
        val brake = RecordedBrakeEvent(
            timestampMs = 1_733_000_500_000L,
            startSpeedKmh = 64.0,
            durationMs = 4200L,
            regenShare = 0.94,
        )

        val bundleJson = TripBackupCodec.encodeBackupBundle(
            listOf(TripBundleEntry(summary, listOf(sample), listOf(brake))),
            exportedMs = 1_733_002_000_000L,
        )
        val decodedBundle = TripBackupCodec.decodeTripsFromJson(bundleJson)
        assertEquals(1, decodedBundle.size)
        val entry = decodedBundle.single()
        assertEquals(summary.startedMs, entry.summary.startedMs)
        assertEquals(summary.odometerStartKm!!, entry.summary.odometerStartKm!!, 0.01)
        assertEquals(summary.odometerEndKm!!, entry.summary.odometerEndKm!!, 0.01)
        assertEquals(1, entry.samples.size)
        assertEquals(52.0, entry.samples.single().speedKmh!!, 0.01)
        assertEquals(-26.5, entry.samples.single().hvWinKw!!, 0.01)
        assertEquals(2.29, entry.samples.single().tpmsP1Bar!!, 0.01)
        assertEquals(2.03, entry.samples.single().tpmsP4Bar!!, 0.01)
        assertEquals(14.0, entry.samples.single().tpmsT4C!!, 0.01)
        assertEquals(1, entry.brakeEvents.size)
        assertEquals(0.94, entry.brakeEvents.single().regenShare, 0.001)

        // Legacy single-trip export (no id / no odometer / no avg_regen_share) still imports cleanly
        val legacyJson = """
            {
              "started_ms": 1732500000000,
              "ended_ms": 1732500900000,
              "source": "OBDLink LX",
              "distance_km": 9.8,
              "fuel_l": 0.45,
              "avg_l100": 4.59,
              "max_speed_kmh": 92.0,
              "max_ice_kw": 55.0,
              "brake_events": [
                {"timestamp_ms": 1732500300000, "start_speed_kmh": 50.0, "duration_ms": 3000, "regen_share": 0.90}
              ],
              "samples": [
                {"t": 1732500001000, "speed_kmh": 48.0, "brake": "NONE"}
              ]
            }
        """.trimIndent()
        val legacyDecoded = TripBackupCodec.decodeTripsFromJson(legacyJson).single()
        assertEquals(1732500000000L, legacyDecoded.summary.startedMs)
        assertEquals(1, legacyDecoded.summary.brakeEvents)
        assertEquals(0.90, legacyDecoded.summary.avgRegenShare!!, 0.001)
        assertNull(legacyDecoded.summary.odometerStartKm)
        assertEquals(1, legacyDecoded.samples.size)
    }
}

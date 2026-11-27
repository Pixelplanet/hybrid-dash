package com.tomwi.hybriddash.core.obd.sim

import com.tomwi.hybriddash.core.domain.model.GpsFix
import kotlin.math.cos
import kotlin.math.sin

/**
 * Generates an offline GPS track synchronized to simulated or replayed OBD speed so the Trip Map,
 * datapoint inspector, and OBD-vs-GPS speed delta work without live satellites.
 */
class SyntheticGpsTrack(
    startLat: Double = 48.7758,
    startLon: Double = 9.1829,
) {
    private var lat = startLat
    private var lon = startLon
    private var headingRad = 0.65
    private var distanceM = 0.0
    private var lastMs: Long? = null

    fun update(obdSpeedKmh: Double?, nowMs: Long): GpsFix {
        val dtSec = lastMs?.let { ((nowMs - it).coerceIn(0L, 5_000L)) / 1000.0 } ?: 0.0
        lastMs = nowMs
        val rawSpeed = obdSpeedKmh ?: 0.0
        val gpsSpeed = if (rawSpeed >= 0.5) rawSpeed / 1.035 else 0.0
        val stepM = (gpsSpeed / 3.6) * dtSec
        if (stepM > 0.0) {
            distanceM += stepM
            // Gently curve along a suburban/rural loop proportional to travelled distance.
            headingRad += (stepM / 420.0) * (0.85 + 0.55 * sin(distanceM / 650.0))
            val dLat = (stepM * cos(headingRad)) / METRES_PER_DEG_LAT
            val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(0.2)
            val dLon = (stepM * sin(headingRad)) / (METRES_PER_DEG_LAT * cosLat)
            lat += dLat
            lon += dLon
        }
        val altM = 280.0 + 28.0 * sin(distanceM / 900.0)
        return GpsFix(
            latitude = lat,
            longitude = lon,
            altitudeM = altM,
            speedKmh = gpsSpeed,
            accuracyM = 4.0f,
            timestampMs = nowMs,
        )
    }

    private companion object {
        const val METRES_PER_DEG_LAT = 111_320.0
    }
}

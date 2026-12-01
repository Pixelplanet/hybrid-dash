package com.tomwi.hybriddash.obd

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import com.tomwi.hybriddash.core.domain.model.GpsFix

/**
 * Lightweight Android [LocationManager] wrapper supplying recent GPS fixes (<= 10 s old)
 * for trip mapping and speedometer-vs-GPS comparison.
 */
class GpsTracker(private val context: Context) {
    private val manager = context.getSystemService(LocationManager::class.java)

    @Volatile
    private var lastFix: GpsFix? = null

    @Volatile
    private var lastFixElapsedMs: Long = 0L

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            record(location)
        }

        @Suppress("OVERRIDE_DEPRECATION")
        @Deprecated("Deprecated in Android API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    @SuppressLint("MissingPermission")
    fun start() {
        val lm = manager ?: return
        if (!hasLocationPermission(context)) return
        val providers = buildList {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) add(LocationManager.GPS_PROVIDER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && lm.isProviderEnabled(LocationManager.FUSED_PROVIDER)) {
                add(LocationManager.FUSED_PROVIDER)
            }
            if (isEmpty() && lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                add(LocationManager.NETWORK_PROVIDER)
            }
        }
        for (provider in providers) {
            runCatching {
                lm.getLastKnownLocation(provider)?.let { loc ->
                    val ageMs = System.currentTimeMillis() - loc.time
                    if (ageMs in 0..STALE_AFTER_MS) record(loc)
                }
                lm.requestLocationUpdates(provider, MIN_TIME_MS, MIN_DISTANCE_M, listener, Looper.getMainLooper())
            }
        }
    }

    fun latest(): GpsFix? {
        val fix = lastFix ?: return null
        return if (SystemClock.elapsedRealtime() - lastFixElapsedMs <= STALE_AFTER_MS) fix else null
    }

    fun stop() {
        runCatching { manager?.removeUpdates(listener) }
        lastFix = null
        lastFixElapsedMs = 0L
    }

    private fun record(loc: Location) {
        lastFix = GpsFix(
            latitude = loc.latitude,
            longitude = loc.longitude,
            altitudeM = if (loc.hasAltitude()) loc.altitude else null,
            speedKmh = if (loc.hasSpeed()) loc.speed * 3.6 else null,
            accuracyM = if (loc.hasAccuracy()) loc.accuracy else null,
            timestampMs = loc.time,
        )
        lastFixElapsedMs = SystemClock.elapsedRealtime()
    }

    private companion object {
        const val MIN_TIME_MS = 1_000L
        const val MIN_DISTANCE_M = 1f
        const val STALE_AFTER_MS = 10_000L
    }
}

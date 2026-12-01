package com.tomwi.hybriddash.core.domain.calculator

import kotlin.math.abs

/**
 * Anti-slosh filter for the raw combination-meter fuel float (`7C0 22 1022`), combining fuel
 * burned dead-reckoning (`01 9D`), 2-axis G-sensor levelness gating (`7B0 21 47`), heavy low-pass
 * damping while moving, and sustained parked refuel detection.
 */
class FuelLevelFilter(
    private val movingTauS: Double = 180.0,
    private val parkedTauS: Double = 45.0,
    private val refuelJumpL: Double = 5.0,
    private val refuelHoldMs: Long = 15_000L,
    private val levelThresholdG: Double = 0.04,
) {
    var filteredL: Double? = null
        private set
    var lastRawL: Double? = null
        private set
    var lastSampleLevel: Boolean? = null
        private set
    var levelSampleCount: Int = 0
        private set
    private var refuelCandidateSinceMs: Long? = null

    fun update(
        rawFloatL: Double?,
        fuelBurnedL: Double,
        speedKmh: Double?,
        accelKmhPerS: Double?,
        nowMs: Long,
        dtSeconds: Double,
        lateralG: Double? = null,
        longitudinalG: Double? = null,
    ): Double? {
        if (filteredL != null && fuelBurnedL > 0.0) {
            filteredL = (filteredL!! - fuelBurnedL).coerceAtLeast(0.0)
        }

        val hasG = lateralG != null || longitudinalG != null
        val isLevel = (lateralG == null || abs(lateralG) <= levelThresholdG) &&
            (longitudinalG == null || abs(longitudinalG) <= levelThresholdG)
        if (hasG) {
            lastSampleLevel = isLevel
        }

        if (rawFloatL != null && rawFloatL in 0.0..60.0) {
            lastRawL = rawFloatL
            val parked = (speedKmh ?: 0.0) < 1.0
            val hardAccel = accelKmhPerS != null && abs(accelKmhPerS) > 1.5

            if (filteredL == null) {
                filteredL = rawFloatL
                refuelCandidateSinceMs = null
                if (isLevel && !hardAccel) {
                    levelSampleCount = 1
                }
            } else if (isLevel && !hardAccel) {
                if (levelSampleCount == 0) {
                    filteredL = rawFloatL
                    levelSampleCount = 1
                    refuelCandidateSinceMs = null
                } else if (parked && rawFloatL - filteredL!! >= refuelJumpL) {
                    val since = refuelCandidateSinceMs ?: nowMs.also { refuelCandidateSinceMs = it }
                    if (nowMs - since >= refuelHoldMs) {
                        filteredL = rawFloatL
                        refuelCandidateSinceMs = null
                    }
                } else {
                    refuelCandidateSinceMs = null
                    val topStopBounce = !parked && rawFloatL >= 45.0 && filteredL!! < 43.5
                    if (!topStopBounce) {
                        val tau = if (parked) parkedTauS else movingTauS
                        val alpha = (dtSeconds.coerceAtLeast(1.0) / tau).coerceIn(0.01, 0.25)
                        filteredL = filteredL!! + alpha * (rawFloatL - filteredL!!)
                    }
                    levelSampleCount++
                }
            } else {
                refuelCandidateSinceMs = null
            }
        }
        return filteredL
    }
}

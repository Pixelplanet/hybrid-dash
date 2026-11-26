package com.tomwi.hybriddash.core.domain.calculator

import com.tomwi.hybriddash.core.domain.model.WarmupStage

/**
 * Approximates the HSD warm-up stage from coolant temperature and engine behaviour.
 * Thresholds follow the commonly documented Toyota HSD strategy and need calibrating on the car.
 */
class WarmupStageDetector(
    private val s1EndC: Double = 40.0,
    private val s2EndC: Double = 70.0,
    private val s1aDurationMs: Long = 50_000,
) {
    private var iceRunningSinceMs: Long? = null
    private var s4 = false

    fun update(coolantC: Double?, iceRpm: Double?, nowMs: Long): WarmupStage? {
        coolantC ?: return null
        val running = (iceRpm ?: 0.0) > 50
        if (running && iceRunningSinceMs == null) iceRunningSinceMs = nowMs
        if (coolantC < s2EndC - 5) s4 = false
        return when {
            coolantC < s1EndC -> if (nowMs - (iceRunningSinceMs ?: nowMs) < s1aDurationMs) WarmupStage.S1A else WarmupStage.S1B
            coolantC < s2EndC && !s4 -> WarmupStage.S2
            else -> {
                if (!running && iceRpm != null) s4 = true
                if (s4) WarmupStage.S4 else WarmupStage.S3
            }
        }
    }
}

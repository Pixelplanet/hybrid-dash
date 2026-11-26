package com.tomwi.hybriddash.core.domain.calculator

import com.tomwi.hybriddash.core.domain.model.BrakeEvent
import com.tomwi.hybriddash.core.domain.model.BrakeState

data class BrakeCoachConfig(
    /** Wheel cylinder pressure sensor voltage above which the friction brakes are considered applied. */
    val frictionThresholdV: Double = 0.8,
    val regenThresholdNm: Double = 5.0,
    val minEventMs: Long = 800,
    val historySize: Int = 5,
)

/** Classifies braking as regenerative or friction and keeps the last few events for after-the-fact review. */
class BrakeCoachAnalyzer(private val config: BrakeCoachConfig = BrakeCoachConfig()) {
    private var startMs = 0L
    private var lastMs = 0L
    private var startSpeed = 0.0
    private var regenMs = 0L
    private var active = false
    private val events = ArrayDeque<BrakeEvent>()

    val history: List<BrakeEvent> get() = events.toList()

    fun update(stopLight: Boolean?, pressureV: Double?, regenNm: Double?, speedKmh: Double?, nowMs: Long): BrakeState {
        val friction = (pressureV ?: 0.0) > config.frictionThresholdV
        val regen = (regenNm ?: 0.0) > config.regenThresholdNm
        val moving = (speedKmh ?: 0.0) > 1.0
        val state = when {
            !moving || !(friction || regen || stopLight == true) -> BrakeState.NONE
            friction -> BrakeState.FRICTION
            else -> BrakeState.REGEN
        }
        if (state != BrakeState.NONE) {
            if (!active) {
                active = true
                startMs = nowMs
                startSpeed = speedKmh ?: 0.0
                regenMs = 0
            } else if (state == BrakeState.REGEN) {
                regenMs += nowMs - lastMs
            }
        } else if (active) {
            active = false
            val duration = lastMs - startMs
            if (duration >= config.minEventMs) {
                events.addLast(BrakeEvent(startSpeed, duration, (regenMs.toDouble() / duration).coerceIn(0.0, 1.0)))
                while (events.size > config.historySize) events.removeFirst()
            }
        }
        lastMs = nowMs
        return state
    }
}

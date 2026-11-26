package com.tomwi.hybriddash.core.domain.model

enum class LinkState { DISCONNECTED, CONNECTING, LIVE, ERROR }

/** HSD engine warm-up stages. Derived heuristically until an ECU flag is found on the car. */
enum class WarmupStage(val label: String) { S1A("S1a"), S1B("S1b"), S2("S2"), S3("S3"), S4("S4") }

enum class BrakeState { NONE, REGEN, FRICTION }

/** Colour band of the ICE power bar, by brake specific fuel consumption. */
enum class BsfcBand { OPTIMAL, GOOD, FAIR, POOR }

/** One completed braking manoeuvre; [regenShare] is the fraction of braking time spent without friction brakes. */
data class BrakeEvent(val startSpeedKmh: Double, val durationMs: Long, val regenShare: Double)

data class Temperatures(
    val coolantC: Double? = null,
    val catalystC: Double? = null,
    val ambientC: Double? = null,
    val oilC: Double? = null,
    val hvMaxC: Double? = null,
    val hvMinC: Double? = null,
    val inverterMotorC: Double? = null,
    val inverterGeneratorC: Double? = null,
    val boostConverterC: Double? = null,
    val inverterCoolantC: Double? = null,
    val transaxleOilC: Double? = null,
)

/** Everything the phone UI, Android Auto and the trip logger render. Null means "not available right now". */
data class HybridTelemetryState(
    val link: LinkState = LinkState.DISCONNECTED,
    val source: String = "",
    val timestampMs: Long = 0,
    val speedKmh: Double? = null,
    val accelKmhPerS: Double? = null,
    val iceRpm: Double? = null,
    val iceTorqueNm: Double? = null,
    val iceKw: Double? = null,
    val hvVoltage: Double? = null,
    /** Positive while the pack discharges. */
    val hvCurrentA: Double? = null,
    val hvKw: Double? = null,
    val socPct: Double? = null,
    val evMode: Boolean = false,
    val fuelRateGs: Double? = null,
    val fuelLph: Double? = null,
    val bsfcGkWh: Double? = null,
    val bsfcBand: BsfcBand? = null,
    val instantL100: Double? = null,
    val avgL100: Double? = null,
    val tripKm: Double = 0.0,
    val tripFuelL: Double = 0.0,
    val warmup: WarmupStage? = null,
    val brake: BrakeState = BrakeState.NONE,
    val brakeHistory: List<BrakeEvent> = emptyList(),
    val accelPedalPct: Double? = null,
    val mg2Rpm: Double? = null,
    val mg2TorqueNm: Double? = null,
    val acKw: Double? = null,
    val auxVolts: Double? = null,
    val auxCurrentA: Double? = null,
    val dcdcActive: Boolean? = null,
    val fuelLevelL: Double? = null,
    val hvFanPct: Double? = null,
    val temps: Temperatures = Temperatures(),
    val requestsPerSecond: Double = 0.0,
    val disabledCommands: Int = 0,
)

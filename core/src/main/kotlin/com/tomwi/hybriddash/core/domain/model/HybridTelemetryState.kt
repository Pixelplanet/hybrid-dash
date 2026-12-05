package com.tomwi.hybriddash.core.domain.model

enum class LinkState { DISCONNECTED, CONNECTING, LIVE, ERROR }

/** HSD engine warm-up stages. Derived heuristically until an ECU flag is found on the car. */
enum class WarmupStage(val label: String) { S1A("S1a"), S1B("S1b"), S2("S2"), S3("S3"), S4("S4") }

enum class BrakeState { NONE, REGEN, FRICTION }

/** Colour band of the ICE power bar, by brake specific fuel consumption. */
enum class BsfcBand { OPTIMAL, GOOD, FAIR, POOR }

enum class PowerMode(val label: String) {
    IDLE("IDLE"),
    EV("EV"),
    HYBRID_ASSIST("HYBRID"),
    ICE_CHARGE("CHARGE"),
    ICE_CRUISE("ICE"),
    REGEN("REGEN"),
}

/** Quantitative energy-flow split across ICE, HV battery, and wheels (all values in kW >= 0). */
data class PowerFlow(
    val mode: PowerMode = PowerMode.IDLE,
    val totalWheelKw: Double = 0.0,
    val iceToWheelsKw: Double = 0.0,
    val iceToHvKw: Double = 0.0,
    val hvToWheelsKw: Double = 0.0,
    val wheelsToHvKw: Double = 0.0,
)

/** One completed braking manoeuvre; [regenShare] is the fraction of braking time spent without friction brakes. */
data class BrakeEvent(val startSpeedKmh: Double, val durationMs: Long, val regenShare: Double)

data class HvBatteryBlock(
    val index: Int,
    val cellCount: Int,
    val voltageV: Double,
    val perCellV: Double,
    val normalized12CellV: Double,
    val resistanceMOhm: Double? = null,
)

data class HvBatteryHealth(
    val blocks: List<HvBatteryBlock> = emptyList(),
    val totalCells: Int = 180,
    val minBlockIndex: Int? = null,
    val maxBlockIndex: Int? = null,
    val minNorm12CellV: Double? = null,
    val maxNorm12CellV: Double? = null,
    val deltaV: Double? = null,
    val avgResistanceMOhm: Double? = null,
    val maxResistanceMOhm: Double? = null,
    val maxChargeKw: Double? = null,
    val maxDischargeKw: Double? = null,
    val socMinPct: Double? = null,
    val socMaxPct: Double? = null,
    val intakeAirC: Double? = null,
    val packTemp1C: Double? = null,
    val packTemp2C: Double? = null,
    val packTemp3C: Double? = null,
    val dischargeLimited: Boolean = false,
    val chargeLimited: Boolean = false,
)

data class TpmsTire(
    val slot: Int,
    val label: String,
    val pressureBar: Double? = null,
    val tempC: Double? = null,
    val thresholdBar: Double? = null,
)

data class TpmsState(
    val tires: List<TpmsTire> = emptyList(),
) {
    val hasData: Boolean
        get() = tires.any { it.pressureBar != null || it.tempC != null }
    val minPressureBar: Double?
        get() = tires.mapNotNull { it.pressureBar }.minOrNull()
    val lowPressureAlert: Boolean
        get() = tires.any { tire ->
            val p = tire.pressureBar ?: return@any false
            val thr = tire.thresholdBar ?: 1.95
            p <= thr + 0.15
        }
}

data class DiagnosticExtras(
    val steeringAngleDeg: Double? = null,
    val yawRateDps: Double? = null,
    val knockLearnedDeg: Double? = null,
    val knockFeedbackDeg: Double? = null,
    val misfireTotal: Int? = null,
    val misfireCyl1: Int? = null,
    val misfireCyl2: Int? = null,
    val misfireCyl3: Int? = null,
    val misfireCyl4: Int? = null,
    val wheelSpeedFlKmh: Double? = null,
    val wheelSpeedFrKmh: Double? = null,
    val wheelSpeedRlKmh: Double? = null,
    val wheelSpeedRrKmh: Double? = null,
    val ewpTargetRpm: Double? = null,
    val ewpActualRpm: Double? = null,
    val radFanDutyPct: Double? = null,
    val hfpTargetKpa: Double? = null,
    val hfpActualKpa: Double? = null,
    val lfpKpa: Double? = null,
    val vvtIntakeDeg: Double? = null,
    val vvtExhaustDeg: Double? = null,
    val gpfDiffPKpa: Double? = null,
    val catalystB1S2C: Double? = null,
    val distSince12vResetKm: Double? = null,
    val hvacBlowerLevel: Double? = null,
    val hvacCompRpm: Double? = null,
    val hvacEvapC: Double? = null,
) {
    val totalPerCylinderMisfires: Int?
        get() {
            val counts = listOfNotNull(misfireCyl1, misfireCyl2, misfireCyl3, misfireCyl4)
            return if (counts.isEmpty()) null else counts.sum()
        }
    val hasAnyMisfire: Boolean
        get() = (misfireTotal ?: 0) > 0 || (totalPerCylinderMisfires ?: 0) > 0
}

data class Temperatures(
    val coolantC: Double? = null,
    val catalystC: Double? = null,
    val ambientC: Double? = null,
    val oilC: Double? = null,
    val cabinC: Double? = null,
    val auxBatteryC: Double? = null,
    val hvIntakeC: Double? = null,
    val hvMaxC: Double? = null,
    val hvMinC: Double? = null,
    val inverterMotorC: Double? = null,
    val inverterGeneratorC: Double? = null,
    val boostConverterC: Double? = null,
    val inverterCoolantC: Double? = null,
    val transaxleOilC: Double? = null,
)

data class GpsFix(
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Double? = null,
    val speedKmh: Double? = null,
    val accuracyM: Float? = null,
    val timestampMs: Long = 0L,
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
    val powerFlow: PowerFlow = PowerFlow(),
    val fuelRateGs: Double? = null,
    val fuelLph: Double? = null,
    val bsfcGkWh: Double? = null,
    val bsfcBand: BsfcBand? = null,
    val iceThermalEffPct: Double? = null,
    val tripIceThermalEffPct: Double? = null,
    val hybridThermalEffPct: Double? = null,
    val tripHybridThermalEffPct: Double? = null,
    val regenBrakeWh: Double = 0.0,
    val engineChargeWh: Double = 0.0,
    val hvDischargeWh: Double = 0.0,
    val instantL100: Double? = null,
    val avgL100: Double? = null,
    val tripKm: Double = 0.0,
    val tripFuelL: Double = 0.0,
    val evDistancePct: Double? = null,
    val evTimePct: Double? = null,
    val estimatedRangeKm: Double? = null,
    val warmup: WarmupStage? = null,
    val brake: BrakeState = BrakeState.NONE,
    val brakeHistory: List<BrakeEvent> = emptyList(),
    val accelPedalPct: Double? = null,
    val mg2Rpm: Double? = null,
    val mg2TorqueNm: Double? = null,
    val acKw: Double? = null,
    val auxVolts: Double? = null,
    val auxCurrentA: Double? = null,
    val auxPowerW: Double? = null,
    val dcdcActive: Boolean? = null,
    /** Estimated parked DC-DC + inverter standby draw in W when READY, stationary, and ICE off. */
    val idleDcdcEstW: Double? = null,
    val hvBoostVlV: Double? = null,
    val hvBoostVhV: Double? = null,
    val oilPressureKpa: Double? = null,
    val fuelLevelL: Double? = null,
    val fuelLevelRawL: Double? = null,
    val fuelLevelReliable: Boolean = false,
    val lateralG: Double? = null,
    val longitudinalG: Double? = null,
    val odometerKm: Double? = null,
    val shiftGear: String? = null,
    val auxCapacityAh: Double? = null,
    val auxAhIn: Double? = null,
    val auxAhOut: Double? = null,
    val readyHours: Double? = null,
    val hvFanPct: Double? = null,
    val hvBattery: HvBatteryHealth = HvBatteryHealth(),
    val tpms: TpmsState = TpmsState(),
    val diagnostics: DiagnosticExtras = DiagnosticExtras(),
    val temps: Temperatures = Temperatures(),
    val gpsLat: Double? = null,
    val gpsLon: Double? = null,
    val gpsAltM: Double? = null,
    val gpsSpeedKmh: Double? = null,
    val gpsAccuracyM: Float? = null,
    /** Positive when the vehicle speedometer reads higher than GPS speed. */
    val speedDeltaKmh: Double? = null,
    val requestsPerSecond: Double = 0.0,
    val disabledCommands: Int = 0,
)

package com.tomwi.hybriddash.core.domain.calculator

import com.tomwi.hybriddash.core.domain.model.BsfcBand

object PowerCalculator {
    fun iceKw(torqueNm: Double, rpm: Double): Double = if (rpm < 50) 0.0 else torqueNm * rpm / 9549.0

    /** Positive while discharging, following the current sign. */
    fun hvKw(volts: Double, amps: Double): Double = volts * amps / 1000.0
}

object BsfcCalculator {
    const val MIN_KW = 2.0

    /** g/kWh, or null when the engine makes too little power for the ratio to mean anything. */
    fun bsfc(fuelGramsPerSecond: Double, iceKw: Double): Double? =
        if (iceKw < MIN_KW || fuelGramsPerSecond <= 0) null else fuelGramsPerSecond * 3600.0 / iceKw

    fun band(bsfc: Double): BsfcBand = when {
        bsfc <= 225 -> BsfcBand.OPTIMAL
        bsfc <= 235 -> BsfcBand.GOOD
        bsfc <= 245 -> BsfcBand.FAIR
        else -> BsfcBand.POOR
    }
}

object FuelCalculator {
    const val GASOLINE_G_PER_L = 745.0
    private const val STOICH_AFR = 14.7
    private const val MIN_SPEED_KMH = 3.0

    fun litresPerHour(gramsPerSecond: Double): Double = gramsPerSecond * 3600.0 / GASOLINE_G_PER_L

    /** Rough fallback when the ECU does not report fuel rate; wrong during fuel cut and enrichment. */
    fun gramsPerSecondFromMaf(mafGramsPerSecond: Double): Double = mafGramsPerSecond / STOICH_AFR

    fun litresPer100Km(litresPerHour: Double, speedKmh: Double): Double? =
        if (speedKmh < MIN_SPEED_KMH) null else litresPerHour / speedKmh * 100.0
}

/** Instantaneous ICE and hybrid powertrain thermal efficiency using EN228 gasoline LHV. */
object EfficiencyCalculator {
    const val GASOLINE_LHV_KJ_PER_G = 43.0

    fun fuelInputKw(fuelGramsPerSecond: Double): Double =
        (fuelGramsPerSecond * GASOLINE_LHV_KJ_PER_G).coerceAtLeast(0.0)

    fun iceThermalEffPct(fuelGramsPerSecond: Double, iceKw: Double): Double? {
        if (iceKw < BsfcCalculator.MIN_KW || fuelGramsPerSecond <= 0.0) return null
        val fuelKw = fuelInputKw(fuelGramsPerSecond)
        if (fuelKw <= 0.0) return null
        return (iceKw / fuelKw * 100.0).coerceIn(0.0, 60.0)
    }

    /** Instantaneous useful hybrid output from current fuel, weighting MG charge path efficiency. */
    fun hybridInstantEffPct(fuelGramsPerSecond: Double, iceKw: Double, hvKw: Double?): Double? {
        if (iceKw < BsfcCalculator.MIN_KW || fuelGramsPerSecond <= 0.0) return null
        val fuelKw = fuelInputKw(fuelGramsPerSecond)
        if (fuelKw <= 0.0) return null
        val hv = hvKw ?: 0.0
        val effectiveKw = if (hv < 0.0) {
            (iceKw + hv).coerceAtLeast(0.0) + (-hv) * 0.88
        } else {
            iceKw * 0.96
        }
        return (effectiveKw / fuelKw * 100.0).coerceIn(0.0, 60.0)
    }
}

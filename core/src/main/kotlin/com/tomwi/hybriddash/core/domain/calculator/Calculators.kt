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

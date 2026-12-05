package com.tomwi.hybriddash.ui

/** Premade tiles available on the customizable Custom & Advanced page. */
enum class CustomTileId(
    val title: String,
    val subtitle: String,
    val defaultEnabled: Boolean,
) {
    CHASSIS_DYNAMICS(
        title = "Chassis & Steering",
        subtitle = "Steering wheel angle, yaw rate, lateral/longitudinal G, gear",
        defaultEnabled = true,
    ),
    ENGINE_IGNITION(
        title = "Ignition & Misfires",
        subtitle = "Knock learned correction, knock feedback, C1–C4 misfire counters",
        defaultEnabled = true,
    ),
    ENGINE_SYSTEMS(
        title = "D-4S Fuel, Cooling & VVT",
        subtitle = "HP/LP fuel rail, water pump RPM, VVT angles, GPF diff-P & cat B1S2",
        defaultEnabled = true,
    ),
    HVAC_CLIMATE(
        title = "HVAC & Climate",
        subtitle = "Cabin & ambient temps, blower level, A/C compressor RPM & evap fin",
        defaultEnabled = true,
    ),
    HYBRID_DRIVETRAIN(
        title = "Hybrid Drivetrain",
        subtitle = "ICE & MG2 RPM/torque, HV pack kW, VL→VH boost, pedal & brake",
        defaultEnabled = true,
    ),
    HV_BATTERY(
        title = "HV Pack & Cells",
        subtitle = "Block delta-V, max resistance, cooling fan & power limits",
        defaultEnabled = true,
    ),
    TPMS_TIRES(
        title = "TPMS Tires",
        subtitle = "Live 4-tire pressures, temperatures & warning thresholds",
        defaultEnabled = true,
    ),
    THERMAL_OVERVIEW(
        title = "Thermal Overview",
        subtitle = "Coolant, oil, catalyst, transaxle, inverters, cabin & ambient",
        defaultEnabled = true,
    ),
    ELECTRICAL_12V(
        title = "12 V & Auxiliary",
        subtitle = "12 V bus voltage, battery W/A, DC-DC state, Ah in/out & READY hours",
        defaultEnabled = true,
    ),
    POWER_FLOW(
        title = "Power Flow Hero",
        subtitle = "Live ICE / Electric / Regen energy flow diagram & battery limits",
        defaultEnabled = false,
    ),
    FUEL_ECONOMY(
        title = "Fuel & Efficiency",
        subtitle = "Instant/avg L/100km, fuel tank, range, EV %, ICE & Hybrid efficiency",
        defaultEnabled = false,
    ),
    SPEED_GPS_TRIP(
        title = "Speed, GPS & Trip",
        subtitle = "OBD vs GPS speed delta, altitude, trip distance/fuel & odometer",
        defaultEnabled = false,
    ),
}

data class CustomTileEntry(
    val id: CustomTileId,
    val enabled: Boolean,
)

/**
 * Pure-Kotlin serializer and reorder/visibility helper for premade Custom & Advanced tiles.
 * Stored format is a compact comma-separated list of `ID:1` / `ID:0` pairs in user display order.
 */
object CustomTileLayout {
    fun defaults(): List<CustomTileEntry> =
        CustomTileId.entries.map { CustomTileEntry(id = it, enabled = it.defaultEnabled) }

    fun encode(entries: List<CustomTileEntry>): String =
        entries.joinToString(",") { "${it.id.name}:${if (it.enabled) 1 else 0}" }

    fun decode(raw: String?): List<CustomTileEntry> {
        if (raw.isNullOrBlank()) return defaults()
        val seen = HashSet<CustomTileId>()
        val result = ArrayList<CustomTileEntry>(CustomTileId.entries.size)
        for (token in raw.split(',')) {
            val parts = token.trim().split(':', limit = 2)
            val id = runCatching { CustomTileId.valueOf(parts[0]) }.getOrNull() ?: continue
            if (!seen.add(id)) continue
            val enabled = when (parts.getOrNull(1)) {
                "0", "false", "FALSE" -> false
                "1", "true", "TRUE" -> true
                else -> id.defaultEnabled
            }
            result += CustomTileEntry(id = id, enabled = enabled)
        }
        // Append any newly added tiles so existing users receive new premade tiles cleanly
        for (id in CustomTileId.entries) {
            if (seen.add(id)) {
                result += CustomTileEntry(id = id, enabled = id.defaultEnabled)
            }
        }
        return result
    }

    fun toggle(entries: List<CustomTileEntry>, id: CustomTileId): List<CustomTileEntry> =
        entries.map { if (it.id == id) it.copy(enabled = !it.enabled) else it }

    fun move(entries: List<CustomTileEntry>, id: CustomTileId, delta: Int): List<CustomTileEntry> {
        val idx = entries.indexOfFirst { it.id == id }
        if (idx < 0 || delta == 0) return entries
        val target = (idx + delta).coerceIn(0, entries.lastIndex)
        if (target == idx) return entries
        val mutable = entries.toMutableList()
        val item = mutable.removeAt(idx)
        mutable.add(target, item)
        return mutable
    }
}

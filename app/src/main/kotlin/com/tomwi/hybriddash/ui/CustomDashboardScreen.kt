package com.tomwi.hybriddash.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tomwi.hybriddash.core.domain.model.BrakeState
import com.tomwi.hybriddash.core.domain.model.BsfcBand
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import java.util.Locale

/**
 * Customizable premade-tile page ("Custom & Advanced"): displays user-selected tiles in custom
 * order and provides an inline Customize editor to toggle tiles on/off and move them up or down.
 */
@Composable
fun CustomDashboardSection(
    state: HybridTelemetryState,
    tiles: List<CustomTileEntry>,
    onToggleTile: (CustomTileId) -> Unit,
    onMoveTile: (CustomTileId, Int) -> Unit,
    onResetTiles: () -> Unit,
    onOpenBatteryDetails: () -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    val enabledCount = tiles.count { it.enabled }

    CockpitCard(accentBorder = if (editing) CockpitColors.Cyan.copy(alpha = 0.45f) else null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Custom & Advanced",
                    color = CockpitColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (editing) {
                        "Toggle premade tiles & reorder with ↑ / ↓"
                    } else {
                        "$enabledCount of ${tiles.size} tiles visible · live vehicle diagnostics"
                    },
                    color = CockpitColors.TextSecondary,
                    fontSize = 11.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (editing) {
                    TextButton(onClick = onResetTiles) {
                        Text("Reset", color = CockpitColors.Amber, fontSize = 12.sp)
                    }
                    Button(
                        onClick = { editing = false },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CockpitColors.Emerald,
                            contentColor = CockpitColors.Bg,
                        ),
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Text("Done", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    OutlinedButton(
                        onClick = { editing = true },
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Text("Customize", fontSize = 12.sp)
                    }
                }
            }
        }
    }

    if (editing) {
        tiles.forEachIndexed { idx, entry ->
            CockpitCard(
                accentBorder = if (entry.enabled) CockpitColors.Cyan.copy(alpha = 0.30f) else null,
                contentPadding = 12.dp,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "${idx + 1}. ${entry.id.title}",
                            color = if (entry.enabled) CockpitColors.TextPrimary else CockpitColors.TextMuted,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = entry.id.subtitle,
                            color = CockpitColors.TextSecondary,
                            fontSize = 11.sp,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OutlinedButton(
                            onClick = { onMoveTile(entry.id, -1) },
                            enabled = idx > 0,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.defaultMinSize(minWidth = 36.dp, minHeight = 32.dp),
                        ) {
                            Text("↑", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { onMoveTile(entry.id, +1) },
                            enabled = idx < tiles.lastIndex,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.defaultMinSize(minWidth = 36.dp, minHeight = 32.dp),
                        ) {
                            Text("↓", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                        Switch(
                            checked = entry.enabled,
                            onCheckedChange = { onToggleTile(entry.id) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = CockpitColors.Bg,
                                checkedTrackColor = CockpitColors.Emerald,
                            ),
                        )
                    }
                }
            }
        }
        return
    }

    val visible = tiles.filter { it.enabled }
    if (visible.isEmpty()) {
        CockpitCard {
            Text(
                text = "No tiles selected. Tap Customize above to pick which data tiles to display.",
                color = CockpitColors.TextSecondary,
                fontSize = 13.sp,
            )
        }
        return
    }

    visible.forEach { entry ->
        when (entry.id) {
            CustomTileId.CHASSIS_DYNAMICS -> ChassisDynamicsTile(state)
            CustomTileId.ENGINE_IGNITION -> EngineIgnitionTile(state)
            CustomTileId.ENGINE_SYSTEMS -> EngineSystemsTile(state)
            CustomTileId.HVAC_CLIMATE -> HvacClimateTile(state)
            CustomTileId.HYBRID_DRIVETRAIN -> HybridDrivetrainTile(state)
            CustomTileId.HV_BATTERY -> HvBatteryCompactCard(state = state, onOpenDetails = onOpenBatteryDetails)
            CustomTileId.TPMS_TIRES -> TpmsCard(state.tpms)
            CustomTileId.THERMAL_OVERVIEW -> ThermalOverviewTile(state)
            CustomTileId.ELECTRICAL_12V -> Electrical12vTile(state)
            CustomTileId.POWER_FLOW -> PowerFlowHeroCard(state)
            CustomTileId.FUEL_ECONOMY -> FuelEconomyTile(state)
            CustomTileId.SPEED_GPS_TRIP -> SpeedGpsTripTile(state)
        }
    }
}

@Composable
private fun ChassisDynamicsTile(state: HybridTelemetryState) {
    val d = state.diagnostics
    CockpitCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader("Chassis & Steering", modifier = Modifier.weight(1f), icon = SectionIconKind.SPEED)
            state.shiftGear?.let { gear ->
                val gearCol = when (gear) {
                    "R" -> CockpitColors.Amber
                    "D", "B" -> CockpitColors.Emerald
                    else -> CockpitColors.Cyan
                }
                StatusPill("Gear $gear", gearCol)
            }
        }
        Spacer(Modifier.height(10.dp))
        val steer = d.steeringAngleDeg
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TabularMetric(
                label = "Steering",
                value = steer?.let { "%+.1f".format(Locale.US, it) } ?: "--",
                unit = "°",
                valueColor = if (steer != null && kotlin.math.abs(steer) > 15.0) CockpitColors.Cyan else CockpitColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            TabularMetric(
                label = "Yaw Rate",
                value = d.yawRateDps?.let { "%+.0f".format(Locale.US, it) } ?: "--",
                unit = "°/s",
                modifier = Modifier.weight(1f),
            )
            TabularMetric(
                label = "Lat / Lng G",
                value = if (state.lateralG != null && state.longitudinalG != null) {
                    "%.2f/%.2f".format(Locale.US, state.lateralG, state.longitudinalG)
                } else {
                    "--"
                },
                unit = "g",
                modifier = Modifier.weight(1.25f),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Right (−)  ←  Steering Angle  →  (+) Left", color = CockpitColors.TextMuted, fontSize = 11.sp)
            Text(
                text = steer?.let {
                    when {
                        it > 3.0 -> "Left %.1f°".format(Locale.US, it)
                        it < -3.0 -> "Right %.1f°".format(Locale.US, -it)
                        else -> "Centered"
                    }
                } ?: "--",
                color = CockpitColors.Cyan,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(5.dp))
        BidirectionalMeterBar(
            signedFraction = ((steer ?: 0.0) / 450.0).toFloat(),
            positiveColor = CockpitColors.Cyan,
            negativeColor = CockpitColors.Teal,
            height = 7.dp,
        )
        Spacer(Modifier.height(8.dp))
        TileKeyValueRow(
            label = "Wheel Speeds FL/FR/RL/RR",
            value = "${tileDeg(d.wheelSpeedFlKmh)}/${tileDeg(d.wheelSpeedFrKmh)}/${tileDeg(d.wheelSpeedRlKmh)}/${tileDeg(d.wheelSpeedRrKmh)} km/h",
            valueColor = CockpitColors.TextSecondary,
        )
    }
}

@Composable
private fun EngineSystemsTile(state: HybridTelemetryState) {
    val d = state.diagnostics
    CockpitCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader("D-4S Fuel, Cooling & VVT", modifier = Modifier.weight(1f), icon = SectionIconKind.ENGINE)
            d.radFanDutyPct?.let { fan ->
                StatusPill(
                    text = if (fan > 1.0) "RAD FAN ${"%.0f%%".format(Locale.US, fan)}" else "RAD FAN OFF",
                    color = if (fan > 1.0) CockpitColors.Cyan else CockpitColors.TextMuted,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TabularMetric(
                label = "HP Fuel Rail",
                value = d.hfpActualKpa?.let { "%.1f".format(Locale.US, it / 1000.0) } ?: "--",
                unit = "MPa",
                valueColor = CockpitColors.Cyan,
                modifier = Modifier.weight(1f),
            )
            TabularMetric(
                label = "Water Pump",
                value = d.ewpActualRpm?.let { "%.0f".format(Locale.US, it) } ?: "--",
                unit = "rpm",
                modifier = Modifier.weight(1f),
            )
            TabularMetric(
                label = "VVT In / Ex",
                value = "${tileDeg(d.vvtIntakeDeg)}/${tileDeg(d.vvtExhaustDeg)}",
                unit = "°",
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TileKeyValueRow(
                label = "HP Target / LP Port Rail",
                value = "${d.hfpTargetKpa?.let { "%.1f MPa".format(Locale.US, it / 1000.0) } ?: "--"} / ${d.lfpKpa?.let { "%.0f kPa".format(Locale.US, it) } ?: "--"}",
            )
            TileKeyValueRow(
                label = "Water Pump Target",
                value = d.ewpTargetRpm?.let { "%.0f rpm".format(Locale.US, it) } ?: "--",
            )
            TileKeyValueRow(
                label = "GPF ΔP / Cat B1S2",
                value = "${d.gpfDiffPKpa?.let { "%.2f kPa".format(Locale.US, it) } ?: "--"} · ${tileDeg(d.catalystB1S2C)} °C",
            )
            TileKeyValueRow(
                label = "Dist. Since 12 V Reset",
                value = d.distSince12vResetKm?.let { "%.0f km".format(Locale.US, it) } ?: "--",
                valueColor = CockpitColors.TextSecondary,
            )
        }
    }
}

@Composable
private fun HvacClimateTile(state: HybridTelemetryState) {
    val d = state.diagnostics
    val t = state.temps
    CockpitCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader("HVAC & Climate", modifier = Modifier.weight(1f), icon = SectionIconKind.CLIMATE)
            d.hvacCompRpm?.let { comp ->
                StatusPill(
                    text = if (comp > 50.0) "A/C ${"%.0f rpm".format(Locale.US, comp)}" else "A/C OFF",
                    color = if (comp > 50.0) CockpitColors.Cyan else CockpitColors.TextMuted,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TabularMetric(
                label = "Cabin / Ambient",
                value = "${t.cabinC?.let { "%.1f".format(Locale.US, it) } ?: "--"}/${t.ambientC?.let { "%.0f".format(Locale.US, it) } ?: "--"}",
                unit = "°C",
                modifier = Modifier.weight(1.25f),
            )
            TabularMetric(
                label = "Blower",
                value = d.hvacBlowerLevel?.let { "%.0f".format(Locale.US, it) } ?: "--",
                unit = "lvl",
                valueColor = if ((d.hvacBlowerLevel ?: 0.0) > 0.5) CockpitColors.Cyan else CockpitColors.TextMuted,
                modifier = Modifier.weight(0.85f),
            )
            TabularMetric(
                label = "Evap Fin",
                value = d.hvacEvapC?.let { "%.1f".format(Locale.US, it) } ?: "--",
                unit = "°C",
                modifier = Modifier.weight(0.95f),
            )
        }
    }
}

@Composable
private fun EngineIgnitionTile(state: HybridTelemetryState) {
    val d = state.diagnostics
    val hasMisfire = d.hasAnyMisfire
    val statusText = when {
        d.misfireTotal == null && d.totalPerCylinderMisfires == null -> "WAITING"
        hasMisfire -> "MISFIRE"
        else -> "CLEAN"
    }
    val statusCol = when {
        d.misfireTotal == null && d.totalPerCylinderMisfires == null -> CockpitColors.TextMuted
        hasMisfire -> CockpitColors.Amber
        else -> CockpitColors.Emerald
    }
    CockpitCard(accentBorder = if (hasMisfire) CockpitColors.Amber.copy(alpha = 0.45f) else null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader("Ignition & Misfires", modifier = Modifier.weight(1f), icon = SectionIconKind.ENGINE)
            StatusPill(statusText, statusCol)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TabularMetric(
                label = "Knock Learned",
                value = d.knockLearnedDeg?.let { "%+.1f".format(Locale.US, it) } ?: "--",
                unit = "°",
                valueColor = CockpitColors.Cyan,
                modifier = Modifier.weight(1f),
            )
            TabularMetric(
                label = "Knock Feedback",
                value = d.knockFeedbackDeg?.let { "%+.1f".format(Locale.US, it) } ?: "--",
                unit = "°",
                valueColor = if ((d.knockFeedbackDeg ?: 0.0) < -6.0) CockpitColors.Amber else CockpitColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            TabularMetric(
                label = "All Misfires",
                value = d.misfireTotal?.toString() ?: "--",
                valueColor = statusCol,
                modifier = Modifier.weight(0.9f),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "Cyl 1" to d.misfireCyl1,
                "Cyl 2" to d.misfireCyl2,
                "Cyl 3" to d.misfireCyl3,
                "Cyl 4" to d.misfireCyl4,
            ).forEach { (lbl, cnt) ->
                val active = (cnt ?: 0) > 0
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(CockpitColors.SurfaceElevated)
                        .border(
                            1.dp,
                            if (active) CockpitColors.Amber.copy(alpha = 0.6f) else CockpitColors.Border,
                            RoundedCornerShape(10.dp),
                        )
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(lbl, color = CockpitColors.TextMuted, fontSize = 10.sp)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = cnt?.toString() ?: "--",
                        color = if (active) CockpitColors.Amber else CockpitColors.Emerald,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
        }
    }
}

@Composable
private fun HybridDrivetrainTile(state: HybridTelemetryState) {
    val brakeColor = when (state.brake) {
        BrakeState.NONE -> CockpitColors.TextMuted
        BrakeState.REGEN -> CockpitColors.Emerald
        BrakeState.FRICTION -> CockpitColors.Red
    }
    CockpitCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader("Hybrid Drivetrain", modifier = Modifier.weight(1f), icon = SectionIconKind.HYBRID)
            StatusPill("BRAKE ${state.brake.name}", brakeColor)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TabularMetric(
                label = "ICE RPM",
                value = state.iceRpm?.let { "%.0f".format(Locale.US, it) } ?: "--",
                unit = "rpm",
                valueColor = if ((state.iceRpm ?: 0.0) > 50) CockpitColors.Cyan else CockpitColors.TextMuted,
                modifier = Modifier.weight(1f),
            )
            TabularMetric(
                label = "ICE Torque",
                value = state.iceTorqueNm?.let { "%.0f".format(Locale.US, it) } ?: "--",
                unit = "Nm",
                modifier = Modifier.weight(1f),
            )
            TabularMetric(
                label = "Accel Pedal",
                value = state.accelPedalPct?.let { "%.0f".format(Locale.US, it) } ?: "--",
                unit = "%",
                modifier = Modifier.weight(0.9f),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TabularMetric(
                label = "MG2 Speed",
                value = state.mg2Rpm?.let { "%.0f".format(Locale.US, it) } ?: "--",
                unit = "rpm",
                modifier = Modifier.weight(1f),
            )
            TabularMetric(
                label = "MG2 Torque",
                value = state.mg2TorqueNm?.let { "%+.0f".format(Locale.US, it) } ?: "--",
                unit = "Nm",
                modifier = Modifier.weight(1f),
            )
            TabularMetric(
                label = "HV Boost",
                value = if (state.hvBoostVlV != null && state.hvBoostVhV != null) {
                    "${"%.0f".format(Locale.US, state.hvBoostVlV)}→${"%.0f".format(Locale.US, state.hvBoostVhV)}"
                } else {
                    "--"
                },
                unit = "V",
                valueColor = CockpitColors.Cyan,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ThermalOverviewTile(state: HybridTelemetryState) {
    val t = state.temps
    val rows = listOf(
        Triple("Coolant / Oil", "${tileDeg(t.coolantC)} / ${tileDeg(t.oilC)} °C", CockpitColors.Cyan),
        Triple("Oil Pressure", state.oilPressureKpa?.let { "%.0f kPa".format(Locale.US, it) } ?: "--", CockpitColors.TextPrimary),
        Triple("Catalyst B1S1", t.catalystC?.let { "%.0f °C".format(Locale.US, it) } ?: "--", CockpitColors.TextPrimary),
        Triple("Transaxle Oil", t.transaxleOilC?.let { "%.1f °C".format(Locale.US, it) } ?: "--", CockpitColors.TextPrimary),
        Triple("MG2 / Gen Inv", "${tileDeg(t.inverterMotorC)} / ${tileDeg(t.inverterGeneratorC)} °C", CockpitColors.TextPrimary),
        Triple("Boost / Inv Cool", "${tileDeg(t.boostConverterC)} / ${tileDeg(t.inverterCoolantC)} °C", CockpitColors.TextPrimary),
        Triple("Cabin / Ambient", "${tileDeg(t.cabinC)} / ${tileDeg(t.ambientC)} °C", CockpitColors.TextSecondary),
    )
    CockpitCard {
        SectionHeader("Thermal Overview", icon = SectionIconKind.CLIMATE)
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            rows.forEach { (label, value, col) ->
                TileKeyValueRow(label = label, value = value, valueColor = col)
            }
        }
    }
}

@Composable
private fun Electrical12vTile(state: HybridTelemetryState) {
    val dcLabel = when {
        state.dcdcActive == true && state.idleDcdcEstW != null ->
            "DC-DC ON (~%.0f W)".format(Locale.US, state.idleDcdcEstW)
        state.dcdcActive == true -> "DC-DC ON"
        state.dcdcActive == false -> "DC-DC OFF"
        else -> "DC-DC --"
    }
    val dcCol = when (state.dcdcActive) {
        true -> CockpitColors.Emerald
        false -> CockpitColors.Red
        null -> CockpitColors.TextMuted
    }
    CockpitCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader("12 V & Auxiliary", modifier = Modifier.weight(1f), icon = SectionIconKind.ELECTRICAL)
            StatusPill(dcLabel, dcCol)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TabularMetric("12 V Bus", state.auxVolts?.let { "%.2f".format(Locale.US, it) } ?: "--", "V", modifier = Modifier.weight(1f))
            TabularMetric(
                "12 V Batt",
                state.auxPowerW?.let { "%+.0f".format(Locale.US, it) } ?: "--",
                "W",
                if ((state.auxPowerW ?: 0.0) >= 0) CockpitColors.Emerald else CockpitColors.Red,
                Modifier.weight(1f),
            )
            TabularMetric("A/C Draw", state.acKw?.let { "%.2f".format(Locale.US, it) } ?: "--", "kW", CockpitColors.Cyan, Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TileKeyValueRow(
                label = "12 V Temp / Cap",
                value = "${tileDeg(state.temps.auxBatteryC)} °C · ${state.auxCapacityAh?.let { "%.0f Ah".format(Locale.US, it) } ?: "--"}",
            )
            TileKeyValueRow(
                label = "Lifetime Ah In / Out",
                value = "${state.auxAhIn?.let { "%.0f".format(Locale.US, it) } ?: "--"} / ${state.auxAhOut?.let { "%.0f Ah".format(Locale.US, it) } ?: "--"}",
            )
            TileKeyValueRow(
                label = "Total READY Time",
                value = state.readyHours?.let { "%.0f h".format(Locale.US, it) } ?: "--",
            )
        }
    }
}

@Composable
private fun FuelEconomyTile(state: HybridTelemetryState) {
    val bsfcCol = when (state.bsfcBand) {
        BsfcBand.OPTIMAL -> CockpitColors.Teal
        BsfcBand.GOOD -> CockpitColors.Amber
        BsfcBand.FAIR -> CockpitColors.Orange
        BsfcBand.POOR -> CockpitColors.Red
        null -> CockpitColors.TextMuted
    }
    CockpitCard {
        SectionHeader("Fuel & Efficiency", icon = SectionIconKind.EFFICIENCY)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val nowTxt = when {
                state.evMode -> "0.0"
                state.instantL100 != null -> "%.1f".format(Locale.US, state.instantL100)
                state.fuelLph != null -> "%.2f".format(Locale.US, state.fuelLph)
                else -> "--"
            }
            val nowUnit = if (state.evMode) "L/100 (EV)" else if (state.instantL100 != null) "L/100km" else if (state.fuelLph != null) "L/h" else "L/100km"
            TabularMetric("Instant", nowTxt, nowUnit, if (state.evMode) CockpitColors.Emerald else CockpitColors.TextPrimary, Modifier.weight(1f))
            TabularMetric("Trip Avg", state.avgL100?.let { "%.1f".format(Locale.US, it) } ?: "--", "L/100km", modifier = Modifier.weight(1f))
            TabularMetric("Est. Range", state.estimatedRangeKm?.let { "%.0f".format(Locale.US, it) } ?: "--", "km", CockpitColors.Cyan, Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TileKeyValueRow(
                label = "Fuel Tank",
                value = "${state.fuelLevelL?.let { "%.1f".format(Locale.US, it) } ?: "--"} / 43 L · EV ${state.evDistancePct?.let { "%.0f%%".format(Locale.US, it) } ?: "--"}",
            )
            TileKeyValueRow(
                label = "ICE η / Hybrid η / BSFC",
                value = "${state.tripIceThermalEffPct?.let { "%.0f%%".format(Locale.US, it) } ?: "--"} / ${state.tripHybridThermalEffPct?.let { "%.0f%%".format(Locale.US, it) } ?: "--"} · ${state.bsfcGkWh?.let { "%.0f g/kWh".format(Locale.US, it) } ?: "--"}",
                valueColor = bsfcCol,
            )
            TileKeyValueRow(
                label = "Regen / Eng→HV",
                value = "${formatEnergyText(state.regenBrakeWh)} / ${formatEnergyText(state.engineChargeWh)}",
                valueColor = CockpitColors.Emerald,
            )
        }
    }
}

@Composable
private fun SpeedGpsTripTile(state: HybridTelemetryState) {
    CockpitCard {
        SectionHeader("Speed, GPS & Trip", icon = SectionIconKind.SPEED)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TabularMetric(
                "OBD / GPS",
                "${state.speedKmh?.let { "%.0f".format(Locale.US, it) } ?: "--"}/${state.gpsSpeedKmh?.let { "%.0f".format(Locale.US, it) } ?: "--"}",
                "km/h",
                modifier = Modifier.weight(1.1f),
            )
            TabularMetric(
                "Speed Δ",
                state.speedDeltaKmh?.let { "%+.1f".format(Locale.US, it) } ?: "--",
                "km/h",
                modifier = Modifier.weight(0.9f),
            )
            TabularMetric(
                "Trip Dist",
                "%.2f".format(Locale.US, state.tripKm),
                "km",
                CockpitColors.Cyan,
                Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TileKeyValueRow("Trip Fuel", "%.2f L".format(Locale.US, state.tripFuelL))
            TileKeyValueRow("Odometer", state.odometerKm?.let { "%.1f km".format(Locale.US, it) } ?: "--")
            TileKeyValueRow(
                "GPS Alt / Accuracy",
                "${state.gpsAltM?.let { "%.0f m".format(Locale.US, it) } ?: "--"} · ${state.gpsAccuracyM?.let { "±%.0f m".format(Locale.US, it) } ?: "--"}",
                CockpitColors.TextSecondary,
            )
        }
    }
}

@Composable
private fun TileKeyValueRow(
    label: String,
    value: String,
    valueColor: Color = CockpitColors.TextPrimary,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = CockpitColors.TextSecondary, fontSize = 12.sp)
        Text(
            text = value,
            color = valueColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

private fun tileDeg(value: Double?): String =
    if (value == null) "--" else "%.0f".format(Locale.US, value)

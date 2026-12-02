package com.tomwi.hybriddash.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tomwi.hybriddash.core.domain.model.HvBatteryHealth
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Compact main-dashboard card summarizing HV NiMH block balance, internal resistance, cooling fan,
 * and pack/intake temperatures with one tap to open the full 10-block view on the Health tab.
 */
@Composable
fun HvBatteryCompactCard(
    state: HybridTelemetryState,
    onOpenDetails: () -> Unit,
) {
    val hb = state.hvBattery
    val fanPct = state.hvFanPct ?: 0.0
    val fanRunning = fanPct > 0.5
    val (healthText, healthCol) = batteryHealthSummary(hb)
    val deltaMv = hb.deltaV?.let { it * 1000.0 }

    CockpitCard(accentBorder = if (hb.dischargeLimited || hb.chargeLimited) CockpitColors.Amber.copy(alpha = 0.45f) else null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader(
                title = "HV Pack & Cells",
                modifier = Modifier.weight(1f),
                icon = SectionIconKind.BATTERY,
            )
            StatusPill(healthText, healthCol)
        }

        Spacer(Modifier.height(10.dp))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TabularMetric(
                label = "Block ΔV",
                value = hb.deltaV?.let { "%.3f".format(Locale.US, it) } ?: "--",
                unit = deltaMv?.let { "V (${it.toInt()} mV)" } ?: "V",
                valueColor = healthCol,
                modifier = Modifier.weight(1.15f),
            )
            TabularMetric(
                label = "Max R",
                value = hb.maxResistanceMOhm?.let { "%.0f".format(Locale.US, it) } ?: "--",
                unit = "mΩ",
                valueColor = resistanceColor(hb.maxResistanceMOhm),
                modifier = Modifier.weight(0.85f),
            )
            TabularMetric(
                label = "Temps / In",
                value = "${degFmt(state.temps.hvMaxC)}/${degFmt(hb.intakeAirC)}",
                unit = "°C",
                valueColor = CockpitColors.Cyan,
                modifier = Modifier.weight(1.05f),
            )
        }

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CoolingFanSpinner(fanPct = state.hvFanPct, sizeDp = 24)
                Column {
                    Text(
                        text = if (fanRunning) "Cooling Fan ON · ${"%.0f".format(Locale.US, fanPct)}%" else "Cooling Fan OFF",
                        color = if (fanRunning) CockpitColors.Cyan else CockpitColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Limits: ${limFmt(hb.maxChargeKw)} / ${limFmt(hb.maxDischargeKw)} kW",
                        color = if (hb.dischargeLimited || hb.chargeLimited) CockpitColors.Amber else CockpitColors.TextMuted,
                        fontSize = 11.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
            OutlinedButton(onClick = onOpenDetails, shape = RoundedCornerShape(999.dp)) {
                Text("10 Blocks →", fontSize = 12.sp)
            }
        }
    }
}

/**
 * Full HV NiMH Battery Health card displaying all 10 cell blocks (180 cells), normalized voltage balance,
 * per-block internal resistances (mΩ), animated cooling fan state, Win/Wout limits, and 4 thermal sensors.
 */
@Composable
fun HvBatteryDetailCard(state: HybridTelemetryState) {
    val hb = state.hvBattery
    val fanPct = state.hvFanPct ?: 0.0
    val fanRunning = fanPct > 0.5
    val (healthText, healthCol) = batteryHealthSummary(hb)
    val packTempAvg = listOfNotNull(hb.packTemp1C, hb.packTemp2C, hb.packTemp3C).takeIf { it.isNotEmpty() }?.average()

    CockpitCard(accentBorder = healthCol.copy(alpha = 0.35f)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader(
                title = "HV NiMH Pack · ${hb.totalCells} Cells / 10 Blocks",
                modifier = Modifier.weight(1f),
                icon = SectionIconKind.BATTERY,
            )
            StatusPill(healthText, healthCol)
        }

        Spacer(Modifier.height(10.dp))

        // Pack Voltage / Current / SOC + Animated Fan banner
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CockpitColors.SurfaceElevated)
                .border(1.dp, CockpitColors.Border, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${state.hvVoltage?.let { "%.1f V".format(Locale.US, it) } ?: "-- V"} · " +
                        "${state.hvCurrentA?.let { "%+.1f A".format(Locale.US, it) } ?: "-- A"} · " +
                        "${state.socPct?.let { "%.0f%% SOC".format(Locale.US, it) } ?: "--%"}",
                    color = CockpitColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
                Text(
                    text = state.hvKw?.let { "Pack flow %+.1f kW".format(Locale.US, it) } ?: "Waiting for HV bus...",
                    color = if ((state.hvKw ?: 0.0) < -0.2) CockpitColors.Emerald else CockpitColors.Cyan,
                    fontSize = 12.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CoolingFanSpinner(fanPct = state.hvFanPct, sizeDp = 28)
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = if (fanRunning) "FAN ON" else "FAN OFF",
                        color = if (fanRunning) CockpitColors.Cyan else CockpitColors.TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = state.hvFanPct?.let { "%.0f%%".format(Locale.US, it) } ?: "--%",
                        color = CockpitColors.TextSecondary,
                        fontSize = 12.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // 10-Block Per-Cell & Resistance Bar Visual
        HvBlockMatrixCanvas(hb = hb)

        Spacer(Modifier.height(12.dp))

        // Balance & Resistance Summary Metrics
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TabularMetric(
                label = "Spread (ΔV)",
                value = hb.deltaV?.let { "%.3f".format(Locale.US, it) } ?: "--",
                unit = "V",
                valueColor = healthCol,
                modifier = Modifier.weight(1f),
            )
            TabularMetric(
                label = "Min / Max Blk",
                value = if (hb.minBlockIndex != null && hb.maxBlockIndex != null) {
                    "B${hb.minBlockIndex}/B${hb.maxBlockIndex}"
                } else {
                    "--"
                },
                valueColor = CockpitColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            TabularMetric(
                label = "Avg / Max R",
                value = if (hb.avgResistanceMOhm != null && hb.maxResistanceMOhm != null) {
                    "${"%.1f".format(Locale.US, hb.avgResistanceMOhm)}/${"%.0f".format(Locale.US, hb.maxResistanceMOhm)}"
                } else {
                    "--"
                },
                unit = "mΩ",
                valueColor = resistanceColor(hb.maxResistanceMOhm),
                modifier = Modifier.weight(1.1f),
            )
        }

        Spacer(Modifier.height(12.dp))

        // Charge / Discharge Power Limit Envelope (Win / Wout)
        HvPowerLimitEnvelope(
            hvKw = state.hvKw,
            winKw = hb.maxChargeKw,
            woutKw = hb.maxDischargeKw,
            dischargeLimited = hb.dischargeLimited,
            chargeLimited = hb.chargeLimited,
        )

        if (hb.socMinPct != null || hb.socMaxPct != null) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("HV Operating SOC Window", color = CockpitColors.TextSecondary, fontSize = 12.sp)
                Text(
                    "${hb.socMinPct?.let { "%.1f%%".format(Locale.US, it) } ?: "--"} – ${hb.socMaxPct?.let { "%.1f%%".format(Locale.US, it) } ?: "--"}",
                    color = CockpitColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // All 4 HV battery thermal sensors (3 pack sensors + intake air)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ThermalMeterRow(
                label = "Pack Sensor 1 / 2 / 3",
                valueText = "${degFmt(hb.packTemp1C)} / ${degFmt(hb.packTemp2C)} / ${degFmt(hb.packTemp3C)} °C",
                fraction = normTemp(hb.packTemp2C ?: packTempAvg ?: state.temps.hvMaxC, 0.0, 55.0),
                zoneColor = hvTempColor(state.temps.hvMaxC),
            )
            ThermalMeterRow(
                label = "HV Intake Air (7D2 22180B)",
                valueText = hb.intakeAirC?.let { "%.1f °C".format(Locale.US, it) } ?: "--",
                fraction = normTemp(hb.intakeAirC, -10.0, 50.0),
                zoneColor = hvTempColor(hb.intakeAirC),
            )
        }
    }
}

@Composable
fun HvPowerLimitEnvelope(
    hvKw: Double?,
    winKw: Double?,
    woutKw: Double?,
    dischargeLimited: Boolean,
    chargeLimited: Boolean,
) {
    if (winKw == null && woutKw == null) return
    val leftCap = (winKw ?: -25.0).coerceAtMost(-1.0)
    val rightCap = (woutKw ?: 25.0).coerceAtLeast(1.0)
    val signedFraction = when {
        hvKw == null -> 0f
        hvKw >= 0.0 -> (hvKw / rightCap).toFloat().coerceIn(0f, 1f)
        else -> -(hvKw / leftCap).toFloat().coerceIn(0f, 1f)
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Regen Win ${winKw?.let { "%+.1f".format(Locale.US, it) } ?: "--"} kW",
                color = if (chargeLimited) CockpitColors.Amber else CockpitColors.Emerald,
                fontSize = 11.sp,
                fontWeight = if (chargeLimited) FontWeight.Bold else FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            Text(
                text = when {
                    dischargeLimited -> "DISCHARGE LIMITED"
                    chargeLimited -> "REGEN LIMITED"
                    else -> "HV POWER LIMIT"
                },
                color = if (dischargeLimited || chargeLimited) CockpitColors.Amber else CockpitColors.TextMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
            )
            Text(
                text = "Wout ${woutKw?.let { "%+.1f".format(Locale.US, it) } ?: "--"} kW",
                color = if (dischargeLimited) CockpitColors.Amber else CockpitColors.Cyan,
                fontSize = 11.sp,
                fontWeight = if (dischargeLimited) FontWeight.Bold else FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
        BidirectionalMeterBar(
            signedFraction = signedFraction,
            positiveColor = if (dischargeLimited) CockpitColors.Amber else CockpitColors.Cyan,
            negativeColor = if (chargeLimited) CockpitColors.Amber else CockpitColors.Emerald,
            height = 6.dp,
        )
    }
}

@Composable
private fun HvBlockMatrixCanvas(hb: HvBatteryHealth) {
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            fontFeatureSettings = "tnum"
        }
    }
    val subPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
            fontFeatureSettings = "tnum"
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(196.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF090D13))
            .border(1.dp, CockpitColors.Border.copy(alpha = 0.7f), RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (hb.blocks.isEmpty()) {
            Text(
                text = "Waiting for 10-block scan (7D2 22 1809 / 1813)...",
                color = CockpitColors.TextMuted,
                fontSize = 12.sp,
            )
        } else {
            Canvas(modifier = Modifier.fillMaxWidth().height(196.dp)) {
                val w = size.width
                val h = size.height
                val padX = 10.dp.toPx()
                val topY = 24.dp.toPx()
                val barAreaBottom = h - 54.dp.toPx()
                val barH = (barAreaBottom - topY).coerceAtLeast(40f)
                val cols = hb.blocks.size
                val colW = (w - padX * 2f) / cols
                val boxW = (colW * 0.72f).coerceAtLeast(12f)

                val minPerCell = 1.15
                val maxPerCell = 1.55
                val avgNormCell = hb.blocks.map { it.perCellV }.average()
                val avgFrac = ((avgNormCell - minPerCell) / (maxPerCell - minPerCell)).toFloat().coerceIn(0.05f, 0.95f)
                val avgY = barAreaBottom - barH * avgFrac

                // Dashed pack-mean voltage reference line
                drawLine(
                    color = CockpitColors.TextMuted.copy(alpha = 0.55f),
                    start = Offset(padX, avgY),
                    end = Offset(w - padX, avgY),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f),
                )

                val cellLabelPx = 8.5.sp.toPx()
                val numLabelPx = 9.5.sp.toPx()
                val smallLabelPx = 8.5.sp.toPx()
                labelPaint.textSize = numLabelPx
                subPaint.textSize = smallLabelPx

                hb.blocks.forEachIndexed { idx, blk ->
                    val cx = padX + colW * (idx + 0.5f)
                    val isMin = hb.minBlockIndex == blk.index
                    val isMax = hb.maxBlockIndex == blk.index

                    val fillCol = when {
                        isMin && (hb.deltaV ?: 0.0) >= 0.25 -> CockpitColors.Amber
                        isMin -> CockpitColors.Teal
                        isMax -> CockpitColors.Cyan
                        else -> CockpitColors.Emerald.copy(alpha = 0.85f)
                    }
                    val borderCol = when {
                        isMin -> CockpitColors.Amber
                        isMax -> CockpitColors.Cyan
                        else -> CockpitColors.Border
                    }

                    // Cell count tag ("12c" / "24c") above column
                    subPaint.textSize = cellLabelPx
                    subPaint.color = (if (blk.cellCount == 24) CockpitColors.Cyan else CockpitColors.TextMuted).toArgb()
                    drawContext.canvas.nativeCanvas.drawText("${blk.cellCount}c", cx, topY - 6.dp.toPx(), subPaint)

                    // Column track
                    val left = cx - boxW * 0.5f
                    drawRoundRect(
                        color = CockpitColors.Track,
                        topLeft = Offset(left, topY),
                        size = Size(boxW, barH),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    )

                    // Per-cell voltage fill
                    val frac = ((blk.perCellV - minPerCell) / (maxPerCell - minPerCell)).toFloat().coerceIn(0.08f, 1f)
                    val fillH = barH * frac
                    drawRoundRect(
                        color = fillCol,
                        topLeft = Offset(left + 1.5.dp.toPx(), barAreaBottom - fillH),
                        size = Size(boxW - 3.dp.toPx(), fillH),
                        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    )

                    // Highlight frame
                    drawRoundRect(
                        color = borderCol,
                        topLeft = Offset(left, topY),
                        size = Size(boxW, barH),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                        style = Stroke(width = if (isMin || isMax) 1.6.dp.toPx() else 0.8.dp.toPx()),
                    )

                    // Block index + MIN/MAX badge inside/below bar
                    val idY = barAreaBottom + 13.dp.toPx()
                    labelPaint.color = borderCol.takeIf { isMin || isMax }?.toArgb() ?: CockpitColors.TextPrimary.toArgb()
                    drawContext.canvas.nativeCanvas.drawText("B${blk.index}", cx, idY, labelPaint)

                    // Actual block voltage (e.g. 17.3 / 34.6)
                    subPaint.textSize = smallLabelPx
                    subPaint.color = CockpitColors.TextSecondary.toArgb()
                    drawContext.canvas.nativeCanvas.drawText("%.1f".format(Locale.US, blk.voltageV), cx, idY + 12.dp.toPx(), subPaint)

                    // Internal resistance in mOhm (color-coded)
                    val rCol = resistanceColor(blk.resistanceMOhm)
                    subPaint.color = rCol.toArgb()
                    val rText = blk.resistanceMOhm?.let { "%.0fΩ".format(Locale.US, it) } ?: "--"
                    drawContext.canvas.nativeCanvas.drawText(rText, cx, idY + 23.dp.toPx(), subPaint)

                    // Subtle inner per-cell voltage at top of fill
                    subPaint.color = CockpitColors.Bg.toArgb()
                    if (fillH > 18.dp.toPx()) {
                        drawContext.canvas.nativeCanvas.drawText("%.2f".format(Locale.US, blk.perCellV), cx, barAreaBottom - 4.dp.toPx(), subPaint)
                    }
                }
            }
        }
    }
}

@Composable
fun CoolingFanSpinner(fanPct: Double?, sizeDp: Int = 26) {
    val curPct by rememberUpdatedState(fanPct ?: 0.0)
    var angleDeg by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        var lastNs = 0L
        while (true) {
            withFrameNanos { ns ->
                if (lastNs != 0L && curPct > 0.5) {
                    val dt = ((ns - lastNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    val degPerSec = 90f + (curPct.toFloat().coerceIn(0f, 100f) * 5.5f)
                    angleDeg = (angleDeg + dt * degPerSec) % 360f
                }
                lastNs = ns
            }
        }
    }

    val running = (fanPct ?: 0.0) > 0.5
    val col by animateColorAsState(
        targetValue = when {
            (fanPct ?: 0.0) >= 60.0 -> CockpitColors.Amber
            running -> CockpitColors.Cyan
            else -> CockpitColors.TextMuted
        },
        animationSpec = tween(250),
        label = "fanCol",
    )

    Canvas(Modifier.size(sizeDp.dp)) {
        drawFanIcon(center = center, radius = size.minDimension * 0.46f, angleDeg = angleDeg, color = col, active = running)
    }
}

private fun DrawScope.drawFanIcon(
    center: Offset,
    radius: Float,
    angleDeg: Float,
    color: Color,
    active: Boolean,
) {
    drawCircle(
        color = if (active) color.copy(alpha = 0.14f) else CockpitColors.Track,
        radius = radius,
        center = center,
    )
    drawCircle(
        color = color.copy(alpha = if (active) 0.75f else 0.4f),
        radius = radius,
        center = center,
        style = Stroke(width = 1.4.dp.toPx()),
    )
    for (i in 0 until 6) {
        val a = (angleDeg + i * 60f) * PI / 180.0
        val tip = Offset(
            center.x + (radius * 0.74f * cos(a)).toFloat(),
            center.y + (radius * 0.74f * sin(a)).toFloat(),
        )
        drawLine(
            color = color,
            start = center,
            end = tip,
            strokeWidth = 2.0.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
    drawCircle(color = CockpitColors.Bg, radius = radius * 0.22f, center = center)
    drawCircle(color = color, radius = radius * 0.16f, center = center)
}

private fun batteryHealthSummary(hb: HvBatteryHealth): Pair<String, Color> {
    val dv = hb.deltaV
    val maxR = hb.maxResistanceMOhm
    return when {
        dv == null && maxR == null -> "WAITING" to CockpitColors.TextMuted
        (dv != null && dv >= 0.50) || (maxR != null && maxR >= 35.0) -> "CHECK" to CockpitColors.Red
        (dv != null && dv >= 0.25) || (maxR != null && maxR >= 29.0) -> "MONITOR" to CockpitColors.Amber
        else -> "HEALTHY" to CockpitColors.Emerald
    }
}

private fun resistanceColor(r: Double?): Color = when {
    r == null -> CockpitColors.TextMuted
    r >= 35.0 -> CockpitColors.Red
    r >= 29.0 -> CockpitColors.Amber
    else -> CockpitColors.Emerald
}

private fun hvTempColor(c: Double?): Color = when {
    c == null -> CockpitColors.TextMuted
    c < 10.0 -> CockpitColors.ColdBlue
    c >= 46.0 -> CockpitColors.Red
    c >= 38.0 -> CockpitColors.Amber
    else -> CockpitColors.Emerald
}

private fun normTemp(value: Double?, min: Double, max: Double): Float {
    if (value == null || max <= min) return 0f
    return ((value - min) / (max - min)).toFloat().coerceIn(0f, 1f)
}

private fun degFmt(value: Double?): String =
    if (value == null) "--" else "%.1f".format(Locale.US, value)

private fun limFmt(value: Double?): String =
    if (value == null) "--" else "%+.0f".format(Locale.US, value)

package com.tomwi.hybriddash.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tomwi.hybriddash.core.domain.model.TpmsState
import com.tomwi.hybriddash.core.domain.model.TpmsTire
import java.util.Locale

/**
 * 4-tire TPMS health card reading live pressures, temperatures, and warning thresholds
 * from `750:2A` (`21 30`, `21 16`, `21 32`).
 */
@Composable
fun TpmsCard(tpms: TpmsState) {
    val t1 = tpms.tires.getOrNull(0)
    val t2 = tpms.tires.getOrNull(1)
    val t3 = tpms.tires.getOrNull(2)
    val t4 = tpms.tires.getOrNull(3)

    val pillColor = when {
        !tpms.hasData -> CockpitColors.TextMuted
        tpms.tires.any { it.pressureBar != null && it.pressureBar!! <= (it.thresholdBar ?: 1.91) } -> CockpitColors.Red
        tpms.lowPressureAlert -> CockpitColors.Amber
        else -> CockpitColors.Emerald
    }
    val pillLabel = when {
        !tpms.hasData -> "WAITING"
        tpms.tires.any { it.pressureBar != null && it.pressureBar!! <= (it.thresholdBar ?: 1.91) } -> "LOW TIRE"
        tpms.lowPressureAlert -> "CHECK TIRE"
        else -> "ALL OK"
    }

    CockpitCard(accentBorder = if (tpms.lowPressureAlert) CockpitColors.Amber.copy(alpha = 0.50f) else null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader(
                title = "TPMS Tire Pressures",
                modifier = Modifier.weight(1f),
                icon = SectionIconKind.SPEED,
            )
            StatusPill(pillLabel, pillColor)
        }
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TireMetricBox(t1, "FL (S1)", alignEnd = false)
                TireMetricBox(t3, "RL (S4)", alignEnd = false)
            }

            // Minimal top-down chassis diagram linking left & right wheel sensors
            Canvas(modifier = Modifier.width(64.dp).height(124.dp)) {
                val bodyW = size.width * 0.56f
                val bodyH = size.height * 0.84f
                val left = (size.width - bodyW) * 0.5f
                val top = (size.height - bodyH) * 0.5f
                drawRoundRect(
                    color = Color(0xFF131D28),
                    topLeft = Offset(left, top),
                    size = Size(bodyW, bodyH),
                    cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                )
                drawRoundRect(
                    color = CockpitColors.Border,
                    topLeft = Offset(left, top),
                    size = Size(bodyW, bodyH),
                    cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
                val wheelW = 8.dp.toPx()
                val wheelH = 22.dp.toPx()
                val wheelSpecs = listOf(
                    Triple(left - wheelW * 0.8f, top + 12.dp.toPx(), tireColor(t1)),
                    Triple(left + bodyW - wheelW * 0.2f, top + 12.dp.toPx(), tireColor(t2)),
                    Triple(left - wheelW * 0.8f, top + bodyH - wheelH - 12.dp.toPx(), tireColor(t3)),
                    Triple(left + bodyW - wheelW * 0.2f, top + bodyH - wheelH - 12.dp.toPx(), tireColor(t4)),
                )
                for ((wx, wy, wcol) in wheelSpecs) {
                    drawRoundRect(
                        color = wcol,
                        topLeft = Offset(wx, wy),
                        size = Size(wheelW, wheelH),
                        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    )
                }
            }

            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TireMetricBox(t2, "FR (S2)", alignEnd = true)
                TireMetricBox(t4, "RR (S3)", alignEnd = true)
            }
        }

        val thr = tpms.tires.mapNotNull { it.thresholdBar }.firstOrNull()
        val footer = if (tpms.hasData) {
            "Warning threshold: ${thr?.let { "%.2f bar".format(Locale.US, it) } ?: "--"} · Wake sensors after >25 km/h drive if asleep"
        } else {
            "Drive >25 km/h briefly for wheel sensors to wake & transmit live bar / °C"
        }
        Spacer(Modifier.height(8.dp))
        Text(footer, fontSize = 11.sp, color = CockpitColors.TextMuted)
    }
}

@Composable
private fun TireMetricBox(tire: TpmsTire?, fallbackLabel: String, alignEnd: Boolean) {
    val col = tireColor(tire)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CockpitColors.SurfaceElevated)
            .border(1.dp, col.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start,
    ) {
        Text(
            text = tire?.label ?: fallbackLabel,
            fontSize = 11.sp,
            color = CockpitColors.TextSecondary,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = tire?.pressureBar?.let { "%.2f bar".format(Locale.US, it) } ?: "-- bar",
            fontSize = 16.sp,
            color = col,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
        Text(
            text = tire?.tempC?.let { "%.0f °C".format(Locale.US, it) } ?: "-- °C",
            fontSize = 11.sp,
            color = CockpitColors.TextMuted,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

private fun tireColor(tire: TpmsTire?): Color {
    val p = tire?.pressureBar ?: return CockpitColors.TextMuted
    val thr = tire.thresholdBar ?: 1.91
    return when {
        p <= thr -> CockpitColors.Red
        p <= thr + 0.15 -> CockpitColors.Amber
        else -> CockpitColors.Emerald
    }
}

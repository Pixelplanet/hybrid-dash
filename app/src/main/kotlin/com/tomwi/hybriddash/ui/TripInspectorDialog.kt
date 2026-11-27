package com.tomwi.hybriddash.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tomwi.hybriddash.data.TripSample
import com.tomwi.hybriddash.data.TripSummary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot

private enum class MapColorMetric(val label: String) {
    SPEED("Speed"),
    POWER("Power / EV"),
    ICE_EFF("ICE η %"),
    BRAKE("Brake"),
}

private data class ProjectedPoint(val sampleIndex: Int, val offset: Offset)

/**
 * Full-screen interactive trip map & datapoint inspector: tap or drag along the recorded GPS route
 * (or scrub the timeline slider) to inspect any telemetry sample from the trip.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TripInspectorDialog(
    trip: TripSummary,
    samples: List<TripSample>,
    onDismiss: () -> Unit,
) {
    var selectedIdx by remember(trip.id, samples.size) { mutableIntStateOf(samples.lastIndex.coerceAtLeast(0)) }
    var colorMetric by remember { mutableStateOf(MapColorMetric.SPEED) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    val dateStr = remember(trip.startedMs) {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(trip.startedMs))
    }
    val projectedPoints = remember(samples, canvasSize) {
        projectRoute(samples, canvasSize)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().background(Color(0xFF0B0E11)).safeDrawingPadding(),
            color = Color(0xFF0B0E11),
            contentColor = Color(0xFFF2F5F7),
        ) {
            Column(Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState())) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Trip #${trip.id} · ${trip.source}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "$dateStr · ${"%.2f".format(Locale.US, trip.distanceKm)} km · " +
                                "Regen ${formatEnergyText(trip.regenBrakeWh)} · ICE→HV ${formatEnergyText(trip.engineChargeWh)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF8A97A3),
                        )
                    }
                    OutlinedButton(onClick = onDismiss) { Text("Close") }
                }

                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MapColorMetric.entries.forEach { metric ->
                        FilterChip(
                            selected = colorMetric == metric,
                            onClick = { colorMetric = metric },
                            label = { Text(metric.label) },
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                if (samples.isEmpty()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF181F26), contentColor = Color(0xFFF2F5F7)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "No 1 Hz samples recorded for this trip yet.",
                            modifier = Modifier.padding(16.dp),
                            color = Color(0xFF8A97A3),
                        )
                    }
                } else {
                    val hasGps = samples.count { it.gpsLat != null && it.gpsLon != null } >= 2
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF14191F), contentColor = Color(0xFFF2F5F7)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(8.dp)) {
                            Text(
                                if (hasGps) "Tap or drag on the GPS route to inspect any point" else "No GPS coordinates in trip — showing timeline trace",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF8A97A3),
                            )
                            Spacer(Modifier.height(6.dp))
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(250.dp)
                                    .background(Color(0xFF0B0E11))
                                    .onSizeChanged { canvasSize = it }
                                    .pointerInput(projectedPoints) {
                                        detectTapGestures { pos ->
                                            nearestSampleIndex(pos, projectedPoints)?.let { selectedIdx = it }
                                        }
                                    }
                                    .pointerInput(projectedPoints) {
                                        detectDragGestures { change, _ ->
                                            change.consume()
                                            nearestSampleIndex(change.position, projectedPoints)?.let { selectedIdx = it }
                                        }
                                    },
                            ) {
                                val gridColor = Color(0xFF1D2630)
                                for (step in 1..3) {
                                    val gx = size.width * step / 4f
                                    val gy = size.height * step / 4f
                                    drawLine(gridColor, Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 1f)
                                    drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
                                }

                                if (projectedPoints.size >= 2) {
                                    for (i in 1 until projectedPoints.size) {
                                        val prev = projectedPoints[i - 1]
                                        val curr = projectedPoints[i]
                                        val segColor = sampleColor(samples[curr.sampleIndex], colorMetric)
                                        drawLine(
                                            color = segColor,
                                            start = prev.offset,
                                            end = curr.offset,
                                            strokeWidth = 7f,
                                            cap = StrokeCap.Round,
                                        )
                                    }
                                    drawCircle(Color(0xFF00E676), radius = 9f, center = projectedPoints.first().offset)
                                    drawCircle(Color(0xFFFF9100), radius = 9f, center = projectedPoints.last().offset)
                                }

                                val active = projectedPoints.minByOrNull { kotlin.math.abs(it.sampleIndex - selectedIdx) }
                                if (active != null) {
                                    drawCircle(Color.White, radius = 16f, center = active.offset, style = Stroke(width = 4f))
                                    drawCircle(sampleColor(samples[selectedIdx], colorMetric), radius = 10f, center = active.offset)
                                }
                            }
                        }
                    }

                    val s = samples[selectedIdx.coerceIn(0, samples.lastIndex)]
                    val relSec = ((s.timestampMs - samples.first().timestampMs) / 1000L).coerceAtLeast(0L)
                    val timeLabel = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(s.timestampMs))
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "$timeLabel (+${relSec / 60}m ${"%02d".format(Locale.US, relSec % 60)}s) · Point ${selectedIdx + 1} / ${samples.size}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFB0BEC5),
                    )
                    Slider(
                        value = selectedIdx.toFloat(),
                        onValueChange = { selectedIdx = it.toInt().coerceIn(0, samples.lastIndex) },
                        valueRange = 0f..samples.lastIndex.toFloat().coerceAtLeast(1f),
                    )

                    val speedDelta = if (s.speedKmh != null && s.gpsSpeedKmh != null) s.speedKmh - s.gpsSpeedKmh else null
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        InspectorRow(
                            "OBD Speed" to fmtVal(s.speedKmh, 0, "km/h"),
                            "GPS Speed" to fmtVal(s.gpsSpeedKmh, 1, "km/h"),
                            "Speed Δ" to (speedDelta?.let { "%+.1f km/h".format(Locale.US, it) } ?: "--"),
                        )
                        InspectorRow(
                            "ICE Power" to "${fmtVal(s.iceKw, 1, "kW")} (${fmtVal(s.iceRpm, 0, "rpm")})",
                            "HV Power / SOC" to "${fmtVal(s.hvKw, 1, "kW")} · ${fmtVal(s.socPct, 1, "%")}",
                            "BSFC" to fmtVal(s.bsfc, 0, "g/kWh"),
                        )
                        InspectorRow(
                            "ICE Thermal η" to fmtVal(s.iceEffPct, 1, "%"),
                            "Hybrid System η" to fmtVal(s.hybridEffPct, 1, "%"),
                            "Brake" to s.brake,
                        )
                        InspectorRow(
                            "Brake Regen" to formatEnergyText(s.regenBrakeWh ?: 0.0),
                            "Engine Charge" to formatEnergyText(s.engineChargeWh ?: 0.0),
                            "12 V" to "${fmtVal(s.auxV, 2, "V")} / ${fmtVal(s.auxA, 1, "A")}",
                        )
                        InspectorRow(
                            "Coolant / Oil" to "${fmtVal(s.coolantC, 0, "°C")} / ${fmtVal(s.oilC, 0, "°C")}",
                            "HV Pack Max" to fmtVal(s.hvMaxC, 1, "°C"),
                            "GPS Fix" to if (s.gpsLat != null && s.gpsLon != null) {
                                "%.4f, %.4f".format(Locale.US, s.gpsLat, s.gpsLon)
                            } else {
                                "--"
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectorRow(vararg items: Pair<String, String>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, value) in items) {
            Card(
                modifier = Modifier.weight(1f),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF181F26), contentColor = Color(0xFFF2F5F7)),
            ) {
                Column(Modifier.padding(10.dp)) {
                    Text(label, style = MaterialTheme.typography.labelSmall, color = Color(0xFF8A97A3))
                    Spacer(Modifier.height(2.dp))
                    Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color(0xFFF2F5F7))
                }
            }
        }
    }
}

private fun projectRoute(samples: List<TripSample>, size: IntSize): List<ProjectedPoint> {
    if (samples.isEmpty() || size.width <= 0 || size.height <= 0) return emptyList()
    val w = size.width.toFloat()
    val h = size.height.toFloat()
    val pad = 28f
    val usableW = (w - pad * 2).coerceAtLeast(1f)
    val usableH = (h - pad * 2).coerceAtLeast(1f)

    val gpsIndexed = samples.mapIndexedNotNull { idx, s ->
        val lat = s.gpsLat
        val lon = s.gpsLon
        if (lat != null && lon != null) idx to (lat to lon) else null
    }
    if (gpsIndexed.size < 2) {
        val maxSpd = samples.maxOfOrNull { it.speedKmh ?: 0.0 }?.coerceAtLeast(30.0) ?: 100.0
        val denom = (samples.size - 1).coerceAtLeast(1).toFloat()
        return samples.mapIndexed { idx, s ->
            val x = pad + (idx / denom) * usableW
            val spd = (s.speedKmh ?: 0.0) / maxSpd
            val y = h - pad - spd.toFloat().coerceIn(0f, 1f) * usableH
            ProjectedPoint(idx, Offset(x, y))
        }
    }

    val midLat = gpsIndexed.map { it.second.first }.average()
    val cosLat = cos(Math.toRadians(midLat)).coerceAtLeast(0.2)
    val xs = gpsIndexed.map { it.second.second * cosLat }
    val ys = gpsIndexed.map { it.second.first }
    val minX = xs.min()
    val maxX = xs.max()
    val minY = ys.min()
    val maxY = ys.max()
    val spanX = (maxX - minX).coerceAtLeast(1e-5).toFloat()
    val spanY = (maxY - minY).coerceAtLeast(1e-5).toFloat()
    val scale = minOf(usableW / spanX, usableH / spanY)
    val drawW = spanX * scale
    val drawH = spanY * scale
    val offsetX = (w - drawW) * 0.5f
    val offsetY = (h - drawH) * 0.5f

    return gpsIndexed.mapIndexed { pos, (sampleIndex, _) ->
        val px = offsetX + (xs[pos] - minX).toFloat() * scale
        val py = offsetY + (maxY - ys[pos]).toFloat() * scale
        ProjectedPoint(sampleIndex, Offset(px, py))
    }
}

private fun nearestSampleIndex(pos: Offset, points: List<ProjectedPoint>): Int? =
    points.minByOrNull { hypot(it.offset.x - pos.x, it.offset.y - pos.y) }?.sampleIndex

private fun sampleColor(s: TripSample, metric: MapColorMetric): Color = when (metric) {
    MapColorMetric.SPEED -> {
        val v = s.speedKmh ?: 0.0
        when {
            v < 1.0 -> Color(0xFF607D8B)
            v < 45.0 -> Color(0xFF40C4FF)
            v < 85.0 -> Color(0xFF00E676)
            else -> Color(0xFFFF9100)
        }
    }
    MapColorMetric.POWER -> when {
        (s.iceRpm ?: 0.0) < 50.0 && (s.speedKmh ?: 0.0) > 1.0 -> Color(0xFF00E676)
        (s.iceKw ?: 0.0) > 55.0 -> Color(0xFFFF3D00)
        (s.iceKw ?: 0.0) > 20.0 -> Color(0xFFFFD600)
        else -> Color(0xFF00E5FF)
    }
    MapColorMetric.ICE_EFF -> {
        val eff = s.iceEffPct
        when {
            eff == null -> Color(0xFF5B6770)
            eff >= 37.0 -> Color(0xFF00E5FF)
            eff >= 33.0 -> Color(0xFF00E676)
            eff >= 27.0 -> Color(0xFFFFD600)
            else -> Color(0xFFFF9100)
        }
    }
    MapColorMetric.BRAKE -> when (s.brake) {
        "REGEN" -> Color(0xFF00E676)
        "FRICTION" -> Color(0xFFFF3D00)
        else -> Color(0xFF455A64)
    }
}

internal fun formatEnergyText(wh: Double): String =
    if (wh >= 1000.0) "%.2f kWh".format(Locale.US, wh / 1000.0) else "%.0f Wh".format(Locale.US, wh)

private fun fmtVal(value: Double?, decimals: Int, unit: String): String =
    if (value == null) "--" else "%.${decimals}f".format(Locale.US, value) + if (unit.isEmpty()) "" else " $unit"

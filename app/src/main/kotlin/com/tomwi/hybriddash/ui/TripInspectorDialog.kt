package com.tomwi.hybriddash.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tomwi.hybriddash.data.TripSample
import com.tomwi.hybriddash.data.TripSummary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

private enum class MapColorMetric(val label: String) {
    SPEED("Speed"),
    POWER("Power / EV"),
    ICE_EFF("ICE η %"),
    BRAKE("Brake"),
}

private data class ProjectedPoint(val sampleIndex: Int, val offset: Offset)

private val darkOsmColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -0.88f, 0f, 0f, 0f, 232f,
            0f, -0.88f, 0f, 0f, 236f,
            0f, 0f, -0.80f, 0f, 245f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

/**
 * Full-screen interactive trip map & datapoint inspector: renders live OpenStreetMap tiles with
 * pinch-to-zoom, pan, double-tap zoom, Dark/Map toggle, and tap-to-inspect telemetry scrubbing.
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

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tileRevision by remember { mutableIntStateOf(0) }
    val tileCache = remember(context) {
        OsmTileCache(context, scope) { tileRevision++ }
    }
    var darkMapStyle by remember { mutableStateOf(true) }

    val gpsSamples = remember(samples) {
        samples.mapIndexedNotNull { idx, s ->
            val lat = s.gpsLat
            val lon = s.gpsLon
            if (lat != null && lon != null) idx to (lat to lon) else null
        }
    }
    val hasGps = gpsSamples.size >= 2

    var camera by remember(trip.id, samples.size) { mutableStateOf<MapCamera?>(null) }
    LaunchedEffect(hasGps, canvasSize, trip.id, samples.size) {
        if (hasGps && camera == null && canvasSize.width > 0 && canvasSize.height > 0) {
            camera = OsmProjection.fitRouteCamera(
                points = gpsSamples.map { it.second },
                widthPx = canvasSize.width.toDouble(),
                heightPx = canvasSize.height.toDouble(),
            )
        }
    }

    val dateStr = remember(trip.startedMs) {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(trip.startedMs))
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
                } else if (hasGps) {
                    val activeCamera = camera ?: OsmProjection.fitRouteCamera(
                        gpsSamples.map { it.second },
                        canvasSize.width.toDouble().coerceAtLeast(400.0),
                        canvasSize.height.toDouble().coerceAtLeast(300.0),
                    )
                    val screenPoints = remember(gpsSamples, activeCamera, canvasSize) {
                        if (canvasSize.width <= 0 || canvasSize.height <= 0) {
                            emptyList()
                        } else {
                            gpsSamples.map { (sampleIdx, latLon) ->
                                val (sx, sy) = OsmProjection.latLonToScreen(
                                    lat = latLon.first,
                                    lon = latLon.second,
                                    camera = activeCamera,
                                    widthPx = canvasSize.width.toFloat(),
                                    heightPx = canvasSize.height.toFloat(),
                                )
                                ProjectedPoint(sampleIdx, Offset(sx, sy))
                            }
                        }
                    }

                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF14191F), contentColor = Color(0xFFF2F5F7)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(8.dp)) {
                            Text(
                                "Pinch to zoom · Drag to pan · Tap route or double-tap to zoom in",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF8A97A3),
                            )
                            Spacer(Modifier.height(6.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(340.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .border(1.dp, CockpitColors.Border, RoundedCornerShape(12.dp))
                                    .background(Color(0xFF0B0E11))
                                    .clipToBounds()
                                    .onSizeChanged { canvasSize = it },
                            ) {
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .pointerInput(hasGps, canvasSize) {
                                            detectTransformGestures { centroid, pan, zoom, _ ->
                                                val base = camera ?: activeCamera
                                                val zoomed = if (zoom != 1f) {
                                                    OsmProjection.zoomCameraAround(
                                                        camera = base,
                                                        zoomFactor = zoom,
                                                        focalX = centroid.x,
                                                        focalY = centroid.y,
                                                        widthPx = size.width.toFloat(),
                                                        heightPx = size.height.toFloat(),
                                                    )
                                                } else {
                                                    base
                                                }
                                                camera = if (pan != Offset.Zero) {
                                                    OsmProjection.panCamera(zoomed, pan.x, pan.y)
                                                } else {
                                                    zoomed
                                                }
                                            }
                                        }
                                        .pointerInput(screenPoints, canvasSize) {
                                            detectTapGestures(
                                                onTap = { pos ->
                                                    nearestSampleIndex(pos, screenPoints)?.let { selectedIdx = it }
                                                },
                                                onDoubleTap = { pos ->
                                                    val base = camera ?: activeCamera
                                                    camera = OsmProjection.zoomCameraAround(
                                                        camera = base,
                                                        zoomFactor = 1.8f,
                                                        focalX = pos.x,
                                                        focalY = pos.y,
                                                        widthPx = size.width.toFloat(),
                                                        heightPx = size.height.toFloat(),
                                                    )
                                                },
                                            )
                                        },
                                ) {
                                    // Read tileRevision so Compose redraws when downloaded tiles finish decoding
                                    @Suppress("UNUSED_EXPRESSION")
                                    tileRevision

                                    val gridColor = Color(0xFF1A222C)
                                    for (step in 1..4) {
                                        val gx = size.width * step / 5f
                                        val gy = size.height * step / 5f
                                        drawLine(gridColor, Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 1f)
                                        drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
                                    }

                                    val grid = OsmProjection.visibleTiles(activeCamera, size.width, size.height)
                                    val tileSizeInt = ceil(grid.tilePx).toInt().coerceAtLeast(1)
                                    for (tx in grid.minX..grid.maxX) {
                                        for (ty in grid.minY..grid.maxY) {
                                            val bmp = tileCache.getCachedOrRequest(TileKey(grid.zoom, tx, ty)) ?: continue
                                            val dx = (grid.originScreenX + (tx - grid.minX) * grid.tilePx).roundToInt()
                                            val dy = (grid.originScreenY + (ty - grid.minY) * grid.tilePx).roundToInt()
                                            drawImage(
                                                image = bmp,
                                                dstOffset = IntOffset(dx, dy),
                                                dstSize = IntSize(tileSizeInt, tileSizeInt),
                                                colorFilter = if (darkMapStyle) darkOsmColorFilter else null,
                                            )
                                        }
                                    }

                                    if (screenPoints.size >= 2) {
                                        // Contrast casing under telemetry path so colors stay legible over any map street
                                        for (i in 1 until screenPoints.size) {
                                            val prev = screenPoints[i - 1]
                                            val curr = screenPoints[i]
                                            drawLine(
                                                color = Color(0xCC06090D),
                                                start = prev.offset,
                                                end = curr.offset,
                                                strokeWidth = 11f,
                                                cap = StrokeCap.Round,
                                            )
                                        }
                                        for (i in 1 until screenPoints.size) {
                                            val prev = screenPoints[i - 1]
                                            val curr = screenPoints[i]
                                            val segColor = sampleColor(samples[curr.sampleIndex], colorMetric)
                                            drawLine(
                                                color = segColor,
                                                start = prev.offset,
                                                end = curr.offset,
                                                strokeWidth = 6.5f,
                                                cap = StrokeCap.Round,
                                            )
                                        }
                                        drawCircle(Color(0xFF00E676), radius = 9f, center = screenPoints.first().offset)
                                        drawCircle(Color(0xFFFF9100), radius = 9f, center = screenPoints.last().offset)
                                    }

                                    val active = screenPoints.minByOrNull { kotlin.math.abs(it.sampleIndex - selectedIdx) }
                                    if (active != null) {
                                        drawCircle(Color(0xCC06090D), radius = 19f, center = active.offset)
                                        drawCircle(Color.White, radius = 16f, center = active.offset, style = Stroke(width = 4f))
                                        drawCircle(sampleColor(samples[selectedIdx], colorMetric), radius = 10f, center = active.offset)
                                    }
                                }

                                // Top-left zoom readout badge
                                Surface(
                                    color = Color(0xC80B0E11),
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                                ) {
                                    Text(
                                        text = "z${"%.1f".format(Locale.US, activeCamera.zoom)}",
                                        color = CockpitColors.TextSecondary,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }

                                // Top-right zoom / fit / dark-map controls
                                Column(
                                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    horizontalAlignment = Alignment.End,
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        MapOverlayButton("+", onClick = {
                                            camera = OsmProjection.zoomCameraAround(
                                                camera = activeCamera,
                                                zoomFactor = 1.6f,
                                                focalX = canvasSize.width * 0.5f,
                                                focalY = canvasSize.height * 0.5f,
                                                widthPx = canvasSize.width.toFloat(),
                                                heightPx = canvasSize.height.toFloat(),
                                            )
                                        })
                                        MapOverlayButton("−", onClick = {
                                            camera = OsmProjection.zoomCameraAround(
                                                camera = activeCamera,
                                                zoomFactor = 1f / 1.6f,
                                                focalX = canvasSize.width * 0.5f,
                                                focalY = canvasSize.height * 0.5f,
                                                widthPx = canvasSize.width.toFloat(),
                                                heightPx = canvasSize.height.toFloat(),
                                            )
                                        })
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        MapOverlayButton("Fit", onClick = {
                                            camera = OsmProjection.fitRouteCamera(
                                                points = gpsSamples.map { it.second },
                                                widthPx = canvasSize.width.toDouble(),
                                                heightPx = canvasSize.height.toDouble(),
                                            )
                                        })
                                        MapOverlayButton(if (darkMapStyle) "Light" else "Dark", onClick = {
                                            darkMapStyle = !darkMapStyle
                                        })
                                    }
                                }

                                // OpenStreetMap attribution
                                Surface(
                                    color = Color(0xC80B0E11),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
                                ) {
                                    Text(
                                        text = "© OpenStreetMap contributors",
                                        color = Color(0xFFB0BEC5),
                                        fontSize = 10.sp,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    val projectedPoints = remember(samples, canvasSize) {
                        projectTimelineTrace(samples, canvasSize)
                    }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF14191F), contentColor = Color(0xFFF2F5F7)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(8.dp)) {
                            Text(
                                "No GPS coordinates in trip — showing speed timeline trace",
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
                                }
                                val active = projectedPoints.minByOrNull { kotlin.math.abs(it.sampleIndex - selectedIdx) }
                                if (active != null) {
                                    drawCircle(Color.White, radius = 16f, center = active.offset, style = Stroke(width = 4f))
                                    drawCircle(sampleColor(samples[selectedIdx], colorMetric), radius = 10f, center = active.offset)
                                }
                            }
                        }
                    }
                }

                if (samples.isNotEmpty()) {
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
                                "%.5f, %.5f".format(Locale.US, s.gpsLat, s.gpsLon)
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
private fun MapOverlayButton(label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        modifier = Modifier
            .defaultMinSize(minWidth = 36.dp, minHeight = 30.dp)
            .background(Color(0xD80B0E11), RoundedCornerShape(8.dp)),
    ) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = CockpitColors.TextPrimary)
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

private fun projectTimelineTrace(samples: List<TripSample>, size: IntSize): List<ProjectedPoint> {
    if (samples.isEmpty() || size.width <= 0 || size.height <= 0) return emptyList()
    val w = size.width.toFloat()
    val h = size.height.toFloat()
    val pad = 28f
    val usableW = (w - pad * 2).coerceAtLeast(1f)
    val usableH = (h - pad * 2).coerceAtLeast(1f)
    val maxSpd = samples.maxOfOrNull { it.speedKmh ?: 0.0 }?.coerceAtLeast(30.0) ?: 100.0
    val denom = (samples.size - 1).coerceAtLeast(1).toFloat()
    return samples.mapIndexed { idx, s ->
        val x = pad + (idx / denom) * usableW
        val spd = (s.speedKmh ?: 0.0) / maxSpd
        val y = h - pad - spd.toFloat().coerceIn(0f, 1f) * usableH
        ProjectedPoint(idx, Offset(x, y))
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

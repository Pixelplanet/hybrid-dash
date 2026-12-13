package com.tomwi.hybriddash.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tomwi.hybriddash.R
import com.tomwi.hybriddash.core.domain.model.BrakeState
import com.tomwi.hybriddash.core.domain.model.BsfcBand
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import com.tomwi.hybriddash.core.domain.model.PowerMode
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

object CockpitColors {
    val Bg = Color(0xFF070A0E)
    val Surface = Color(0xFF0E131A)
    val SurfaceTop = Color(0xFF141C26)
    val SurfaceElevated = Color(0xFF151C25)
    val Track = Color(0xFF1B2430)
    val Border = Color(0xFF232E3B)
    val TextPrimary = Color(0xFFF3F6FA)
    val TextSecondary = Color(0xFF9AA7B6)
    val TextMuted = Color(0xFF647282)
    val Emerald = Color(0xFF00E676)
    val Cyan = Color(0xFF38BDF8)
    val Teal = Color(0xFF2DD4BF)
    val Amber = Color(0xFFFBBF24)
    val Orange = Color(0xFFFB923C)
    val Red = Color(0xFFFF5252)
    val ColdBlue = Color(0xFF60A5FA)
    val Purple = Color(0xFFC084FC)
}

enum class NavIconKind { DASH, HEALTH, TRIPS, CAPTURE, ADAPTER }

enum class SectionIconKind { FUEL, ELECTRICAL, EFFICIENCY, SPEED, ENGINE, HYBRID, BATTERY, CLIMATE }

@Composable
fun CockpitCard(
    modifier: Modifier = Modifier,
    accentBorder: Color? = null,
    contentPadding: Dp = 14.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = Color.Transparent,
        contentColor = CockpitColors.TextPrimary,
        border = BorderStroke(1.dp, accentBorder ?: CockpitColors.Border),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(CockpitColors.SurfaceTop, CockpitColors.Surface),
                    ),
                )
                .padding(contentPadding),
            content = content,
        )
    }
}

@Composable
fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val animColor by animateColorAsState(color, animationSpec = tween(140), label = "pillCol")
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(animColor.copy(alpha = 0.14f))
            .border(1.dp, animColor.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            color = animColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun SectionHeader(
    title: String,
    trailing: String? = null,
    modifier: Modifier = Modifier,
    icon: SectionIconKind? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) {
                SectionBadgeIcon(kind = icon, tint = CockpitColors.Cyan)
            }
            Text(
                text = title.uppercase(Locale.US),
                color = CockpitColors.TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
            )
        }
        if (trailing != null) {
            Text(
                text = trailing,
                color = CockpitColors.TextSecondary,
                fontSize = 11.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}

@Composable
private fun SectionBadgeIcon(kind: SectionIconKind, tint: Color) {
    Canvas(Modifier.size(13.dp)) {
        val w = size.width
        val h = size.height
        val sw = 1.4.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (kind) {
            SectionIconKind.FUEL -> {
                drawRoundRect(tint, Offset(w * 0.16f, h * 0.16f), Size(w * 0.50f, h * 0.70f), CornerRadius(2f, 2f), stroke)
                drawLine(tint, Offset(w * 0.25f, h * 0.42f), Offset(w * 0.56f, h * 0.42f), sw)
                val hose = Path().apply {
                    moveTo(w * 0.66f, h * 0.34f)
                    lineTo(w * 0.84f, h * 0.34f)
                    lineTo(w * 0.84f, h * 0.74f)
                }
                drawPath(hose, tint, style = stroke)
            }
            SectionIconKind.ELECTRICAL -> {
                val bolt = Path().apply {
                    moveTo(w * 0.56f, h * 0.10f)
                    lineTo(w * 0.26f, h * 0.54f)
                    lineTo(w * 0.48f, h * 0.54f)
                    lineTo(w * 0.40f, h * 0.90f)
                    lineTo(w * 0.74f, h * 0.44f)
                    lineTo(w * 0.52f, h * 0.44f)
                    close()
                }
                drawPath(bolt, tint)
            }
            SectionIconKind.EFFICIENCY -> {
                val leaf = Path().apply {
                    moveTo(w * 0.22f, h * 0.78f)
                    quadraticTo(w * 0.18f, h * 0.22f, w * 0.82f, h * 0.18f)
                    quadraticTo(w * 0.78f, h * 0.82f, w * 0.22f, h * 0.78f)
                    close()
                }
                drawPath(leaf, tint, style = stroke)
                drawLine(tint, Offset(w * 0.24f, h * 0.76f), Offset(w * 0.64f, h * 0.36f), sw)
            }
            SectionIconKind.SPEED -> {
                drawArc(tint, 150f, 240f, false, Offset(w * 0.12f, h * 0.15f), Size(w * 0.76f, h * 0.76f), style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.55f), Offset(w * 0.73f, h * 0.33f), sw)
            }
            SectionIconKind.ENGINE -> {
                drawRoundRect(tint, Offset(w * 0.16f, h * 0.28f), Size(w * 0.68f, h * 0.50f), CornerRadius(2f, 2f), stroke)
                drawLine(tint, Offset(w * 0.30f, h * 0.18f), Offset(w * 0.70f, h * 0.18f), sw)
                drawCircle(tint, w * 0.10f, Offset(w * 0.50f, h * 0.53f), style = stroke)
            }
            SectionIconKind.HYBRID -> {
                drawCircle(tint, w * 0.14f, Offset(w * 0.50f, h * 0.50f), style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.14f), Offset(w * 0.50f, h * 0.36f), sw)
                drawLine(tint, Offset(w * 0.20f, h * 0.76f), Offset(w * 0.38f, h * 0.58f), sw)
                drawLine(tint, Offset(w * 0.80f, h * 0.76f), Offset(w * 0.62f, h * 0.58f), sw)
            }
            SectionIconKind.BATTERY -> {
                drawRoundRect(tint, Offset(w * 0.14f, h * 0.28f), Size(w * 0.72f, h * 0.54f), CornerRadius(2f, 2f), stroke)
                drawLine(tint, Offset(w * 0.28f, h * 0.20f), Offset(w * 0.40f, h * 0.20f), sw)
                drawLine(tint, Offset(w * 0.60f, h * 0.20f), Offset(w * 0.72f, h * 0.20f), sw)
                drawLine(tint, Offset(w * 0.32f, h * 0.55f), Offset(w * 0.68f, h * 0.55f), sw)
            }
            SectionIconKind.CLIMATE -> {
                drawLine(tint, Offset(w * 0.50f, h * 0.14f), Offset(w * 0.50f, h * 0.86f), sw)
                drawLine(tint, Offset(w * 0.18f, h * 0.32f), Offset(w * 0.82f, h * 0.68f), sw)
                drawLine(tint, Offset(w * 0.18f, h * 0.68f), Offset(w * 0.82f, h * 0.32f), sw)
            }
        }
    }
}

@Composable
fun TabularMetric(
    label: String,
    value: String,
    unit: String = "",
    valueColor: Color = CockpitColors.TextPrimary,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            color = CockpitColors.TextMuted,
            fontSize = 11.sp,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                color = valueColor,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
            if (unit.isNotEmpty()) {
                Spacer(Modifier.width(3.dp))
                Text(
                    text = unit,
                    color = CockpitColors.TextSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(bottom = 2.dp),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun LinearMeterBar(
    fraction: Float,
    color: Color,
    modifier: Modifier = Modifier,
    reserveMarkerFraction: Float? = null,
    height: Dp = 7.dp,
) {
    val animFrac by animateFloatAsState(fraction.coerceIn(0f, 1f), animationSpec = tween(120), label = "meterFrac")
    val animColor by animateColorAsState(color, animationSpec = tween(120), label = "meterCol")
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(999.dp))
            .background(CockpitColors.Track),
    ) {
        if (animFrac > 0.005f) {
            drawRoundRect(
                color = animColor,
                topLeft = Offset.Zero,
                size = Size(size.width * animFrac, size.height),
                cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
            )
        }
        reserveMarkerFraction?.let { marker ->
            val mx = size.width * marker.coerceIn(0f, 1f)
            drawLine(
                color = CockpitColors.Amber.copy(alpha = 0.85f),
                start = Offset(mx, 0f),
                end = Offset(mx, size.height),
                strokeWidth = 2.dp.toPx(),
            )
        }
    }
}

@Composable
fun BidirectionalMeterBar(
    signedFraction: Float,
    positiveColor: Color,
    negativeColor: Color,
    modifier: Modifier = Modifier,
    height: Dp = 7.dp,
) {
    val animFrac by animateFloatAsState(signedFraction.coerceIn(-1f, 1f), animationSpec = tween(120), label = "biFrac")
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(999.dp))
            .background(CockpitColors.Track),
    ) {
        val mid = size.width * 0.5f
        if (animFrac >= 0.005f) {
            drawRect(
                color = positiveColor,
                topLeft = Offset(mid, 0f),
                size = Size(mid * animFrac, size.height),
            )
        } else if (animFrac <= -0.005f) {
            val w = mid * (-animFrac)
            drawRect(
                color = negativeColor,
                topLeft = Offset(mid - w, 0f),
                size = Size(w, size.height),
            )
        }
        drawLine(
            color = CockpitColors.TextSecondary.copy(alpha = 0.6f),
            start = Offset(mid, 0f),
            end = Offset(mid, size.height),
            strokeWidth = 1.5.dp.toPx(),
        )
    }
}

@Composable
fun ThermalMeterRow(
    label: String,
    valueText: String,
    fraction: Float,
    zoneColor: Color,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, color = CockpitColors.TextSecondary, fontSize = 13.sp, maxLines = 1)
                if (subtitle != null) {
                    Text(subtitle, color = CockpitColors.TextMuted, fontSize = 10.sp, maxLines = 1)
                }
            }
            Text(
                text = valueText,
                color = zoneColor,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
        }
        LinearMeterBar(fraction = fraction, color = zoneColor, height = 5.dp)
    }
}

@Composable
fun CockpitNavIcon(kind: NavIconKind, tint: Color) {
    Canvas(Modifier.size(22.dp)) {
        val w = size.width
        val h = size.height
        val sw = 1.8.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (kind) {
            NavIconKind.DASH -> {
                drawArc(
                    color = tint,
                    startAngle = 145f,
                    sweepAngle = 250f,
                    useCenter = false,
                    topLeft = Offset(w * 0.12f, h * 0.15f),
                    size = Size(w * 0.76f, h * 0.76f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.5f, h * 0.56f), Offset(w * 0.72f, h * 0.34f), sw)
                drawCircle(tint, radius = sw * 0.8f, center = Offset(w * 0.5f, h * 0.56f))
            }
            NavIconKind.HEALTH -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.12f, h * 0.16f),
                    size = Size(w * 0.76f, h * 0.68f),
                    cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
                    style = stroke,
                )
                val p = Path().apply {
                    moveTo(w * 0.22f, h * 0.52f)
                    lineTo(w * 0.36f, h * 0.52f)
                    lineTo(w * 0.45f, h * 0.33f)
                    lineTo(w * 0.56f, h * 0.68f)
                    lineTo(w * 0.65f, h * 0.52f)
                    lineTo(w * 0.78f, h * 0.52f)
                }
                drawPath(p, color = tint, style = stroke)
            }
            NavIconKind.TRIPS -> {
                val p = Path().apply {
                    moveTo(w * 0.24f, h * 0.72f)
                    cubicTo(w * 0.24f, h * 0.44f, w * 0.76f, h * 0.56f, w * 0.76f, h * 0.28f)
                }
                drawPath(p, color = tint, style = stroke)
                drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.24f, h * 0.74f))
                drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.76f, h * 0.26f), style = stroke)
            }
            NavIconKind.CAPTURE -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.14f, h * 0.18f),
                    size = Size(w * 0.72f, h * 0.64f),
                    cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
                    style = stroke,
                )
                val chevron = Path().apply {
                    moveTo(w * 0.30f, h * 0.38f)
                    lineTo(w * 0.45f, h * 0.50f)
                    lineTo(w * 0.30f, h * 0.62f)
                }
                drawPath(chevron, color = tint, style = stroke)
                drawLine(tint, Offset(w * 0.52f, h * 0.62f), Offset(w * 0.70f, h * 0.62f), sw)
            }
            NavIconKind.ADAPTER -> {
                drawCircle(tint, radius = w * 0.09f, center = Offset(w * 0.5f, h * 0.5f))
                drawArc(
                    color = tint,
                    startAngle = -55f,
                    sweepAngle = 110f,
                    useCenter = false,
                    topLeft = Offset(w * 0.28f, h * 0.28f),
                    size = Size(w * 0.44f, h * 0.44f),
                    style = stroke,
                )
                drawArc(
                    color = tint,
                    startAngle = 125f,
                    sweepAngle = 110f,
                    useCenter = false,
                    topLeft = Offset(w * 0.28f, h * 0.28f),
                    size = Size(w * 0.44f, h * 0.44f),
                    style = stroke,
                )
                drawArc(
                    color = tint,
                    startAngle = -55f,
                    sweepAngle = 110f,
                    useCenter = false,
                    topLeft = Offset(w * 0.12f, h * 0.12f),
                    size = Size(w * 0.76f, h * 0.76f),
                    style = stroke,
                )
                drawArc(
                    color = tint,
                    startAngle = 125f,
                    sweepAngle = 110f,
                    useCenter = false,
                    topLeft = Offset(w * 0.12f, h * 0.12f),
                    size = Size(w * 0.76f, h * 0.76f),
                    style = stroke,
                )
            }
        }
    }
}

@Composable
fun PowerFlowHeroCard(state: HybridTelemetryState) {
    val flow = state.powerFlow
    val modeColor by animateColorAsState(
        when (flow.mode) {
            PowerMode.EV, PowerMode.REGEN -> CockpitColors.Emerald
            PowerMode.HYBRID_ASSIST -> CockpitColors.Cyan
            PowerMode.ICE_CHARGE -> CockpitColors.Amber
            PowerMode.ICE_CRUISE -> CockpitColors.Teal
            PowerMode.IDLE -> CockpitColors.TextMuted
        },
        animationSpec = tween(120),
        label = "modeCol",
    )
    val iceColor by animateColorAsState(
        when (state.bsfcBand) {
            BsfcBand.OPTIMAL -> CockpitColors.Teal
            BsfcBand.GOOD -> CockpitColors.Amber
            BsfcBand.FAIR -> CockpitColors.Orange
            BsfcBand.POOR -> CockpitColors.Red
            null -> CockpitColors.TextMuted
        },
        animationSpec = tween(120),
        label = "iceCol",
    )
    val hvColor by animateColorAsState(
        if ((state.hvKw ?: 0.0) < -0.2) CockpitColors.Emerald else CockpitColors.Cyan,
        animationSpec = tween(120),
        label = "hvCol",
    )
    val socVal = state.socPct
    val socColor = when {
        socVal == null -> CockpitColors.TextMuted
        socVal < 40 -> CockpitColors.Red
        socVal < 45 -> CockpitColors.Amber
        socVal > 72 -> CockpitColors.Purple
        else -> CockpitColors.Emerald
    }
    val linkColor = when (state.link) {
        LinkState.LIVE -> CockpitColors.Emerald
        LinkState.CONNECTING -> CockpitColors.Amber
        else -> CockpitColors.Red
    }

    val socAnim by animateFloatAsState(((socVal ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f), animationSpec = tween(140), label = "socFill")
    val iceWheelsAlpha by animateFloatAsState(if (flow.iceToWheelsKw >= 0.3) 1f else 0f, animationSpec = tween(120), label = "iwA")
    val iceHvAlpha by animateFloatAsState(if (flow.iceToHvKw >= 0.3) 1f else 0f, animationSpec = tween(120), label = "ihA")
    val hvWheelsAlpha by animateFloatAsState(if (flow.hvToWheelsKw >= 0.3) 1f else 0f, animationSpec = tween(120), label = "hwA")
    val wheelsHvAlpha by animateFloatAsState(if (flow.wheelsToHvKw >= 0.3) 1f else 0f, animationSpec = tween(120), label = "whA")

    // Smooth 60 fps motion for spinning crank, wheel spokes, and streaming energy pulses
    val curRpm by rememberUpdatedState(state.iceRpm ?: 0.0)
    val curSpeed by rememberUpdatedState(state.speedKmh ?: 0.0)
    val curActiveKw by rememberUpdatedState(flow.iceToWheelsKw + flow.iceToHvKw + flow.hvToWheelsKw + flow.wheelsToHvKw)
    var flowPhase by remember { mutableFloatStateOf(0f) }
    var wheelAngleDeg by remember { mutableFloatStateOf(0f) }
    var crankAngleDeg by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        var lastNs = 0L
        while (true) {
            withFrameNanos { ns ->
                if (lastNs != 0L) {
                    val dt = ((ns - lastNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    if (curActiveKw >= 0.3) {
                        val pulseRate = (0.55f + (curActiveKw / 55.0).toFloat().coerceIn(0f, 1.3f))
                        flowPhase = (flowPhase + dt * pulseRate) % 1f
                    }
                    if (curSpeed > 0.5) {
                        wheelAngleDeg = (wheelAngleDeg + dt * (curSpeed.toFloat() * 4.5f).coerceAtMost(480f)) % 360f
                    }
                    if (curRpm > 50.0) {
                        crankAngleDeg = (crankAngleDeg + dt * (curRpm.toFloat() * 0.22f).coerceAtMost(640f)) % 360f
                    }
                }
                lastNs = ns
            }
        }
    }

    val titlePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
    }
    val numPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            fontFeatureSettings = "tnum"
        }
    }

    CockpitCard(accentBorder = modeColor.copy(alpha = 0.35f)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(flow.mode.label, modeColor)
                Text(
                    text = if (flow.mode == PowerMode.IDLE && state.iceKw == null && state.hvKw == null) {
                        "-- kW"
                    } else {
                        "%+.1f kW".format(Locale.US, flow.totalWheelKw)
                    },
                    color = CockpitColors.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
                if (state.hvBattery.dischargeLimited) {
                    StatusPill("ASSIST LIMITED", CockpitColors.Amber)
                } else if (state.hvBattery.chargeLimited) {
                    StatusPill("REGEN LIMITED", CockpitColors.Amber)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                state.warmup?.let { w ->
                    StatusPill(w.label, if (w.ordinal >= 4) CockpitColors.Emerald else CockpitColors.Amber)
                }
                Box(Modifier.size(8.dp).clip(CircleShape).background(linkColor))
                Text(
                    "${"%.1f".format(Locale.US, state.requestsPerSecond)}/s",
                    color = CockpitColors.TextMuted,
                    fontSize = 11.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        val iceRunning = (state.iceRpm ?: 0.0) > 50.0
        val hvActive = kotlin.math.abs(state.hvKw ?: 0.0) >= 0.3
        val engineVisualAlpha by animateFloatAsState(if (iceRunning) 1f else 0.48f, animationSpec = tween(280), label = "engAlpha")
        val batteryVisualAlpha by animateFloatAsState(if (hvActive) 1f else 0.78f, animationSpec = tween(280), label = "batAlpha")
        val enginePulseScale = if (iceRunning) {
            1f + 0.025f * sin((crankAngleDeg * PI / 180.0)).toFloat()
        } else {
            1f
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(222.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF101924), Color(0xFF080B10)),
                    ),
                )
                .border(1.dp, CockpitColors.Border.copy(alpha = 0.65f), RoundedCornerShape(14.dp)),
        ) {
            val density = LocalDensity.current
            val wPx = with(density) { maxWidth.toPx() }
            val hPx = with(density) { maxHeight.toPx() }
            val nodePx = minOf(wPx * 0.23f, hPx * 0.34f).coerceIn(120f, 185f)
            val nodeDp = with(density) { nodePx.toDp() }
            val halfNodePx = nodePx * 0.5f

            val iceCenter = Offset(wPx * 0.17f, hPx * 0.28f)
            val wheelCenter = Offset(wPx * 0.83f, hPx * 0.28f)
            val hvCenter = Offset(wPx * 0.50f, hPx * 0.70f)

            // 1) Background subtle Corolla Hybrid wireframe silhouette
            Image(
                painter = painterResource(R.drawable.bg_corolla_chassis),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                alpha = 0.24f,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )

            // 2) Midground: Straight power conduits, soft radial halos, caliper ring, and HV SOC bar
            val barW = nodePx * 0.96f
            val barH = with(density) { 4.5.dp.toPx() }
            val barTop = hvCenter.y + halfNodePx * 0.78f
            val barLeft = hvCenter.x - barW * 0.5f

            val (iwStart, iwEnd) = trimSegment(iceCenter, wheelCenter, halfNodePx * 1.05f, halfNodePx * 1.05f)
            val (ihStart, ihEnd) = trimSegment(iceCenter, hvCenter, halfNodePx * 1.06f, halfNodePx * 1.12f)
            val (hwStart, hwEnd) = trimSegment(hvCenter, wheelCenter, halfNodePx * 1.12f, halfNodePx * 1.04f)

            Canvas(modifier = Modifier.fillMaxSize()) {
                // Passive dim straight rails
                drawStraightRail(iwStart, iwEnd)
                drawStraightRail(ihStart, ihEnd)
                drawStraightRail(hwStart, hwEnd)

                // Soft radial status halos behind hardware renders (fading cleanly to transparent)
                if (iceRunning) {
                    val engHaloR = halfNodePx * 1.35f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(iceColor.copy(alpha = 0.28f), Color.Transparent),
                            center = iceCenter,
                            radius = engHaloR,
                        ),
                        radius = engHaloR,
                        center = iceCenter,
                    )
                    drawArc(
                        color = iceColor.copy(alpha = 0.55f),
                        startAngle = crankAngleDeg,
                        sweepAngle = 220f,
                        useCenter = false,
                        topLeft = Offset(iceCenter.x - halfNodePx * 1.06f, iceCenter.y - halfNodePx * 1.06f),
                        size = Size(halfNodePx * 2.12f, halfNodePx * 2.12f),
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                    )
                }

                val brakeCol = when (state.brake) {
                    BrakeState.NONE -> Color.Transparent
                    BrakeState.REGEN -> CockpitColors.Emerald
                    BrakeState.FRICTION -> CockpitColors.Red
                }
                if (state.brake != BrakeState.NONE) {
                    val whlHaloR = halfNodePx * 1.32f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(brakeCol.copy(alpha = 0.28f), Color.Transparent),
                            center = wheelCenter,
                            radius = whlHaloR,
                        ),
                        radius = whlHaloR,
                        center = wheelCenter,
                    )
                    val caliperR = halfNodePx * 1.06f
                    drawArc(
                        color = brakeCol,
                        startAngle = 140f,
                        sweepAngle = 80f,
                        useCenter = false,
                        topLeft = Offset(wheelCenter.x - caliperR, wheelCenter.y - caliperR),
                        size = Size(caliperR * 2f, caliperR * 2f),
                        style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round),
                    )
                }

                if (hvActive || state.hvBattery.dischargeLimited || state.hvBattery.chargeLimited) {
                    val hvHaloR = halfNodePx * 1.38f
                    val haloCol = if (state.hvBattery.dischargeLimited || state.hvBattery.chargeLimited) CockpitColors.Amber else hvColor
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(haloCol.copy(alpha = 0.28f), Color.Transparent),
                            center = hvCenter,
                            radius = hvHaloR,
                        ),
                        radius = hvHaloR,
                        center = hvCenter,
                    )
                }

                // Active animated luminous straight conduits
                if (iceWheelsAlpha > 0.02f) {
                    drawAnimatedStraightConduit(
                        start = iwStart, end = iwEnd,
                        kw = flow.iceToWheelsKw, color = iceColor,
                        alpha = iceWheelsAlpha, phase = flowPhase, paint = numPaint,
                    )
                }
                if (iceHvAlpha > 0.02f) {
                    drawAnimatedStraightConduit(
                        start = ihStart, end = ihEnd,
                        kw = flow.iceToHvKw, color = CockpitColors.Cyan,
                        alpha = iceHvAlpha, phase = flowPhase, paint = numPaint,
                    )
                }
                if (hvWheelsAlpha > 0.02f) {
                    drawAnimatedStraightConduit(
                        start = hwStart, end = hwEnd,
                        kw = flow.hvToWheelsKw, color = CockpitColors.Cyan,
                        alpha = hvWheelsAlpha, phase = flowPhase, paint = numPaint,
                    )
                }
                if (wheelsHvAlpha > 0.02f) {
                    drawAnimatedStraightConduit(
                        start = hwEnd, end = hwStart,
                        kw = flow.wheelsToHvKw, color = CockpitColors.Emerald,
                        alpha = wheelsHvAlpha, phase = flowPhase, paint = numPaint,
                    )
                }

                // Compact live SOC bar beneath the HV battery artwork
                drawRoundRect(
                    color = CockpitColors.Track,
                    topLeft = Offset(barLeft, barTop),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barH * 0.5f, barH * 0.5f),
                )
                drawRoundRect(
                    color = socColor,
                    topLeft = Offset(barLeft, barTop),
                    size = Size(barW * socAnim.coerceIn(0.04f, 1f), barH),
                    cornerRadius = CornerRadius(barH * 0.5f, barH * 0.5f),
                )
            }

            // 3) Middle-top: Studio hardware cutouts with live speed & RPM motion
            Image(
                painter = painterResource(R.drawable.ic_hw_engine),
                contentDescription = "Engine",
                contentScale = ContentScale.Fit,
                alpha = engineVisualAlpha,
                modifier = Modifier
                    .size(nodeDp)
                    .offset {
                        IntOffset(
                            (iceCenter.x - halfNodePx).roundToInt(),
                            (iceCenter.y - halfNodePx).roundToInt(),
                        )
                    }
                    .graphicsLayer {
                        scaleX = enginePulseScale
                        scaleY = enginePulseScale
                    },
            )

            Image(
                painter = painterResource(R.drawable.ic_hw_wheel),
                contentDescription = "Wheels",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(nodeDp * 0.90f)
                    .offset {
                        val wheelHalf = halfNodePx * 0.90f
                        IntOffset(
                            (wheelCenter.x - wheelHalf).roundToInt(),
                            (wheelCenter.y - wheelHalf).roundToInt(),
                        )
                    }
                    .graphicsLayer {
                        rotationZ = wheelAngleDeg
                    },
            )

            Image(
                painter = painterResource(R.drawable.ic_hw_battery),
                contentDescription = "HV Battery",
                contentScale = ContentScale.Fit,
                alpha = batteryVisualAlpha,
                modifier = Modifier
                    .size(width = nodeDp * 1.06f, height = nodeDp * 0.88f)
                    .offset {
                        IntOffset(
                            (hvCenter.x - halfNodePx * 1.06f).roundToInt(),
                            (hvCenter.y - halfNodePx * 0.88f).roundToInt(),
                        )
                    },
            )

            // 4) Top-most foreground layer: Telemetry labels always rendered in front of lines and artwork
            Canvas(modifier = Modifier.fillMaxSize()) {
                val subSize = 10.sp.toPx()
                val valSize = 12.5.sp.toPx()
                titlePaint.textSize = subSize
                numPaint.textSize = valSize

                val iceLabelY = iceCenter.y + halfNodePx * 1.06f + subSize
                titlePaint.color = CockpitColors.TextMuted.toArgb()
                drawContext.canvas.nativeCanvas.drawText(
                    if (iceRunning) "ENGINE · %.0f rpm".format(Locale.US, state.iceRpm) else "ENGINE",
                    iceCenter.x, iceLabelY, titlePaint,
                )
                numPaint.color = (if (iceRunning) iceColor else CockpitColors.TextMuted).toArgb()
                drawContext.canvas.nativeCanvas.drawText(
                    if (iceRunning) "%.1f kW".format(Locale.US, state.iceKw ?: 0.0) else "OFF",
                    iceCenter.x, iceLabelY + valSize * 1.12f, numPaint,
                )

                val wheelLabelY = wheelCenter.y + halfNodePx * 1.06f + subSize
                titlePaint.color = CockpitColors.TextMuted.toArgb()
                drawContext.canvas.nativeCanvas.drawText("WHEELS", wheelCenter.x, wheelLabelY, titlePaint)
                numPaint.color = CockpitColors.TextPrimary.toArgb()
                drawContext.canvas.nativeCanvas.drawText(
                    state.speedKmh?.let { "%.0f km/h".format(Locale.US, it) } ?: "-- km/h",
                    wheelCenter.x, wheelLabelY + valSize * 1.12f, numPaint,
                )

                val hvLabelY = barTop + barH + subSize + 3.dp.toPx()
                titlePaint.color = CockpitColors.TextMuted.toArgb()
                drawContext.canvas.nativeCanvas.drawText(
                    "HV PACK · ${socVal?.let { "%.0f%%".format(Locale.US, it) } ?: "--%"}",
                    hvCenter.x, hvLabelY, titlePaint,
                )
                numPaint.color = hvColor.toArgb()
                drawContext.canvas.nativeCanvas.drawText(
                    state.hvKw?.let { "%+.1f kW".format(Locale.US, it) } ?: "-- kW",
                    hvCenter.x, hvLabelY + valSize * 1.12f, numPaint,
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        HvPowerLimitEnvelope(
            hvKw = state.hvKw,
            winKw = state.hvBattery.maxChargeKw,
            woutKw = state.hvBattery.maxDischargeKw,
            dischargeLimited = state.hvBattery.dischargeLimited,
            chargeLimited = state.hvBattery.chargeLimited,
        )

        if (state.hvBattery.maxChargeKw != null || state.hvBattery.maxDischargeKw != null) {
            Spacer(Modifier.height(8.dp))
        }

        // Compact Brake Coach footer bar (all power & SOC values live on the Power Flow graphic above)
        val brakeCol = when (state.brake) {
            BrakeState.NONE -> CockpitColors.TextMuted
            BrakeState.REGEN -> CockpitColors.Emerald
            BrakeState.FRICTION -> CockpitColors.Red
        }
        val brakeLabel = when (state.brake) {
            BrakeState.NONE -> "COAST"
            BrakeState.REGEN -> "REGEN"
            BrakeState.FRICTION -> "FRICTION"
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "BRAKE COACH",
                color = CockpitColors.TextMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.0.sp,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusPill(brakeLabel, brakeCol)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (i in 0 until 5) {
                        val ev = state.brakeHistory.getOrNull(state.brakeHistory.size - 5 + i)
                        val pipCol = when {
                            ev == null -> CockpitColors.Track
                            ev.regenShare >= 0.9 -> CockpitColors.Emerald
                            ev.regenShare >= 0.6 -> CockpitColors.Amber
                            else -> CockpitColors.Red
                        }
                        Box(
                            Modifier
                                .width(12.dp)
                                .height(6.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(pipCol),
                        )
                    }
                }
            }
        }
    }
}

private fun trimSegment(
    a: Offset,
    b: Offset,
    trimStart: Float,
    trimEnd: Float,
): Pair<Offset, Offset> {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val len = hypot(dx, dy).coerceAtLeast(1f)
    val ux = dx / len
    val uy = dy / len
    return Offset(a.x + ux * trimStart, a.y + uy * trimStart) to
        Offset(b.x - ux * trimEnd, b.y - uy * trimEnd)
}

private fun lerpPoint(a: Offset, b: Offset, t: Float): Offset =
    Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)

private fun DrawScope.drawStraightRail(start: Offset, end: Offset) {
    drawLine(
        color = CockpitColors.Border.copy(alpha = 0.55f),
        start = start,
        end = end,
        strokeWidth = 1.6.dp.toPx(),
        cap = StrokeCap.Round,
    )
}

private fun DrawScope.drawAnimatedStraightConduit(
    start: Offset,
    end: Offset,
    kw: Double,
    color: Color,
    alpha: Float,
    phase: Float,
    paint: Paint,
) {
    val baseW = (2.2f + (kw / 20.0).toFloat().coerceIn(0f, 2.8f)).dp.toPx()

    // Soft outer glow + sharp inner straight conduit
    drawLine(color.copy(alpha = 0.22f * alpha), start, end, baseW * 2.4f, cap = StrokeCap.Round)
    drawLine(color.copy(alpha = 0.85f * alpha), start, end, baseW, cap = StrokeCap.Round)

    val dirAngle = atan2((end.y - start.y).toDouble(), (end.x - start.x).toDouble())

    // 3 streaming energy pulses moving along the straight segment from start -> end
    for (i in 0 until 3) {
        val t = (phase + i / 3f) % 1f
        val pt = lerpPoint(start, end, t)
        val pulseAlpha = (sin(t * PI).toFloat().coerceIn(0.2f, 1f)) * alpha
        drawCircle(
            color = color.copy(alpha = 0.45f * pulseAlpha),
            radius = baseW * 1.55f,
            center = pt,
        )
        drawCircle(
            color = CockpitColors.TextPrimary.copy(alpha = 0.95f * pulseAlpha),
            radius = baseW * 0.72f,
            center = pt,
        )
    }

    // Directional arrowhead near t=0.84 so flow direction is unmistakable
    val tip = lerpPoint(start, end, 0.84f)
    val head = baseW * 2.5f
    val wing = 0.52
    val arrow = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(tip.x - (head * cos(dirAngle - wing)).toFloat(), tip.y - (head * sin(dirAngle - wing)).toFloat())
        lineTo(tip.x - (head * cos(dirAngle + wing)).toFloat(), tip.y - (head * sin(dirAngle + wing)).toFloat())
        close()
    }
    drawPath(arrow, color.copy(alpha = alpha))

    // Pill badge at segment midpoint
    val mid = lerpPoint(start, end, 0.5f)
    val label = "%.1f kW".format(Locale.US, kw)
    paint.textSize = 10.sp.toPx()
    val textW = paint.measureText(label)
    val pillW = textW + 10.dp.toPx()
    val pillH = 17.dp.toPx()
    val pillTopLeft = Offset(mid.x - pillW * 0.5f, mid.y - pillH * 0.5f)
    drawRoundRect(
        color = CockpitColors.Bg.copy(alpha = 0.95f * alpha),
        topLeft = pillTopLeft,
        size = Size(pillW, pillH),
        cornerRadius = CornerRadius(pillH * 0.5f, pillH * 0.5f),
    )
    drawRoundRect(
        color = color.copy(alpha = 0.75f * alpha),
        topLeft = pillTopLeft,
        size = Size(pillW, pillH),
        cornerRadius = CornerRadius(pillH * 0.5f, pillH * 0.5f),
        style = Stroke(1.dp.toPx()),
    )
    paint.color = color.copy(alpha = alpha).toArgb()
    drawContext.canvas.nativeCanvas.drawText(label, mid.x, mid.y + paint.textSize * 0.35f, paint)
}

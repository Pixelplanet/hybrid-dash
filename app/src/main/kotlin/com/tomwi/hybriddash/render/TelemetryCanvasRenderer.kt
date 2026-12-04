package com.tomwi.hybriddash.render

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import com.tomwi.hybriddash.core.domain.model.BrakeEvent
import com.tomwi.hybriddash.core.domain.model.BrakeState
import com.tomwi.hybriddash.core.domain.model.BsfcBand
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import com.tomwi.hybriddash.core.domain.model.PowerMode
import com.tomwi.hybriddash.obd.DriveHeroMode
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

enum class DashView { DRIVE, THERMAL }

enum class LayoutMode { WIDE, COMPACT }

/** Draws the dashboard on a plain [Canvas], shared by the Android Auto surface and the phone preview. */
class TelemetryCanvasRenderer {
    private class Palette(
        val background: Int,
        val panel: Int,
        val elevated: Int,
        val border: Int,
        val text: Int,
        val dim: Int,
    )

    private data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    private val night = Palette(
        background = 0xFF070A0E.toInt(),
        panel = 0xFF10161E.toInt(),
        elevated = 0xFF161F2A.toInt(),
        border = 0xFF232E3B.toInt(),
        text = 0xFFF3F6FA.toInt(),
        dim = 0xFF7D8B99.toInt(),
    )
    private val day = Palette(
        background = 0xFFF2F5F8.toInt(),
        panel = 0xFFE2E8F0.toInt(),
        elevated = 0xFFFFFFFF.toInt(),
        border = 0xFFCBD5E1.toInt(),
        text = 0xFF0F172A.toInt(),
        dim = 0xFF475569.toInt(),
    )

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        fontFeatureSettings = "tnum"
    }
    private val rect = RectF()
    private val arrowPath = Path()

    fun draw(
        canvas: Canvas,
        area: Rect,
        state: HybridTelemetryState,
        view: DashView,
        dark: Boolean,
        heroMode: DriveHeroMode = DriveHeroMode.POWER_FLOW,
    ) {
        drawInBounds(
            canvas = canvas,
            left = area.left.toFloat(),
            top = area.top.toFloat(),
            right = area.right.toFloat(),
            bottom = area.bottom.toFloat(),
            state = state,
            view = view,
            dark = dark,
            heroMode = heroMode,
        )
    }

    /** Primitive-bounds entry point so both Android surfaces and JVM tests execute full layout logic. */
    internal fun drawInBounds(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        state: HybridTelemetryState,
        view: DashView,
        dark: Boolean,
        heroMode: DriveHeroMode = DriveHeroMode.POWER_FLOW,
    ) {
        val width = right - left
        val height = bottom - top
        val p = if (dark) night else day
        canvas.drawColor(p.background)
        if (width < 100f || height < 100f) return

        val pad = minOf(width, height) * 0.04f
        val strip = height * 0.13f
        val body = Box(left + pad, top + pad, right - pad, bottom - strip - pad)
        val mode = chooseLayout(width, height)
        when (view) {
            DashView.DRIVE -> if (mode == LayoutMode.COMPACT) {
                drawDriveCompact(canvas, body, state, p, heroMode)
            } else {
                drawDriveWide(canvas, body, state, p, heroMode)
            }
            DashView.THERMAL -> if (mode == LayoutMode.COMPACT) {
                drawThermalCompact(canvas, body, state, p)
            } else {
                drawThermalWide(canvas, body, state, p)
            }
        }
        drawStrip(canvas, Box(body.left, bottom - strip, body.right, bottom - pad * 0.4f), state, p, compact = mode == LayoutMode.COMPACT)
    }

    private fun drawDriveWide(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette, heroMode: DriveHeroMode) {
        val h = b.height
        val barTop = b.top + h * 0.12f
        val barBottom = b.bottom - h * 0.14f
        val barW = b.width * 0.068f
        val gap = b.width * 0.042f

        val iceX = b.left + gap / 2
        labeledPowerBar(c, "ICE", num(s.iceKw, 0, "kW"), iceX, barTop, barW, barBottom, 0f, ((s.iceKw ?: 0.0) / ICE_MAX_KW).toFloat(), iceColor(s, p), b.top + h * 0.08f, b.bottom, h * 0.065f, h * 0.072f, p, zeroLine = false)

        val hvX = iceX + barW + gap
        val hv = ((s.hvKw ?: 0.0) / HV_MAX_KW).toFloat().coerceIn(-1f, 1f)
        labeledPowerBar(c, "HV", num(s.hvKw, 0, "kW"), hvX, barTop, barW, barBottom, 0.5f, 0.5f + hv / 2, hvColor(hv), b.top + h * 0.08f, b.bottom, h * 0.065f, h * 0.072f, p, zeroLine = true)

        val socX = b.right - gap / 2 - barW
        labeledPowerBar(c, "SOC", num(s.socPct, 0, "%"), socX, barTop, barW, barBottom, 0f, ((s.socPct ?: 0.0) / 100.0).toFloat(), socColor(s.socPct, p), b.top + h * 0.08f, b.bottom, h * 0.065f, h * 0.072f, p, zeroLine = false)

        val brakeW = barW * 2.15f
        val brakeX = socX - gap - brakeW
        drawBrakeColumn(c, brakeX, b.top, brakeW, barTop, barBottom, h, s, p)

        val centerLeft = hvX + barW + gap * 0.5f
        val centerRight = brakeX - gap * 0.5f
        val centerBox = Box(centerLeft, b.top, centerRight.coerceAtLeast(centerLeft + 140f), b.bottom)
        when (heroMode) {
            DriveHeroMode.POWER_FLOW -> drawPowerFlowCenter(c, centerBox, s, p, compact = false)
            DriveHeroMode.ECONOMY -> drawEconomyHero(c, centerBox.centerX, b.top, h, centerBox.width, s, p)
            DriveHeroMode.EFFICIENCY -> drawEfficiencyHero(c, centerBox.centerX, b.top, h, centerBox.width, s, p)
        }
    }

    private fun drawBrakeColumn(c: Canvas, brakeX: Float, top: Float, brakeW: Float, barTop: Float, barBottom: Float, h: Float, s: HybridTelemetryState, p: Palette) {
        val cx = brakeX + brakeW * 0.5f
        val cy = barTop + h * 0.17f
        val r = h * 0.125f
        val col = brakeColor(s.brake, p)
        label(c, "BRAKE", cx, top + h * 0.08f, h * 0.065f, p.dim)
        if (s.brake != BrakeState.NONE) {
            fill.color = withAlpha(col, 48)
            c.drawCircle(cx, cy, r * 1.25f, fill)
        }
        fill.color = col
        c.drawCircle(cx, cy, r, fill)
        stroke.color = p.border
        stroke.strokeWidth = 1.5f
        c.drawCircle(cx, cy, r, stroke)
        drawBrakePips(c, brakeX, barBottom - h * 0.28f, brakeW, barBottom, s.brakeHistory, p)
    }

    private fun drawPowerFlowCenter(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette, compact: Boolean) {
        val h = b.height
        val w = b.width
        val flow = s.powerFlow
        val modeColor = modeColor(flow.mode, p)

        val wheelText = if (flow.mode == PowerMode.IDLE && s.iceKw == null && s.hvKw == null) {
            "--"
        } else {
            "%+.1f kW".format(Locale.US, flow.totalWheelKw)
        }
        val pillTxt = "${flow.mode.label} · $wheelText"
        val pillSize = minOf(h * (if (compact) 0.10f else 0.075f), w * 0.078f)
        drawPill(c, b.centerX, b.top + h * (if (compact) 0.085f else 0.07f), pillTxt, pillSize, modeColor, p)

        val nodeW = (w * 0.34f).coerceIn(76f, 160f)
        val nodeH = (h * (if (compact) 0.29f else 0.26f)).coerceIn(38f, 86f)
        val topY = b.top + h * (if (compact) 0.19f else 0.17f)
        val iceBox = Box(b.left + w * 0.025f, topY, b.left + w * 0.025f + nodeW, topY + nodeH)
        val wheelsBox = Box(b.right - w * 0.025f - nodeW, topY, b.right - w * 0.025f, topY + nodeH)
        val hvTop = b.top + h * (if (compact) 0.54f else 0.53f)
        val hvBox = Box(b.centerX - nodeW * 0.56f, hvTop, b.centerX + nodeW * 0.56f, hvTop + nodeH)

        val baseStroke = (minOf(w, h) * 0.013f).coerceIn(2.2f, 4.8f)
        val badgeSize = minOf(h * (if (compact) 0.082f else 0.062f), w * 0.058f)

        if (flow.iceToWheelsKw >= 0.3) {
            val y = iceBox.centerY
            val col = iceColor(s, p)
            val sw = baseStroke + (flow.iceToWheelsKw / 25.0).toFloat().coerceIn(0f, 3f)
            drawGlowArrow(c, iceBox.right + 4f, y, wheelsBox.left - 4f, y, col, sw)
            drawPill(c, (iceBox.right + wheelsBox.left) * 0.5f, y, "%.1f".format(Locale.US, flow.iceToWheelsKw), badgeSize, col, p)
        }
        if (flow.iceToHvKw >= 0.3) {
            val sx = iceBox.centerX + nodeW * 0.16f
            val sy = iceBox.bottom + 3f
            val ex = hvBox.left + hvBox.width * 0.22f
            val ey = hvBox.top - 3f
            val sw = baseStroke + (flow.iceToHvKw / 15.0).toFloat().coerceIn(0f, 2.5f)
            drawGlowArrow(c, sx, sy, ex, ey, AQUA, sw)
            drawPill(c, (sx + ex) * 0.5f, (sy + ey) * 0.5f, "%.1f".format(Locale.US, flow.iceToHvKw), badgeSize, AQUA, p)
        }
        if (flow.hvToWheelsKw >= 0.3) {
            val sx = hvBox.right - hvBox.width * 0.22f
            val sy = hvBox.top - 3f
            val ex = wheelsBox.centerX - nodeW * 0.16f
            val ey = wheelsBox.bottom + 3f
            val sw = baseStroke + (flow.hvToWheelsKw / 15.0).toFloat().coerceIn(0f, 2.5f)
            drawGlowArrow(c, sx, sy, ex, ey, AQUA, sw)
            drawPill(c, (sx + ex) * 0.5f, (sy + ey) * 0.5f, "%.1f".format(Locale.US, flow.hvToWheelsKw), badgeSize, AQUA, p)
        } else if (flow.wheelsToHvKw >= 0.3) {
            val sx = wheelsBox.centerX - nodeW * 0.16f
            val sy = wheelsBox.bottom + 3f
            val ex = hvBox.right - hvBox.width * 0.22f
            val ey = hvBox.top - 3f
            val sw = baseStroke + (flow.wheelsToHvKw / 15.0).toFloat().coerceIn(0f, 2.5f)
            drawGlowArrow(c, sx, sy, ex, ey, GREEN, sw)
            drawPill(c, (sx + ex) * 0.5f, (sy + ey) * 0.5f, "%.1f".format(Locale.US, flow.wheelsToHvKw), badgeSize, GREEN, p)
        }

        val iceVal = if ((s.iceRpm ?: 0.0) > 50) num(s.iceKw, 1, "kW") else "OFF"
        val iceAccent = if ((s.iceRpm ?: 0.0) > 50) iceColor(s, p) else p.dim
        drawFlowNode(c, iceBox, "ICE", iceVal, iceAccent, p)

        val spdVal = s.speedKmh?.let { "%.0f km/h".format(Locale.US, it) } ?: "-- km/h"
        drawFlowNode(c, wheelsBox, "WHEELS", spdVal, p.text, p)

        val hb = s.hvBattery
        val hvLimited = hb.dischargeLimited || hb.chargeLimited
        val hvSub = s.hvKw?.let { "%+.1f kW".format(Locale.US, it) } ?: "-- kW"
        val hvAccent = when {
            hvLimited -> YELLOW
            (s.hvKw ?: 0.0) < -0.3 -> GREEN
            else -> AQUA
        }
        val hvTitle = if (hvLimited) "HV ${num(s.socPct, 0, "%")} · LIM" else "HV ${num(s.socPct, 0, "%")}"
        drawFlowNode(c, hvBox, hvTitle, hvSub, hvAccent, p)

        val rpmText = when {
            s.evMode -> "EV"
            (s.iceRpm ?: 0.0) > 50 -> "%.0f rpm".format(Locale.US, s.iceRpm)
            else -> "ICE off"
        }
        val warm = s.warmup?.label ?: "--"
        val bottomText = if (compact) "$rpmText · $warm" else "$rpmText · $warm · ${num(s.fuelLevelL, 1, "L")}"
        val bottomColor = if (s.warmup != null && s.warmup!!.ordinal >= 4) GREEN else p.dim
        label(
            c,
            bottomText,
            b.centerX,
            b.bottom - (if (compact) h * 0.03f else 0f),
            minOf(h * (if (compact) 0.095f else 0.074f), w * 0.068f),
            bottomColor,
        )
    }

    private fun drawFlowNode(c: Canvas, box: Box, title: String, value: String, accent: Int, p: Palette) {
        val radius = minOf(box.width, box.height) * 0.20f
        fill.color = p.elevated
        rect.set(box.left, box.top, box.right, box.bottom)
        c.drawRoundRect(rect, radius, radius, fill)

        stroke.color = withAlpha(accent, 145)
        stroke.strokeWidth = 1.6f
        c.drawRoundRect(rect, radius, radius, stroke)

        // Top accent bar
        fill.color = accent
        rect.set(box.left + box.width * 0.20f, box.top, box.right - box.width * 0.20f, box.top + 3.2f)
        c.drawRoundRect(rect, 2f, 2f, fill)

        // Recognizable minimalist hardware glyph on the left side of the node
        val glyphSize = minOf(box.height * 0.44f, box.width * 0.22f)
        val gx = box.left + glyphSize * 0.85f
        val gy = box.centerY + 1f
        when {
            title == "ICE" -> drawMiniEngineGlyph(c, gx, gy, glyphSize, accent)
            title == "WHEELS" -> drawMiniWheelGlyph(c, gx, gy, glyphSize, accent)
            else -> drawMiniBatteryGlyph(c, gx, gy, glyphSize, accent)
        }

        val textCx = box.left + glyphSize * 1.45f + (box.width - glyphSize * 1.45f) * 0.5f
        val availW = (box.width - glyphSize * 1.55f).coerceAtLeast(36f)
        val titleSize = minOf(box.height * 0.25f, availW * 0.19f)
        val valSize = minOf(box.height * 0.33f, availW * 0.24f)
        label(c, title, textCx, box.top + box.height * 0.42f, titleSize, p.dim)
        label(c, value, textCx, box.top + box.height * 0.80f, valSize, accent)
    }

    private fun drawMiniEngineGlyph(c: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        val w = size * 0.95f
        val h = size * 0.72f
        stroke.color = color
        stroke.strokeWidth = 1.6f
        rect.set(cx - w * 0.45f, cy - h * 0.25f, cx + w * 0.45f, cy + h * 0.45f)
        c.drawRoundRect(rect, 3f, 3f, stroke)
        rect.set(cx - w * 0.28f, cy - h * 0.50f, cx + w * 0.28f, cy - h * 0.25f)
        c.drawRoundRect(rect, 2f, 2f, stroke)
        c.drawCircle(cx, cy + h * 0.10f, h * 0.17f, stroke)
    }

    private fun drawMiniWheelGlyph(c: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        val r = size * 0.46f
        stroke.color = color
        stroke.strokeWidth = 2.0f
        c.drawCircle(cx, cy, r, stroke)
        stroke.strokeWidth = 1.2f
        c.drawCircle(cx, cy, r * 0.55f, stroke)
        c.drawLine(cx - r * 0.52f, cy, cx + r * 0.52f, cy, stroke)
        c.drawLine(cx, cy - r * 0.52f, cx, cy + r * 0.52f, stroke)
    }

    private fun drawMiniBatteryGlyph(c: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        val w = size * 0.95f
        val h = size * 0.62f
        stroke.color = color
        stroke.strokeWidth = 1.6f
        rect.set(cx - w * 0.48f, cy - h * 0.40f, cx + w * 0.48f, cy + h * 0.45f)
        c.drawRoundRect(rect, 3f, 3f, stroke)
        // Terminal nubs
        fill.color = color
        rect.set(cx - w * 0.30f, cy - h * 0.55f, cx - w * 0.12f, cy - h * 0.40f)
        c.drawRect(rect, fill)
        rect.set(cx + w * 0.12f, cy - h * 0.55f, cx + w * 0.30f, cy - h * 0.40f)
        c.drawRect(rect, fill)
        // Inner charge bar
        fill.color = withAlpha(color, 110)
        rect.set(cx - w * 0.36f, cy - h * 0.22f, cx + w * 0.20f, cy + h * 0.27f)
        c.drawRoundRect(rect, 2f, 2f, fill)
    }

    private fun drawPill(c: Canvas, cx: Float, cy: Float, txt: String, textSize: Float, color: Int, p: Palette) {
        text.textSize = textSize
        text.textAlign = Paint.Align.CENTER
        val tw = text.measureText(txt)
        val pw = tw + textSize * 1.1f
        val ph = textSize * 1.55f
        rect.set(cx - pw * 0.5f, cy - ph * 0.5f, cx + pw * 0.5f, cy + ph * 0.5f)
        fill.color = p.background
        c.drawRoundRect(rect, ph * 0.5f, ph * 0.5f, fill)
        fill.color = withAlpha(color, 34)
        c.drawRoundRect(rect, ph * 0.5f, ph * 0.5f, fill)
        stroke.color = withAlpha(color, 175)
        stroke.strokeWidth = 1.3f
        c.drawRoundRect(rect, ph * 0.5f, ph * 0.5f, stroke)
        label(c, txt, cx, cy + textSize * 0.35f, textSize, color)
    }

    private fun drawGlowArrow(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float) {
        val len = hypot((x2 - x1).toDouble(), (y2 - y1).toDouble()).toFloat()
        if (len < 6f) return
        val head = minOf(width * 2.8f, len * 0.34f)
        val angle = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
        val lineEndX = x2 - (head * 0.65f * cos(angle)).toFloat()
        val lineEndY = y2 - (head * 0.65f * sin(angle)).toFloat()

        stroke.color = withAlpha(color, 64)
        stroke.strokeWidth = width * 2.3f
        c.drawLine(x1, y1, lineEndX, lineEndY, stroke)

        stroke.color = color
        stroke.strokeWidth = width
        c.drawLine(x1, y1, lineEndX, lineEndY, stroke)

        val wingAngle = 0.50
        arrowPath.reset()
        arrowPath.moveTo(x2, y2)
        arrowPath.lineTo(x2 - (head * cos(angle - wingAngle)).toFloat(), y2 - (head * sin(angle - wingAngle)).toFloat())
        arrowPath.lineTo(x2 - (head * cos(angle + wingAngle)).toFloat(), y2 - (head * sin(angle + wingAngle)).toFloat())
        arrowPath.close()
        fill.color = color
        c.drawPath(arrowPath, fill)
    }

    private fun drawEconomyHero(c: Canvas, cx: Float, top: Float, h: Float, maxW: Float, s: HybridTelemetryState, p: Palette) {
        val (heroTitle, heroUnit, heroColor) = when {
            s.evMode -> Triple("EV", "0.0 L/100", GREEN)
            s.instantL100 != null -> Triple("%.1f".format(Locale.US, s.instantL100), "L/100km", p.text)
            s.fuelLph != null -> Triple("%.2f".format(Locale.US, s.fuelLph), "L/h (idle)", AQUA)
            else -> Triple("--", "L/100km", p.dim)
        }
        drawPill(c, cx, top + h * 0.08f, "ECONOMY · $heroUnit", minOf(h * 0.065f, maxW * 0.060f), AQUA, p)
        label(c, heroTitle, cx, top + h * 0.43f, minOf(h * 0.32f, maxW * 0.30f), heroColor)

        val avgSub = "AVG ${num(s.avgL100, 1, "L/100")} · EV ${pct(s.evDistancePct)}"
        label(c, avgSub, cx, top + h * 0.60f, minOf(h * 0.082f, maxW * 0.064f), p.text)

        val rangeStr = s.estimatedRangeKm?.let { " · ~%.0f km".format(Locale.US, it) } ?: ""
        label(c, "FUEL ${num(s.fuelLevelL, 1, "L")}$rangeStr", cx, top + h * 0.76f, minOf(h * 0.080f, maxW * 0.064f), AQUA)

        val spd = s.speedKmh?.let { "%.0f km/h".format(Locale.US, it) } ?: "-- km/h"
        val warm = s.warmup?.let { " · ${it.label}" } ?: ""
        label(c, "$spd$warm", cx, top + h * 0.94f, minOf(h * 0.080f, maxW * 0.064f), p.dim)
    }

    private fun drawEfficiencyHero(c: Canvas, cx: Float, top: Float, h: Float, maxW: Float, s: HybridTelemetryState, p: Palette) {
        val heroTitle = when {
            s.evMode -> "EV"
            s.iceThermalEffPct != null -> "%.0f%%".format(Locale.US, s.iceThermalEffPct)
            else -> "--"
        }
        val heroColor = when {
            s.evMode -> GREEN
            s.iceThermalEffPct != null -> iceColor(s, p)
            else -> p.dim
        }
        drawPill(c, cx, top + h * 0.08f, "THERMAL EFF", minOf(h * 0.065f, maxW * 0.060f), heroColor, p)
        label(c, heroTitle, cx, top + h * 0.43f, minOf(h * 0.32f, maxW * 0.30f), heroColor)

        val avgSub = "AVG ${pct(s.tripIceThermalEffPct)} · SYS ${pct(s.tripHybridThermalEffPct)}"
        label(c, avgSub, cx, top + h * 0.58f, minOf(h * 0.082f, maxW * 0.064f), p.text)

        val energySize = minOf(h * 0.076f, maxW * 0.058f)
        val halfOffset = maxW * 0.24f
        label(c, "REGEN ${energy(s.regenBrakeWh)}", cx - halfOffset, top + h * 0.74f, energySize, GREEN)
        label(c, "ENG→HV ${energy(s.engineChargeWh)}", cx + halfOffset, top + h * 0.74f, energySize, AQUA)

        val engine = when {
            s.evMode -> "EV"
            (s.iceRpm ?: 0.0) > 50 -> "%.0f rpm".format(Locale.US, s.iceRpm)
            else -> "ICE off"
        }
        val warmupTag = s.warmup?.let { " · ${it.label}" } ?: ""
        val bottomColor = if (s.warmup != null && s.warmup!!.ordinal >= 4) GREEN else p.dim
        label(c, "$engine$warmupTag", cx, top + h * 0.94f, minOf(h * 0.084f, maxW * 0.066f), bottomColor)
    }

    private fun drawDriveCompact(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette, heroMode: DriveHeroMode) {
        val topH = b.height * 0.56f
        val topBottom = b.top + topH

        val brakeW = minOf(b.width * 0.26f, topH * 0.60f)
        val brakeLeft = b.right - brakeW
        val centerBox = Box(b.left, b.top, (brakeLeft - b.width * 0.02f).coerceAtLeast(b.left + 120f), topBottom)

        when (heroMode) {
            DriveHeroMode.POWER_FLOW -> drawPowerFlowCenter(c, centerBox, s, p, compact = true)
            DriveHeroMode.ECONOMY -> {
                val cx = centerBox.centerX
                val maxW = centerBox.width
                val (heroTitle, unitTxt, heroColor) = when {
                    s.evMode -> Triple("EV", "0.0 L/100", GREEN)
                    s.instantL100 != null -> Triple("%.1f".format(Locale.US, s.instantL100), "L/100km", p.text)
                    s.fuelLph != null -> Triple("%.2f".format(Locale.US, s.fuelLph), "L/h", AQUA)
                    else -> Triple("--", "L/100km", p.dim)
                }
                label(c, heroTitle, cx, b.top + topH * 0.36f, minOf(topH * 0.36f, maxW * 0.32f), heroColor)
                label(c, "$unitTxt · AVG ${num(s.avgL100, 1, "L/100")}", cx, b.top + topH * 0.56f, minOf(topH * 0.105f, maxW * 0.072f), p.text)
                label(c, "FUEL ${num(s.fuelLevelL, 1, "L")} · EV ${pct(s.evDistancePct)}", cx, b.top + topH * 0.76f, minOf(topH * 0.10f, maxW * 0.068f), AQUA)
                val spd = s.speedKmh?.let { "%.0f km/h".format(Locale.US, it) } ?: "-- km/h"
                val warm = s.warmup?.let { " · ${it.label}" } ?: ""
                label(c, "$spd$warm", cx, b.top + topH * 0.94f, minOf(topH * 0.098f, maxW * 0.070f), p.dim)
            }
            DriveHeroMode.EFFICIENCY -> {
                val cx = centerBox.centerX
                val maxW = centerBox.width
                val heroTitle = when {
                    s.evMode -> "EV"
                    s.iceThermalEffPct != null -> "%.0f%%".format(Locale.US, s.iceThermalEffPct)
                    else -> "--"
                }
                val heroColor = when {
                    s.evMode -> GREEN
                    s.iceThermalEffPct != null -> iceColor(s, p)
                    else -> p.dim
                }
                label(c, heroTitle, cx, b.top + topH * 0.38f, minOf(topH * 0.38f, maxW * 0.34f), heroColor)
                label(c, "AVG ${pct(s.tripIceThermalEffPct)} · SYS ${pct(s.tripHybridThermalEffPct)}", cx, b.top + topH * 0.57f, minOf(topH * 0.105f, maxW * 0.072f), p.text)
                label(c, "R ${energy(s.regenBrakeWh)} · E ${energy(s.engineChargeWh)}", cx, b.top + topH * 0.76f, minOf(topH * 0.098f, maxW * 0.068f), AQUA)
                val spd = s.speedKmh?.let { "%.0f km/h".format(Locale.US, it) } ?: "-- km/h"
                val warm = s.warmup?.let { " · ${it.label}" } ?: ""
                label(c, "$spd$warm", cx, b.top + topH * 0.94f, minOf(topH * 0.098f, maxW * 0.070f), p.dim)
            }
        }

        val brakeCx = brakeLeft + brakeW * 0.5f
        val radius = minOf(brakeW * 0.28f, topH * 0.15f)
        label(c, "BRAKE", brakeCx, b.top + topH * 0.11f, topH * 0.085f, p.dim)
        fill.color = brakeColor(s.brake, p)
        c.drawCircle(brakeCx, b.top + topH * 0.36f, radius, fill)
        stroke.color = p.border
        stroke.strokeWidth = 1.4f
        c.drawCircle(brakeCx, b.top + topH * 0.36f, radius, stroke)
        drawBrakePips(c, brakeLeft, topBottom - topH * 0.28f, brakeW, topBottom - topH * 0.04f, s.brakeHistory, p)

        val botTop = topBottom + b.height * 0.02f
        val botH = b.bottom - botTop
        val barTop = botTop + botH * 0.16f
        val barBottom = b.bottom - botH * 0.17f
        val colW = b.width / 3f
        val barW = minOf(colW * 0.42f, 56f)
        val titleY = botTop + botH * 0.11f
        val titleSize = botH * 0.11f
        val valSize = botH * 0.12f

        val hv = ((s.hvKw ?: 0.0) / HV_MAX_KW).toFloat().coerceIn(-1f, 1f)
        labeledPowerBar(c, "ICE", num(s.iceKw, 0, "kW"), b.left + colW * 0.5f - barW * 0.5f, barTop, barW, barBottom, 0f, ((s.iceKw ?: 0.0) / ICE_MAX_KW).toFloat(), iceColor(s, p), titleY, b.bottom, titleSize, valSize, p, zeroLine = false)
        labeledPowerBar(c, "HV", num(s.hvKw, 0, "kW"), b.left + colW * 1.5f - barW * 0.5f, barTop, barW, barBottom, 0.5f, 0.5f + hv / 2, hvColor(hv), titleY, b.bottom, titleSize, valSize, p, zeroLine = true)
        labeledPowerBar(c, "SOC", num(s.socPct, 0, "%"), b.left + colW * 2.5f - barW * 0.5f, barTop, barW, barBottom, 0f, ((s.socPct ?: 0.0) / 100.0).toFloat(), socColor(s.socPct, p), titleY, b.bottom, titleSize, valSize, p, zeroLine = false)
    }

    private fun drawThermalWide(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette) {
        val t = s.temps
        val hb = s.hvBattery
        val dvStr = hb.deltaV?.let { "%.2fV".format(Locale.US, it) } ?: "--"
        val rStr = hb.maxResistanceMOhm?.let { "%.0fmΩ".format(Locale.US, it) } ?: "--"
        val winStr = hb.maxChargeKw?.let { "%.0f".format(Locale.US, it) } ?: "--"
        val woutStr = hb.maxDischargeKw?.let { "+%.0f".format(Locale.US, it) } ?: "--"
        val limCol = if (hb.dischargeLimited || hb.chargeLimited) YELLOW else AQUA
        val dvCol = when {
            hb.deltaV == null -> p.dim
            hb.deltaV!! >= 0.4 -> RED
            hb.deltaV!! >= 0.2 -> YELLOW
            else -> GREEN
        }
        val fanInStr = "${num(t.hvIntakeC, 0, "°")} · ${s.hvFanPct?.let { "%.0f%%".format(Locale.US, it) } ?: "--"}"
        val cells = buildList {
            add(Triple("Coolant", num(t.coolantC, 0, "°C"), thermalColor(t.coolantC, 50.0, 98.0, 105.0, p)))
            add(Triple("Engine oil", num(t.oilC, 0, "°C"), thermalColor(t.oilC, 50.0, 105.0, 118.0, p)))
            add(Triple("Oil press", num(s.oilPressureKpa, 0, "kPa"), if (s.oilPressureKpa == null) p.dim else AQUA))
            add(Triple("Transaxle oil", num(t.transaxleOilC, 0, "°C"), thermalColor(t.transaxleOilC, 15.0, 85.0, 100.0, p)))
            add(Triple("MG2 inverter", num(t.inverterMotorC, 0, "°C"), thermalColor(t.inverterMotorC, 10.0, 75.0, 90.0, p)))
            add(Triple("Gen inverter", num(t.inverterGeneratorC, 0, "°C"), thermalColor(t.inverterGeneratorC, 10.0, 75.0, 90.0, p)))
            add(Triple("Boost conv", num(t.boostConverterC, 0, "°C"), thermalColor(t.boostConverterC, 10.0, 75.0, 90.0, p)))
            add(Triple("Inv coolant", num(t.inverterCoolantC, 0, "°C"), thermalColor(t.inverterCoolantC, 10.0, 60.0, 70.0, p)))
            add(Triple("HV max / min", "${num(t.hvMaxC, 0, "°")}/${num(t.hvMinC, 0, "°")}", thermalColor(t.hvMaxC, 10.0, 38.0, 46.0, p)))
            add(Triple("HV in / fan", fanInStr, if ((s.hvFanPct ?: 0.0) > 60.0) YELLOW else AQUA))
            add(Triple("HV ΔV / R", "$dvStr · $rStr", dvCol))
            add(Triple("HV Win/Wout", "$winStr/$woutStr kW", limCol))
            if (s.tpms.hasData) {
                val tpCol = when {
                    s.tpms.tires.any { it.pressureBar != null && it.pressureBar!! <= (it.thresholdBar ?: 1.91) } -> RED
                    s.tpms.lowPressureAlert -> YELLOW
                    else -> GREEN
                }
                val tpVals = s.tpms.tires.joinToString("/") { it.pressureBar?.let { v -> "%.1f".format(Locale.US, v) } ?: "-" }
                add(Triple("Tires (bar)", tpVals, tpCol))
                add(Triple("12 V / Fuel", "${format12V(s)}·${num(s.fuelLevelL, 0, "L")}", if (s.dcdcActive == false) RED else AQUA))
            } else {
                add(Triple("12 V", format12V(s), if (s.dcdcActive == false) RED else GREEN))
                add(Triple("Fuel tank", num(s.fuelLevelL, 1, "L"), if ((s.fuelLevelL ?: 20.0) <= 7.0) RED else AQUA))
            }
        }
        val rows = (cells.size + 1) / 2
        val rowH = b.height / rows
        cells.forEachIndexed { i, (name, value, col) ->
            val colIdx = i % 2
            val rowIdx = i / 2
            val left = b.left + colIdx * b.width / 2
            val y = b.top + rowIdx * rowH + rowH * 0.68f
            label(c, name, left + b.width * 0.02f, y, rowH * 0.40f, p.dim, Paint.Align.LEFT)
            label(c, value, left + b.width * 0.46f, y, rowH * 0.46f, col, Paint.Align.RIGHT)
            if (rowIdx < rows - 1) {
                stroke.color = p.border
                stroke.strokeWidth = 1f
                c.drawLine(left + b.width * 0.02f, b.top + (rowIdx + 1) * rowH, left + b.width * 0.46f, b.top + (rowIdx + 1) * rowH, stroke)
            }
        }
    }

    private fun drawThermalCompact(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette) {
        val t = s.temps
        val hb = s.hvBattery
        val dvStr = hb.deltaV?.let { "%.2fV".format(Locale.US, it) } ?: "--"
        val rStr = hb.maxResistanceMOhm?.let { "%.0fmΩ".format(Locale.US, it) } ?: "--"
        val winStr = hb.maxChargeKw?.let { "%.0f".format(Locale.US, it) } ?: "--"
        val woutStr = hb.maxDischargeKw?.let { "+%.0f".format(Locale.US, it) } ?: "--"
        val cells = buildList {
            add(Triple("Coolant", num(t.coolantC, 0, "°C"), thermalColor(t.coolantC, 50.0, 98.0, 105.0, p)))
            add(Triple("Engine oil", num(t.oilC, 0, "°C"), thermalColor(t.oilC, 50.0, 105.0, 118.0, p)))
            add(Triple("Transaxle oil", num(t.transaxleOilC, 0, "°C"), thermalColor(t.transaxleOilC, 15.0, 85.0, 100.0, p)))
            add(Triple("MG2 inverter", num(t.inverterMotorC, 0, "°C"), thermalColor(t.inverterMotorC, 10.0, 75.0, 90.0, p)))
            add(Triple("HV max / in", "${num(t.hvMaxC, 0, "°")}/${num(t.hvIntakeC, 0, "°")}", thermalColor(t.hvMaxC, 10.0, 38.0, 46.0, p)))
            add(Triple("HV ΔV / R", "$dvStr · $rStr", if ((hb.deltaV ?: 0.0) >= 0.2) YELLOW else GREEN))
            add(Triple("HV Win/Wout", "$winStr/$woutStr kW", if (hb.dischargeLimited || hb.chargeLimited) YELLOW else AQUA))
            if (s.tpms.hasData) {
                val tpCol = if (s.tpms.lowPressureAlert) YELLOW else GREEN
                val tpVals = s.tpms.tires.joinToString("/") { it.pressureBar?.let { v -> "%.1f".format(Locale.US, v) } ?: "-" }
                add(Triple("Tires (bar)", tpVals, tpCol))
            }
            add(Triple("12 V", format12V(s), if (s.dcdcActive == false) RED else GREEN))
            add(Triple("Fuel tank", num(s.fuelLevelL, 1, "L"), if ((s.fuelLevelL ?: 20.0) <= 7.0) RED else AQUA))
        }
        val rowH = b.height / cells.size
        val labelSize = minOf(rowH * 0.46f, b.width * 0.062f)
        val valueSize = minOf(rowH * 0.50f, b.width * 0.060f)
        cells.forEachIndexed { i, (name, value, col) ->
            val y = b.top + i * rowH + rowH * 0.72f
            label(c, name, b.left + b.width * 0.03f, y, labelSize, p.dim, Paint.Align.LEFT)
            label(c, value, b.right - b.width * 0.03f, y, valueSize, col, Paint.Align.RIGHT)
            if (i < cells.size - 1) {
                stroke.color = p.border
                stroke.strokeWidth = 1f
                c.drawLine(b.left + b.width * 0.03f, b.top + (i + 1) * rowH, b.right - b.width * 0.03f, b.top + (i + 1) * rowH, stroke)
            }
        }
    }

    private fun drawStrip(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette, compact: Boolean) {
        fill.color = p.panel
        rect.set(b.left, b.top, b.right, b.bottom)
        c.drawRoundRect(rect, b.height * 0.28f, b.height * 0.28f, fill)
        stroke.color = p.border
        stroke.strokeWidth = 1.2f
        c.drawRoundRect(rect, b.height * 0.28f, b.height * 0.28f, stroke)

        val nowFuel = when {
            s.instantL100 != null -> "NOW ${"%.1f".format(Locale.US, s.instantL100)} L/100"
            s.fuelLph != null -> "IDLE ${"%.1f".format(Locale.US, s.fuelLph)} L/h"
            else -> "NOW -- L/100"
        }
        val cells = if (compact) {
            listOf(
                nowFuel,
                "FUEL " + num(s.fuelLevelL, 1, "L"),
                "COOL " + num(s.temps.coolantC, 0, "°C"),
            )
        } else {
            listOf(
                nowFuel,
                "AVG " + num(s.avgL100, 1, "L/100"),
                "FUEL " + num(s.fuelLevelL, 1, "L"),
                "COOL " + num(s.temps.coolantC, 0, "°C"),
            )
        }
        val linkReserve = b.height * 0.90f
        val cellW = (b.width - linkReserve) / cells.size
        val textSize = minOf(b.height * 0.46f, cellW * 0.16f)
        cells.forEachIndexed { i, value ->
            label(c, value, b.left + cellW * (i + 0.5f), b.centerY + b.height * 0.17f, textSize, p.text)
        }
        fill.color = when (s.link) {
            LinkState.LIVE -> GREEN
            LinkState.CONNECTING -> YELLOW
            else -> RED
        }
        c.drawCircle(b.right - b.height * 0.42f, b.centerY, b.height * 0.15f, fill)
    }

    private fun labeledPowerBar(
        c: Canvas,
        title: String,
        valueText: String,
        x: Float,
        barTop: Float,
        barW: Float,
        barBottom: Float,
        from: Float,
        to: Float,
        color: Int,
        titleY: Float,
        valueY: Float,
        titleSize: Float,
        valueSize: Float,
        p: Palette,
        zeroLine: Boolean,
    ) {
        bar(c, x, barTop, barW, barBottom, from, to, color, p, zeroLine)
        label(c, title, x + barW * 0.5f, titleY, titleSize, p.dim)
        label(c, valueText, x + barW * 0.5f, valueY, valueSize, p.text)
    }

    private fun drawBrakePips(c: Canvas, left: Float, top: Float, width: Float, bottom: Float, history: List<BrakeEvent>, p: Palette) {
        val slot = width / 5f
        for (i in 0 until 5) {
            val event = history.getOrNull(history.size - 5 + i)
            fill.color = when {
                event == null -> p.panel
                event.regenShare >= 0.9 -> GREEN
                event.regenShare >= 0.6 -> YELLOW
                else -> RED
            }
            rect.set(left + i * slot + slot * 0.12f, top, left + (i + 1) * slot - slot * 0.12f, bottom)
            c.drawRoundRect(rect, slot * 0.2f, slot * 0.2f, fill)
        }
    }

    /** A vertical bar in a rounded track with subtle tick marks and a hairline border. */
    private fun bar(
        c: Canvas,
        x: Float,
        top: Float,
        width: Float,
        bottom: Float,
        from: Float,
        to: Float,
        color: Int,
        p: Palette,
        zeroLine: Boolean,
    ) {
        val radius = width * 0.24f
        fill.color = p.panel
        rect.set(x, top, x + width, bottom)
        c.drawRoundRect(rect, radius, radius, fill)

        val lo = minOf(from, to).coerceIn(0f, 1f)
        val hi = maxOf(from, to).coerceIn(0f, 1f)
        if (hi - lo > 0.005f) {
            fill.color = color
            rect.set(x, bottom - (bottom - top) * hi, x + width, bottom - (bottom - top) * lo)
            c.drawRoundRect(rect, radius, radius, fill)
        }

        // Subtle quartile tick lines + center zero-line when bidirectional
        stroke.color = withAlpha(p.dim, 70)
        stroke.strokeWidth = 1f
        for (frac in listOf(0.25f, 0.5f, 0.75f)) {
            val ty = bottom - (bottom - top) * frac
            c.drawLine(x + width * 0.2f, ty, x + width * 0.8f, ty, stroke)
        }
        if (zeroLine) {
            val midY = (top + bottom) * 0.5f
            stroke.color = withAlpha(p.text, 160)
            stroke.strokeWidth = 1.6f
            c.drawLine(x, midY, x + width, midY, stroke)
        }

        stroke.color = p.border
        stroke.strokeWidth = 1.4f
        rect.set(x, top, x + width, bottom)
        c.drawRoundRect(rect, radius, radius, stroke)
    }

    private fun label(c: Canvas, value: String, x: Float, y: Float, size: Float, color: Int, align: Paint.Align = Paint.Align.CENTER) {
        text.color = color
        text.textSize = size
        text.textAlign = align
        c.drawText(value, x, y, text)
    }

    private fun modeColor(mode: PowerMode, p: Palette): Int = when (mode) {
        PowerMode.EV, PowerMode.REGEN -> GREEN
        PowerMode.HYBRID_ASSIST -> AQUA
        PowerMode.ICE_CHARGE -> YELLOW
        PowerMode.ICE_CRUISE -> CYAN
        PowerMode.IDLE -> p.dim
    }

    private fun iceColor(s: HybridTelemetryState, p: Palette): Int = when (s.bsfcBand) {
        BsfcBand.OPTIMAL -> CYAN
        BsfcBand.GOOD -> YELLOW
        BsfcBand.FAIR -> ORANGE
        BsfcBand.POOR -> RED
        null -> p.dim
    }

    private fun thermalColor(value: Double?, coldBelow: Double, warmAt: Double, hotAt: Double, p: Palette): Int = when {
        value == null -> p.dim
        value < coldBelow -> COLD_BLUE
        value >= hotAt -> RED
        value >= warmAt -> YELLOW
        else -> GREEN
    }

    private fun hvColor(hvFraction: Float): Int = if (hvFraction >= 0f) AQUA else GREEN

    private fun socColor(soc: Double?, p: Palette): Int = when {
        soc == null -> p.dim
        soc < 40 -> RED
        soc < 45 -> YELLOW
        soc > 72 -> PURPLE
        else -> GREEN
    }

    private fun brakeColor(brake: BrakeState, p: Palette): Int = when (brake) {
        BrakeState.NONE -> p.panel
        BrakeState.REGEN -> GREEN
        BrakeState.FRICTION -> RED
    }

    private fun format12V(s: HybridTelemetryState): String {
        val v = s.auxVolts ?: return "--"
        val base = "%.1fV".format(Locale.US, v)
        val pwr = s.auxPowerW?.let { " %+.0fW".format(Locale.US, it) }
            ?: s.auxCurrentA?.let { " %+.1fA".format(Locale.US, it) }
            ?: ""
        val state = when (s.dcdcActive) {
            true -> " ON"
            false -> " OFF"
            null -> ""
        }
        return "$base$pwr$state"
    }

    private fun pct(value: Double?): String =
        if (value == null) "--" else "%.0f%%".format(Locale.US, value)

    private fun energy(wh: Double): String =
        if (wh >= 1000.0) "%.2fkWh".format(Locale.US, wh / 1000.0) else "%.0fWh".format(Locale.US, wh)

    private fun num(value: Double?, decimals: Int, unit: String): String =
        if (value == null) "--" else "%.${decimals}f".format(Locale.US, value) + if (unit.isEmpty()) "" else " $unit"

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)

    companion object {
        private const val ICE_MAX_KW = 130.0
        private const val HV_MAX_KW = 30.0
        private val CYAN = 0xFF2DD4BF.toInt()
        private val AQUA = 0xFF38BDF8.toInt()
        private val GREEN = 0xFF00E676.toInt()
        private val YELLOW = 0xFFFBBF24.toInt()
        private val ORANGE = 0xFFFB923C.toInt()
        private val RED = 0xFFFF5252.toInt()
        private val COLD_BLUE = 0xFF60A5FA.toInt()
        private val PURPLE = 0xFFC084FC.toInt()

        /** Selects wide horizontal vs compact split-screen/portrait layout for the active surface bounds. */
        internal fun chooseLayout(width: Float, height: Float): LayoutMode =
            if (width < height * 1.35f || width < 560f) LayoutMode.COMPACT else LayoutMode.WIDE
    }
}

package com.tomwi.hybriddash.render

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import com.tomwi.hybriddash.R
import com.tomwi.hybriddash.core.domain.model.BrakeEvent
import com.tomwi.hybriddash.core.domain.model.BrakeState
import com.tomwi.hybriddash.core.domain.model.BsfcBand
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import com.tomwi.hybriddash.core.domain.model.PowerMode
import com.tomwi.hybriddash.core.domain.model.TpmsTire
import com.tomwi.hybriddash.obd.DriveHeroMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

enum class DashView { DRIVE, BATTERY, THERMAL }

enum class LayoutMode { WIDE, COMPACT }

/** Optional pre-decoded hardware sprites for [TelemetryCanvasRenderer]. Safe to omit in JVM tests. */
data class SurfaceSprites(
    val chassis: Bitmap? = null,
    val engine: Bitmap? = null,
    val battery: Bitmap? = null,
    val wheel: Bitmap? = null,
) {
    companion object {
        fun load(resources: Resources): SurfaceSprites = SurfaceSprites(
            chassis = runCatching { BitmapFactory.decodeResource(resources, R.drawable.bg_corolla_chassis) }.getOrNull(),
            engine = runCatching { BitmapFactory.decodeResource(resources, R.drawable.ic_hw_engine) }.getOrNull(),
            battery = runCatching { BitmapFactory.decodeResource(resources, R.drawable.ic_hw_battery) }.getOrNull(),
            wheel = runCatching { BitmapFactory.decodeResource(resources, R.drawable.ic_hw_wheel) }.getOrNull(),
        )
    }
}

/** Draws the dashboard on a plain [Canvas], shared by the Android Auto surface and the phone preview. */
class TelemetryCanvasRenderer(private val sprites: SurfaceSprites? = null) {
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
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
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

        val pad = minOf(width, height) * 0.036f
        val strip = height * 0.125f
        val body = Box(left + pad, top + pad, right - pad, bottom - strip - pad * 0.8f)
        val mode = chooseLayout(width, height)
        when (view) {
            DashView.DRIVE -> if (mode == LayoutMode.COMPACT) {
                drawDriveCompact(canvas, body, state, p, heroMode)
            } else {
                drawDriveWide(canvas, body, state, p, heroMode)
            }
            DashView.BATTERY -> if (mode == LayoutMode.COMPACT) {
                drawBatteryCompact(canvas, body, state, p, dark)
            } else {
                drawBatteryWide(canvas, body, state, p, dark)
            }
            DashView.THERMAL -> if (mode == LayoutMode.COMPACT) {
                drawThermalCompact(canvas, body, state, p)
            } else {
                drawThermalWide(canvas, body, state, p)
            }
        }
        drawStrip(canvas, Box(body.left, bottom - strip, body.right, bottom - pad * 0.35f), state, p, compact = mode == LayoutMode.COMPACT)
    }

    private fun drawDriveWide(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette, heroMode: DriveHeroMode) {
        val h = b.height
        val barTop = b.top + h * 0.105f
        val barBottom = b.bottom - h * 0.12f
        val barW = b.width * 0.062f
        val gap = b.width * 0.024f

        val iceX = b.left + gap * 0.25f
        labeledPowerBar(c, "ICE", num(s.iceKw, 0, "kW"), iceX, barTop, barW, barBottom, 0f, ((s.iceKw ?: 0.0) / ICE_MAX_KW).toFloat(), iceColor(s, p), b.top + h * 0.072f, b.bottom, h * 0.060f, h * 0.066f, p, zeroLine = false)

        val hvX = iceX + barW + gap
        val hv = ((s.hvKw ?: 0.0) / HV_MAX_KW).toFloat().coerceIn(-1f, 1f)
        labeledPowerBar(c, "HV", num(s.hvKw, 0, "kW"), hvX, barTop, barW, barBottom, 0.5f, 0.5f + hv / 2, hvColor(hv), b.top + h * 0.072f, b.bottom, h * 0.060f, h * 0.066f, p, zeroLine = true)

        val centerLeft = hvX + barW + gap * 0.85f
        val centerW = (b.width * 0.495f).coerceAtLeast(180f)
        val centerRight = (centerLeft + centerW).coerceAtMost(b.right - 140f)
        val centerBox = Box(centerLeft, b.top, centerRight, b.bottom)
        when (heroMode) {
            DriveHeroMode.POWER_FLOW -> drawPowerFlowCenter(c, centerBox, s, p, compact = false)
            DriveHeroMode.ECONOMY -> drawEconomyHero(c, centerBox.centerX, b.top, h, centerBox.width, s, p)
            DriveHeroMode.EFFICIENCY -> drawEfficiencyHero(c, centerBox.centerX, b.top, h, centerBox.width, s, p)
        }

        val rightLeft = centerBox.right + gap * 0.85f
        if (b.right - rightLeft >= 110f) {
            drawDriveTelemetryColumn(c, Box(rightLeft, b.top, b.right, b.bottom), s, p)
        }
    }

    private fun drawDriveTelemetryColumn(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette) {
        val gap = b.height * 0.03f
        val usableH = b.height - gap * 2f
        val card1H = usableH * 0.36f
        val card2H = usableH * 0.36f
        val card1 = Box(b.left, b.top, b.right, b.top + card1H)
        val card2 = Box(b.left, card1.bottom + gap, b.right, card1.bottom + gap + card2H)
        val card3 = Box(b.left, card2.bottom + gap, b.right, b.bottom)

        drawEnergyRecoveryCard(c, card1, s, p, compact = false)
        drawEfficiencyEvCard(c, card2, s, p)
        drawSocBrakeCard(c, card3, s, p, compact = false)
    }

    private fun drawEnergyRecoveryCard(c: Canvas, box: Box, s: HybridTelemetryState, p: Palette, compact: Boolean) {
        drawPanelCard(c, box, accent = GREEN, p = p)
        val padX = box.width * 0.055f
        val padY = box.height * 0.10f
        val inner = Box(box.left + padX, box.top + padY, box.right - padX, box.bottom - padY)
        val h = inner.height

        val totalWh = s.regenBrakeWh + s.engineChargeWh
        val regenSharePct = if (totalWh >= 1.0) ((s.regenBrakeWh / totalWh) * 100.0).coerceIn(0.0, 100.0) else null

        val headSz = minOf(h * 0.17f, inner.width * 0.056f)
        val headY = inner.top + headSz * 0.9f
        label(c, "ENERGY RECOVERY", inner.left, headY, headSz, p.dim, Paint.Align.LEFT)
        val shareTxt = regenSharePct?.let { "%.0f%% FREE".format(Locale.US, it) } ?: "-- FREE"
        val shareCol = if ((regenSharePct ?: 0.0) >= 50.0) GREEN else AQUA
        label(c, shareTxt, inner.right, headY, headSz, shareCol, Paint.Align.RIGHT)

        val rowSz = minOf(h * (if (compact) 0.21f else 0.195f), inner.width * 0.068f)
        val row1Y = inner.top + h * 0.44f
        val row2Y = inner.top + h * 0.69f
        label(c, "Brake Regen", inner.left, row1Y, rowSz, p.text, Paint.Align.LEFT)
        label(c, energy(s.regenBrakeWh), inner.right, row1Y, rowSz * 1.05f, GREEN, Paint.Align.RIGHT)
        label(c, "Engine → HV", inner.left, row2Y, rowSz, p.text, Paint.Align.LEFT)
        label(c, energy(s.engineChargeWh), inner.right, row2Y, rowSz * 1.05f, AQUA, Paint.Align.RIGHT)

        // Dual-color Regen vs Engine Charge split bar
        val barTop = inner.bottom - h * 0.14f
        val barBot = inner.bottom
        val barRad = (barBot - barTop) * 0.5f
        fill.color = p.panel
        rect.set(inner.left, barTop, inner.right, barBot)
        c.drawRoundRect(rect, barRad, barRad, fill)
        if (totalWh >= 1.0) {
            val regenFrac = (s.regenBrakeWh / totalWh).toFloat().coerceIn(0f, 1f)
            val splitX = inner.left + inner.width * regenFrac
            if (regenFrac > 0.01f) {
                fill.color = GREEN
                rect.set(inner.left, barTop, splitX, barBot)
                c.drawRoundRect(rect, barRad, barRad, fill)
            }
            if (regenFrac < 0.99f) {
                fill.color = AQUA
                rect.set(splitX, barTop, inner.right, barBot)
                c.drawRoundRect(rect, barRad, barRad, fill)
            }
        }
    }

    private fun drawEfficiencyEvCard(c: Canvas, box: Box, s: HybridTelemetryState, p: Palette) {
        drawPanelCard(c, box, accent = CYAN, p = p)
        val padX = box.width * 0.055f
        val padY = box.height * 0.10f
        val inner = Box(box.left + padX, box.top + padY, box.right - padX, box.bottom - padY)
        val h = inner.height

        val headSz = minOf(h * 0.17f, inner.width * 0.056f)
        val headY = inner.top + headSz * 0.9f
        label(c, "EFFICIENCY & EV", inner.left, headY, headSz, p.dim, Paint.Align.LEFT)
        val rightTag = when {
            s.evMode -> "EV MODE"
            s.bsfcGkWh != null -> "%.0f g/kWh".format(Locale.US, s.bsfcGkWh)
            else -> "-- g/kWh"
        }
        val rightCol = if (s.evMode) GREEN else iceColor(s, p)
        label(c, rightTag, inner.right, headY, headSz, rightCol, Paint.Align.RIGHT)

        val rowSz = minOf(h * 0.19f, inner.width * 0.064f)
        val row1Y = inner.top + h * 0.44f
        val row2Y = inner.top + h * 0.69f
        label(c, "ICE / Hybrid η", inner.left, row1Y, rowSz, p.text, Paint.Align.LEFT)
        label(c, "${pct(s.tripIceThermalEffPct)} / ${pct(s.tripHybridThermalEffPct)}", inner.right, row1Y, rowSz * 1.05f, CYAN, Paint.Align.RIGHT)

        val evShareStr = when {
            s.evDistancePct != null && s.evTimePct != null -> "%.0f%% d · %.0f%% t".format(Locale.US, s.evDistancePct, s.evTimePct)
            s.evDistancePct != null -> "%.0f%% dist".format(Locale.US, s.evDistancePct)
            else -> "--"
        }
        label(c, "EV Share", inner.left, row2Y, rowSz, p.text, Paint.Align.LEFT)
        label(c, evShareStr, inner.right, row2Y, rowSz * 1.02f, GREEN, Paint.Align.RIGHT)

        val barTop = inner.bottom - h * 0.14f
        val barBot = inner.bottom
        val barRad = (barBot - barTop) * 0.5f
        fill.color = p.panel
        rect.set(inner.left, barTop, inner.right, barBot)
        c.drawRoundRect(rect, barRad, barRad, fill)
        val evFrac = ((s.evDistancePct ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
        if (evFrac > 0.01f) {
            fill.color = GREEN
            rect.set(inner.left, barTop, inner.left + inner.width * evFrac, barBot)
            c.drawRoundRect(rect, barRad, barRad, fill)
        }
    }

    private fun drawSocBrakeCard(c: Canvas, box: Box, s: HybridTelemetryState, p: Palette, compact: Boolean) {
        val bCol = brakeColor(s.brake, p)
        drawPanelCard(c, box, accent = if (s.brake != BrakeState.NONE) bCol else socColor(s.socPct, p), p = p)
        val padX = box.width * 0.055f
        val padY = box.height * (if (compact) 0.10f else 0.12f)
        val inner = Box(box.left + padX, box.top + padY, box.right - padX, box.bottom - padY)
        val h = inner.height

        val headSz = minOf(h * (if (compact) 0.18f else 0.22f), inner.width * 0.058f)
        val headY = inner.top + headSz * 0.9f
        label(c, "HV SOC ${num(s.socPct, 0, "%")}", inner.left, headY, headSz, socColor(s.socPct, p), Paint.Align.LEFT)
        val packSub = buildString {
            s.hvBattery.deltaV?.let { append("ΔV %.2fV".format(Locale.US, it)) }
            s.temps.hvMaxC?.let {
                if (isNotEmpty()) append(" · ")
                append("%.0f°C".format(Locale.US, it))
            }
        }.ifEmpty { "--" }
        label(c, packSub, inner.right, headY, headSz * 0.90f, p.dim, Paint.Align.RIGHT)

        val barTop = inner.top + h * 0.35f
        val barBot = barTop + h * 0.14f
        val barRad = (barBot - barTop) * 0.5f
        fill.color = p.panel
        rect.set(inner.left, barTop, inner.right, barBot)
        c.drawRoundRect(rect, barRad, barRad, fill)
        val socFrac = ((s.socPct ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
        if (socFrac > 0.01f) {
            fill.color = socColor(s.socPct, p)
            rect.set(inner.left, barTop, inner.left + inner.width * socFrac, barBot)
            c.drawRoundRect(rect, barRad, barRad, fill)
        }

        val botTop = inner.top + h * 0.62f
        val botBot = inner.bottom
        val botMidY = (botTop + botBot) * 0.5f
        val brakeLabel = when (s.brake) {
            BrakeState.NONE -> "COAST"
            BrakeState.REGEN -> "REGEN"
            BrakeState.FRICTION -> "FRICTION"
        }
        val pillCol = if (s.brake == BrakeState.NONE) p.dim else bCol
        val pillSz = minOf(h * 0.20f, inner.width * 0.055f)
        val pillW = text.apply { textSize = pillSz }.measureText(brakeLabel) + pillSz * 1.15f
        drawPill(c, inner.left + pillW * 0.52f, botMidY, brakeLabel, pillSz, pillCol, p)

        val pipsLeft = (inner.left + pillW * 1.12f + 8f).coerceAtMost(inner.right - 40f)
        drawBrakePips(c, pipsLeft, botTop + (botBot - botTop) * 0.15f, inner.right - pipsLeft, botBot - (botBot - botTop) * 0.15f, s.brakeHistory, p)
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
        val headerY = b.top + h * (if (compact) 0.075f else 0.062f)
        val badgeTextSize = minOf(h * (if (compact) 0.074f else 0.056f), w * 0.048f)

        val leftEnd = b.left
        val warmLabel = s.warmup?.label ?: "--"
        val warmCol = if (s.warmup != null && s.warmup!!.ordinal >= 4) GREEN else YELLOW
        val warmW = text.apply { textSize = badgeTextSize }.measureText(warmLabel) + badgeTextSize * 1.15f
        val warmCx = b.right - warmW * 0.52f
        drawPill(c, warmCx, headerY, warmLabel, badgeTextSize, warmCol, p)
        var rightStart = warmCx - warmW * 0.52f
        if (s.tpms.lowPressureAlert && !compact) {
            val tireLabel = "TIRE!"
            val tireW = text.apply { textSize = badgeTextSize }.measureText(tireLabel) + badgeTextSize * 1.15f
            val tireCx = rightStart - tireW * 0.56f - 4f
            drawPill(c, tireCx, headerY, tireLabel, badgeTextSize, RED, p)
            rightStart = tireCx - tireW * 0.52f
        }

        val availHeaderW = (rightStart - leftEnd - 10f).coerceAtLeast(48f)
        val pillBaseSize = minOf(h * (if (compact) 0.088f else 0.066f), w * 0.058f)
        val rawPillW = text.apply { textSize = pillBaseSize }.measureText(pillTxt) + pillBaseSize * 1.15f
        val pillSize = if (rawPillW > availHeaderW && rawPillW > 1f) {
            pillBaseSize * (availHeaderW / rawPillW)
        } else {
            pillBaseSize
        }
        drawPill(c, (leftEnd + rightStart) * 0.5f, headerY, pillTxt, pillSize, modeColor, p)

        // Stage + Battery Limits split
        val limitsH = if (compact) h * 0.16f else h * 0.145f
        val stageTop = b.top + h * (if (compact) 0.155f else 0.135f)
        val stageBottom = (b.bottom - limitsH - h * 0.025f).coerceAtLeast(stageTop + 60f)
        val stage = Box(b.left, stageTop, b.right, stageBottom)

        // Stage card & subtle Corolla wireframe
        val stageRadius = minOf(stage.width, stage.height) * 0.06f
        fill.color = p.panel
        rect.set(stage.left, stage.top, stage.right, stage.bottom)
        c.drawRoundRect(rect, stageRadius, stageRadius, fill)
        stroke.color = p.border
        stroke.strokeWidth = 1.2f
        c.drawRoundRect(rect, stageRadius, stageRadius, stroke)

        sprites?.chassis?.let { bmp ->
            val targetBox = Box(
                stage.left + stage.width * 0.08f,
                stage.top + stage.height * 0.05f,
                stage.right - stage.width * 0.08f,
                stage.bottom - stage.height * 0.05f,
            )
            drawFitBitmap(c, bmp, targetBox, alpha = if (p == night) 56 else 40)
        }

        val sh = stage.height
        val sw = stage.width
        val iceCx = stage.left + sw * 0.185f
        val iceCy = stage.top + sh * 0.30f
        val wheelCx = stage.left + sw * 0.815f
        val wheelCy = stage.top + sh * 0.30f
        val hvCx = stage.centerX
        val hvCy = stage.top + sh * 0.65f
        val spriteSize = minOf(sw * 0.22f, sh * 0.42f)
        val hasSprites = sprites?.engine != null && sprites.battery != null && sprites.wheel != null

        val trim = if (hasSprites) spriteSize * 0.54f else minOf(sw * 0.16f, sh * 0.24f)
        drawPassiveRail(c, iceCx + trim, iceCy, wheelCx - trim, wheelCy, p)
        drawPassiveRail(c, iceCx + trim * 0.45f, iceCy + trim * 0.85f, hvCx - trim * 0.90f, hvCy - trim * 0.28f, p)
        drawPassiveRail(c, hvCx + trim * 0.90f, hvCy - trim * 0.28f, wheelCx - trim * 0.45f, wheelCy + trim * 0.85f, p)

        val baseStroke = (minOf(sw, sh) * 0.013f).coerceIn(2.2f, 4.6f)
        val badgeSize = minOf(sh * (if (compact) 0.085f else 0.068f), sw * 0.052f)

        if (flow.iceToWheelsKw >= 0.3) {
            val col = iceColor(s, p)
            val width = baseStroke + (flow.iceToWheelsKw / 25.0).toFloat().coerceIn(0f, 3f)
            drawGlowArrow(c, iceCx + trim, iceCy, wheelCx - trim, wheelCy, col, width)
            drawPill(c, (iceCx + wheelCx) * 0.5f, iceCy, "%.1f".format(Locale.US, flow.iceToWheelsKw), badgeSize, col, p)
        }
        if (flow.iceToHvKw >= 0.3) {
            val sx = iceCx + trim * 0.45f
            val sy = iceCy + trim * 0.85f
            val ex = hvCx - trim * 0.90f
            val ey = hvCy - trim * 0.28f
            val width = baseStroke + (flow.iceToHvKw / 15.0).toFloat().coerceIn(0f, 2.5f)
            drawGlowArrow(c, sx, sy, ex, ey, AQUA, width)
            drawPill(c, (sx + ex) * 0.5f, (sy + ey) * 0.5f, "%.1f".format(Locale.US, flow.iceToHvKw), badgeSize, AQUA, p)
        }
        if (flow.hvToWheelsKw >= 0.3) {
            val sx = hvCx + trim * 0.90f
            val sy = hvCy - trim * 0.28f
            val ex = wheelCx - trim * 0.45f
            val ey = wheelCy + trim * 0.85f
            val width = baseStroke + (flow.hvToWheelsKw / 15.0).toFloat().coerceIn(0f, 2.5f)
            drawGlowArrow(c, sx, sy, ex, ey, AQUA, width)
            drawPill(c, (sx + ex) * 0.5f, (sy + ey) * 0.5f, "%.1f".format(Locale.US, flow.hvToWheelsKw), badgeSize, AQUA, p)
        } else if (flow.wheelsToHvKw >= 0.3) {
            val sx = wheelCx - trim * 0.45f
            val sy = wheelCy + trim * 0.85f
            val ex = hvCx + trim * 0.90f
            val ey = hvCy - trim * 0.28f
            val width = baseStroke + (flow.wheelsToHvKw / 15.0).toFloat().coerceIn(0f, 2.5f)
            drawGlowArrow(c, sx, sy, ex, ey, GREEN, width)
            drawPill(c, (sx + ex) * 0.5f, (sy + ey) * 0.5f, "%.1f".format(Locale.US, flow.wheelsToHvKw), badgeSize, GREEN, p)
        }

        val iceRunning = (s.iceRpm ?: 0.0) > 50
        val iceVal = if (iceRunning) num(s.iceKw, 1, "kW") else "OFF"
        val iceAccent = if (iceRunning) iceColor(s, p) else p.dim
        val iceTitle = if (iceRunning && !compact) "ENGINE · %.0f".format(Locale.US, s.iceRpm) else "ENGINE"

        val spdVal = s.speedKmh?.let { "%.0f km/h".format(Locale.US, it) } ?: "-- km/h"

        val hb = s.hvBattery
        val hvLimited = hb.dischargeLimited || hb.chargeLimited
        val hvSub = s.hvKw?.let { "%+.1f kW".format(Locale.US, it) } ?: "-- kW"
        val hvAccent = when {
            hvLimited -> YELLOW
            (s.hvKw ?: 0.0) < -0.3 -> GREEN
            else -> AQUA
        }
        val hvTitle = if (hvLimited) "HV ${num(s.socPct, 0, "%")} · LIM" else "HV ${num(s.socPct, 0, "%")}"

        if (hasSprites) {
            drawSpriteNode(c, sprites!!.engine!!, iceCx, iceCy, spriteSize, spriteSize, iceTitle, iceVal, iceAccent, alpha = if (iceRunning) 255 else 135, p = p, compact = compact)
            drawSpriteNode(c, sprites.wheel!!, wheelCx, wheelCy, spriteSize * 0.90f, spriteSize * 0.90f, "WHEELS", spdVal, p.text, alpha = 255, p = p, compact = compact)
            drawSpriteNode(c, sprites.battery!!, hvCx, hvCy, spriteSize * 1.06f, spriteSize * 0.88f, hvTitle, hvSub, hvAccent, alpha = 255, p = p, compact = compact, socPct = s.socPct)
        } else {
            val nodeW = (sw * 0.34f).coerceIn(74f, 152f)
            val nodeH = (sh * 0.30f).coerceIn(38f, 82f)
            drawFlowNode(c, Box(iceCx - nodeW * 0.5f, iceCy - nodeH * 0.5f, iceCx + nodeW * 0.5f, iceCy + nodeH * 0.5f), "ICE", iceVal, iceAccent, p)
            drawFlowNode(c, Box(wheelCx - nodeW * 0.5f, wheelCy - nodeH * 0.5f, wheelCx + nodeW * 0.5f, wheelCy + nodeH * 0.5f), "WHEELS", spdVal, p.text, p)
            drawFlowNode(c, Box(hvCx - nodeW * 0.56f, hvCy - nodeH * 0.5f, hvCx + nodeW * 0.56f, hvCy + nodeH * 0.5f), hvTitle, hvSub, hvAccent, p)
        }

        // Plain-language Max Charge / Max Assist Battery Limits bar
        val limBox = Box(b.left, stageBottom + h * 0.02f, b.right, b.bottom)
        drawBatteryLimitsBar(c, limBox, s, p, compact)
    }

    private fun drawSpriteNode(
        c: Canvas,
        bmp: Bitmap,
        cx: Float,
        cy: Float,
        drawW: Float,
        drawH: Float,
        title: String,
        value: String,
        accent: Int,
        alpha: Int,
        p: Palette,
        compact: Boolean,
        socPct: Double? = null,
    ) {
        drawFitBitmap(c, bmp, Box(cx - drawW * 0.5f, cy - drawH * 0.5f, cx + drawW * 0.5f, cy + drawH * 0.5f), alpha = alpha)
        var labelTop = cy + drawH * 0.48f
        if (socPct != null) {
            val barW = drawW * 0.82f
            val barH = maxOf(3.5f, drawH * 0.085f)
            val barTop = cy + drawH * 0.44f
            fill.color = p.border
            rect.set(cx - barW * 0.5f, barTop, cx + barW * 0.5f, barTop + barH)
            c.drawRoundRect(rect, barH * 0.5f, barH * 0.5f, fill)
            val frac = (socPct / 100.0).toFloat().coerceIn(0.04f, 1f)
            fill.color = socColor(socPct, p)
            rect.set(cx - barW * 0.5f, barTop, cx - barW * 0.5f + barW * frac, barTop + barH)
            c.drawRoundRect(rect, barH * 0.5f, barH * 0.5f, fill)
            labelTop = barTop + barH + maxOf(3f, drawH * 0.05f)
        }
        val titleSize = minOf(drawH * (if (compact) 0.21f else 0.18f), drawW * 0.19f)
        val valSize = minOf(drawH * (if (compact) 0.27f else 0.23f), drawW * 0.25f)
        label(c, title, cx, labelTop + titleSize * 0.85f, titleSize, p.dim)
        label(c, value, cx, labelTop + titleSize + valSize * 0.98f, valSize, accent)
    }

    private fun drawBatteryLimitsBar(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette, compact: Boolean) {
        val hb = s.hvBattery
        val winAbs = hb.maxChargeKw?.let { abs(it) }
        val woutAbs = hb.maxDischargeKw?.let { abs(it) }
        val winStr = winAbs?.let { "%.1f kW".format(Locale.US, it) } ?: "--"
        val woutStr = woutAbs?.let { "%.1f kW".format(Locale.US, it) } ?: "--"
        val chgCol = if (hb.chargeLimited) YELLOW else GREEN
        val disCol = if (hb.dischargeLimited) YELLOW else AQUA
        val lblSize = minOf(b.height * 0.34f, b.width * (if (compact) 0.048f else 0.036f))
        val textY = b.top + b.height * 0.42f

        val leftTxt = if (compact) "Chg $winStr" else "Max Charge $winStr"
        val rightTxt = if (compact) "Ast $woutStr" else "Max Assist $woutStr"
        label(c, leftTxt, b.left + b.width * 0.01f, textY, lblSize, chgCol, Paint.Align.LEFT)
        label(c, rightTxt, b.right - b.width * 0.01f, textY, lblSize, disCol, Paint.Align.RIGHT)
        if (!compact) {
            val midLimited = hb.dischargeLimited || hb.chargeLimited
            label(
                c,
                if (midLimited) "POWER LIMITED" else "BATTERY LIMITS",
                b.centerX,
                textY,
                lblSize * 0.88f,
                if (midLimited) YELLOW else p.dim,
            )
        }

        val trackTop = b.top + b.height * 0.62f
        val trackBottom = (b.bottom - b.height * 0.06f).coerceAtLeast(trackTop + 5f)
        val radius = (trackBottom - trackTop) * 0.5f
        fill.color = p.panel
        rect.set(b.left, trackTop, b.right, trackBottom)
        c.drawRoundRect(rect, radius, radius, fill)
        stroke.color = p.border
        stroke.strokeWidth = 1f
        c.drawRoundRect(rect, radius, radius, stroke)

        val midX = b.centerX
        val hv = s.hvKw ?: 0.0
        if (hv < -0.15) {
            val denom = (winAbs ?: 27.0).coerceAtLeast(1.0)
            val frac = (abs(hv) / denom).toFloat().coerceIn(0f, 1f)
            fill.color = chgCol
            rect.set(midX - (midX - b.left) * frac, trackTop + 1f, midX, trackBottom - 1f)
            c.drawRoundRect(rect, radius, radius, fill)
        } else if (hv > 0.15) {
            val denom = (woutAbs ?: 21.0).coerceAtLeast(1.0)
            val frac = (hv / denom).toFloat().coerceIn(0f, 1f)
            fill.color = disCol
            rect.set(midX, trackTop + 1f, midX + (b.right - midX) * frac, trackBottom - 1f)
            c.drawRoundRect(rect, radius, radius, fill)
        }
        stroke.color = withAlpha(p.text, 170)
        stroke.strokeWidth = 1.6f
        c.drawLine(midX, trackTop - 1f, midX, trackBottom + 1f, stroke)
    }

    private fun drawBatteryWide(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette, dark: Boolean) {
        val gap = b.width * 0.022f
        val leftW = b.width * 0.635f
        val packBox = Box(b.left, b.top, b.left + leftW, b.bottom)
        val tpmsBox = Box(packBox.right + gap, b.top, b.right, b.bottom)

        drawHvPackPanel(c, packBox, s, p, compact = false)
        drawTpmsSidePanel(c, tpmsBox, s, p, dark = dark, compact = false)
    }

    private fun drawBatteryCompact(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette, dark: Boolean) {
        val gap = b.height * 0.025f
        val packBox = Box(b.left, b.top, b.right, b.top + b.height * 0.59f)
        val tpmsBox = Box(b.left, packBox.bottom + gap, b.right, b.bottom)

        drawHvPackPanel(c, packBox, s, p, compact = true)
        drawTpmsSidePanel(c, tpmsBox, s, p, dark = dark, compact = true)
    }

    private fun drawHvPackPanel(c: Canvas, box: Box, s: HybridTelemetryState, p: Palette, compact: Boolean) {
        val hb = s.hvBattery
        val dv = hb.deltaV
        val statusLabel: String
        val statusColor: Int
        when {
            hb.blocks.isEmpty() -> {
                statusLabel = "WAITING"
                statusColor = p.dim
            }
            (dv ?: 0.0) >= 0.45 -> {
                statusLabel = "SPREAD"
                statusColor = RED
            }
            (dv ?: 0.0) >= 0.25 -> {
                statusLabel = "WATCH"
                statusColor = YELLOW
            }
            else -> {
                statusLabel = "HEALTHY"
                statusColor = GREEN
            }
        }
        drawPanelCard(c, box, accent = if (hb.blocks.isNotEmpty()) statusColor else p.border, p = p)

        val pad = minOf(box.width, box.height) * 0.035f
        val inner = Box(box.left + pad, box.top + pad, box.right - pad, box.bottom - pad)
        val h = inner.height

        // Header line
        val headY = inner.top + h * 0.065f
        val titleSize = minOf(h * (if (compact) 0.065f else 0.050f), inner.width * 0.036f)
        val title = if (compact) "HV PACK · ${hb.totalCells}c" else "HV NIMH PACK · ${hb.totalCells} CELLS / 10 BLOCKS"
        label(c, title, inner.left, headY, titleSize, p.dim, Paint.Align.LEFT)
        val pillSize = titleSize * 0.92f
        val pillW = text.apply { textSize = pillSize }.measureText(statusLabel) + pillSize * 1.2f
        drawPill(c, inner.right - pillW * 0.5f, headY - titleSize * 0.25f, statusLabel, pillSize, statusColor, p)

        // Live summary banner
        val subY = inner.top + h * 0.14f
        val vStr = s.hvVoltage?.let { "%.1f V".format(Locale.US, it) } ?: "-- V"
        val aStr = s.hvCurrentA?.let { "%+.1f A".format(Locale.US, it) } ?: "-- A"
        val socStr = s.socPct?.let { "%.0f%% SOC".format(Locale.US, it) } ?: "--% SOC"
        val fanStr = s.hvFanPct?.let { "FAN %.0f%%".format(Locale.US, it) } ?: "FAN --"
        val subSize = minOf(h * 0.055f, inner.width * 0.038f)
        label(c, "$vStr · $aStr · $socStr", inner.left, subY, subSize, p.text, Paint.Align.LEFT)
        label(c, fanStr, inner.right, subY, subSize * 0.90f, if ((s.hvFanPct ?: 0.0) > 50) YELLOW else p.dim, Paint.Align.RIGHT)

        // 10-block chart
        val chartTop = inner.top + h * 0.19f
        val footerH = h * (if (compact) 0.22f else 0.26f)
        val chartBottom = (inner.bottom - footerH).coerceAtLeast(chartTop + 40f)
        val chartBox = Box(inner.left, chartTop, inner.right, chartBottom)
        fill.color = p.background
        rect.set(chartBox.left, chartBox.top, chartBox.right, chartBox.bottom)
        c.drawRoundRect(rect, 12f, 12f, fill)
        stroke.color = p.border
        stroke.strokeWidth = 1f
        c.drawRoundRect(rect, 12f, 12f, stroke)

        val blocks = hb.blocks
        val minNorm = hb.minNorm12CellV ?: blocks.minOfOrNull { it.normalized12CellV } ?: 14.0
        val maxNorm = hb.maxNorm12CellV ?: blocks.maxOfOrNull { it.normalized12CellV } ?: 17.5
        val spanLo = minOf(minNorm - 0.15, maxNorm - 0.5)
        val spanHi = maxOf(maxNorm + 0.15, spanLo + 0.5)

        val colW = chartBox.width / 10f
        val trackTop = chartBox.top + chartBox.height * 0.16f
        val trackBot = chartBox.bottom - chartBox.height * 0.24f
        val smallSz = minOf(chartBox.height * 0.105f, colW * 0.29f)

        for (i in 0 until 10) {
            val blk = blocks.getOrNull(i)
            val cx = chartBox.left + colW * (i + 0.5f)
            val bw = colW * 0.58f
            val bx = cx - bw * 0.5f
            val isMin = blk != null && hb.minBlockIndex == blk.index
            val isMax = blk != null && hb.maxBlockIndex == blk.index

            val topLbl = blk?.let { "${it.cellCount}c" } ?: "--"
            label(c, topLbl, cx, trackTop - smallSz * 0.45f, smallSz * 0.9f, if (blk?.cellCount == 24) AQUA else p.dim)

            // Track
            fill.color = p.panel
            rect.set(bx, trackTop, bx + bw, trackBot)
            c.drawRoundRect(rect, bw * 0.20f, bw * 0.20f, fill)

            if (blk != null) {
                val frac = ((blk.normalized12CellV - spanLo) / (spanHi - spanLo)).toFloat().coerceIn(0.15f, 1f)
                val barTopY = trackBot - (trackBot - trackTop) * frac
                val col = when {
                    isMin -> YELLOW
                    isMax -> AQUA
                    else -> GREEN
                }
                fill.color = col
                rect.set(bx, barTopY, bx + bw, trackBot)
                c.drawRoundRect(rect, bw * 0.20f, bw * 0.20f, fill)

                if (isMin || isMax) {
                    stroke.color = if (isMin) YELLOW else AQUA
                    stroke.strokeWidth = 1.6f
                    rect.set(bx, trackTop, bx + bw, trackBot)
                    c.drawRoundRect(rect, bw * 0.20f, bw * 0.20f, stroke)
                }
                label(c, "%.2f".format(Locale.US, blk.perCellV), cx, trackBot - smallSz * 0.35f, smallSz * 0.85f, p.background)
            }

            label(c, "B${i + 1}", cx, trackBot + smallSz * 1.15f, smallSz, if (isMin) YELLOW else if (isMax) AQUA else p.text)
            val rLbl = blk?.resistanceMOhm?.let { "%.0fΩ".format(Locale.US, it) } ?: "--"
            label(c, rLbl, cx, chartBox.bottom - smallSz * 0.25f, smallSz * 0.88f, p.dim)
        }

        // Bottom metrics + limits bar
        val dvStr = dv?.let { "%.3f V".format(Locale.US, it) } ?: "--"
        val dvCol = when {
            dv == null -> p.dim
            dv >= 0.4 -> RED
            dv >= 0.2 -> YELLOW
            else -> GREEN
        }
        val minMaxStr = if (hb.minBlockIndex != null && hb.maxBlockIndex != null) "B${hb.minBlockIndex}/B${hb.maxBlockIndex}" else "--"
        val rStr = if (hb.avgResistanceMOhm != null && hb.maxResistanceMOhm != null) "%.1f/%.0f mΩ".format(Locale.US, hb.avgResistanceMOhm, hb.maxResistanceMOhm) else "--"
        val tStr = "${num(hb.packTemp1C, 0, "")}/${num(hb.packTemp2C, 0, "")}/${num(hb.packTemp3C, 0, "°C")} · In ${num(hb.intakeAirC, 0, "°C")}"

        val statTop = chartBottom + h * 0.025f
        val statSz = minOf(h * 0.044f, inner.width * 0.030f)
        if (compact) {
            label(c, "ΔV $dvStr ($minMaxStr) · R $rStr", inner.left, statTop + statSz, statSz, dvCol, Paint.Align.LEFT)
            drawBatteryLimitsBar(c, Box(inner.left, statTop + statSz * 1.35f, inner.right, inner.bottom), s, p, compact = true)
        } else {
            label(c, "ΔV: $dvStr ($minMaxStr)", inner.left, statTop + statSz, statSz, dvCol, Paint.Align.LEFT)
            label(c, "R: $rStr", inner.centerX, statTop + statSz, statSz, GREEN)
            label(c, "Temp: $tStr", inner.right, statTop + statSz, statSz * 0.92f, p.dim, Paint.Align.RIGHT)
            drawBatteryLimitsBar(c, Box(inner.left, statTop + statSz * 1.6f, inner.right, inner.bottom), s, p, compact = false)
        }
    }

    private fun drawTpmsSidePanel(c: Canvas, box: Box, s: HybridTelemetryState, p: Palette, dark: Boolean, compact: Boolean) {
        val tpms = s.tpms
        val anyCritical = tpms.tires.any { it.pressureBar != null && it.pressureBar!! <= (it.thresholdBar ?: 1.91) }
        val statusTxt = when {
            !tpms.hasData -> "WAITING"
            anyCritical -> "LOW TIRE"
            tpms.lowPressureAlert -> "CHECK"
            else -> "OK"
        }
        val statusCol = when {
            !tpms.hasData -> p.dim
            anyCritical -> RED
            tpms.lowPressureAlert -> YELLOW
            else -> GREEN
        }
        drawPanelCard(c, box, accent = if (tpms.hasData) statusCol else p.border, p = p)

        val pad = minOf(box.width, box.height) * 0.045f
        val inner = Box(box.left + pad, box.top + pad, box.right - pad, box.bottom - pad)
        val h = inner.height

        val headY = inner.top + h * (if (compact) 0.11f else 0.065f)
        val titleSize = minOf(h * (if (compact) 0.105f else 0.052f), inner.width * 0.058f)
        label(c, "TPMS TIRES", inner.left, headY, titleSize, p.dim, Paint.Align.LEFT)
        val pillSize = titleSize * 0.88f
        val pillW = text.apply { textSize = pillSize }.measureText(statusTxt) + pillSize * 1.2f
        drawPill(c, inner.right - pillW * 0.5f, headY - titleSize * 0.24f, statusTxt, pillSize, statusCol, p)

        val gridTop = inner.top + h * (if (compact) 0.22f else 0.13f)
        val footerH = if (compact) 0f else h * 0.18f
        val gridBot = (inner.bottom - footerH).coerceAtLeast(gridTop + 60f)
        val grid = Box(inner.left, gridTop, inner.right, gridBot)

        val colGap = grid.width * 0.08f
        val rowGap = grid.height * 0.08f
        val cardW = (grid.width - colGap) * 0.5f
        val cardH = (grid.height - rowGap) * 0.5f

        val tires = tpms.tires
        val fl = tires.getOrNull(0)
        val fr = tires.getOrNull(1)
        val rl = tires.getOrNull(2)
        val rr = tires.getOrNull(3)

        val positions = listOf(
            Box(grid.left, grid.top, grid.left + cardW, grid.top + cardH) to ((fl?.label ?: "FL (S1)") to fl),
            Box(grid.right - cardW, grid.top, grid.right, grid.top + cardH) to ((fr?.label ?: "FR (S2)") to fr),
            Box(grid.left, grid.bottom - cardH, grid.left + cardW, grid.bottom) to ((rl?.label ?: "RL (S4)") to rl),
            Box(grid.right - cardW, grid.bottom - cardH, grid.right, grid.bottom) to ((rr?.label ?: "RR (S3)") to rr),
        )
        val minBar = tpms.minPressureBar
        val maxBar = tires.mapNotNull { it.pressureBar }.maxOrNull()
        val spreadAlert = tpms.lowPressureAlert && minBar != null && maxBar != null && maxBar - minBar >= 0.18

        for ((cardBox, pair) in positions) {
            val (cornerLabel, tire) = pair
            val col = tireAccentColor(tire, minBar, spreadAlert, p)
            drawTireBox(c, cardBox, cornerLabel, tire, col, p)
        }

        // Minimal center axle marker
        val cx = grid.centerX
        val cy = grid.centerY
        val cw = colGap * 0.55f
        val ch = grid.height * 0.32f
        stroke.color = p.border
        stroke.strokeWidth = 1.4f
        rect.set(cx - cw, cy - ch, cx + cw, cy + ch)
        c.drawRoundRect(rect, cw * 0.5f, cw * 0.5f, stroke)

        if (!compact) {
            val fBox = Box(inner.left, gridBot + h * 0.03f, inner.right, inner.bottom)
            fill.color = p.background
            rect.set(fBox.left, fBox.top, fBox.right, fBox.bottom)
            c.drawRoundRect(rect, 10f, 10f, fill)
            stroke.color = p.border
            stroke.strokeWidth = 1f
            c.drawRoundRect(rect, 10f, 10f, stroke)

            val hb = s.hvBattery
            val winTxt = if (hb.socMinPct != null && hb.socMaxPct != null) {
                "SOC Window %.1f–%.1f%%".format(Locale.US, hb.socMinPct, hb.socMaxPct)
            } else {
                "SOC Window --"
            }
            val fSz = minOf(fBox.height * 0.30f, fBox.width * 0.056f)
            label(c, winTxt, fBox.centerX, fBox.top + fBox.height * 0.40f, fSz, p.text)
            label(c, "12 V: ${format12V(s)}", fBox.centerX, fBox.top + fBox.height * 0.78f, fSz * 0.95f, if (s.dcdcActive == false) RED else GREEN)
        }
        // suppress unused dark warning cleanly
        if (dark && false) c.save()
    }

    private fun drawTireBox(c: Canvas, box: Box, corner: String, tire: TpmsTire?, accent: Int, p: Palette) {
        fill.color = p.background
        rect.set(box.left, box.top, box.right, box.bottom)
        c.drawRoundRect(rect, 10f, 10f, fill)
        stroke.color = withAlpha(accent, if (tire?.pressureBar != null) 150 else 80)
        stroke.strokeWidth = 1.3f
        c.drawRoundRect(rect, 10f, 10f, stroke)

        val lSz = minOf(box.height * 0.21f, box.width * 0.14f)
        val vSz = minOf(box.height * 0.30f, box.width * 0.19f)
        label(c, corner, box.centerX, box.top + box.height * 0.28f, lSz, p.dim)
        val pStr = tire?.pressureBar?.let { "%.2f bar".format(Locale.US, it) } ?: "-- bar"
        label(c, pStr, box.centerX, box.top + box.height * 0.62f, vSz, accent)
        val tStr = tire?.tempC?.let { "%.0f °C".format(Locale.US, it) } ?: "-- °C"
        label(c, tStr, box.centerX, box.top + box.height * 0.87f, lSz * 0.95f, p.dim)
    }

    private fun tireAccentColor(tire: TpmsTire?, minBar: Double?, spreadAlert: Boolean, p: Palette): Int {
        val bar = tire?.pressureBar ?: return p.dim
        val thr = tire.thresholdBar ?: 1.91
        return when {
            bar <= thr -> RED
            spreadAlert && minBar != null && abs(bar - minBar) < 0.02 -> YELLOW
            else -> GREEN
        }
    }

    private fun drawThermalWide(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette) {
        val t = s.temps
        val d = s.diagnostics
        val cards = listOf(
            ThermalBarSpec("Coolant", num(t.coolantC, 0, "°C"), normFrac(t.coolantC, 0.0, 110.0), thermalColor(t.coolantC, 50.0, 98.0, 105.0, p)),
            ThermalBarSpec("Engine Oil", num(t.oilC, 0, "°C"), normFrac(t.oilC, 0.0, 125.0), thermalColor(t.oilC, 50.0, 105.0, 118.0, p)),
            ThermalBarSpec("Oil Pressure", num(s.oilPressureKpa, 0, "kPa"), normFrac(s.oilPressureKpa, 0.0, 500.0), if (s.oilPressureKpa == null) p.dim else AQUA),
            ThermalBarSpec(
                "EWP / Rad Fan",
                "${d.ewpActualRpm?.let { "%.0frpm".format(Locale.US, it) } ?: "--"} · ${d.radFanDutyPct?.let { "%.0f%%".format(Locale.US, it) } ?: "--"}",
                normFrac(d.ewpActualRpm, 0.0, 5000.0),
                if (d.ewpActualRpm == null && d.radFanDutyPct == null) p.dim else CYAN,
            ),
            ThermalBarSpec("Transaxle Oil", num(t.transaxleOilC, 0, "°C"), normFrac(t.transaxleOilC, 0.0, 110.0), thermalColor(t.transaxleOilC, 15.0, 85.0, 100.0, p)),
            ThermalBarSpec("MG2 Inverter", num(t.inverterMotorC, 0, "°C"), normFrac(t.inverterMotorC, 0.0, 100.0), thermalColor(t.inverterMotorC, 10.0, 75.0, 90.0, p)),
            ThermalBarSpec("Gen Inverter", num(t.inverterGeneratorC, 0, "°C"), normFrac(t.inverterGeneratorC, 0.0, 100.0), thermalColor(t.inverterGeneratorC, 10.0, 75.0, 90.0, p)),
            ThermalBarSpec("Boost Converter", num(t.boostConverterC, 0, "°C"), normFrac(t.boostConverterC, 0.0, 100.0), thermalColor(t.boostConverterC, 10.0, 75.0, 90.0, p)),
            ThermalBarSpec("Inverter Coolant", num(t.inverterCoolantC, 0, "°C"), normFrac(t.inverterCoolantC, 0.0, 80.0), thermalColor(t.inverterCoolantC, 10.0, 60.0, 70.0, p)),
            ThermalBarSpec("HV Max / Intake", "${num(t.hvMaxC, 0, "°")}/${num(t.hvIntakeC, 0, "°")}", normFrac(t.hvMaxC, 0.0, 55.0), thermalColor(t.hvMaxC, 10.0, 38.0, 46.0, p)),
            ThermalBarSpec(
                "D-4S Fuel Rail",
                d.hfpActualKpa?.let { "%.1f MPa".format(Locale.US, it / 1000.0) } ?: "-- MPa",
                normFrac(d.hfpActualKpa, 0.0, 25000.0),
                if (d.hfpActualKpa == null) p.dim else AQUA,
            ),
            ThermalBarSpec(
                "GPF ΔP / HVAC",
                "${d.gpfDiffPKpa?.let { "%.1fkPa".format(Locale.US, it) } ?: "--"} · ${d.hvacEvapC?.let { "%.0f°".format(Locale.US, it) } ?: "--"}",
                normFrac(d.gpfDiffPKpa, 0.0, 20.0),
                if ((d.gpfDiffPKpa ?: 0.0) > 10.0) YELLOW else GREEN,
            ),
            ThermalBarSpec("12 V Bus", format12V(s), normFrac(s.auxVolts, 10.0, 15.0), if (s.dcdcActive == false) RED else GREEN),
            ThermalBarSpec("Fuel Tank", num(s.fuelLevelL, 1, "L"), normFrac(s.fuelLevelL, 0.0, 43.0), if ((s.fuelLevelL ?: 20.0) <= 7.0) RED else AQUA),
        )
        drawThermalGrid(c, b, cards, cols = 2, p = p)
    }

    private fun drawThermalCompact(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette) {
        val t = s.temps
        val d = s.diagnostics
        val cards = listOf(
            ThermalBarSpec("Coolant", num(t.coolantC, 0, "°C"), normFrac(t.coolantC, 0.0, 110.0), thermalColor(t.coolantC, 50.0, 98.0, 105.0, p)),
            ThermalBarSpec("Engine Oil", num(t.oilC, 0, "°C"), normFrac(t.oilC, 0.0, 125.0), thermalColor(t.oilC, 50.0, 105.0, 118.0, p)),
            ThermalBarSpec("Transaxle Oil", num(t.transaxleOilC, 0, "°C"), normFrac(t.transaxleOilC, 0.0, 110.0), thermalColor(t.transaxleOilC, 15.0, 85.0, 100.0, p)),
            ThermalBarSpec("MG2 Inverter", num(t.inverterMotorC, 0, "°C"), normFrac(t.inverterMotorC, 0.0, 100.0), thermalColor(t.inverterMotorC, 10.0, 75.0, 90.0, p)),
            ThermalBarSpec("Gen Inverter", num(t.inverterGeneratorC, 0, "°C"), normFrac(t.inverterGeneratorC, 0.0, 100.0), thermalColor(t.inverterGeneratorC, 10.0, 75.0, 90.0, p)),
            ThermalBarSpec("Inverter Coolant", num(t.inverterCoolantC, 0, "°C"), normFrac(t.inverterCoolantC, 0.0, 80.0), thermalColor(t.inverterCoolantC, 10.0, 60.0, 70.0, p)),
            ThermalBarSpec("HV Max / In", "${num(t.hvMaxC, 0, "°")}/${num(t.hvIntakeC, 0, "°")}", normFrac(t.hvMaxC, 0.0, 55.0), thermalColor(t.hvMaxC, 10.0, 38.0, 46.0, p)),
            ThermalBarSpec("D-4S Fuel Rail", d.hfpActualKpa?.let { "%.1f MPa".format(Locale.US, it / 1000.0) } ?: "-- MPa", normFrac(d.hfpActualKpa, 0.0, 25000.0), if (d.hfpActualKpa == null) p.dim else AQUA),
            ThermalBarSpec("12 V Bus", format12V(s), normFrac(s.auxVolts, 10.0, 15.0), if (s.dcdcActive == false) RED else GREEN),
            ThermalBarSpec("Fuel Tank", num(s.fuelLevelL, 1, "L"), normFrac(s.fuelLevelL, 0.0, 43.0), if ((s.fuelLevelL ?: 20.0) <= 7.0) RED else AQUA),
        )
        drawThermalGrid(c, b, cards, cols = 1, p = p)
    }

    private data class ThermalBarSpec(val label: String, val value: String, val fraction: Float, val color: Int)

    private fun drawThermalGrid(c: Canvas, b: Box, cards: List<ThermalBarSpec>, cols: Int, p: Palette) {
        val rows = (cards.size + cols - 1) / cols
        val colGap = if (cols > 1) b.width * 0.018f else 0f
        val rowGap = b.height * 0.018f
        val cardW = (b.width - colGap * (cols - 1)) / cols
        val cardH = (b.height - rowGap * (rows - 1)) / rows

        cards.forEachIndexed { idx, spec ->
            val colIdx = idx % cols
            val rowIdx = idx / cols
            val left = b.left + colIdx * (cardW + colGap)
            val top = b.top + rowIdx * (cardH + rowGap)
            val cb = Box(left, top, left + cardW, top + cardH)

            fill.color = p.elevated
            rect.set(cb.left, cb.top, cb.right, cb.bottom)
            c.drawRoundRect(rect, 10f, 10f, fill)
            stroke.color = p.border
            stroke.strokeWidth = 1f
            c.drawRoundRect(rect, 10f, 10f, stroke)

            val padX = cardW * 0.045f
            val lblSz = minOf(cardH * 0.38f, cardW * 0.068f)
            val valSz = minOf(cardH * 0.42f, cardW * 0.072f)
            val textY = cb.top + cardH * 0.50f
            label(c, spec.label, cb.left + padX, textY, lblSz, p.dim, Paint.Align.LEFT)
            label(c, spec.value, cb.right - padX, textY, valSz, spec.color, Paint.Align.RIGHT)

            val barTop = cb.bottom - cardH * 0.24f
            val barBot = cb.bottom - cardH * 0.10f
            val barRad = (barBot - barTop) * 0.5f
            fill.color = p.panel
            rect.set(cb.left + padX, barTop, cb.right - padX, barBot)
            c.drawRoundRect(rect, barRad, barRad, fill)
            if (spec.fraction > 0.01f) {
                fill.color = spec.color
                val fillW = (cb.width - padX * 2f) * spec.fraction.coerceIn(0.03f, 1f)
                rect.set(cb.left + padX, barTop, cb.left + padX + fillW, barBot)
                c.drawRoundRect(rect, barRad, barRad, fill)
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

        val cells: List<Pair<String, Int>> = if (compact) {
            listOf(
                ("AVG " + num(s.avgL100, 1, "L/100")) to p.text,
                ("FUEL " + num(s.fuelLevelL, 1, "L")) to p.text,
                ("COOL ${num(s.temps.coolantC, 0, "°")} · OIL ${num(s.temps.oilC, 0, "°")}") to p.text,
            )
        } else {
            val rangeStr = s.estimatedRangeKm?.let { " · ~%.0fkm".format(Locale.US, it) } ?: ""
            val rightCell = if (s.tpms.lowPressureAlert && s.tpms.minPressureBar != null) {
                val minThr = s.tpms.tires.mapNotNull { it.thresholdBar }.minOrNull() ?: 1.91
                val col = if (s.tpms.minPressureBar!! <= minThr) RED else YELLOW
                ("TIRE %.2f bar".format(Locale.US, s.tpms.minPressureBar)) to col
            } else {
                ("12V " + num(s.auxVolts, 1, "V")) to (if (s.dcdcActive == false) RED else GREEN)
            }
            listOf(
                ("AVG " + num(s.avgL100, 1, "L/100")) to p.text,
                ("TRIP " + "%.1f km".format(Locale.US, s.tripKm)) to p.text,
                ("FUEL " + num(s.fuelLevelL, 1, "L") + rangeStr) to AQUA,
                ("COOL ${num(s.temps.coolantC, 0, "°")} · OIL ${num(s.temps.oilC, 0, "°")}") to p.text,
                rightCell,
            )
        }
        val linkReserve = b.height * 0.90f
        val cellW = (b.width - linkReserve) / cells.size
        val baseSize = minOf(b.height * 0.42f, cellW * 0.135f)
        text.textSize = baseSize
        val widest = cells.maxOfOrNull { text.measureText(it.first) } ?: 0f
        val textSize = if (widest > cellW * 0.88f && widest > 1f) {
            baseSize * (cellW * 0.88f / widest)
        } else {
            baseSize
        }
        cells.forEachIndexed { i, (value, color) ->
            label(c, value, b.left + cellW * (i + 0.5f), b.centerY + b.height * 0.16f, textSize, color)
        }
        fill.color = when (s.link) {
            LinkState.LIVE -> GREEN
            LinkState.CONNECTING -> YELLOW
            else -> RED
        }
        c.drawCircle(b.right - b.height * 0.42f, b.centerY, b.height * 0.15f, fill)
    }

    private fun drawPanelCard(c: Canvas, box: Box, accent: Int, p: Palette) {
        val radius = minOf(box.width, box.height) * 0.045f
        fill.color = p.elevated
        rect.set(box.left, box.top, box.right, box.bottom)
        c.drawRoundRect(rect, radius, radius, fill)
        stroke.color = withAlpha(accent, 110)
        stroke.strokeWidth = 1.4f
        c.drawRoundRect(rect, radius, radius, stroke)
    }

    private fun drawFitBitmap(c: Canvas, bmp: Bitmap, box: Box, alpha: Int) {
        val bw = bmp.width.toFloat()
        val bh = bmp.height.toFloat()
        if (bw <= 0f || bh <= 0f || box.width <= 0f || box.height <= 0f) return
        val scale = minOf(box.width / bw, box.height / bh)
        val w = bw * scale
        val h = bh * scale
        val cx = box.centerX
        val cy = box.centerY
        rect.set(cx - w * 0.5f, cy - h * 0.5f, cx + w * 0.5f, cy + h * 0.5f)
        bmpPaint.alpha = alpha.coerceIn(0, 255)
        c.drawBitmap(bmp, null, rect, bmpPaint)
    }

    private fun drawPassiveRail(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, p: Palette) {
        stroke.color = p.border
        stroke.strokeWidth = 2.0f
        c.drawLine(x1, y1, x2, y2, stroke)
    }

    private fun drawFlowNode(c: Canvas, box: Box, title: String, value: String, accent: Int, p: Palette) {
        val radius = minOf(box.width, box.height) * 0.20f
        fill.color = p.elevated
        rect.set(box.left, box.top, box.right, box.bottom)
        c.drawRoundRect(rect, radius, radius, fill)

        stroke.color = withAlpha(accent, 145)
        stroke.strokeWidth = 1.6f
        c.drawRoundRect(rect, radius, radius, stroke)

        fill.color = accent
        rect.set(box.left + box.width * 0.20f, box.top, box.right - box.width * 0.20f, box.top + 3.2f)
        c.drawRoundRect(rect, 2f, 2f, fill)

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
        fill.color = color
        rect.set(cx - w * 0.30f, cy - h * 0.55f, cx - w * 0.12f, cy - h * 0.40f)
        c.drawRect(rect, fill)
        rect.set(cx + w * 0.12f, cy - h * 0.55f, cx + w * 0.30f, cy - h * 0.40f)
        c.drawRect(rect, fill)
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
        val topH = b.height * 0.59f
        val topBottom = b.top + topH
        val centerBox = Box(b.left, b.top, b.right, topBottom)

        when (heroMode) {
            DriveHeroMode.POWER_FLOW -> drawPowerFlowCenter(c, centerBox, s, p, compact = true)
            DriveHeroMode.ECONOMY -> {
                val cx = centerBox.centerX
                val maxW = centerBox.width
                val (heroTitle, unitTxt, heroColor) = when {
                    s.evMode -> Triple("EV", "0.0 L/100", GREEN)
                    s.avgL100 != null -> Triple("%.1f".format(Locale.US, s.avgL100), "L/100 AVG", p.text)
                    else -> Triple("--", "L/100 AVG", p.dim)
                }
                label(c, heroTitle, cx, b.top + topH * 0.36f, minOf(topH * 0.36f, maxW * 0.28f), heroColor)
                label(c, "$unitTxt · EV ${pct(s.evDistancePct)}", cx, b.top + topH * 0.56f, minOf(topH * 0.105f, maxW * 0.068f), p.text)
                val rangeStr = s.estimatedRangeKm?.let { " · ~%.0f km".format(Locale.US, it) } ?: ""
                label(c, "FUEL ${num(s.fuelLevelL, 1, "L")}$rangeStr", cx, b.top + topH * 0.76f, minOf(topH * 0.10f, maxW * 0.065f), AQUA)
                val spd = s.speedKmh?.let { "%.0f km/h".format(Locale.US, it) } ?: "-- km/h"
                val warm = s.warmup?.let { " · ${it.label}" } ?: ""
                label(c, "$spd$warm", cx, b.top + topH * 0.94f, minOf(topH * 0.098f, maxW * 0.066f), p.dim)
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
                label(c, heroTitle, cx, b.top + topH * 0.38f, minOf(topH * 0.38f, maxW * 0.30f), heroColor)
                label(c, "AVG ${pct(s.tripIceThermalEffPct)} · SYS ${pct(s.tripHybridThermalEffPct)}", cx, b.top + topH * 0.57f, minOf(topH * 0.105f, maxW * 0.068f), p.text)
                label(c, "R ${energy(s.regenBrakeWh)} · E ${energy(s.engineChargeWh)}", cx, b.top + topH * 0.76f, minOf(topH * 0.098f, maxW * 0.064f), AQUA)
                val spd = s.speedKmh?.let { "%.0f km/h".format(Locale.US, it) } ?: "-- km/h"
                val warm = s.warmup?.let { " · ${it.label}" } ?: ""
                label(c, "$spd$warm", cx, b.top + topH * 0.94f, minOf(topH * 0.098f, maxW * 0.066f), p.dim)
            }
        }

        val botTop = topBottom + b.height * 0.025f
        val gap = b.width * 0.025f
        val cardW = (b.width - gap) * 0.5f
        drawEnergyRecoveryCard(c, Box(b.left, botTop, b.left + cardW, b.bottom), s, p, compact = true)
        drawSocBrakeCard(c, Box(b.right - cardW, botTop, b.right, b.bottom), s, p, compact = true)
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

    private fun normFrac(value: Double?, min: Double, max: Double): Float {
        if (value == null || max <= min) return 0f
        return ((value - min) / (max - min)).toFloat().coerceIn(0f, 1f)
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

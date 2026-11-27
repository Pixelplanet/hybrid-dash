package com.tomwi.hybriddash.render

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import com.tomwi.hybriddash.core.domain.model.BrakeEvent
import com.tomwi.hybriddash.core.domain.model.BrakeState
import com.tomwi.hybriddash.core.domain.model.BsfcBand
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import java.util.Locale

enum class DashView { DRIVE, THERMAL }

enum class LayoutMode { WIDE, COMPACT }

/** Draws the dashboard on a plain [Canvas], shared by the Android Auto surface and the phone preview. */
class TelemetryCanvasRenderer {
    private class Palette(val background: Int, val panel: Int, val text: Int, val dim: Int)

    private data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    private val night = Palette(0xFF0B0E11.toInt(), 0xFF1E252C.toInt(), 0xFFF2F5F7.toInt(), 0xFF8A97A3.toInt())
    private val day = Palette(0xFFF4F6F8.toInt(), 0xFFD9DEE3.toInt(), 0xFF101418.toInt(), 0xFF5B6770.toInt())
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    private val rect = RectF()

    fun draw(canvas: Canvas, area: Rect, state: HybridTelemetryState, view: DashView, dark: Boolean) {
        drawInBounds(
            canvas = canvas,
            left = area.left.toFloat(),
            top = area.top.toFloat(),
            right = area.right.toFloat(),
            bottom = area.bottom.toFloat(),
            state = state,
            view = view,
            dark = dark,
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
            DashView.DRIVE -> if (mode == LayoutMode.COMPACT) drawDriveCompact(canvas, body, state, p) else drawDriveWide(canvas, body, state, p)
            DashView.THERMAL -> if (mode == LayoutMode.COMPACT) drawThermalCompact(canvas, body, state, p) else drawThermalWide(canvas, body, state, p)
        }
        drawStrip(canvas, Box(body.left, bottom - strip, body.right, bottom - pad * 0.5f), state, p, compact = mode == LayoutMode.COMPACT)
    }

    private fun drawDriveWide(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette) {
        val h = b.height
        val barTop = b.top + h * 0.12f
        val barBottom = b.bottom - h * 0.14f
        val barW = b.width * 0.07f
        val gap = b.width * 0.045f

        val iceX = b.left + gap / 2
        labeledPowerBar(c, "ICE", num(s.iceKw, 0, "kW"), iceX, barTop, barW, barBottom, 0f, ((s.iceKw ?: 0.0) / ICE_MAX_KW).toFloat(), iceColor(s, p), b.top + h * 0.08f, b.bottom, h * 0.07f, h * 0.075f, p)

        val hvX = iceX + barW + gap
        val hv = ((s.hvKw ?: 0.0) / HV_MAX_KW).toFloat().coerceIn(-1f, 1f)
        labeledPowerBar(c, "HV", num(s.hvKw, 0, "kW"), hvX, barTop, barW, barBottom, 0.5f, 0.5f + hv / 2, hvColor(hv), b.top + h * 0.08f, b.bottom, h * 0.07f, h * 0.075f, p)

        val socX = b.right - gap / 2 - barW
        labeledPowerBar(c, "SOC", num(s.socPct, 0, "%"), socX, barTop, barW, barBottom, 0f, ((s.socPct ?: 0.0) / 100.0).toFloat(), socColor(s.socPct, p), b.top + h * 0.08f, b.bottom, h * 0.07f, h * 0.075f, p)

        val brakeW = barW * 2.1f
        val brakeX = socX - gap - brakeW
        fill.color = brakeColor(s.brake, p)
        c.drawCircle(brakeX + brakeW / 2, barTop + h * 0.16f, h * 0.13f, fill)
        label(c, "BRAKE", brakeX + brakeW / 2, b.top + h * 0.08f, h * 0.07f, p.dim)
        drawBrakePips(c, brakeX, barBottom - h * 0.3f, brakeW, barBottom, s.brakeHistory, p)

        val centerLeft = hvX + barW + gap * 0.6f
        val centerRight = brakeX - gap * 0.6f
        val maxCenterW = (centerRight - centerLeft).coerceAtLeast(120f)
        drawEfficiencyHero(c, (centerLeft + centerRight) * 0.5f, b.top, h, maxCenterW, s, p)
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
        label(c, "THERMAL EFF", cx, top + h * 0.08f, minOf(h * 0.068f, maxW * 0.062f), p.dim)
        label(c, heroTitle, cx, top + h * 0.40f, minOf(h * 0.34f, maxW * 0.32f), heroColor)

        val avgSub = "AVG ${pct(s.tripIceThermalEffPct)} · SYS ${pct(s.tripHybridThermalEffPct)}"
        label(c, avgSub, cx, top + h * 0.54f, minOf(h * 0.082f, maxW * 0.064f), p.text)

        val energySize = minOf(h * 0.078f, maxW * 0.060f)
        val halfOffset = maxW * 0.24f
        label(c, "REGEN ${energy(s.regenBrakeWh)}", cx - halfOffset, top + h * 0.70f, energySize, GREEN)
        label(c, "ENG→HV ${energy(s.engineChargeWh)}", cx + halfOffset, top + h * 0.70f, energySize, AQUA)

        val gpsText = s.gpsSpeedKmh?.let { " · GPS %.0f".format(Locale.US, it) } ?: ""
        val speedLine = "${s.speedKmh?.let { "%.0f km/h".format(Locale.US, it) } ?: "-- km/h"}$gpsText"
        label(c, speedLine, cx, top + h * 0.85f, minOf(h * 0.078f, maxW * 0.062f), p.dim)

        val engine = when {
            s.evMode -> "EV"
            (s.iceRpm ?: 0.0) > 50 -> "%.0f rpm".format(Locale.US, s.iceRpm)
            else -> "ICE off"
        }
        val warmupTag = s.warmup?.let { " · ${it.label}" } ?: ""
        val bottomColor = if (s.warmup != null && s.warmup!!.ordinal >= 4) GREEN else p.text
        label(c, "$engine$warmupTag", cx, top + h, minOf(h * 0.09f, maxW * 0.070f), bottomColor)
    }

    private fun drawDriveCompact(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette) {
        val topH = b.height * 0.54f
        val topBottom = b.top + topH

        // Top-left efficiency + energy hero, leaving upper-right band for Brake Coach
        val cx = b.left + b.width * 0.36f
        val maxW = b.width * 0.66f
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
        label(
            c,
            "AVG ${pct(s.tripIceThermalEffPct)} · SYS ${pct(s.tripHybridThermalEffPct)}",
            cx,
            b.top + topH * 0.57f,
            minOf(topH * 0.105f, maxW * 0.072f),
            p.text,
        )
        label(
            c,
            "R ${energy(s.regenBrakeWh)} · E ${energy(s.engineChargeWh)}",
            cx,
            b.top + topH * 0.76f,
            minOf(topH * 0.098f, maxW * 0.068f),
            AQUA,
        )
        val spd = s.speedKmh?.let { "%.0f km/h".format(Locale.US, it) } ?: "-- km/h"
        val warm = s.warmup?.let { " · ${it.label}" } ?: ""
        label(c, "$spd$warm", cx, b.top + topH * 0.94f, minOf(topH * 0.098f, maxW * 0.070f), p.dim)

        val brakeW = minOf(b.width * 0.28f, topH * 0.65f)
        val brakeLeft = b.right - brakeW
        val brakeCx = brakeLeft + brakeW * 0.5f
        val radius = minOf(brakeW * 0.30f, topH * 0.16f)
        label(c, "BRAKE", brakeCx, b.top + topH * 0.11f, topH * 0.09f, p.dim)
        fill.color = brakeColor(s.brake, p)
        c.drawCircle(brakeCx, b.top + topH * 0.36f, radius, fill)
        drawBrakePips(c, brakeLeft, topBottom - topH * 0.28f, brakeW, topBottom - topH * 0.04f, s.brakeHistory, p)

        // Bottom band: 3 evenly spaced power / SOC bars
        val botTop = topBottom + b.height * 0.03f
        val botH = b.bottom - botTop
        val barTop = botTop + botH * 0.16f
        val barBottom = b.bottom - botH * 0.17f
        val colW = b.width / 3f
        val barW = minOf(colW * 0.42f, 56f)
        val titleY = botTop + botH * 0.11f
        val titleSize = botH * 0.11f
        val valSize = botH * 0.12f

        val hv = ((s.hvKw ?: 0.0) / HV_MAX_KW).toFloat().coerceIn(-1f, 1f)
        labeledPowerBar(c, "ICE", num(s.iceKw, 0, "kW"), b.left + colW * 0.5f - barW * 0.5f, barTop, barW, barBottom, 0f, ((s.iceKw ?: 0.0) / ICE_MAX_KW).toFloat(), iceColor(s, p), titleY, b.bottom, titleSize, valSize, p)
        labeledPowerBar(c, "HV", num(s.hvKw, 0, "kW"), b.left + colW * 1.5f - barW * 0.5f, barTop, barW, barBottom, 0.5f, 0.5f + hv / 2, hvColor(hv), titleY, b.bottom, titleSize, valSize, p)
        labeledPowerBar(c, "SOC", num(s.socPct, 0, "%"), b.left + colW * 2.5f - barW * 0.5f, barTop, barW, barBottom, 0f, ((s.socPct ?: 0.0) / 100.0).toFloat(), socColor(s.socPct, p), titleY, b.bottom, titleSize, valSize, p)
    }

    private fun drawThermalWide(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette) {
        val t = s.temps
        val cells = listOf(
            "Coolant" to num(t.coolantC, 0, "°C"), "Engine oil" to num(t.oilC, 0, "°C"),
            "Catalyst" to num(t.catalystC, 0, "°C"), "Transaxle oil" to num(t.transaxleOilC, 0, "°C"),
            "MG2 inverter" to num(t.inverterMotorC, 0, "°C"), "Gen inverter" to num(t.inverterGeneratorC, 0, "°C"),
            "Boost converter" to num(t.boostConverterC, 0, "°C"), "Inverter coolant" to num(t.inverterCoolantC, 0, "°C"),
            "HV battery max" to num(t.hvMaxC, 0, "°C"), "HV battery min" to num(t.hvMinC, 0, "°C"),
            "HV fan" to num(s.hvFanPct, 0, "%"), "12 V" to format12V(s),
        )
        val rows = (cells.size + 1) / 2
        val rowH = b.height / rows
        cells.forEachIndexed { i, (name, value) ->
            val left = b.left + (i % 2) * b.width / 2
            val y = b.top + (i / 2) * rowH + rowH * 0.7f
            label(c, name, left + b.width * 0.02f, y, rowH * 0.42f, p.dim, Paint.Align.LEFT)
            label(c, value, left + b.width * 0.46f, y, rowH * 0.55f, p.text, Paint.Align.RIGHT)
        }
    }

    private fun drawThermalCompact(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette) {
        val t = s.temps
        val cells = listOf(
            "Coolant" to num(t.coolantC, 0, "°C"),
            "Engine oil" to num(t.oilC, 0, "°C"),
            "Transaxle oil" to num(t.transaxleOilC, 0, "°C"),
            "MG2 inverter" to num(t.inverterMotorC, 0, "°C"),
            "HV battery max" to num(t.hvMaxC, 0, "°C"),
            "HV battery min" to num(t.hvMinC, 0, "°C"),
            "HV fan" to num(s.hvFanPct, 0, "%"),
            "12 V" to format12V(s),
        )
        val rowH = b.height / cells.size
        val labelSize = minOf(rowH * 0.46f, b.width * 0.062f)
        val valueSize = minOf(rowH * 0.52f, b.width * 0.066f)
        cells.forEachIndexed { i, (name, value) ->
            val y = b.top + i * rowH + rowH * 0.72f
            label(c, name, b.left + b.width * 0.03f, y, labelSize, p.dim, Paint.Align.LEFT)
            label(c, value, b.right - b.width * 0.03f, y, valueSize, p.text, Paint.Align.RIGHT)
        }
    }

    private fun drawStrip(c: Canvas, b: Box, s: HybridTelemetryState, p: Palette, compact: Boolean) {
        fill.color = p.panel
        rect.set(b.left, b.top, b.right, b.bottom)
        c.drawRoundRect(rect, b.height * 0.25f, b.height * 0.25f, fill)
        val cells = if (compact) {
            listOf(
                "NOW " + num(s.instantL100, 1, ""),
                "COOL " + num(s.temps.coolantC, 0, "°C"),
                "HV " + num(s.temps.hvMaxC, 0, "°C"),
            )
        } else {
            val tail = s.speedDeltaKmh?.let { "GPS Δ%+.0f".format(Locale.US, it) }
                ?: "%.0f req/s".format(Locale.US, s.requestsPerSecond)
            listOf(
                "NOW " + num(s.instantL100, 1, ""),
                "AVG " + num(s.avgL100, 1, "L/100"),
                "COOL " + num(s.temps.coolantC, 0, "°C"),
                "HV " + num(s.temps.hvMaxC, 0, "°C"),
                tail,
            )
        }
        val linkReserve = b.height * 0.85f
        val cellW = (b.width - linkReserve) / cells.size
        val textSize = minOf(b.height * 0.46f, cellW * 0.17f)
        cells.forEachIndexed { i, value ->
            label(c, value, b.left + cellW * (i + 0.5f), b.centerY + b.height * 0.17f, textSize, p.text)
        }
        fill.color = when (s.link) {
            LinkState.LIVE -> GREEN
            LinkState.CONNECTING -> YELLOW
            else -> RED
        }
        c.drawCircle(b.right - b.height * 0.4f, b.centerY, b.height * 0.14f, fill)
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
    ) {
        bar(c, x, barTop, barW, barBottom, from, to, color, p)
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

    /** A vertical bar in a rounded track, filled between two fractions of its height measured from the bottom. */
    private fun bar(c: Canvas, x: Float, top: Float, width: Float, bottom: Float, from: Float, to: Float, color: Int, p: Palette) {
        val radius = width * 0.2f
        fill.color = p.panel
        rect.set(x, top, x + width, bottom)
        c.drawRoundRect(rect, radius, radius, fill)
        val lo = minOf(from, to).coerceIn(0f, 1f)
        val hi = maxOf(from, to).coerceIn(0f, 1f)
        fill.color = color
        rect.set(x, bottom - (bottom - top) * hi, x + width, bottom - (bottom - top) * lo)
        c.drawRoundRect(rect, radius, radius, fill)
    }

    private fun label(c: Canvas, value: String, x: Float, y: Float, size: Float, color: Int, align: Paint.Align = Paint.Align.CENTER) {
        text.color = color
        text.textSize = size
        text.textAlign = align
        c.drawText(value, x, y, text)
    }

    private fun iceColor(s: HybridTelemetryState, p: Palette): Int = when (s.bsfcBand) {
        BsfcBand.OPTIMAL -> CYAN
        BsfcBand.GOOD -> YELLOW
        BsfcBand.FAIR -> ORANGE
        BsfcBand.POOR -> RED
        null -> p.dim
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
        val cur = s.auxCurrentA?.let { " (%+.1fA)".format(Locale.US, it) } ?: ""
        val state = when (s.dcdcActive) {
            true -> " ON"
            false -> " OFF"
            null -> ""
        }
        return "$base$cur$state"
    }

    private fun pct(value: Double?): String =
        if (value == null) "--" else "%.0f%%".format(Locale.US, value)

    private fun energy(wh: Double): String =
        if (wh >= 1000.0) "%.2fkWh".format(Locale.US, wh / 1000.0) else "%.0fWh".format(Locale.US, wh)

    private fun num(value: Double?, decimals: Int, unit: String): String =
        if (value == null) "--" else "%.${decimals}f".format(Locale.US, value) + if (unit.isEmpty()) "" else " $unit"

    companion object {
        private const val ICE_MAX_KW = 130.0
        private const val HV_MAX_KW = 30.0
        private val CYAN = 0xFF00E5FF.toInt()
        private val AQUA = 0xFF40C4FF.toInt()
        private val GREEN = 0xFF00E676.toInt()
        private val YELLOW = 0xFFFFD600.toInt()
        private val ORANGE = 0xFFFF9100.toInt()
        private val RED = 0xFFFF3D00.toInt()
        private val PURPLE = 0xFFD500F9.toInt()

        /** Selects wide horizontal vs compact split-screen/portrait layout for the active surface bounds. */
        internal fun chooseLayout(width: Float, height: Float): LayoutMode =
            if (width < height * 1.35f || width < 560f) LayoutMode.COMPACT else LayoutMode.WIDE
    }
}

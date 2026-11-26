package com.tomwi.hybriddash.render

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import com.tomwi.hybriddash.core.domain.model.BrakeState
import com.tomwi.hybriddash.core.domain.model.BsfcBand
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import java.util.Locale

enum class DashView { DRIVE, THERMAL }

/** Draws the dashboard on a plain [Canvas], shared by the Android Auto surface and the phone preview. */
class TelemetryCanvasRenderer {
    private class Palette(val background: Int, val panel: Int, val text: Int, val dim: Int)

    private val night = Palette(0xFF0B0E11.toInt(), 0xFF1E252C.toInt(), 0xFFF2F5F7.toInt(), 0xFF8A97A3.toInt())
    private val day = Palette(0xFFF4F6F8.toInt(), 0xFFD9DEE3.toInt(), 0xFF101418.toInt(), 0xFF5B6770.toInt())
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    private val rect = RectF()

    fun draw(canvas: Canvas, area: Rect, state: HybridTelemetryState, view: DashView, dark: Boolean) {
        val p = if (dark) night else day
        canvas.drawColor(p.background)
        if (area.width() < 100 || area.height() < 100) return
        val pad = area.height() * 0.04f
        val strip = area.height() * 0.13f
        val body = RectF(area.left + pad, area.top + pad, area.right - pad, area.bottom - strip - pad)
        when (view) {
            DashView.DRIVE -> drawDrive(canvas, body, state, p)
            DashView.THERMAL -> drawThermal(canvas, body, state, p)
        }
        drawStrip(canvas, RectF(body.left, area.bottom - strip, body.right, area.bottom - pad / 2), state, p)
    }

    private fun drawDrive(c: Canvas, b: RectF, s: HybridTelemetryState, p: Palette) {
        val h = b.height()
        val barTop = b.top + h * 0.12f
        val barBottom = b.bottom - h * 0.14f
        val barW = b.width() * 0.07f
        val gap = b.width() * 0.05f

        // ICE power, coloured by BSFC
        val iceX = b.left + gap / 2
        val iceColor = when (s.bsfcBand) {
            BsfcBand.OPTIMAL -> CYAN
            BsfcBand.GOOD -> YELLOW
            BsfcBand.FAIR -> ORANGE
            BsfcBand.POOR -> RED
            null -> p.dim
        }
        bar(c, iceX, barTop, barW, barBottom, 0f, ((s.iceKw ?: 0.0) / ICE_MAX_KW).toFloat(), iceColor, p)
        label(c, "ICE", iceX + barW / 2, b.top + h * 0.08f, h * 0.07f, p.dim)
        label(c, num(s.iceKw, 0, "kW"), iceX + barW / 2, b.bottom, h * 0.075f, p.text)

        // HV battery power around a centre zero: discharge up, charge down
        val hvX = iceX + barW + gap
        val hv = ((s.hvKw ?: 0.0) / HV_MAX_KW).toFloat().coerceIn(-1f, 1f)
        bar(c, hvX, barTop, barW, barBottom, 0.5f, 0.5f + hv / 2, if (hv >= 0) AQUA else GREEN, p)
        label(c, "HV", hvX + barW / 2, b.top + h * 0.08f, h * 0.07f, p.dim)
        label(c, num(s.hvKw, 0, "kW"), hvX + barW / 2, b.bottom, h * 0.075f, p.text)

        // Speed, engine state
        val cx = b.centerX()
        label(c, s.speedKmh?.let { "%.0f".format(Locale.US, it) } ?: "--", cx, b.top + h * 0.52f, h * 0.46f, p.text)
        label(c, "km/h", cx, b.top + h * 0.64f, h * 0.08f, p.dim)
        val engine = when {
            s.evMode -> "EV"
            (s.iceRpm ?: 0.0) > 50 -> "%.0f rpm".format(Locale.US, s.iceRpm)
            else -> "ICE off"
        }
        label(c, engine, cx, b.top + h * 0.82f, h * 0.11f, if (s.evMode) GREEN else p.text)
        s.warmup?.let { label(c, it.label, cx, b.bottom, h * 0.1f, if (it.ordinal >= 4) GREEN else YELLOW) }

        // State of charge
        val socX = b.right - gap / 2 - barW
        val soc = s.socPct
        val socColor = when {
            soc == null -> p.dim
            soc < 40 -> RED
            soc < 45 -> YELLOW
            soc > 72 -> PURPLE
            else -> GREEN
        }
        bar(c, socX, barTop, barW, barBottom, 0f, ((soc ?: 0.0) / 100).toFloat(), socColor, p)
        label(c, "SOC", socX + barW / 2, b.top + h * 0.08f, h * 0.07f, p.dim)
        label(c, num(soc, 0, "%"), socX + barW / 2, b.bottom, h * 0.075f, p.text)

        // Brake coach: live state plus the last five events, newest on the right
        val brakeX = socX - gap - barW * 2.2f
        val brakeW = barW * 2.2f
        fill.color = when (s.brake) {
            BrakeState.NONE -> p.panel
            BrakeState.REGEN -> GREEN
            BrakeState.FRICTION -> RED
        }
        c.drawCircle(brakeX + brakeW / 2, barTop + h * 0.16f, h * 0.13f, fill)
        label(c, "BRAKE", brakeX + brakeW / 2, b.top + h * 0.08f, h * 0.07f, p.dim)
        val slot = brakeW / 5
        for (i in 0 until 5) {
            val event = s.brakeHistory.getOrNull(s.brakeHistory.size - 5 + i)
            fill.color = when {
                event == null -> p.panel
                event.regenShare >= 0.9 -> GREEN
                event.regenShare >= 0.6 -> YELLOW
                else -> RED
            }
            rect.set(brakeX + i * slot + slot * 0.12f, barBottom - h * 0.3f, brakeX + (i + 1) * slot - slot * 0.12f, barBottom)
            c.drawRoundRect(rect, slot * 0.2f, slot * 0.2f, fill)
        }
    }

    private fun drawThermal(c: Canvas, b: RectF, s: HybridTelemetryState, p: Palette) {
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
        val rowH = b.height() / rows
        cells.forEachIndexed { i, (name, value) ->
            val left = b.left + (i % 2) * b.width() / 2
            val y = b.top + (i / 2) * rowH + rowH * 0.7f
            label(c, name, left + b.width() * 0.02f, y, rowH * 0.42f, p.dim, Paint.Align.LEFT)
            label(c, value, left + b.width() * 0.46f, y, rowH * 0.55f, p.text, Paint.Align.RIGHT)
        }
    }

    private fun drawStrip(c: Canvas, b: RectF, s: HybridTelemetryState, p: Palette) {
        fill.color = p.panel
        c.drawRoundRect(b, b.height() * 0.25f, b.height() * 0.25f, fill)
        val cells = listOf(
            "NOW " + num(s.instantL100, 1, ""), "AVG " + num(s.avgL100, 1, "L/100"),
            "COOL " + num(s.temps.coolantC, 0, "°C"), "HV " + num(s.temps.hvMaxC, 0, "°C"),
            "%.0f req/s".format(Locale.US, s.requestsPerSecond),
        )
        val cellW = b.width() / cells.size
        cells.forEachIndexed { i, value ->
            label(c, value, b.left + cellW * (i + 0.5f), b.centerY() + b.height() * 0.17f, b.height() * 0.46f, p.text)
        }
        fill.color = when (s.link) {
            LinkState.LIVE -> GREEN
            LinkState.CONNECTING -> YELLOW
            else -> RED
        }
        c.drawCircle(b.right - b.height() * 0.4f, b.centerY(), b.height() * 0.14f, fill)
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

    private fun num(value: Double?, decimals: Int, unit: String): String =
        if (value == null) "--" else "%.${decimals}f".format(Locale.US, value) + if (unit.isEmpty()) "" else " $unit"

    private companion object {
        const val ICE_MAX_KW = 130.0
        const val HV_MAX_KW = 30.0
        val CYAN = 0xFF00E5FF.toInt()
        val AQUA = 0xFF40C4FF.toInt()
        val GREEN = 0xFF00E676.toInt()
        val YELLOW = 0xFFFFD600.toInt()
        val ORANGE = 0xFFFF9100.toInt()
        val RED = 0xFFFF3D00.toInt()
        val PURPLE = 0xFFD500F9.toInt()
    }
}

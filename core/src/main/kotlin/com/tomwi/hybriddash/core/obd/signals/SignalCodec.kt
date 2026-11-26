package com.tomwi.hybriddash.core.obd.signals

import kotlin.math.roundToLong

object SignalCodec {
    /** Decodes [fmt] from [data] (bytes after the PID echo); null when the response is too short or holds a null marker. */
    fun decode(fmt: SignalFormat, data: ByteArray): Double? {
        if (fmt.len !in 1..32 || fmt.bix + fmt.len > data.size * 8) return null
        var raw = 0L
        for (bit in fmt.bix until fmt.bix + fmt.len) {
            raw = (raw shl 1) or ((data[bit / 8].toLong() shr (7 - bit % 8)) and 1)
        }
        if (fmt.sign && raw and (1L shl (fmt.len - 1)) != 0L) raw -= 1L shl fmt.len
        val value = raw * fmt.mul / fmt.div + fmt.add
        if (fmt.nullmax != null && value >= fmt.nullmax) return null
        if (fmt.nullmin != null && value <= fmt.nullmin) return null
        return value
    }

    /** Inverse of [decode], used by the simulator to build realistic ECU responses. */
    fun encode(fmt: SignalFormat, value: Double, into: ByteArray) {
        require(fmt.len in 1..32 && fmt.bix + fmt.len <= into.size * 8) { "Signal does not fit in ${into.size} bytes" }
        val min = if (fmt.sign) -(1L shl (fmt.len - 1)) else 0L
        val max = if (fmt.sign) (1L shl (fmt.len - 1)) - 1 else (1L shl fmt.len) - 1
        val raw = ((value - fmt.add) * fmt.div / fmt.mul).roundToLong().coerceIn(min, max)
        for (i in 0 until fmt.len) {
            val bit = fmt.bix + i
            val mask = 1 shl (7 - bit % 8)
            val on = (raw shr (fmt.len - 1 - i)) and 1 == 1L
            into[bit / 8] = (if (on) into[bit / 8].toInt() or mask else into[bit / 8].toInt() and mask.inv()).toByte()
        }
    }
}

package com.tomwi.hybriddash.core.obd.protocol

sealed interface ParsedResponse {
    /** Reassembled ISO-TP payloads (service byte first) keyed by responding CAN id, e.g. "7E8". */
    data class Frames(val payloads: Map<String, ByteArray>) : ParsedResponse
    data object NoData : ParsedResponse
    data class Error(val message: String) : ParsedResponse
}

/**
 * Parses ELM327/STN output for 11-bit CAN with headers on (`ATH1`) and spaces off (`ATS0`):
 * each line is a 3-char CAN id followed by the raw frame including its ISO-TP PCI byte.
 */
object ElmResponseParser {
    private val errors = listOf(
        "CAN ERROR", "BUS INIT", "BUS BUSY", "BUS ERROR", "FB ERROR", "DATA ERROR", "RX ERROR",
        "BUFFER FULL", "UNABLE TO CONNECT", "STOPPED", "LV RESET", "ACT ALERT", "ERR", "?",
    )
    private val hex = Regex("[0-9A-F]+")

    fun lines(text: String): List<String> =
        text.split('\r', '\n').map { it.replace(">", "").trim().uppercase() }.filter { it.isNotEmpty() }

    fun parse(text: String, extendedAddressing: Boolean = false): ParsedResponse {
        val lines = lines(text).filterNot { it.startsWith("SEARCHING") }
        if (lines.isEmpty() || lines.any { it == "NO DATA" }) return ParsedResponse.NoData
        lines.firstOrNull { line -> errors.any { line == it || (it.length > 1 && line.contains(it)) } }
            ?.let { return ParsedResponse.Error(it) }

        class Pending(var expected: Int, val bytes: MutableList<Byte> = mutableListOf())
        val pending = LinkedHashMap<String, Pending>()
        for (line in lines) {
            val compact = line.replace(" ", "")
            if (!hex.matches(compact) || compact.length < 5 || compact.length % 2 == 0) {
                return ParsedResponse.Error("Unparseable line: $line")
            }
            val id = compact.substring(0, 3)
            val rawFrame = compact.substring(3).chunked(2).map { it.toInt(16).toByte() }
            val frame = if (extendedAddressing) {
                if (rawFrame.size < 2) return ParsedResponse.Error("Short extended frame: $line")
                rawFrame.drop(1)
            } else {
                rawFrame
            }
            val pci = frame[0].toInt() and 0xFF
            when (pci shr 4) {
                0 -> {
                    val data = frame.drop(1).take(pci and 0x0F)
                    val responsePending = data.size == 3 && data[0] == 0x7F.toByte() && data[2] == 0x78.toByte()
                    if (!responsePending) pending[id] = Pending(pci and 0x0F, data.toMutableList())
                }
                1 -> {
                    if (frame.size < 2) return ParsedResponse.Error("Short first frame: $line")
                    val total = ((pci and 0x0F) shl 8) or (frame[1].toInt() and 0xFF)
                    pending[id] = Pending(total, frame.drop(2).toMutableList())
                }
                2 -> pending[id]?.bytes?.addAll(frame.drop(1)) ?: return ParsedResponse.Error("Orphan consecutive frame: $line")
                else -> return ParsedResponse.Error("Unexpected PCI in: $line")
            }
        }
        val payloads = LinkedHashMap<String, ByteArray>()
        for ((id, p) in pending) {
            if (p.bytes.size < p.expected) return ParsedResponse.Error("Truncated response from $id (${p.bytes.size}/${p.expected} bytes)")
            payloads[id] = p.bytes.take(p.expected).toByteArray()
        }
        return if (payloads.isEmpty()) ParsedResponse.NoData else ParsedResponse.Frames(payloads)
    }
}

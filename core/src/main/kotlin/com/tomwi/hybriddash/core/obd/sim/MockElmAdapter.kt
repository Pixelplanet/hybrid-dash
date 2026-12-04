package com.tomwi.hybriddash.core.obd.sim

import com.tomwi.hybriddash.core.obd.protocol.ObdSafety
import com.tomwi.hybriddash.core.obd.signals.ObdCommand
import com.tomwi.hybriddash.core.obd.signals.SignalCodec
import com.tomwi.hybriddash.core.obd.signals.VehicleProfile
import com.tomwi.hybriddash.core.obd.transport.ObdTransport
import kotlinx.coroutines.delay

/**
 * Emulates an STN adapter plugged into the simulated car at the ELM327 text level, so the whole
 * stack (AT init, header switching, ISO-TP reassembly, decoding) runs exactly as it would on Bluetooth.
 *
 * @param unsupported command keys ("7D2.2210A1") the simulated car does not answer.
 */
class MockElmAdapter(
    private val profile: VehicleProfile,
    private val simulator: DriveSimulator = DriveSimulator(),
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val latencyMs: Long = 20,
    private val unsupported: Set<String> = emptySet(),
    private val stn: Boolean = true,
    private val requireAutoProtocol: Boolean = false,
    private val requireExplicitFcKeys: Set<String> = emptySet(),
) : ObdTransport {
    override val description = "Simulator"
    private var header = "7DF"
    private var raxFilter: String? = null
    private var eaxFilter: String? = null
    private var protocol = "6"
    private var fcExplicit = false
    private var lastMs: Long? = null

    override suspend fun connect() {
        header = "7DF"
        raxFilter = null
        eaxFilter = null
        protocol = "6"
        fcExplicit = false
    }

    override suspend fun close() = Unit

    override suspend fun exchange(command: String, timeoutMs: Long): String {
        delay(latencyMs)
        val cmd = command.replace(" ", "").uppercase()
        val body = when {
            cmd == "ATZ" || cmd == "ATI" -> "ELM327 v1.4b"
            cmd == "STI" -> if (stn) "STN2120 v5.6.19" else "?"
            cmd == "ATRV" -> "14.3V"
            cmd == "ATDPN" -> "A$protocol"
            cmd.startsWith("ATSP") -> "OK".also { protocol = cmd.removePrefix("ATSP") }
            cmd.startsWith("ATSH") -> "OK".also { header = cmd.removePrefix("ATSH") }
            cmd.startsWith("ATCRA") -> "OK".also { raxFilter = cmd.removePrefix("ATCRA").ifEmpty { null } }
            cmd.startsWith("ATCEA") -> "OK".also { eaxFilter = cmd.removePrefix("ATCEA").ifEmpty { null } }
            cmd == "ATFCSM1" -> "OK".also { fcExplicit = true }
            cmd == "ATFCSM0" -> "OK".also { fcExplicit = false }
            cmd.startsWith("ATFC") -> "OK"
            cmd.startsWith("AT") -> "OK"
            cmd.startsWith("ST") -> if (stn) "OK" else "?"
            else -> respond(cmd)
        }
        return "$body\r\r>"
    }

    private fun respond(request: String): String {
        check(request.length >= 4 && request.take(2) in ObdSafety.READ_ONLY_SERVICES) {
            "Simulated car received a non read-only request: $request"
        }
        if (requireAutoProtocol && protocol == "6") return "UNABLE TO CONNECT"
        val command = profile.commands.firstOrNull {
            it.hdr == header && it.request == request && it.eax == eaxFilter
        }
        if (command == null || command.key in unsupported) return "NO DATA"
        if (raxFilter != null && command.rax != raxFilter) return "NO DATA"
        if (command.key in requireExplicitFcKeys && !fcExplicit) {
            val truncatedHex = "%02X".format(0x40 + command.service.toInt(16)) + command.pid + "010203"
            return "${command.rax}100A$truncatedHex"
        }
        val now = clockMs()
        simulator.advance(((now - (lastMs ?: now)) / 1000.0))
        lastMs = now
        return frames(command.rax, payload(command), command.eax)
    }

    private fun payload(command: ObdCommand): ByteArray {
        val values = simulator.values()
        val data = ByteArray(command.dataLength)
        for (signal in command.signals) {
            val value = signal.role?.let(values::get) ?: when (signal.fmt.unit) {
                "volts" -> 3.7
                "celsius" -> 30.0
                else -> continue
            }
            SignalCodec.encode(signal.fmt, value, data)
        }
        val echo = ((command.service.toInt(16) + 0x40).toString(16) + command.pid).chunked(2).map { it.toInt(16).toByte() }
        return echo.toByteArray() + data
    }

    /** ISO-TP framing as an ELM prints it with headers on and spaces off. */
    private fun frames(id: String, payload: ByteArray, eax: String? = null): String {
        fun hex(bytes: List<Byte>) = bytes.joinToString("") { "%02X".format(it) }
        val bytes = payload.toList()
        val prefix = eax.orEmpty()
        val maxSf = if (eax != null) 6 else 7
        val firstChunk = if (eax != null) 5 else 6
        val cfChunk = if (eax != null) 6 else 7
        if (bytes.size <= maxSf) return id + prefix + "%02X".format(bytes.size) + hex(bytes)
        val lines = mutableListOf(id + prefix + "1%03X".format(bytes.size) + hex(bytes.take(firstChunk)))
        bytes.drop(firstChunk).chunked(cfChunk).forEachIndexed { i, chunk ->
            lines += id + prefix + "2%X".format((i + 1) % 16) + hex(chunk + List(cfChunk - chunk.size) { 0 })
        }
        return lines.joinToString("\r")
    }
}

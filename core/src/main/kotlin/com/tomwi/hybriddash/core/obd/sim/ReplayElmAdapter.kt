package com.tomwi.hybriddash.core.obd.sim

import com.tomwi.hybriddash.core.obd.protocol.ObdSafety
import com.tomwi.hybriddash.core.obd.signals.ObdCommand
import com.tomwi.hybriddash.core.obd.signals.VehicleProfile
import com.tomwi.hybriddash.core.obd.transport.ObdTransport
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class ReplayFrame(val t: Double, val d: Map<String, String>)

/**
 * Replays real MY2022 Corolla Hybrid 2.0L OBD responses captured during driving, behind an ELM327/STN
 * text interface, so the full protocol, decoder, Domain, Compose UI, and Android Auto stack can be
 * exercised against real vehicle bus bytes offline.
 */
class ReplayElmAdapter(
    private val profile: VehicleProfile,
    private val frames: List<ReplayFrame>,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val latencyMs: Long = 15,
    private val speedMultiplier: Double = 1.0,
    private val unsupported: Set<String> = emptySet(),
) : ObdTransport {
    override val description = "MY2022 Drive Replay"

    private val durationS = frames.lastOrNull()?.t?.coerceAtLeast(1.0) ?: 1.0
    private val initialHex: Map<String, String> = buildMap {
        for (frame in frames) {
            for ((k, v) in frame.d) {
                putIfAbsent(k, v)
            }
        }
        frames.firstOrNull()?.d?.let { putAll(it) }
    }

    private var header = "7DF"
    private var raxFilter: String? = null
    private var eaxFilter: String? = null
    private var protocol = "6"
    private var startClockMs: Long? = null
    private var cursor = 0
    private var prevSimT = 0.0
    private val latestHex = LinkedHashMap<String, String>()

    override suspend fun connect() {
        header = "7DF"
        raxFilter = null
        eaxFilter = null
        protocol = "6"
        startClockMs = null
        cursor = 0
        prevSimT = 0.0
        latestHex.clear()
        latestHex.putAll(initialHex)
    }

    override suspend fun close() = Unit

    override suspend fun exchange(command: String, timeoutMs: Long): String {
        if (latencyMs > 0) delay(latencyMs)
        val cmd = command.replace(" ", "").uppercase()
        val body = when {
            cmd == "ATZ" || cmd == "ATI" -> "ELM327 v1.4b"
            cmd == "STI" -> "STN1155 v5.6.15"
            cmd == "ATRV" -> "14.3V"
            cmd == "ATDPN" -> "A$protocol"
            cmd.startsWith("ATSP") -> "OK".also { protocol = cmd.removePrefix("ATSP") }
            cmd.startsWith("ATSH") -> "OK".also { header = cmd.removePrefix("ATSH") }
            cmd.startsWith("ATCRA") -> "OK".also { raxFilter = cmd.removePrefix("ATCRA").ifEmpty { null } }
            cmd.startsWith("ATCEA") -> "OK".also { eaxFilter = cmd.removePrefix("ATCEA").ifEmpty { null } }
            cmd.startsWith("AT") -> "OK"
            cmd.startsWith("ST") -> "OK"
            else -> respond(cmd)
        }
        return "$body\r\r>"
    }

    private fun advanceClock() {
        if (frames.isEmpty()) return
        val now = clockMs()
        val start = startClockMs ?: now.also { startClockMs = it }
        val elapsedS = ((now - start).coerceAtLeast(0L) / 1000.0) * speedMultiplier
        val simT = elapsedS % durationS
        if (simT < prevSimT) {
            cursor = 0
            latestHex.clear()
            latestHex.putAll(initialHex)
        }
        while (cursor < frames.size && frames[cursor].t <= simT) {
            latestHex.putAll(frames[cursor].d)
            cursor++
        }
        prevSimT = simT
    }

    private fun respond(request: String): String {
        check(request.length >= 4 && request.take(2) in ObdSafety.READ_ONLY_SERVICES) {
            "Replay car received a non read-only request: $request"
        }
        advanceClock()
        val command = profile.commands.firstOrNull {
            it.hdr == header && it.request == request && it.eax == eaxFilter
        }
        if (command == null || command.key in unsupported) return "NO DATA"
        if (raxFilter != null && command.rax != raxFilter) return "NO DATA"
        val dataHex = latestHex[command.key] ?: return "NO DATA"
        return formatFrames(command.rax, buildPayload(command, dataHex), command.eax)
    }

    private fun buildPayload(command: ObdCommand, dataHex: String): ByteArray {
        val echo = ((command.service.toInt(16) + 0x40).toString(16) + command.pid)
            .chunked(2)
            .map { it.toInt(16).toByte() }
            .toByteArray()
        val data = dataHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return echo + data
    }

    private fun formatFrames(id: String, payload: ByteArray, eax: String? = null): String {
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

    companion object {
        const val BUNDLED_DRIVE = "/replays/corolla_2022_drive.jsonl"
        private val json = Json { ignoreUnknownKeys = true }

        fun parseJsonl(text: String): List<ReplayFrame> =
            text.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { json.decodeFromString(ReplayFrame.serializer(), it) }
                .toList()

        fun loadBundled(
            profile: VehicleProfile,
            resource: String = BUNDLED_DRIVE,
            clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
            latencyMs: Long = 15,
            speedMultiplier: Double = 1.0,
        ): ReplayElmAdapter {
            val stream = requireNotNull(ReplayElmAdapter::class.java.getResourceAsStream(resource)) {
                "Replay resource $resource not bundled"
            }
            val frames = parseJsonl(stream.use { it.readBytes().decodeToString() })
            return ReplayElmAdapter(
                profile = profile,
                frames = frames,
                clockMs = clockMs,
                latencyMs = latencyMs,
                speedMultiplier = speedMultiplier,
            )
        }
    }
}

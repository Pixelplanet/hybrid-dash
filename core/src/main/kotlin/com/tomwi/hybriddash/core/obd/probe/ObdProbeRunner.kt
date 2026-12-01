package com.tomwi.hybriddash.core.obd.probe

import com.tomwi.hybriddash.core.obd.protocol.ElmResponseParser
import com.tomwi.hybriddash.core.obd.protocol.ObdSafety
import com.tomwi.hybriddash.core.obd.protocol.ParsedResponse
import com.tomwi.hybriddash.core.obd.signals.Signal
import com.tomwi.hybriddash.core.obd.signals.SignalCodec
import com.tomwi.hybriddash.core.obd.signals.VehicleProfile
import com.tomwi.hybriddash.core.obd.transport.ObdTransport
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class ProbePreset(val title: String, val subtitle: String) {
    MISSING_PIDS(
        "Missing PIDs Hunt",
        "TPMS (750:2A), HV battery cells/blocks (7D2 18xx), cluster fuel PIDs (7C0), 12V/DC-DC & cold-start temps",
    ),
    HV_BATTERY_CELLS(
        "HV Battery Cells (7D2)",
        "Probes 7D2 22 1800..1834 (incl. 180B, 1819, 182E) & 7E3 for NiMH block/cell voltages and resistance",
    ),
    TPMS_DISCOVERY(
        "TPMS Discovery (750 2A)",
        "Probes 750/758 (raw ATCAF0 + F1/2A + ATFCSM1) and alt ECUs across 2110..2130 & 221004..2021",
    ),
    DCDC_SNAPSHOT(
        "12V / DC-DC Snapshot",
        "Captures READY state, 12V bus/current/temp, HV boost VL/VH, and A/C draw",
    ),
    PROFILE_CHECK(
        "Full Profile Check",
        "Tests all profile PIDs including disabled alternates",
    ),
}

data class ProbeRequest(
    val hdr: String,
    val rax: String,
    val service: String,
    val pid: String,
    val eax: String? = null,
    val testerAddr: String? = null,
    val label: String = "",
    val signals: List<Signal> = emptyList(),
    val fcm1Hint: Boolean = false,
    val rawCaf0: Boolean = false,
)

@Serializable
data class ProbeEntry(
    val hdr: String,
    val rax: String,
    val eax: String? = null,
    val service: String,
    val pid: String,
    val label: String = "",
    val outcome: String,
    val nrcHex: String? = null,
    val flowControl: String = "auto",
    val raw: String = "",
    val payloadHex: String? = null,
    val dataHex: String? = null,
    val decoded: Map<String, String> = emptyMap(),
    val error: String? = null,
    val elapsedMs: Long = 0L,
)

@Serializable
data class ProbeReport(
    val schemaVersion: Int = 1,
    val startedAtMs: Long,
    val completedAtMs: Long,
    val preset: String,
    val tag: String? = null,
    val source: String,
    val adapterElm: String = "",
    val adapterStn: String? = null,
    val adapterVolts: String? = null,
    val entries: List<ProbeEntry>,
) {
    fun toJson(): String = jsonFormatter.encodeToString(serializer(), this)

    companion object {
        private val jsonFormatter = Json { prettyPrint = true }
    }
}

/**
 * Read-only in-app OBD probe runner supporting standard, extended (`ATCEA`), and explicit
 * flow-control (`ATFCSH` / `ATFCSD` / `ATFCSM1`) queries for phone-based car discovery.
 */
object ObdProbeRunner {
    private val hdrRegex = Regex("[0-9A-F]{3}")
    private val eaxRegex = Regex("[0-9A-F]{2}")

    fun buildPresetRequests(preset: ProbePreset, profile: VehicleProfile): List<ProbeRequest> = when (preset) {
        ProbePreset.MISSING_PIDS -> buildList {
            addAll(buildTpmsDiscoveryRequests())
            addAll(buildHvBatteryCellRequests())
            // Cluster fuel level / damped gauge candidates around verified 7C0 221022
            for (pid in listOf("1020", "1021", "1022", "1023", "1024", "1025", "1026", "1027", "1028", "1029", "102A")) {
                add(ProbeRequest(hdr = "7C0", rax = "7C8", service = "22", pid = pid, label = "Cluster Fuel Candidate 7C0 22$pid"))
            }
            add(ProbeRequest(hdr = "7DF", rax = "7E8", service = "01", pid = "2F", label = "Mode 01 Fuel Tank Level 012F"))
            add(ProbeRequest(hdr = "7B0", rax = "7B8", service = "21", pid = "47", label = "Tilt G-Sensor Context 7B0 2147"))
            addAll(buildDcdcSnapshotRequests(profile))
            // Cold-start & thermal baseline
            val byKey = profile.commands.associateBy { it.key }
            for (key in listOf("7DF.0105", "700.221F5C", "7DF.013C", "7DF.0146", "7C4.2121")) {
                byKey[key]?.let { c ->
                    add(ProbeRequest(c.hdr, c.rax, c.service, c.pid, label = c.note ?: c.key, signals = c.signals))
                }
            }
        }

        ProbePreset.HV_BATTERY_CELLS -> buildHvBatteryCellRequests()

        ProbePreset.TPMS_DISCOVERY -> buildTpmsDiscoveryRequests()

        ProbePreset.DCDC_SNAPSHOT -> buildDcdcSnapshotRequests(profile)

        ProbePreset.PROFILE_CHECK -> profile.commands.map { c ->
            ProbeRequest(
                hdr = c.hdr,
                rax = c.rax,
                service = c.service,
                pid = c.pid,
                label = c.signals.firstOrNull()?.name ?: c.key,
                signals = c.signals,
            )
        }
    }

    private fun buildHvBatteryCellRequests(): List<ProbeRequest> = buildList {
        // Known OBDb 747 HV battery DIDs targeted at 7D2 (NiMH controller on MY2022)
        val priority7d2 = listOf(
            "180B" to "HV Batt Intake Air Temp 7D2 22180B",
            "1819" to "HV Batt Block Voltages 7D2 221819",
            "182E" to "HV Batt Cell Voltages 7D2 22182E",
        )
        val covered = hashSetOf("180B", "1819", "182E", "1829", "182A")
        for ((pid, label) in priority7d2) {
            add(ProbeRequest(hdr = "7D2", rax = "7DA", service = "22", pid = pid, label = label, fcm1Hint = true))
        }
        // Adjacent 7D2 22 1800..1834 range (skipping already-listed and confirmed-NRC 1829/182A)
        for (did in 0x1800..0x1834) {
            val pid = "%04X".format(Locale.US, did)
            if (pid !in covered) {
                add(ProbeRequest(hdr = "7D2", rax = "7DA", service = "22", pid = pid, label = "HV Battery Candidate 7D2 22$pid", fcm1Hint = true))
            }
        }
        // Mode 21 sanity checks on 7D2 and classic Toyota HV Battery ECU 7E3
        for (pid in listOf("81", "82", "95")) {
            add(ProbeRequest(hdr = "7D2", rax = "7DA", service = "21", pid = pid, label = "HV Battery Mode21 7D2 21$pid", fcm1Hint = true))
        }
        for ((svc, pid) in listOf(
            "22" to "1814", "22" to "1819", "22" to "182E",
            "21" to "81", "21" to "82", "21" to "87", "21" to "95",
        )) {
            add(ProbeRequest(hdr = "7E3", rax = "7EB", service = svc, pid = pid, label = "HV ECU 7E3 $svc$pid", fcm1Hint = true))
        }
    }

    private fun buildTpmsDiscoveryRequests(): List<ProbeRequest> = buildList {
        val extPids = listOf(
            "21" to "10",
            "21" to "11",
            "21" to "12",
            "21" to "13",
            "21" to "14",
            "21" to "15",
            "21" to "16",
            "21" to "30",
            "22" to "1004",
            "22" to "1005",
            "22" to "2021",
        )
        // 1) Raw ATCAF0 8-byte ISO-TP peek with open ATCRA so exact replying CAN ID & byte 0 are captured verbatim
        for ((svc, pid) in extPids) {
            add(
                ProbeRequest(
                    hdr = "750",
                    rax = "*",
                    eax = "2A",
                    service = svc,
                    pid = pid,
                    label = "TPMS Raw 750:2A $svc$pid",
                    rawCaf0 = true,
                ),
            )
        }
        // 2) Formatted ATCEA2A with explicit ATTA F1 and 2A plus ATFCSM1 rescue
        for ((svc, pid) in extPids) {
            add(
                ProbeRequest(
                    hdr = "750",
                    rax = "758",
                    eax = "2A",
                    testerAddr = "F1",
                    service = svc,
                    pid = pid,
                    label = "TPMS 750:2A(TA=F1) $svc$pid",
                    fcm1Hint = true,
                ),
            )
            add(
                ProbeRequest(
                    hdr = "750",
                    rax = "758",
                    eax = "2A",
                    testerAddr = "2A",
                    service = svc,
                    pid = pid,
                    label = "TPMS 750:2A(TA=2A) $svc$pid",
                    fcm1Hint = true,
                ),
            )
        }
        // 3) Alternate TPMS ECUs / sub-addresses seen on Toyota platforms
        for ((svc, pid) in listOf("21" to "10", "21" to "30", "22" to "1005")) {
            add(
                ProbeRequest(
                    hdr = "750",
                    rax = "*",
                    eax = "2C",
                    service = svc,
                    pid = pid,
                    label = "TPMS Raw 750:2C $svc$pid",
                    rawCaf0 = true,
                ),
            )
            for ((hdr, rax) in listOf(
                "750" to "758",
                "751" to "759",
                "752" to "75A",
                "754" to "75C",
                "770" to "778",
            )) {
                add(ProbeRequest(hdr = hdr, rax = rax, service = svc, pid = pid, label = "TPMS $hdr->$rax $svc$pid"))
            }
        }
    }

    private fun buildDcdcSnapshotRequests(profile: VehicleProfile): List<ProbeRequest> {
        val byKey = profile.commands.associateBy { it.key }
        val keys = listOf(
            "7DF.0142", "7DF.019A", "7D2.221076", "7D2.2215F7",
            "7D2.2215F8", "7D2.2210B0", "7D2.22106E",
        )
        val fromProfile = keys.mapNotNull { key ->
            byKey[key]?.let { c ->
                ProbeRequest(c.hdr, c.rax, c.service, c.pid, label = c.note ?: c.key, signals = c.signals)
            }
        }
        val extra = listOf(
            ProbeRequest("7D2", "7DA", "22", "1002", label = "7D2 Aux Batt V"),
            ProbeRequest("7D2", "7DA", "22", "107E", label = "7D2 12V V Before SMR"),
            ProbeRequest("7D2", "7DA", "22", "15E5", label = "7D2 12V Capacity"),
            ProbeRequest("7D2", "7DA", "22", "15E8", label = "7D2 12V Ah In/Out & Hours"),
            ProbeRequest("7D2", "7DA", "22", "15EE", label = "7D2 12V Batt V"),
            ProbeRequest("7D2", "7DA", "22", "1F42", label = "7D2 12V Smoothed V"),
        )
        return fromProfile + extra
    }

    suspend fun runPreset(
        transport: ObdTransport,
        profile: VehicleProfile,
        preset: ProbePreset,
        tag: String? = null,
        clockMs: () -> Long = System::currentTimeMillis,
        onProgress: suspend (completed: Int, total: Int, entry: ProbeEntry) -> Unit = { _, _, _ -> },
    ): ProbeReport = runRequests(
        transport = transport,
        requests = buildPresetRequests(preset, profile),
        presetName = preset.name.lowercase(Locale.US),
        tag = tag,
        clockMs = clockMs,
        onProgress = onProgress,
    )

    suspend fun runSingle(
        transport: ObdTransport,
        request: ProbeRequest,
        tag: String? = null,
        clockMs: () -> Long = System::currentTimeMillis,
    ): ProbeReport = runRequests(
        transport = transport,
        requests = listOf(request),
        presetName = "single",
        tag = tag,
        clockMs = clockMs,
        onProgress = { _, _, _ -> },
    )

    suspend fun runRequests(
        transport: ObdTransport,
        requests: List<ProbeRequest>,
        presetName: String,
        tag: String? = null,
        clockMs: () -> Long = System::currentTimeMillis,
        onProgress: suspend (completed: Int, total: Int, entry: ProbeEntry) -> Unit = { _, _, _ -> },
    ): ProbeReport {
        requests.forEach { req ->
            val hdr = req.hdr.uppercase()
            val rax = req.rax.uppercase()
            val eax = req.eax?.uppercase()
            val ta = req.testerAddr?.uppercase()
            require(hdrRegex.matches(hdr)) { "Invalid header '${req.hdr}'" }
            require(rax == "*" || hdrRegex.matches(rax)) { "Invalid receive id '${req.rax}'" }
            if (eax != null) require(eaxRegex.matches(eax)) { "Invalid extended address '${req.eax}'" }
            if (ta != null) require(eaxRegex.matches(ta)) { "Invalid tester address '${req.testerAddr}'" }
            ObdSafety.requireReadOnly(req.service.uppercase(), req.pid.uppercase())
        }

        val started = clockMs()
        val session = ProbeSession(transport, clockMs)
        val adapter = session.initialize()
        val entries = mutableListOf<ProbeEntry>()
        try {
            requests.forEachIndexed { index, req ->
                val entry = session.probe(req)
                entries += entry
                onProgress(index + 1, requests.size, entry)
            }
        } finally {
            runCatching { session.cleanup() }
        }
        return ProbeReport(
            startedAtMs = started,
            completedAtMs = clockMs(),
            preset = presetName,
            tag = tag?.trim()?.takeIf { it.isNotEmpty() },
            source = transport.description,
            adapterElm = adapter.elm,
            adapterStn = adapter.stn,
            adapterVolts = adapter.volts,
            entries = entries,
        )
    }

    private class ProbeSession(
        private val transport: ObdTransport,
        private val clockMs: () -> Long,
    ) {
        data class InitInfo(val elm: String, val stn: String?, val volts: String?)

        private var curHdr: String? = null
        private var curRax: String? = null
        private var curEax: String? = null
        private var curTa: String? = null
        private var curCaf = true
        private var curFcExplicit = false
        private var curFcKey: String? = null

        private suspend fun at(cmd: String, timeoutMs: Long = 1500): String =
            ElmResponseParser.lines(transport.exchange(cmd, timeoutMs)).lastOrNull().orEmpty()

        suspend fun initialize(): InitInfo {
            transport.exchange("ATZ", 3000)
            for (cmd in listOf("ATE0", "ATL0", "ATS0", "ATH1", "ATSP6", "ATCAF1", "ATAT1", "ATST32")) {
                at(cmd)
            }
            curCaf = true
            val elm = at("ATI")
            val stn = at("STI").takeIf { it.startsWith("STN") }
            val volts = at("ATRV").ifBlank { null }
            return InitInfo(elm, stn, volts)
        }

        suspend fun cleanup() {
            if (!curCaf) runCatching { at("ATCAF1") }
            if (curEax != null) runCatching { at("ATCEA") }
            if (curTa != null && curTa != "F1") runCatching { at("ATTAF1") }
            if (curFcExplicit) runCatching { at("ATFCSM0") }
            curHdr = null
            curRax = null
            curEax = null
            curTa = null
            curCaf = true
            curFcExplicit = false
            curFcKey = null
        }

        suspend fun probe(req: ProbeRequest): ProbeEntry {
            val hdr = req.hdr.uppercase()
            val rax = req.rax.uppercase()
            val eax = req.eax?.uppercase()
            val ta = req.testerAddr?.uppercase()
            val svc = req.service.uppercase()
            val pid = req.pid.uppercase()

            var result = singleAttempt(hdr, rax, eax, ta, svc, pid, req.label, req.signals, rawCaf0 = req.rawCaf0, explicitFc = false)
            if (req.rawCaf0) {
                return result
            }
            val truncated = result.outcome == "adapter_error" &&
                (result.error?.startsWith("Truncated response") == true)
            if (truncated || (req.fcm1Hint && result.outcome == "no_data")) {
                val fcResult = singleAttempt(hdr, rax, eax, ta, svc, pid, req.label, req.signals, rawCaf0 = false, explicitFc = true)
                val flowControl = if (fcResult.outcome == "data" || fcResult.outcome == "negative_response") {
                    "explicit_rescue"
                } else {
                    "explicit_failed"
                }
                result = fcResult.copy(flowControl = flowControl)
            } else if (result.outcome == "adapter_error") {
                result = singleAttempt(hdr, rax, eax, ta, svc, pid, req.label, req.signals, rawCaf0 = false, explicitFc = false)
            }
            return result
        }

        private suspend fun configure(
            hdr: String,
            rax: String,
            eax: String?,
            testerAddr: String?,
            rawCaf0: Boolean,
            explicitFc: Boolean,
        ): String? {
            if (hdr != curHdr) {
                val r = at("ATSH$hdr")
                if (r != "OK") return "ATSH$hdr returned '$r'"
                curHdr = hdr
            }
            val targetRax = if (hdr == "7DF" || rax == "*") "" else rax
            if (targetRax != curRax) {
                val cmd = if (targetRax.isEmpty()) "ATCRA" else "ATCRA$targetRax"
                val r = at(cmd)
                if (r != "OK") return "$cmd returned '$r'"
                curRax = targetRax
            }
            if (rawCaf0) {
                if (curFcExplicit) {
                    val r = at("ATFCSM0")
                    curFcExplicit = false
                    curFcKey = null
                    if (r != "OK") return "ATFCSM0 returned '$r'"
                }
                if (curEax != null) {
                    val r = at("ATCEA")
                    if (r != "OK") return "ATCEA returned '$r'"
                    curEax = null
                }
                if (curTa != null && curTa != "F1") {
                    at("ATTAF1")
                    curTa = "F1"
                }
                if (curCaf) {
                    val r = at("ATCAF0")
                    if (r != "OK") return "ATCAF0 returned '$r'"
                    curCaf = false
                }
                return null
            }

            if (!curCaf) {
                val r = at("ATCAF1")
                if (r != "OK") return "ATCAF1 returned '$r'"
                curCaf = true
            }
            if (eax != curEax) {
                val cmd = if (eax != null) "ATCEA$eax" else "ATCEA"
                val r = at(cmd)
                if (r != "OK") return "$cmd returned '$r'"
                curEax = eax
            }
            if (eax != null) {
                val targetTa = testerAddr ?: eax
                if (targetTa != curTa) {
                    // ATTA helps on STN adapters when using extended addressing; ignore if unsupported.
                    at("ATTA$targetTa")
                    curTa = targetTa
                }
            } else if (curTa != null && curTa != "F1") {
                at("ATTAF1")
                curTa = "F1"
            }
            if (explicitFc) {
                val fcData = if (eax != null) "ATFCSD${eax}300000" else "ATFCSD300000"
                val fcKey = "$hdr|$fcData"
                if (!curFcExplicit || curFcKey != fcKey) {
                    for (cmd in listOf("ATFCSH$hdr", fcData, "ATFCSM1")) {
                        val r = at(cmd)
                        if (r != "OK") {
                            curFcExplicit = false
                            curFcKey = null
                            return "$cmd returned '$r'"
                        }
                    }
                    curFcExplicit = true
                    curFcKey = fcKey
                }
            } else if (curFcExplicit) {
                val r = at("ATFCSM0")
                curFcExplicit = false
                curFcKey = null
                if (r != "OK") return "ATFCSM0 returned '$r'"
            }
            return null
        }

        private suspend fun singleAttempt(
            hdr: String,
            rax: String,
            eax: String?,
            testerAddr: String?,
            svc: String,
            pid: String,
            label: String,
            signals: List<Signal>,
            rawCaf0: Boolean,
            explicitFc: Boolean,
        ): ProbeEntry {
            val t0 = clockMs()
            val cfgErr = configure(hdr, rax, eax, testerAddr, rawCaf0, explicitFc)
            val fcLabel = when {
                rawCaf0 -> "raw_caf0"
                explicitFc -> "explicit"
                else -> "auto"
            }
            if (cfgErr != null) {
                return ProbeEntry(
                    hdr = hdr, rax = rax, eax = eax, service = svc, pid = pid, label = label,
                    outcome = "adapter_error", flowControl = fcLabel,
                    error = cfgErr, elapsedMs = clockMs() - t0,
                )
            }

            val wireCmd = if (rawCaf0) {
                val body = svc + pid
                val pci = "%02X".format(Locale.US, body.length / 2)
                ((eax ?: "") + pci + body).padEnd(16, '0')
            } else {
                svc + pid
            }

            val raw = try {
                transport.exchange(wireCmd, 1500)
            } catch (t: Throwable) {
                return ProbeEntry(
                    hdr = hdr, rax = rax, eax = eax, service = svc, pid = pid, label = label,
                    outcome = "adapter_error", flowControl = fcLabel,
                    error = t.message ?: t::class.java.simpleName, elapsedMs = clockMs() - t0,
                )
            }

            val elapsed = clockMs() - t0
            if (rawCaf0) {
                val lines = ElmResponseParser.lines(raw)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("SEARCHING") }
                if (lines.isEmpty() || lines.all { it == "NO DATA" }) {
                    return ProbeEntry(
                        hdr = hdr, rax = rax, eax = eax, service = svc, pid = pid, label = label,
                        outcome = "no_data", flowControl = "raw_caf0", raw = raw, elapsedMs = elapsed,
                    )
                }
                val errLine = lines.firstOrNull {
                    it.contains("ERROR") || it.contains("UNABLE") || it.contains("STOPPED") || it == "?"
                }
                if (errLine != null) {
                    return ProbeEntry(
                        hdr = hdr, rax = rax, eax = eax, service = svc, pid = pid, label = label,
                        outcome = "adapter_error", flowControl = "raw_caf0", raw = raw,
                        error = lines.joinToString(" | "), elapsedMs = elapsed,
                    )
                }
                val joined = lines.joinToString(" | ")
                return ProbeEntry(
                    hdr = hdr, rax = rax, eax = eax, service = svc, pid = pid, label = label,
                    outcome = "data", flowControl = "raw_caf0", raw = raw,
                    payloadHex = joined, dataHex = lines.first(), elapsedMs = elapsed,
                )
            }

            return when (val parsed = ElmResponseParser.parse(raw, extendedAddressing = eax != null)) {
                ParsedResponse.NoData -> ProbeEntry(
                    hdr = hdr, rax = rax, eax = eax, service = svc, pid = pid, label = label,
                    outcome = "no_data", raw = raw, elapsedMs = elapsed,
                )
                is ParsedResponse.Error -> ProbeEntry(
                    hdr = hdr, rax = rax, eax = eax, service = svc, pid = pid, label = label,
                    outcome = "adapter_error", raw = raw, error = parsed.message, elapsedMs = elapsed,
                )
                is ParsedResponse.Frames -> {
                    val payload = parsed.payloads[rax] ?: return ProbeEntry(
                        hdr = hdr, rax = rax, eax = eax, service = svc, pid = pid, label = label,
                        outcome = "no_data", raw = raw, elapsedMs = elapsed,
                    )
                    val payloadHex = payload.joinToString("") { "%02X".format(it) }
                    if (payload.size >= 3 && payload[0] == 0x7F.toByte()) {
                        val nrc = payload[2].toInt() and 0xFF
                        return ProbeEntry(
                            hdr = hdr, rax = rax, eax = eax, service = svc, pid = pid, label = label,
                            outcome = "negative_response", nrcHex = "0x%02X".format(nrc),
                            raw = raw, payloadHex = payloadHex, elapsedMs = elapsed,
                        )
                    }
                    val echo = ((svc.toInt(16) + 0x40).toString(16) + pid).uppercase()
                    val head = payload.take(echo.length / 2).joinToString("") { "%02X".format(it) }
                    if (head != echo) {
                        return ProbeEntry(
                            hdr = hdr, rax = rax, eax = eax, service = svc, pid = pid, label = label,
                            outcome = "adapter_error", raw = raw, payloadHex = payloadHex,
                            error = "Unexpected response $head to $svc$pid", elapsedMs = elapsed,
                        )
                    }
                    val dataBytes = payload.copyOfRange(echo.length / 2, payload.size)
                    val dataHex = dataBytes.joinToString("") { "%02X".format(it) }
                    val decoded = LinkedHashMap<String, String>()
                    for (sig in signals) {
                        val v = SignalCodec.decode(sig.fmt, dataBytes) ?: continue
                        val unit = if (sig.fmt.unit.isNotEmpty()) " ${sig.fmt.unit}" else ""
                        decoded[sig.id] = String.format(Locale.US, "%.3f%s", v, unit)
                    }
                    ProbeEntry(
                        hdr = hdr, rax = rax, eax = eax, service = svc, pid = pid, label = label,
                        outcome = "data", raw = raw, payloadHex = payloadHex,
                        dataHex = dataHex, decoded = decoded, elapsedMs = elapsed,
                    )
                }
            }
        }
    }
}

package com.tomwi.hybriddash.core.obd.probe

import com.tomwi.hybriddash.core.obd.protocol.ElmResponseParser
import com.tomwi.hybriddash.core.obd.protocol.ObdSafety
import com.tomwi.hybriddash.core.obd.protocol.ParsedResponse
import com.tomwi.hybriddash.core.obd.signals.Signal
import com.tomwi.hybriddash.core.obd.signals.SignalCodec
import com.tomwi.hybriddash.core.obd.signals.SignalFormat
import com.tomwi.hybriddash.core.obd.signals.VehicleProfile
import com.tomwi.hybriddash.core.obd.transport.ObdTransport
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class ProbePreset(val title: String, val subtitle: String) {
    BODY_COMFORT_SETTINGS(
        "Body & Comfort Check (Read-Only)",
        "Read-only (Mode 21/22) check of Meter (7C0) chimes & Main Body ECU (750:40) comfort/door/window registers",
    ),
    DIAGNOSTIC_EXTRAS(
        "Diagnostic Extras Hunt",
        "Probes 32 unverified M20A-FXS & chassis extras: 4-wheel speeds, electric water pump, D-4S fuel rail, VVT-iE, GPF, HVAC & EPB",
    ),
    MISSING_PIDS(
        "Missing PIDs Hunt",
        "TPMS Mode 21 sweep (750:2A 2101..213F), extra 7D2 battery registers, 12V/DC-DC & cold-start temps",
    ),
    HV_BATTERY_CELLS(
        "HV Battery Pack (7D2)",
        "Probes verified & candidate 7D2 18xx pack/cell/resistance/SOC-window registers",
    ),
    TPMS_DISCOVERY(
        "TPMS Full Mode 21 Sweep",
        "Probes 750:2A (ATCEA2A + ATTA2A + ATFCSM1) across 2101..213F to catch 4th ID & live kPa/C scaling",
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
        ProbePreset.BODY_COMFORT_SETTINGS -> buildBodyComfortSettingsRequests()

        ProbePreset.DIAGNOSTIC_EXTRAS -> buildDiagnosticExtrasRequests()

        ProbePreset.MISSING_PIDS -> buildList {
            addAll(buildTpmsDiscoveryRequests())
            addAll(buildHvBatteryCellRequests())
            // Remaining powertrain / chassis candidates worth correlating under cold start or driving
            for ((hdr, rax, svc, pid, label) in listOf(
                listOf("7D2", "7DA", "22", "1061", "Gear / Shift Position 7D2 221061"),
                listOf("700", "708", "22", "105C", "Knock Feedback 700 22105C"),
                listOf("700", "708", "22", "10A5", "Cylinder Misfires A 700 2210A5"),
                listOf("700", "708", "22", "10A7", "Cylinder Misfires B 700 2210A7"),
                listOf("7B0", "7B8", "21", "47", "Tilt G-Sensor Context 7B0 2147"),
            )) {
                add(ProbeRequest(hdr = hdr, rax = rax, service = svc, pid = pid, label = label))
            }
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

    private fun buildBodyComfortSettingsRequests(): List<ProbeRequest> = buildList {
        // 1) Combination Meter (7C0 -> 7C8): verified OBDb read-only chime & switch PIDs + customize scan (18)
        add(
            ProbeRequest(
                hdr = "7C0",
                rax = "7C8",
                service = "21",
                pid = "A1",
                label = "Key Remind Sound 7C0 21A1",
                signals = listOf(Signal(id = "KEY_REMIND_SOUND", name = "Key Remind Sound", fmt = SignalFormat(bix = 0, len = 8, unit = "scalar"))),
            ),
        )
        add(
            ProbeRequest(
                hdr = "7C0",
                rax = "7C8",
                service = "21",
                pid = "A7",
                label = "Seat Belt Beeps 7C0 21A7",
                signals = listOf(
                    Signal(id = "SEAT_BELT_BEEP_DRIVER", name = "Seatbelt Beep Driver", fmt = SignalFormat(bix = 0, len = 1, unit = "offon")),
                    Signal(id = "SEAT_BELT_BEEP_PASSENGER", name = "Seatbelt Beep Passenger", fmt = SignalFormat(bix = 1, len = 1, unit = "offon")),
                    Signal(id = "SEAT_BELT_BEEP_REMINDER", name = "Seatbelt Beep Reminder", fmt = SignalFormat(bix = 2, len = 1, unit = "offon")),
                ),
            ),
        )
        add(
            ProbeRequest(
                hdr = "7C0",
                rax = "7C8",
                service = "21",
                pid = "AC",
                label = "Reverse Beep 7C0 21AC",
                signals = listOf(Signal(id = "REVERSE_BEEP", name = "Reverse Beep", fmt = SignalFormat(bix = 1, len = 1, unit = "onoff"))),
            ),
        )
        add(
            ProbeRequest(
                hdr = "7C0",
                rax = "7C8",
                service = "21",
                pid = "12",
                label = "Meter Switches & Seatbelt Buckle 7C0 2112",
                signals = listOf(
                    Signal(id = "TAIL_CANCEL_SW", name = "Tail Cancel SW", fmt = SignalFormat(bix = 2, len = 1, unit = "offon")),
                    Signal(id = "P_SEATBELT_BUCKLE_SW", name = "P Seatbelt Buckle SW", fmt = SignalFormat(bix = 8, len = 1, unit = "offon")),
                    Signal(id = "CHECK_ENGINE_SW", name = "Check Engine SW", fmt = SignalFormat(bix = 15, len = 1, unit = "offon")),
                    Signal(id = "OIL_PRESSURE_SW", name = "Oil Pressure SW", fmt = SignalFormat(bix = 35, len = 1, unit = "offon")),
                ),
            ),
        )
        add(
            ProbeRequest(
                hdr = "7C0",
                rax = "7C8",
                service = "21",
                pid = "68",
                label = "Instrument Rheostat 7C0 2168",
                signals = listOf(Signal(id = "RHEOSTAT", name = "Rheostat", fmt = SignalFormat(bix = 0, len = 8, unit = "scalar"))),
            ),
        )
        val coveredMeterPids = setOf("A1", "A7", "AC")
        for (pidNum in 0xA0..0xAF) {
            val pid = "%02X".format(Locale.US, pidNum)
            if (pid !in coveredMeterPids) {
                add(ProbeRequest(hdr = "7C0", rax = "7C8", service = "21", pid = pid, label = "Meter Customize 7C0 21$pid"))
            }
        }

        // 2) Main Body ECU (750:40 -> 758): Mode 21 00..0F, A0..AF, and Mode 22 identity/config (36)
        for (pidNum in 0x00..0x0F) {
            val pid = "%02X".format(Locale.US, pidNum)
            add(
                ProbeRequest(
                    hdr = "750",
                    rax = "758",
                    eax = "40",
                    testerAddr = "40",
                    service = "21",
                    pid = pid,
                    label = "Main Body 750:40 21$pid",
                    fcm1Hint = true,
                ),
            )
        }
        for (pidNum in 0xA0..0xAF) {
            val pid = "%02X".format(Locale.US, pidNum)
            add(
                ProbeRequest(
                    hdr = "750",
                    rax = "758",
                    eax = "40",
                    testerAddr = "40",
                    service = "21",
                    pid = pid,
                    label = "Main Body Customize 750:40 21$pid",
                    fcm1Hint = true,
                ),
            )
        }
        for ((pid, label) in listOf(
            "F187" to "Main Body Part Number 750:40 22F187",
            "1000" to "Main Body 750:40 221000",
            "1001" to "Main Body 750:40 221001",
            "1002" to "Main Body 750:40 221002",
        )) {
            add(
                ProbeRequest(
                    hdr = "750",
                    rax = "758",
                    eax = "40",
                    testerAddr = "40",
                    service = "22",
                    pid = pid,
                    label = label,
                    fcm1Hint = true,
                ),
            )
        }

        // 3) Body Gateway & Sub-ECU presence pings (6)
        add(ProbeRequest(hdr = "750", rax = "758", service = "21", pid = "00", label = "Body Gateway Direct 750 2100"))
        add(ProbeRequest(hdr = "750", rax = "758", service = "22", pid = "F187", label = "Body Gateway Part Number 750 22F187"))
        for ((subAddr, label) in listOf(
            "90" to "Driver Door Sub-ECU 750:90",
            "B0" to "Door/Window Sub-ECU 750:B0",
            "B5" to "Smart Key Sub-ECU 750:B5",
            "EC" to "Body Aux Sub-ECU 750:EC",
        )) {
            add(
                ProbeRequest(
                    hdr = "750",
                    rax = "758",
                    eax = subAddr,
                    testerAddr = subAddr,
                    service = "21",
                    pid = "00",
                    label = label,
                    fcm1Hint = true,
                ),
            )
        }
    }

    private fun buildDiagnosticExtrasRequests(): List<ProbeRequest> = listOf(
        // Chassis / brakes / cluster
        ProbeRequest("7B0", "7B8", "21", "03", label = "4-Wheel Speeds 7B0 2103"),
        ProbeRequest("7D2", "7DA", "22", "1075", label = "HV 4-Wheel Speeds 7D2 221075"),
        ProbeRequest("7B1", "7B9", "22", "1003", label = "VSC 4-Wheel Speeds 7B1 221003"),
        ProbeRequest("7B0", "7B8", "21", "07", label = "Wheel Cylinder Pressure 7B0 2107"),
        ProbeRequest("7B0", "7B8", "21", "5A", label = "TRC / VSC Status 7B0 215A"),
        ProbeRequest("7B0", "7B8", "22", "1045", label = "EPB Actuator Status 7B0 221045"),
        ProbeRequest("7B0", "7B8", "22", "104C", label = "Brake Pedal Stroke 7B0 22104C"),
        ProbeRequest("7C0", "7C8", "21", "41", label = "Distance Since Oil Change 7C0 2141"),
        // Cooling / oil / pumps
        ProbeRequest("700", "708", "22", "1043", label = "Electric Water Pump RPM/Target 700 221043"),
        ProbeRequest("700", "708", "22", "1046", label = "Radiator Cooling Fan Duty 700 221046"),
        ProbeRequest("700", "708", "22", "2827", label = "Electric Water Pump Duty 700 222827"),
        ProbeRequest("700", "708", "22", "2829", label = "Electric Thermostat Duty 700 222829"),
        ProbeRequest("700", "708", "22", "2848", label = "Oil Pressure Control Valve 700 222848"),
        ProbeRequest("7D2", "7DA", "22", "1112", label = "Inverter Water Pump Duty 7D2 221112"),
        // D-4S fuel & VVT-iE
        ProbeRequest("700", "708", "22", "1F6D", label = "Fuel Rail High/Low Pressure 700 221F6D"),
        ProbeRequest("700", "708", "22", "106A", label = "Fuel Pump Duty Ratio 700 22106A"),
        ProbeRequest("700", "708", "22", "1018", label = "D-4S Injector Port/Direct Mode 700 221018"),
        ProbeRequest("700", "708", "22", "1017", label = "Injection Volume 700 221017"),
        ProbeRequest("700", "708", "22", "106F", label = "Intake VVT Target Angle 700 22106F"),
        ProbeRequest("700", "708", "22", "1087", label = "Intake VVT Actual Angle 700 221087"),
        ProbeRequest("700", "708", "22", "1088", label = "Exhaust VVT Actual Angle 700 221088"),
        ProbeRequest("700", "708", "22", "2843", label = "VVT-iE Opening Angle 700 222843"),
        // Emissions / service
        ProbeRequest("700", "708", "22", "1105", label = "GPF / PM Accumulation Ratio 700 221105"),
        ProbeRequest("700", "708", "22", "1F7A", label = "Particulate Diff Pressure 700 221F7A"),
        ProbeRequest("700", "708", "22", "1F3E", label = "Catalyst B1S2 Temp 700 221F3E"),
        ProbeRequest("700", "708", "22", "106C", label = "Distance Since 12V Disconnect 700 22106C"),
        // HVAC (7C4)
        ProbeRequest("7C4", "7CC", "21", "3C", label = "HVAC Blower Speed Level 7C4 213C"),
        ProbeRequest("7C4", "7CC", "21", "49", label = "A/C Compressor RPM 7C4 2149"),
        ProbeRequest("7C4", "7CC", "21", "4B", label = "Evaporator Fin Temp 7C4 214B"),
        ProbeRequest("7C4", "7CC", "21", "B1", label = "Windshield Glass Humidity 7C4 21B1"),
        // Remaining undecoded 7D2 battery registers
        ProbeRequest("7D2", "7DA", "22", "1805", label = "HV Battery Register 1805 (SOH/Delta-SOC)", fcm1Hint = true),
        ProbeRequest("7D2", "7DA", "22", "1800", label = "HV Battery Block 1800 (32B)", fcm1Hint = true),
    )

    private fun buildHvBatteryCellRequests(): List<ProbeRequest> = buildList {
        val batteryDids = listOf(
            "1809" to "HV 10 Block Voltages 7D2 221809",
            "180A" to "HV Block Min/Max Summary 7D2 22180A",
            "1813" to "HV 10 Block Resistances 7D2 221813",
            "180B" to "HV Intake Air Temp 7D2 22180B",
            "1807" to "HV Power Limits Win/Wout 7D2 221807",
            "1802" to "HV Cooling Fan 7D2 221802",
            "1814" to "HV Pack Thermistors 7D2 221814",
            "181D" to "HV Pack Current 7D2 22181D",
            // Undecoded answering 7D2 battery registers from 2026-12-02 capture (re-sample across SOC/temps)
            "1800" to "HV Unknown Block 1800 (32B)",
            "1805" to "HV Unknown SOH/DeltaSOC 1805",
            "1817" to "HV Unknown Register 1817",
            "1828" to "HV Sub-Pack Voltages 1828",
            "180D" to "HV Flag 180D",
            "180F" to "HV Flag 180F",
            "181F" to "HV Flag 181F",
            "106C" to "HV SOC Min/Max Window 7D2 22106C",
        )
        for ((pid, label) in batteryDids) {
            add(ProbeRequest(hdr = "7D2", rax = "7DA", service = "22", pid = pid, label = label, fcm1Hint = true))
        }
    }

    private fun buildTpmsDiscoveryRequests(): List<ProbeRequest> = buildList {
        // Priority verified MY2022 750:2A Mode 21 PIDs (requires ATTA2A!)
        val priority = listOf(
            "30" to "TPMS Tire Pressures (5B)",
            "16" to "TPMS Tire Temps (5B)",
            "10" to "TPMS Sensor ID 1",
            "11" to "TPMS Sensor ID 2",
            "12" to "TPMS Sensor ID 3",
            "13" to "TPMS Sensor ID 4 / Spare",
        )
        val seen = HashSet<String>()
        for ((pid, label) in priority) {
            seen += pid
            add(
                ProbeRequest(
                    hdr = "750",
                    rax = "758",
                    eax = "2A",
                    testerAddr = "2A",
                    service = "21",
                    pid = pid,
                    label = label,
                    fcm1Hint = true,
                ),
            )
        }
        // Full 750:2A Mode 21 sweep 2101..213F (fast ~25ms/query on ATCEA2A+ATTA2A; finds any remaining ID/warning PIDs)
        for (pidNum in 0x01..0x3F) {
            val pid = "%02X".format(Locale.US, pidNum)
            if (pid !in seen) {
                add(
                    ProbeRequest(
                        hdr = "750",
                        rax = "758",
                        eax = "2A",
                        testerAddr = "2A",
                        service = "21",
                        pid = pid,
                        label = "TPMS Mode 21 Sweep 21$pid",
                        fcm1Hint = true,
                    ),
                )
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

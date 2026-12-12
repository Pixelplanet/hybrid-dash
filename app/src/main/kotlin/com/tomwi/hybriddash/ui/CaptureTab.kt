package com.tomwi.hybriddash.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tomwi.hybriddash.HybridApp
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import com.tomwi.hybriddash.core.obd.probe.ObdProbeRunner
import com.tomwi.hybriddash.core.obd.probe.ProbeEntry
import com.tomwi.hybriddash.core.obd.probe.ProbePreset
import com.tomwi.hybriddash.core.obd.probe.ProbeReport
import com.tomwi.hybriddash.core.obd.probe.ProbeRequest
import com.tomwi.hybriddash.core.obd.protocol.ObdSafety
import com.tomwi.hybriddash.core.obd.signals.VehicleProfile
import com.tomwi.hybriddash.core.obd.transport.ObdTransport
import com.tomwi.hybriddash.data.TripBackupStore
import com.tomwi.hybriddash.obd.BluetoothClassicTransport
import com.tomwi.hybriddash.obd.ObdConfig
import com.tomwi.hybriddash.obd.hasBluetoothConnectPermission
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CaptureTab(
    app: HybridApp,
    context: Context,
    state: HybridTelemetryState,
    config: ObdConfig,
    onShareJson: (File) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val capturesDir = remember { File(context.filesDir, "captures").apply { mkdirs() } }
    var savedFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var tag by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var pausedTelemetry by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var entries by remember { mutableStateOf<List<ProbeEntry>>(emptyList()) }
    var lastReportFile by remember { mutableStateOf<File?>(null) }

    var qHdr by remember { mutableStateOf("750") }
    var qRax by remember { mutableStateOf("") }
    var qEax by remember { mutableStateOf("2A") }
    var qSvc by remember { mutableStateOf("21") }
    var qPid by remember { mutableStateOf("10") }

    fun reloadFiles() {
        savedFiles = capturesDir.listFiles { f -> f.isFile && f.extension == "json" }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
    }

    LaunchedEffect(Unit) { reloadFiles() }

    val isMoving = (state.speedKmh ?: 0.0) > 1.0
    val adapterMissing = !hasBluetoothConnectPermission(context) || config.deviceAddress.isNullOrBlank()

    fun openCaptureTransport(): ObdTransport = BluetoothClassicTransport(
        context = context,
        address = config.deviceAddress!!,
        description = config.deviceName ?: config.deviceAddress,
    )

    fun launchCapture(label: String, runBlock: suspend (ObdTransport, VehicleProfile) -> ProbeReport) {
        if (running || isMoving || adapterMissing) return
        scope.launch {
            running = true
            errorText = null
            entries = emptyList()
            progressText = "Pausing live telemetry & connecting for $label..."
            try {
                app.stopSession()
                pausedTelemetry = true
                delay(450)
                val profile = withContext(Dispatchers.IO) { VehicleProfile.load() }
                val report = withContext(Dispatchers.IO) {
                    val transport = openCaptureTransport()
                    try {
                        transport.connect()
                        runBlock(transport, profile)
                    } finally {
                        runCatching { transport.close() }
                    }
                }
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                val jsonText = report.toJson()
                val outFile = File(capturesDir, "capture-${report.preset}-$stamp.json")
                val mirrorPath = withContext(Dispatchers.IO) {
                    outFile.writeText(jsonText)
                    runCatching {
                        TripBackupStore.saveBackupFile(
                            context = context,
                            fileName = outFile.name,
                            mimeType = "application/json",
                            content = jsonText,
                        )
                    }.getOrNull()
                }
                lastReportFile = outFile
                reloadFiles()
                val okCount = report.entries.count { it.outcome == "data" }
                val where = mirrorPath ?: outFile.name
                progressText = "Done: $okCount/${report.entries.size} answered · saved $where · live telemetry resumed"
            } catch (t: Throwable) {
                errorText = t.message ?: t::class.java.simpleName
                progressText = null
            } finally {
                running = false
                if (pausedTelemetry) {
                    pausedTelemetry = false
                    withContext(NonCancellable) {
                        delay(400)
                        app.restartSession()
                    }
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Phone OBD Capture", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = CockpitColors.TextPrimary)

        val guardColor = if (isMoving) CockpitColors.Red else CockpitColors.Teal
        CockpitCard(accentBorder = guardColor.copy(alpha = 0.4f)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (isMoving) "Car in motion — park first" else "Parked · Read-only bus",
                    fontWeight = FontWeight.Bold,
                    color = guardColor,
                    fontSize = 14.sp,
                )
                StatusPill(config.deviceName?.ifBlank { null } ?: "OBD ADAPTER", CockpitColors.Cyan)
            }
            Text(
                "Services 01, 09, 21, 22 only. Live polling pauses automatically while probing an adapter. " +
                    "While driving, Trips logs 1 Hz samples (cold-start temps, filtered + raw fuel, tilt G, GPS) for CSV/JSON export.",
                fontSize = 12.sp,
                color = CockpitColors.TextSecondary,
                modifier = Modifier.padding(top = 4.dp),
            )
            if (adapterMissing) {
                Text(
                    "Select a paired OBD adapter and grant Bluetooth permission on the Adapter tab first.",
                    fontSize = 12.sp,
                    color = CockpitColors.Amber,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        OutlinedTextField(
            value = tag,
            onValueChange = { tag = it },
            label = { Text("Capture tag (optional, e.g. tpms-test, cold-start)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        CockpitCard {
            SectionHeader("Preset Probes")
            val primaryPreset = ProbePreset.BODY_COMFORT_SETTINGS
            Button(
                enabled = !running && !isMoving && !adapterMissing,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CockpitColors.Emerald,
                    contentColor = CockpitColors.Bg,
                ),
                onClick = {
                    launchCapture(primaryPreset.title) { transport, profile ->
                        ObdProbeRunner.runPreset(
                            transport = transport,
                            profile = profile,
                            preset = primaryPreset,
                            tag = tag,
                            onProgress = { done, total, entry ->
                                withContext(Dispatchers.Main) {
                                    entries = entries + entry
                                    progressText = "${primaryPreset.title}: $done / $total"
                                }
                            },
                        )
                    }
                },
            ) {
                Text(primaryPreset.title, fontWeight = FontWeight.Bold)
            }
            Text(
                primaryPreset.subtitle,
                fontSize = 11.sp,
                color = CockpitColors.TextSecondary,
                modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
            )
            FlowRow(
                modifier = Modifier.padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ProbePreset.entries.filter { it != primaryPreset }.forEach { preset ->
                    OutlinedButton(
                        enabled = !running && !isMoving && !adapterMissing,
                        onClick = {
                            launchCapture(preset.title) { transport, profile ->
                                ObdProbeRunner.runPreset(
                                    transport = transport,
                                    profile = profile,
                                    preset = preset,
                                    tag = tag,
                                    onProgress = { done, total, entry ->
                                        withContext(Dispatchers.Main) {
                                            entries = entries + entry
                                            progressText = "${preset.title}: $done / $total"
                                        }
                                    },
                                )
                            }
                        },
                    ) {
                        Text(preset.title)
                    }
                }
            }
        }

        if (!running && !adapterMissing && state.link == LinkState.DISCONNECTED) {
            OutlinedButton(
                onClick = {
                    pausedTelemetry = false
                    app.restartSession()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Reconnect Live Telemetry")
            }
        }

        CockpitCard {
            SectionHeader("Single Read-Only Query")
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = qHdr,
                        onValueChange = { qHdr = it.uppercase(Locale.US).take(3) },
                        label = { Text("HDR") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = qRax,
                        onValueChange = { qRax = it.uppercase(Locale.US).take(3) },
                        label = { Text("RAX (+8)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = qEax,
                        onValueChange = { qEax = it.uppercase(Locale.US).take(2) },
                        label = { Text("EAX") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ObdSafety.READ_ONLY_SERVICES.sorted().forEach { svc ->
                        FilterChip(
                            selected = qSvc == svc,
                            onClick = { qSvc = svc },
                            label = { Text("Mode $svc") },
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = qPid,
                        onValueChange = { qPid = it.uppercase(Locale.US).take(4) },
                        label = { Text("PID (2 or 4 hex)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        enabled = !running && !isMoving && !adapterMissing,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CockpitColors.Cyan,
                            contentColor = CockpitColors.Bg,
                        ),
                        onClick = {
                            val hdr = qHdr.trim().uppercase(Locale.US)
                            val rax = qRax.trim().uppercase(Locale.US).ifEmpty { inferRax(hdr) }
                            val eax = qEax.trim().uppercase(Locale.US).ifEmpty { null }
                            val pid = qPid.trim().uppercase(Locale.US)
                            val req = ProbeRequest(
                                hdr = hdr,
                                rax = rax,
                                service = qSvc,
                                pid = pid,
                                eax = eax,
                                label = "Manual $hdr${eax?.let { ":$it" } ?: ""} $qSvc$pid",
                                fcm1Hint = eax != null,
                            )
                            launchCapture(req.label) { transport, _ ->
                                val report = ObdProbeRunner.runSingle(transport, req, tag = tag)
                                withContext(Dispatchers.Main) { entries = report.entries }
                                report
                            }
                        },
                        modifier = Modifier.padding(top = 6.dp),
                    ) {
                        Text("Query")
                    }
                }
            }
        }

        progressText?.let {
            Text(it, fontSize = 12.sp, color = CockpitColors.Cyan)
        }
        errorText?.let {
            Text("Error: $it", fontSize = 12.sp, color = CockpitColors.Red)
        }
        lastReportFile?.let { file ->
            OutlinedButton(onClick = { onShareJson(file) }, modifier = Modifier.fillMaxWidth()) {
                Text("Share Latest Capture (${file.name})")
            }
        }

        if (entries.isNotEmpty()) {
            SectionHeader("Latest Results", trailing = "${entries.size} queries")
            entries.forEach { entry ->
                val badgeColor = when (entry.outcome) {
                    "data" -> CockpitColors.Emerald
                    "negative_response" -> CockpitColors.Amber
                    "adapter_error" -> CockpitColors.Red
                    else -> CockpitColors.TextMuted
                }
                CockpitCard(accentBorder = badgeColor.copy(alpha = 0.28f), contentPadding = 12.dp) {
                    val addr = "${entry.hdr}${entry.eax?.let { ":$it" } ?: ""} -> ${entry.rax} ${entry.service}${entry.pid}"
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(addr, fontWeight = FontWeight.Bold, color = CockpitColors.TextPrimary, fontSize = 13.sp)
                        StatusPill("${entry.outcome.uppercase(Locale.US)} · ${entry.flowControl}", badgeColor)
                    }
                    if (entry.decoded.isNotEmpty()) {
                        Text(
                            entry.decoded.entries.joinToString(" · ") { "${it.key}=${it.value}" },
                            fontSize = 12.sp,
                            color = CockpitColors.TextPrimary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    entry.dataHex?.takeIf { it.isNotEmpty() }?.let {
                        Text(
                            "Data: $it",
                            fontSize = 12.sp,
                            color = CockpitColors.Teal,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    entry.nrcHex?.let {
                        Text("NRC: $it", fontSize = 12.sp, color = CockpitColors.Amber, modifier = Modifier.padding(top = 2.dp))
                    }
                    entry.error?.let {
                        Text("Err: $it", fontSize = 12.sp, color = CockpitColors.Red, modifier = Modifier.padding(top = 2.dp))
                    }
                    if (entry.raw.isNotBlank()) {
                        Text(
                            "Raw: ${entry.raw.replace('\r', ' ').replace('\n', ' ').trim()}",
                            fontSize = 10.sp,
                            color = CockpitColors.TextMuted,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }

        if (savedFiles.isNotEmpty()) {
            SectionHeader("Saved Captures", trailing = "${savedFiles.size} files")
            savedFiles.forEach { file ->
                CockpitCard(contentPadding = 12.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(file.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = CockpitColors.TextPrimary)
                            Text("${file.length() / 1024 + 1} KB", fontSize = 11.sp, color = CockpitColors.TextMuted)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(onClick = { onShareJson(file) }) { Text("Share") }
                            TextButton(onClick = {
                                file.delete()
                                reloadFiles()
                            }) { Text("Delete", color = CockpitColors.Red) }
                        }
                    }
                }
            }
        }
    }
}

private fun inferRax(hdr: String): String {
    if (hdr == "7DF") return "7E8"
    val parsed = hdr.toIntOrNull(16) ?: return "7E8"
    return "%03X".format(Locale.US, parsed + 8)
}

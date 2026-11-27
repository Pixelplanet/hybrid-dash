package com.tomwi.hybriddash

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.data.TripSample
import com.tomwi.hybriddash.data.TripSummary
import com.tomwi.hybriddash.obd.BondedDevice
import com.tomwi.hybriddash.obd.DataSource
import com.tomwi.hybriddash.obd.ObdConfig
import com.tomwi.hybriddash.obd.bondedBluetoothDevices
import com.tomwi.hybriddash.obd.hasBluetoothConnectPermission
import com.tomwi.hybriddash.obd.hasLocationPermission
import com.tomwi.hybriddash.obd.hasPostNotificationsPermission
import com.tomwi.hybriddash.render.DashView
import com.tomwi.hybriddash.render.TelemetryCanvasRenderer
import com.tomwi.hybriddash.ui.TripInspectorDialog
import com.tomwi.hybriddash.ui.formatEnergyText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class PhoneTab(val title: String, val badge: String) {
    DASHBOARD("Dash", "AA"),
    THERMAL("Thermal", "°C"),
    TRIPS("Trips", "DB"),
    ADAPTER("Adapter", "BT"),
}

/** Phase 3 phone UI: Android Auto canvas preview, thermal & electrical view, SQLite trips/export, and OBD settings. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as HybridApp
        app.ensureSessionRunning()

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Color(0xFF0B0E11),
                    surface = Color(0xFF14191F),
                    surfaceVariant = Color(0xFF181F26),
                    onBackground = Color(0xFFF2F5F7),
                    onSurface = Color(0xFFF2F5F7),
                    onSurfaceVariant = Color(0xFFB0BEC5),
                ),
            ) {
                val state by app.repository.state.collectAsStateWithLifecycle()
                val config by app.settings.config.collectAsStateWithLifecycle()
                var activeTab by remember { mutableStateOf(PhoneTab.DASHBOARD) }
                var canvasView by remember { mutableStateOf(DashView.DRIVE) }
                var permVersion by remember { mutableIntStateOf(0) }
                var showPicker by remember { mutableStateOf(false) }

                val btGranted = remember(permVersion) { hasBluetoothConnectPermission(this@MainActivity) }
                val notifGranted = remember(permVersion) { hasPostNotificationsPermission(this@MainActivity) }
                val locGranted = remember(permVersion) { hasLocationPermission(this@MainActivity) }
                val bonded = remember(permVersion, showPicker) { bondedBluetoothDevices(this@MainActivity) }

                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) {
                    permVersion++
                    if (config.source == DataSource.ADAPTER && hasBluetoothConnectPermission(this@MainActivity)) {
                        app.restartSession()
                    }
                }

                fun requestNeededPermissions(includeLocation: Boolean = true) {
                    val req = buildList {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBluetoothConnectPermission(this@MainActivity)) {
                            add(Manifest.permission.BLUETOOTH_CONNECT)
                            add(Manifest.permission.BLUETOOTH_SCAN)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasPostNotificationsPermission(this@MainActivity)) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        if (includeLocation && !hasLocationPermission(this@MainActivity)) {
                            add(Manifest.permission.ACCESS_FINE_LOCATION)
                            add(Manifest.permission.ACCESS_COARSE_LOCATION)
                        }
                    }
                    if (req.isNotEmpty()) permissionLauncher.launch(req.toTypedArray())
                }

                Scaffold(
                    modifier = Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(),
                    containerColor = Color(0xFF0B0E11),
                    contentColor = Color(0xFFF2F5F7),
                    bottomBar = {
                        NavigationBar(containerColor = Color(0xFF14191F)) {
                            PhoneTab.entries.forEach { tab ->
                                NavigationBarItem(
                                    selected = activeTab == tab,
                                    onClick = { activeTab = tab },
                                    icon = { Text(tab.badge, fontWeight = FontWeight.Bold) },
                                    label = { Text(tab.title) },
                                )
                            }
                        }
                    },
                ) { innerPadding ->
                    Column(Modifier.fillMaxSize().padding(innerPadding)) {
                        when (activeTab) {
                            PhoneTab.DASHBOARD -> DashboardTab(
                                state = state,
                                canvasView = canvasView,
                                onToggleCanvas = {
                                    canvasView = if (canvasView == DashView.DRIVE) DashView.THERMAL else DashView.DRIVE
                                },
                            )
                            PhoneTab.THERMAL -> ThermalTab(state)
                            PhoneTab.TRIPS -> TripsTab(app, this@MainActivity)
                            PhoneTab.ADAPTER -> AdapterTab(
                                state = state,
                                config = config,
                                btGranted = btGranted,
                                notifGranted = notifGranted,
                                locGranted = locGranted,
                                onSelectSource = { src ->
                                    app.settings.setSource(src)
                                    if (src == DataSource.ADAPTER) {
                                        if (!btGranted) {
                                            requestNeededPermissions()
                                        } else if (config.deviceAddress == null) {
                                            showPicker = true
                                        } else {
                                            app.restartSession()
                                        }
                                    } else {
                                        app.restartSession()
                                    }
                                },
                                onSelectAdapter = {
                                    if (!btGranted) requestNeededPermissions() else showPicker = true
                                },
                                onRequestNotif = { requestNeededPermissions() },
                                onRequestLocation = { requestNeededPermissions(includeLocation = true) },
                                onReconnect = { app.restartSession() },
                                onStop = { app.stopSession() },
                            )
                        }
                    }
                }

                if (showPicker) {
                    AdapterPickerDialog(
                        devices = bonded,
                        selectedAddress = config.deviceAddress,
                        onSelect = { dev ->
                            app.settings.selectAdapter(dev.address, dev.name)
                            showPicker = false
                            app.restartSession()
                        },
                        onDismiss = { showPicker = false },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DashboardTab(
    state: HybridTelemetryState,
    canvasView: DashView,
    onToggleCanvas: () -> Unit,
) {
    val renderer = remember { TelemetryCanvasRenderer() }
    var splitPreview by remember { mutableStateOf(false) }
    var darkPreview by remember { mutableStateOf(true) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Box(
            modifier = Modifier.fillMaxWidth().background(Color(0xFF050709)),
            contentAlignment = Alignment.Center,
        ) {
            val canvasModifier = if (splitPreview) {
                Modifier.fillMaxWidth(0.68f).aspectRatio(1f)
            } else {
                Modifier.fillMaxWidth().aspectRatio(16f / 9f)
            }
            Canvas(canvasModifier.clickable(onClick = onToggleCanvas)) {
                drawIntoCanvas {
                    renderer.draw(
                        it.nativeCanvas,
                        Rect(0, 0, size.width.toInt(), size.height.toInt()),
                        state,
                        canvasView,
                        dark = darkPreview,
                    )
                }
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = canvasView == DashView.THERMAL,
                onClick = onToggleCanvas,
                label = { Text(if (canvasView == DashView.DRIVE) "Drive" else "Thermal") },
            )
            FilterChip(
                selected = splitPreview,
                onClick = { splitPreview = !splitPreview },
                label = { Text(if (splitPreview) "Split 1:1" else "Wide 16:9") },
            )
            FilterChip(
                selected = !darkPreview,
                onClick = { darkPreview = !darkPreview },
                label = { Text(if (darkPreview) "Night" else "Day") },
            )
        }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "${state.source} (${state.link}) · ${"%.1f".format(Locale.US, state.requestsPerSecond)} req/s · ${state.disabledCommands} disabled",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF8A97A3),
            )
            MetricRow(
                "ICE η (Now/Avg)" to "${pctStr(state.iceThermalEffPct)} / ${pctStr(state.tripIceThermalEffPct)}",
                "Hybrid η (Now/Avg)" to "${pctStr(state.hybridThermalEffPct)} / ${pctStr(state.tripHybridThermalEffPct)}",
                "BSFC" to fmt(state.bsfcGkWh, 0, "g/kWh"),
            )
            MetricRow(
                "Brake Regen" to formatEnergyText(state.regenBrakeWh),
                "Engine Charge" to formatEnergyText(state.engineChargeWh),
                "HV / SOC" to "${fmt(state.hvKw, 1, "kW")} · ${fmt(state.socPct, 0, "%")}",
            )
            MetricRow(
                "OBD Speed" to fmt(state.speedKmh, 0, "km/h"),
                "GPS Speed" to fmt(state.gpsSpeedKmh, 1, "km/h"),
                "Speed Δ" to (state.speedDeltaKmh?.let { "%+.1f km/h".format(Locale.US, it) } ?: "--"),
            )
            MetricRow(
                "ICE Power" to fmt(state.iceKw, 1, "kW"),
                "Mode / Warm-up" to "${if (state.evMode) "EV" else "ICE"} · ${state.warmup?.label ?: "--"}",
                "Fuel (Now/Avg)" to "${fmt(state.instantL100, 1, "")} / ${fmt(state.avgL100, 1, "")}",
            )
            MetricRow(
                "12 V Bus / Batt" to "${fmt(state.auxVolts, 2, "V")} · ${fmt(state.auxCurrentA, 1, "A")}",
                "DC-DC" to when (state.dcdcActive) {
                    true -> "ON"
                    false -> "OFF"
                    null -> "--"
                },
                "Trip / Brake" to "${fmt(state.tripKm, 2, "km")} · ${state.brake.name}",
            )
        }
    }
}

@Composable
private fun ThermalTab(state: HybridTelemetryState) {
    val t = state.temps
    val items = listOf(
        "Coolant" to fmt(t.coolantC, 1, "°C"),
        "Engine Oil" to fmt(t.oilC, 1, "°C"),
        "Catalyst" to fmt(t.catalystC, 0, "°C"),
        "Transaxle Oil" to fmt(t.transaxleOilC, 1, "°C"),
        "MG2 Inverter" to fmt(t.inverterMotorC, 1, "°C"),
        "Gen Inverter" to fmt(t.inverterGeneratorC, 1, "°C"),
        "Boost Converter" to fmt(t.boostConverterC, 1, "°C"),
        "Inverter Coolant" to fmt(t.inverterCoolantC, 1, "°C"),
        "HV Pack Max" to fmt(t.hvMaxC, 1, "°C"),
        "HV Pack Min" to fmt(t.hvMinC, 1, "°C"),
        "HV Fan" to fmt(state.hvFanPct, 0, "%"),
        "Ambient" to fmt(t.ambientC, 1, "°C"),
        "12 V Bus" to fmt(state.auxVolts, 2, "V"),
        "12 V Current" to fmt(state.auxCurrentA, 2, "A"),
        "DC-DC State" to when (state.dcdcActive) {
            true -> "Active (READY)"
            false -> "Off"
            null -> "--"
        },
        "A/C Power" to fmt(state.acKw, 2, "kW"),
        "Fuel Remaining" to fmt(state.fuelLevelL, 1, "L"),
        "HV Pack V / A" to "${fmt(state.hvVoltage, 0, "V")} / ${fmt(state.hvCurrentA, 1, "A")}",
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(items.chunked(2)) { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, value) in pair) {
                    MetricCard(label, value, Modifier.weight(1f))
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TripsTab(app: HybridApp, context: Context) {
    val scope = rememberCoroutineScope()
    var trips by remember { mutableStateOf<List<TripSummary>>(emptyList()) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var inspectedTrip by remember { mutableStateOf<Pair<TripSummary, List<TripSample>>?>(null) }

    suspend fun reload() {
        trips = withContext(Dispatchers.IO) { app.tripDatabase.listTrips() }
    }

    LaunchedEffect(Unit) { reload() }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Recorded Trips (${trips.size})", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = { scope.launch { reload() } }) {
                Text("Refresh")
            }
        }
        statusMsg?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = Color(0xFF8A97A3))
        }
        Spacer(Modifier.height(8.dp))
        if (trips.isEmpty()) {
            Text("No trips recorded yet. Live sessions log automatically.", color = Color(0xFF8A97A3))
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(trips, key = { it.id }) { trip ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF181F26), contentColor = Color(0xFFF2F5F7))) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(trip.startedMs))
                            Text("#${trip.id} · ${trip.source} · $dateStr", fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(4.dp))
                            val avgStr = trip.avgL100?.let { "%.1f L/100".format(Locale.US, it) } ?: "--"
                            val regenStr = trip.avgRegenShare?.let { "%.0f%% regen".format(Locale.US, it * 100) } ?: "--"
                            Text(
                                "${"%.2f".format(Locale.US, trip.distanceKm)} km · $avgStr · max ${"%.0f".format(Locale.US, trip.maxSpeedKmh)} km/h · " +
                                    "${"%.1f".format(Locale.US, trip.maxIceKw)} kW · ${trip.brakeEvents} brakes ($regenStr)",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFB0BEC5),
                            )
                            Text(
                                "Regen ${formatEnergyText(trip.regenBrakeWh)} · ICE→HV ${formatEnergyText(trip.engineChargeWh)} · " +
                                    "ICE η ${pctStr(trip.avgIceEffPct)} · Hybrid η ${pctStr(trip.avgHybridEffPct)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF8A97A3),
                            )
                            Spacer(Modifier.height(8.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            val samples = withContext(Dispatchers.IO) { app.tripDatabase.getSamples(trip.id) }
                                            inspectedTrip = trip to samples
                                        }
                                    },
                                ) { Text("Map") }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val file = withContext(Dispatchers.IO) { app.tripDatabase.exportTripCsv(context, trip.id) }
                                            shareExport(context, file, "text/csv")
                                            statusMsg = "Exported ${file.name}"
                                        }
                                    },
                                ) { Text("CSV") }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val file = withContext(Dispatchers.IO) { app.tripDatabase.exportTripJson(context, trip.id) }
                                            shareExport(context, file, "application/json")
                                            statusMsg = "Exported ${file.name}"
                                        }
                                    },
                                ) { Text("JSON") }
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) { app.tripDatabase.deleteTrip(trip.id) }
                                            reload()
                                        }
                                    },
                                ) { Text("Delete") }
                            }
                        }
                    }
                }
            }
        }
    }

    inspectedTrip?.let { (trip, samples) ->
        TripInspectorDialog(
            trip = trip,
            samples = samples,
            onDismiss = { inspectedTrip = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdapterTab(
    state: HybridTelemetryState,
    config: ObdConfig,
    btGranted: Boolean,
    notifGranted: Boolean,
    locGranted: Boolean,
    onSelectSource: (DataSource) -> Unit,
    onSelectAdapter: () -> Unit,
    onRequestNotif: () -> Unit,
    onRequestLocation: () -> Unit,
    onReconnect: () -> Unit,
    onStop: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState())) {
        Text("Telemetry Source", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilterChip(
                selected = config.source == DataSource.REPLAY,
                onClick = { onSelectSource(DataSource.REPLAY) },
                label = { Text("MY2022 Drive Replay") },
            )
            FilterChip(
                selected = config.source == DataSource.SIMULATOR,
                onClick = { onSelectSource(DataSource.SIMULATOR) },
                label = { Text("Simulator") },
            )
            FilterChip(
                selected = config.source == DataSource.ADAPTER,
                onClick = { onSelectSource(DataSource.ADAPTER) },
                label = { Text("OBD Adapter") },
            )
        }

        Spacer(Modifier.height(12.dp))
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF181F26), contentColor = Color(0xFFF2F5F7)), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Link: ${state.link} (${state.source})", fontWeight = FontWeight.Bold)
                Text("Throughput: ${"%.1f".format(Locale.US, state.requestsPerSecond)} req/s · Disabled PIDs: ${state.disabledCommands}", color = Color(0xFFB0BEC5))
                val adapterLabel = config.deviceName?.let { "$it (${config.deviceAddress})" }
                    ?: config.deviceAddress
                    ?: "No adapter selected"
                Text("Paired Adapter: $adapterLabel", color = Color(0xFFB0BEC5))
                val gpsStatus = when {
                    config.source != DataSource.ADAPTER -> "Synthetic route (offline)"
                    locGranted -> "Enabled (live GPS)"
                    else -> "Permission needed for live car GPS"
                }
                Text("GPS Logging: $gpsStatus", color = Color(0xFFB0BEC5))
            }
        }

        Spacer(Modifier.height(12.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = onSelectAdapter) {
                Text(if (btGranted) "Select Adapter" else "Grant Bluetooth Permission")
            }
            if (!locGranted) {
                OutlinedButton(onClick = onRequestLocation) { Text("Grant Location (GPS)") }
            }
            OutlinedButton(onClick = onReconnect) { Text("Reconnect") }
            OutlinedButton(onClick = onStop) { Text("Stop") }
        }

        if (!notifGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onRequestNotif) { Text("Allow status notification") }
        }
    }
}

@Composable
private fun MetricRow(vararg items: Pair<String, String>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, value) in items) {
            MetricCard(label, value, Modifier.weight(1f))
        }
    }
}

@Composable
private fun MetricCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = Color(0xFF181F26), contentColor = Color(0xFFF2F5F7)),
    ) {
        Column(Modifier.padding(10.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = Color(0xFF8A97A3))
            Spacer(Modifier.height(2.dp))
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color(0xFFF2F5F7))
        }
    }
}

@Composable
private fun AdapterPickerDialog(
    devices: List<BondedDevice>,
    selectedAddress: String?,
    onSelect: (BondedDevice) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bonded Bluetooth Adapters") },
        text = {
            if (devices.isEmpty()) {
                Text(
                    "No paired Bluetooth devices found.\n\n" +
                        "Plug in the OBDLink LX, press its Connect button, and pair it in Android Bluetooth settings first.",
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(devices, key = { it.address }) { dev ->
                        val active = dev.address == selectedAddress
                        OutlinedButton(
                            onClick = { onSelect(dev) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (active) "${dev.name} (${dev.address}) ✓" else "${dev.name} (${dev.address})")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

private fun shareExport(context: Context, file: File, mimeType: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Export ${file.name}"))
}

private fun fmt(value: Double?, decimals: Int, unit: String): String =
    if (value == null) "--" else "%.${decimals}f".format(Locale.US, value) + if (unit.isEmpty()) "" else " $unit"

private fun pctStr(value: Double?): String =
    if (value == null) "--" else "%.1f%%".format(Locale.US, value)

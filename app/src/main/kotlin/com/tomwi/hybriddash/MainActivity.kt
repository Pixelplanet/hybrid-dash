package com.tomwi.hybriddash

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tomwi.hybriddash.core.domain.model.BsfcBand
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import com.tomwi.hybriddash.data.TripBackupStore
import com.tomwi.hybriddash.data.TripSample
import com.tomwi.hybriddash.data.TripSummary
import com.tomwi.hybriddash.obd.BondedDevice
import com.tomwi.hybriddash.obd.DataSource
import com.tomwi.hybriddash.obd.DriveHeroMode
import com.tomwi.hybriddash.obd.ObdConfig
import com.tomwi.hybriddash.obd.RecordedDrivePlayer
import com.tomwi.hybriddash.obd.bondedBluetoothDevices
import com.tomwi.hybriddash.obd.hasBluetoothConnectPermission
import com.tomwi.hybriddash.obd.hasLocationPermission
import com.tomwi.hybriddash.obd.hasPostNotificationsPermission
import com.tomwi.hybriddash.ui.AutoPreviewScreen
import com.tomwi.hybriddash.ui.BidirectionalMeterBar
import com.tomwi.hybriddash.ui.CaptureTab
import com.tomwi.hybriddash.ui.CockpitCard
import com.tomwi.hybriddash.ui.CockpitColors
import com.tomwi.hybriddash.ui.CockpitNavIcon
import com.tomwi.hybriddash.ui.CustomDashboardSection
import com.tomwi.hybriddash.ui.CustomTileEntry
import com.tomwi.hybriddash.ui.CustomTileId
import com.tomwi.hybriddash.ui.HvBatteryCompactCard
import com.tomwi.hybriddash.ui.HvBatteryDetailCard
import com.tomwi.hybriddash.ui.LinearMeterBar
import com.tomwi.hybriddash.ui.NavIconKind
import com.tomwi.hybriddash.ui.PowerFlowHeroCard
import com.tomwi.hybriddash.ui.SectionHeader
import com.tomwi.hybriddash.ui.SectionIconKind
import com.tomwi.hybriddash.ui.StatusPill
import com.tomwi.hybriddash.ui.TabularMetric
import com.tomwi.hybriddash.ui.ThermalMeterRow
import com.tomwi.hybriddash.ui.TpmsCard
import com.tomwi.hybriddash.ui.TripInspectorDialog
import com.tomwi.hybriddash.ui.formatEnergyText
import com.tomwi.hybriddash.update.AppUpdater
import com.tomwi.hybriddash.update.ReleaseInfo
import com.tomwi.hybriddash.update.UpdateCheckResult
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class PhoneTab(val title: String, val icon: NavIconKind) {
    DASHBOARD("Dash", NavIconKind.DASH),
    HEALTH("Health", NavIconKind.HEALTH),
    TRIPS("Trips", NavIconKind.TRIPS),
    CAPTURE("Capture", NavIconKind.CAPTURE),
    ADAPTER("Adapter", NavIconKind.ADAPTER),
}

/** Phase 3-5 phone UI: cockpit dashboard, thermal/health meters, SQLite trips/export, read-only Capture, and OBD settings. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as HybridApp
        app.ensureSessionRunning()

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = CockpitColors.Cyan,
                    onPrimary = CockpitColors.Bg,
                    background = CockpitColors.Bg,
                    surface = CockpitColors.Surface,
                    surfaceVariant = CockpitColors.SurfaceElevated,
                    onBackground = CockpitColors.TextPrimary,
                    onSurface = CockpitColors.TextPrimary,
                    onSurfaceVariant = CockpitColors.TextSecondary,
                    outline = CockpitColors.Border,
                ),
            ) {
                val state by app.repository.state.collectAsStateWithLifecycle()
                val config by app.settings.config.collectAsStateWithLifecycle()
                var activeTab by rememberSaveable { mutableStateOf(PhoneTab.DASHBOARD) }
                var showAutoPreview by rememberSaveable { mutableStateOf(false) }
                var permVersion by remember { mutableIntStateOf(0) }
                var showPicker by remember { mutableStateOf(false) }
                var pendingAdapterSelect by rememberSaveable { mutableStateOf(false) }
                var discoveredUpdate by remember { mutableStateOf<ReleaseInfo?>(null) }

                LaunchedEffect(config.githubToken) {
                    val res = AppUpdater.checkLatestRelease(
                        flavor = BuildConfig.FLAVOR,
                        currentVersion = BuildConfig.VERSION_NAME,
                        githubToken = config.githubToken,
                    )
                    discoveredUpdate = (res as? UpdateCheckResult.UpdateAvailable)?.release
                }

                val btGranted = remember(permVersion) { hasBluetoothConnectPermission(this@MainActivity) }
                val notifGranted = remember(permVersion) { hasPostNotificationsPermission(this@MainActivity) }
                val locGranted = remember(permVersion) { hasLocationPermission(this@MainActivity) }
                val bonded = remember(permVersion, showPicker) { bondedBluetoothDevices(this@MainActivity) }

                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) {
                    permVersion++
                    val btNow = hasBluetoothConnectPermission(this@MainActivity)
                    if (pendingAdapterSelect && btNow) {
                        pendingAdapterSelect = false
                        if (config.deviceAddress.isNullOrBlank()) {
                            showPicker = true
                        } else {
                            app.settings.setSource(DataSource.ADAPTER)
                            app.restartSession()
                        }
                    } else if (config.source == DataSource.ADAPTER && btNow && !config.deviceAddress.isNullOrBlank()) {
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

                if (showAutoPreview) {
                    AutoPreviewScreen(
                        state = state,
                        heroMode = config.driveHeroMode,
                        onSelectHeroMode = { app.settings.setDriveHeroMode(it) },
                        onClose = { showAutoPreview = false },
                    )
                } else {
                    Scaffold(
                        modifier = Modifier.fillMaxSize().background(CockpitColors.Bg).safeDrawingPadding(),
                        containerColor = CockpitColors.Bg,
                        contentColor = CockpitColors.TextPrimary,
                        bottomBar = {
                            Column {
                                HorizontalDivider(thickness = 1.dp, color = CockpitColors.Border)
                                NavigationBar(containerColor = CockpitColors.Surface, tonalElevation = 0.dp) {
                                    val navColors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = CockpitColors.Cyan,
                                        selectedTextColor = CockpitColors.TextPrimary,
                                        indicatorColor = CockpitColors.SurfaceElevated,
                                        unselectedIconColor = CockpitColors.TextMuted,
                                        unselectedTextColor = CockpitColors.TextMuted,
                                    )
                                    PhoneTab.entries.forEach { tab ->
                                        val selected = activeTab == tab
                                        val hasUpdateBadge = tab == PhoneTab.ADAPTER && discoveredUpdate != null
                                        val iconTint = when {
                                            hasUpdateBadge -> CockpitColors.Emerald
                                            selected -> CockpitColors.Cyan
                                            else -> CockpitColors.TextMuted
                                        }
                                        NavigationBarItem(
                                            selected = selected,
                                            onClick = { activeTab = tab },
                                            colors = navColors,
                                            icon = {
                                                CockpitNavIcon(
                                                    kind = tab.icon,
                                                    tint = iconTint,
                                                )
                                            },
                                            label = {
                                                Text(
                                                    text = if (hasUpdateBadge) "${tab.title} •" else tab.title,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    color = if (hasUpdateBadge) CockpitColors.Emerald else Color.Unspecified,
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        },
                    ) { innerPadding ->
                        Column(Modifier.fillMaxSize().padding(innerPadding)) {
                            when (activeTab) {
                                PhoneTab.DASHBOARD -> DashboardTab(
                                    state = state,
                                    customTiles = config.customTiles,
                                    onToggleTile = { app.settings.toggleCustomTile(it) },
                                    onMoveTile = { id, delta -> app.settings.moveCustomTile(id, delta) },
                                    onResetTiles = { app.settings.resetCustomTiles() },
                                    onOpenAutoPreview = { showAutoPreview = true },
                                    onOpenBatteryDetails = { activeTab = PhoneTab.HEALTH },
                                )
                                PhoneTab.HEALTH -> HealthTab(state)
                                PhoneTab.TRIPS -> TripsTab(app, this@MainActivity, config)
                                PhoneTab.CAPTURE -> CaptureTab(
                                    app = app,
                                    context = this@MainActivity,
                                    state = state,
                                    config = config,
                                    onShareJson = { file -> shareExport(this@MainActivity, file, "application/json") },
                                )
                                PhoneTab.ADAPTER -> AdapterTab(
                                    context = this@MainActivity,
                                    state = state,
                                    config = config,
                                    btGranted = btGranted,
                                    notifGranted = notifGranted,
                                    locGranted = locGranted,
                                    initialAvailableRelease = discoveredUpdate,
                                    onUpdateDiscovered = { discoveredUpdate = it },
                                    onSelectSource = { src ->
                                        if (src == DataSource.ADAPTER) {
                                            if (!btGranted) {
                                                pendingAdapterSelect = true
                                                requestNeededPermissions()
                                            } else if (config.deviceAddress.isNullOrBlank()) {
                                                app.settings.setSource(DataSource.ADAPTER)
                                                showPicker = true
                                            } else {
                                                app.settings.setSource(DataSource.ADAPTER)
                                                app.restartSession()
                                            }
                                        } else {
                                            pendingAdapterSelect = false
                                            app.settings.setSource(src)
                                            app.restartSession()
                                        }
                                    },
                                    onSelectAdapter = {
                                        if (!btGranted) {
                                            pendingAdapterSelect = true
                                            requestNeededPermissions()
                                        } else {
                                            showPicker = true
                                        }
                                    },
                                    onRequestNotif = { requestNeededPermissions() },
                                    onRequestLocation = { requestNeededPermissions(includeLocation = true) },
                                    onReconnect = { app.restartSession() },
                                    onStop = { app.stopSession() },
                                    onSaveGithubToken = { tok -> app.settings.setGithubToken(tok) },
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
}

@Composable
private fun DashboardTab(
    state: HybridTelemetryState,
    customTiles: List<CustomTileEntry>,
    onToggleTile: (CustomTileId) -> Unit,
    onMoveTile: (CustomTileId, Int) -> Unit,
    onResetTiles: () -> Unit,
    onOpenAutoPreview: () -> Unit,
    onOpenBatteryDetails: () -> Unit,
) {
    var showCustomPage by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Top cockpit header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF090D13))
                        .border(1.dp, CockpitColors.Border, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_launcher_foreground),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Column {
                    Text(
                        "HybridDash",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = CockpitColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        state.source.ifBlank { "Standby" },
                        fontSize = 12.sp,
                        color = CockpitColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                val linkCol = when (state.link) {
                    LinkState.LIVE -> CockpitColors.Emerald
                    LinkState.CONNECTING -> CockpitColors.Amber
                    else -> CockpitColors.Red
                }
                StatusPill(state.link.name, linkCol)
                OutlinedButton(
                    onClick = onOpenAutoPreview,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("Auto View", fontSize = 12.sp, maxLines = 1, softWrap = false)
                }
            }
        }

        // Mode switcher: Fixed Cockpit vs Customizable Premade-Tile Advanced Page
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = !showCustomPage,
                onClick = { showCustomPage = false },
                label = { Text("Cockpit") },
            )
            FilterChip(
                selected = showCustomPage,
                onClick = { showCustomPage = true },
                label = { Text("Custom & Advanced") },
            )
        }

        if (showCustomPage) {
            CustomDashboardSection(
                state = state,
                tiles = customTiles,
                onToggleTile = onToggleTile,
                onMoveTile = onMoveTile,
                onResetTiles = onResetTiles,
                onOpenBatteryDetails = onOpenBatteryDetails,
            )
            return
        }

        // 1) Hero Power Flow card
        PowerFlowHeroCard(state)

        // 2) Fuel & Range card
        CockpitCard {
            SectionHeader(
                title = "Fuel & Range",
                trailing = "EV ${pctStr(state.evDistancePct)} dist · ${pctStr(state.evTimePct)} time",
                icon = SectionIconKind.FUEL,
            )
            Spacer(Modifier.height(10.dp))

            val (nowVal, nowUnit, nowCol) = when {
                state.evMode -> Triple("0.0", "L/100km (EV)", CockpitColors.Emerald)
                state.instantL100 != null -> Triple("%.1f".format(Locale.US, state.instantL100), "L/100km", CockpitColors.TextPrimary)
                state.fuelLph != null -> Triple("%.2f".format(Locale.US, state.fuelLph), "L/h (idle)", CockpitColors.Cyan)
                else -> Triple("--", "L/100km", CockpitColors.TextMuted)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TabularMetric("Instant", nowVal, nowUnit, nowCol, Modifier.weight(1f))
                TabularMetric(
                    "Trip Avg",
                    state.avgL100?.let { "%.1f".format(Locale.US, it) } ?: "--",
                    "L/100km",
                    modifier = Modifier.weight(1f),
                )
                TabularMetric(
                    "Est. Range",
                    state.estimatedRangeKm?.let { "%.0f".format(Locale.US, it) } ?: "--",
                    "km",
                    CockpitColors.Cyan,
                    Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(12.dp))
            val tankL = state.fuelLevelL
            val tankFrac = ((tankL ?: 0.0) / 43.0).toFloat()
            val tankCol = when {
                tankL == null -> CockpitColors.TextMuted
                tankL <= 7.0 -> CockpitColors.Red
                tankL <= 12.0 -> CockpitColors.Amber
                else -> CockpitColors.Cyan
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (state.fuelLevelReliable) "Fuel Tank · Level-locked" else "Fuel Tank · Tilt / Slosh Hold",
                    color = if (state.fuelLevelReliable) CockpitColors.TextSecondary else CockpitColors.Amber,
                    fontSize = 12.sp,
                )
                Text(
                    "${fmt(tankL, 1, "L")} / 43 L",
                    color = tankCol,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            Spacer(Modifier.height(5.dp))
            LinearMeterBar(
                fraction = tankFrac,
                color = tankCol,
                reserveMarkerFraction = 7f / 43f,
                height = 7.dp,
            )

            Spacer(Modifier.height(10.dp))
            val evDist = state.evDistancePct
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("EV Distance Share", color = CockpitColors.TextSecondary, fontSize = 12.sp)
                Text(
                    pctStr(evDist),
                    color = CockpitColors.Emerald,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            Spacer(Modifier.height(5.dp))
            LinearMeterBar(fraction = ((evDist ?: 0.0) / 100.0).toFloat(), color = CockpitColors.Emerald, height = 6.dp)
        }

        // 3) 12 V & Electrical card
        CockpitCard {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionHeader("12 V & Electrical", modifier = Modifier.weight(1f), icon = SectionIconKind.ELECTRICAL)
                val (dcLabel, dcCol) = when {
                    state.dcdcActive == true && state.idleDcdcEstW != null ->
                        "DC-DC ON (~%.0f W)".format(Locale.US, state.idleDcdcEstW) to CockpitColors.Emerald
                    state.dcdcActive == true -> "DC-DC ON" to CockpitColors.Emerald
                    state.dcdcActive == false -> "DC-DC OFF" to CockpitColors.Red
                    else -> "DC-DC --" to CockpitColors.TextMuted
                }
                StatusPill(dcLabel, dcCol)
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TabularMetric("12 V Bus", fmt(state.auxVolts, 2, ""), "V", modifier = Modifier.weight(1f))
                val battColor = when {
                    state.auxPowerW == null -> CockpitColors.TextMuted
                    state.auxPowerW!! >= 0 -> CockpitColors.Emerald
                    else -> CockpitColors.Red
                }
                TabularMetric(
                    "12 V Batt",
                    state.auxPowerW?.let { "%+.0f".format(Locale.US, it) } ?: "--",
                    "W",
                    battColor,
                    Modifier.weight(1f),
                )
                TabularMetric(
                    "HV Boost",
                    if (state.hvBoostVlV != null && state.hvBoostVhV != null) {
                        "${"%.0f".format(Locale.US, state.hvBoostVlV)}→${"%.0f".format(Locale.US, state.hvBoostVhV)}"
                    } else {
                        "--"
                    },
                    "V",
                    CockpitColors.Cyan,
                    Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("12 V Battery Flow", color = CockpitColors.TextSecondary, fontSize = 12.sp)
                Text(
                    state.auxCurrentA?.let { "%+.1f A · A/C %s".format(Locale.US, it, fmt(state.acKw, 2, "kW")) }
                        ?: "A/C ${fmt(state.acKw, 2, "kW")}",
                    color = CockpitColors.TextSecondary,
                    fontSize = 12.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            Spacer(Modifier.height(5.dp))
            BidirectionalMeterBar(
                signedFraction = ((state.auxCurrentA ?: 0.0) / 60.0).toFloat(),
                positiveColor = CockpitColors.Emerald,
                negativeColor = CockpitColors.Red,
                height = 6.dp,
            )
        }

        // 4) Energy & Efficiency card
        CockpitCard {
            SectionHeader("Energy & Efficiency", icon = SectionIconKind.EFFICIENCY)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val bsfcColor = when (state.bsfcBand) {
                    BsfcBand.OPTIMAL -> CockpitColors.Teal
                    BsfcBand.GOOD -> CockpitColors.Amber
                    BsfcBand.FAIR -> CockpitColors.Orange
                    BsfcBand.POOR -> CockpitColors.Red
                    null -> CockpitColors.TextMuted
                }
                TabularMetric(
                    "ICE η (Now/Avg)",
                    "${pctStr(state.iceThermalEffPct)}/${pctStr(state.tripIceThermalEffPct)}",
                    valueColor = bsfcColor,
                    modifier = Modifier.weight(1.2f),
                )
                TabularMetric(
                    "Hybrid η",
                    pctStr(state.tripHybridThermalEffPct),
                    valueColor = CockpitColors.Emerald,
                    modifier = Modifier.weight(0.9f),
                )
                TabularMetric(
                    "BSFC",
                    state.bsfcGkWh?.let { "%.0f".format(Locale.US, it) } ?: "--",
                    "g/kWh",
                    bsfcColor,
                    Modifier.weight(0.9f),
                )
            }
            Spacer(Modifier.height(12.dp))
            val totalChg = (state.regenBrakeWh + state.engineChargeWh).coerceAtLeast(1.0)
            val regenShare = (state.regenBrakeWh / totalChg).toFloat().coerceIn(0f, 1f)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "Brake Regen ${formatEnergyText(state.regenBrakeWh)}",
                    color = CockpitColors.Emerald,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "Engine→HV ${formatEnergyText(state.engineChargeWh)}",
                    color = CockpitColors.Cyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(5.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(CockpitColors.Track),
            ) {
                if (state.regenBrakeWh + state.engineChargeWh > 0.5) {
                    if (regenShare > 0.01f) {
                        Box(Modifier.weight(regenShare).height(7.dp).background(CockpitColors.Emerald))
                    }
                    if (1f - regenShare > 0.01f) {
                        Box(Modifier.weight(1f - regenShare).height(7.dp).background(CockpitColors.Cyan))
                    }
                }
            }
        }

        // 5) Speed & Trip card
        CockpitCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SectionHeader("Speed & Trip", icon = SectionIconKind.SPEED, modifier = Modifier.weight(1f))
                state.shiftGear?.let { gear ->
                    val gearCol = when (gear) {
                        "R" -> CockpitColors.Amber
                        "D", "B" -> CockpitColors.Emerald
                        else -> CockpitColors.Cyan
                    }
                    StatusPill("Gear $gear", gearCol)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TabularMetric("OBD / GPS", "${fmt(state.speedKmh, 0, "")}/${fmt(state.gpsSpeedKmh, 0, "")}", "km/h", modifier = Modifier.weight(1.1f))
                TabularMetric(
                    "Speed Δ",
                    state.speedDeltaKmh?.let { "%+.1f".format(Locale.US, it) } ?: "--",
                    "km/h",
                    modifier = Modifier.weight(0.9f),
                )
                TabularMetric(
                    "Trip",
                    "%.2f".format(Locale.US, state.tripKm),
                    "km · ${"%.2f".format(Locale.US, state.tripFuelL)} L",
                    modifier = Modifier.weight(1.2f),
                )
            }
            state.odometerKm?.let { odo ->
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Odometer", color = CockpitColors.TextSecondary, fontSize = 12.sp)
                    Text(
                        "%.1f km".format(Locale.US, odo),
                        color = CockpitColors.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
            if (state.tpms.hasData) {
                Spacer(Modifier.height(6.dp))
                val tpmsCol = if (state.tpms.lowPressureAlert) CockpitColors.Amber else CockpitColors.Emerald
                val tpmsLine = state.tpms.tires.joinToString(" · ") { tire ->
                    tire.pressureBar?.let { "%.2f".format(Locale.US, it) } ?: "--"
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Tires (bar)", color = CockpitColors.TextSecondary, fontSize = 12.sp)
                    Text(
                        tpmsLine,
                        color = tpmsCol,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
        }

        // 6) HV Battery health & power limits summary card (tap for full 10-block / 180-cell view)
        HvBatteryCompactCard(
            state = state,
            onOpenDetails = onOpenBatteryDetails,
        )
    }
}

@Composable
private fun HealthTab(state: HybridTelemetryState) {
    val t = state.temps
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { HvBatteryDetailCard(state) }

        item { TpmsCard(state.tpms) }

        item {
            CockpitCard {
                SectionHeader("Engine", icon = SectionIconKind.ENGINE)
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ThermalMeterRow(
                        label = "Coolant",
                        valueText = fmt(t.coolantC, 1, "°C"),
                        fraction = norm(t.coolantC, 0.0, 110.0),
                        zoneColor = tempColor(t.coolantC, coldBelow = 50.0, warmAt = 98.0, hotAt = 105.0),
                    )
                    ThermalMeterRow(
                        label = "Engine Oil",
                        valueText = fmt(t.oilC, 1, "°C"),
                        fraction = norm(t.oilC, 0.0, 125.0),
                        zoneColor = tempColor(t.oilC, coldBelow = 50.0, warmAt = 105.0, hotAt = 118.0),
                    )
                    ThermalMeterRow(
                        label = "Oil Pressure",
                        valueText = fmt(state.oilPressureKpa, 0, "kPa"),
                        fraction = norm(state.oilPressureKpa, 0.0, 500.0),
                        zoneColor = if (state.oilPressureKpa == null) CockpitColors.TextMuted else CockpitColors.Cyan,
                    )
                    ThermalMeterRow(
                        label = "Catalyst B1S1",
                        valueText = fmt(t.catalystC, 0, "°C"),
                        fraction = norm(t.catalystC, 0.0, 900.0),
                        zoneColor = tempColor(t.catalystC, coldBelow = 250.0, warmAt = 780.0, hotAt = 880.0),
                    )
                }
            }
        }

        item {
            CockpitCard {
                SectionHeader("Hybrid & eCVT", icon = SectionIconKind.HYBRID)
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ThermalMeterRow(
                        label = "Transaxle Oil",
                        valueText = fmt(t.transaxleOilC, 1, "°C"),
                        fraction = norm(t.transaxleOilC, 0.0, 110.0),
                        zoneColor = tempColor(t.transaxleOilC, coldBelow = 15.0, warmAt = 85.0, hotAt = 100.0),
                    )
                    ThermalMeterRow(
                        label = "MG2 Inverter",
                        valueText = fmt(t.inverterMotorC, 1, "°C"),
                        fraction = norm(t.inverterMotorC, 0.0, 100.0),
                        zoneColor = tempColor(t.inverterMotorC, coldBelow = 10.0, warmAt = 75.0, hotAt = 90.0),
                    )
                    ThermalMeterRow(
                        label = "Gen Inverter",
                        valueText = fmt(t.inverterGeneratorC, 1, "°C"),
                        fraction = norm(t.inverterGeneratorC, 0.0, 100.0),
                        zoneColor = tempColor(t.inverterGeneratorC, coldBelow = 10.0, warmAt = 75.0, hotAt = 90.0),
                    )
                    ThermalMeterRow(
                        label = "Boost Converter",
                        valueText = fmt(t.boostConverterC, 1, "°C"),
                        fraction = norm(t.boostConverterC, 0.0, 100.0),
                        zoneColor = tempColor(t.boostConverterC, coldBelow = 10.0, warmAt = 75.0, hotAt = 90.0),
                    )
                    ThermalMeterRow(
                        label = "Inverter Coolant",
                        valueText = fmt(t.inverterCoolantC, 1, "°C"),
                        fraction = norm(t.inverterCoolantC, 0.0, 80.0),
                        zoneColor = tempColor(t.inverterCoolantC, coldBelow = 10.0, warmAt = 60.0, hotAt = 70.0),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("HV Boost Bus (VL → VH)", color = CockpitColors.TextSecondary, fontSize = 13.sp)
                        Text(
                            "${fmt(state.hvBoostVlV, 0, "V")} → ${fmt(state.hvBoostVhV, 0, "V")}",
                            color = CockpitColors.Cyan,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }
        }


        item {
            CockpitCard {
                SectionHeader("12 V & Climate", icon = SectionIconKind.CLIMATE)
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val auxCol = when {
                        state.auxVolts == null -> CockpitColors.TextMuted
                        state.auxVolts!! < 12.2 -> CockpitColors.Red
                        state.auxVolts!! >= 13.4 -> CockpitColors.Emerald
                        else -> CockpitColors.Amber
                    }
                    ThermalMeterRow(
                        label = "12 V Bus Voltage",
                        valueText = fmt(state.auxVolts, 2, "V"),
                        fraction = norm(state.auxVolts, 10.0, 15.0),
                        zoneColor = auxCol,
                        subtitle = when {
                            state.dcdcActive == true && state.idleDcdcEstW != null ->
                                "DC-DC Active · Parked draw est. ~%.0f W".format(Locale.US, state.idleDcdcEstW)
                            state.dcdcActive == true -> "DC-DC Active (READY)"
                            state.dcdcActive == false -> "DC-DC Off (12V battery only)"
                            else -> null
                        },
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("12 V Battery Power", color = CockpitColors.TextSecondary, fontSize = 13.sp)
                        Text(
                            state.auxPowerW?.let { "%+.0f W (%+.1f A)".format(Locale.US, it, state.auxCurrentA ?: 0.0) } ?: "--",
                            color = if ((state.auxPowerW ?: 0.0) >= 0.0) CockpitColors.Emerald else CockpitColors.Red,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                    ThermalMeterRow(
                        label = "12 V Battery Temp",
                        valueText = fmt(t.auxBatteryC, 1, "°C"),
                        fraction = norm(t.auxBatteryC, -15.0, 55.0),
                        zoneColor = tempColor(t.auxBatteryC, coldBelow = 5.0, warmAt = 40.0, hotAt = 50.0),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Cabin / Ambient", color = CockpitColors.TextSecondary, fontSize = 13.sp)
                        Text(
                            "${fmt(t.cabinC, 1, "°C")} / ${fmt(t.ambientC, 1, "°C")}",
                            color = CockpitColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("A/C Compressor Draw", color = CockpitColors.TextSecondary, fontSize = 13.sp)
                        Text(
                            fmt(state.acKw, 2, "kW"),
                            color = CockpitColors.Cyan,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                    if (state.auxCapacityAh != null || state.readyHours != null) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("12 V Capacity / READY", color = CockpitColors.TextSecondary, fontSize = 13.sp)
                            Text(
                                "${fmt(state.auxCapacityAh, 1, "Ah")} · ${state.readyHours?.let { "%.0f h".format(Locale.US, it) } ?: "--"}",
                                color = CockpitColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                    }
                    if (state.auxAhIn != null || state.auxAhOut != null) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("12 V Lifetime Ah In / Out", color = CockpitColors.TextSecondary, fontSize = 13.sp)
                            Text(
                                "${state.auxAhIn?.let { "%.0f".format(Locale.US, it) } ?: "--"} / ${state.auxAhOut?.let { "%.0f Ah".format(Locale.US, it) } ?: "--"}",
                                color = CockpitColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                    }
                }
            }
        }

        item {
            CockpitCard {
                SectionHeader("Fuel Tank (Anti-Slosh Filtered)", icon = SectionIconKind.FUEL)
                Spacer(Modifier.height(10.dp))
                val tankL = state.fuelLevelL
                val tankCol = when {
                    tankL == null -> CockpitColors.TextMuted
                    tankL <= 7.0 -> CockpitColors.Red
                    tankL <= 12.0 -> CockpitColors.Amber
                    else -> CockpitColors.Cyan
                }
                val gText = if (state.lateralG != null && state.longitudinalG != null) {
                    " · G %.2f/%.2f".format(Locale.US, state.lateralG, state.longitudinalG)
                } else {
                    ""
                }
                ThermalMeterRow(
                    label = if (state.fuelLevelReliable) "Remaining Fuel (Level-locked)" else "Remaining Fuel (Tilt Hold)",
                    valueText = fmt(tankL, 1, "L"),
                    fraction = norm(tankL, 0.0, 43.0),
                    zoneColor = tankCol,
                    subtitle = "Raw float (7C0 221022): ${fmt(state.fuelLevelRawL, 2, "L")}$gText · Range: ${state.estimatedRangeKm?.let { "~%.0f km".format(Locale.US, it) } ?: "--"}",
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TripsTab(app: HybridApp, context: Context, config: ObdConfig) {
    val scope = rememberCoroutineScope()
    var trips by remember { mutableStateOf<List<TripSummary>>(emptyList()) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var inspectedTrip by remember { mutableStateOf<Pair<TripSummary, List<TripSample>>?>(null) }
    val tripStatus by app.tripStatus.collectAsStateWithLifecycle()

    suspend fun reload() {
        trips = withContext(Dispatchers.IO) { app.tripDatabase.listTrips() }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: error("Could not read selected file")
                }
                val added = withContext(Dispatchers.IO) { app.tripDatabase.importTripsFromJson(text) }
                reload()
                statusMsg = if (added > 0) "Imported $added trip(s)." else "No new trips found (duplicates skipped)."
            } catch (t: Throwable) {
                statusMsg = "Import failed: ${t.message ?: t::class.java.simpleName}"
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Recorded Trips (${trips.size})", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = CockpitColors.TextPrimary)
            OutlinedButton(onClick = { scope.launch { reload() } }, shape = RoundedCornerShape(999.dp)) {
                Text("Refresh")
            }
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(
                enabled = trips.isNotEmpty(),
                onClick = {
                    scope.launch {
                        try {
                            val savedPath = withContext(Dispatchers.IO) {
                                val json = app.tripDatabase.exportAllTripsBackupJson()
                                TripBackupStore.saveBackupFile(
                                    context = context,
                                    fileName = TripBackupStore.ALL_TRIPS_FILE,
                                    mimeType = "application/json",
                                    content = json,
                                )
                            }
                            statusMsg = "Backed up all trips to $savedPath"
                        } catch (t: Throwable) {
                            statusMsg = "Backup failed: ${t.message ?: t::class.java.simpleName}"
                        }
                    }
                },
            ) { Text("Backup All") }
            OutlinedButton(
                enabled = trips.isNotEmpty(),
                onClick = {
                    scope.launch {
                        val file = withContext(Dispatchers.IO) {
                            TripBackupStore.writeShareBackupFile(context, app.tripDatabase.exportAllTripsBackupJson())
                        }
                        shareExport(context, file, "application/json")
                        statusMsg = "Shared ${file.name}"
                    }
                },
            ) { Text("Share All") }
            OutlinedButton(
                onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
            ) { Text("Import Backup") }
            OutlinedButton(
                onClick = {
                    scope.launch {
                        try {
                            val added = withContext(Dispatchers.IO) {
                                app.tripDatabase.importTripsFromJson(RecordedDrivePlayer.loadBundledTripJson(context))
                            }
                            reload()
                            statusMsg = if (added > 0) "Loaded Dec 4 recorded drive (18.5 km + GPS)." else "Dec 4 recorded drive already in Trips."
                        } catch (t: Throwable) {
                            statusMsg = "Load failed: ${t.message ?: t::class.java.simpleName}"
                        }
                    }
                },
            ) { Text("Load Dec 4 Drive") }
        }
        statusMsg?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, fontSize = 12.sp, color = CockpitColors.Cyan)
        }
        Spacer(Modifier.height(6.dp))
        CockpitCard(contentPadding = 10.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val (phaseLabel, phaseColor) = when (tripStatus.phase) {
                    TripRecordingPhase.RECORDING -> "Recording #${tripStatus.tripId ?: "--"} (${tripStatus.sampleCount} pts)" to CockpitColors.Emerald
                    TripRecordingPhase.PAUSED_CAR_OFF -> "Paused · Car Off (#${tripStatus.tripId ?: "--"})" to CockpitColors.Amber
                    TripRecordingPhase.IDLE -> tripStatus.pendingContinueTripId?.let { "Next drive continues #$it" to CockpitColors.Cyan }
                        ?: ("Standby · waiting for READY drive" to CockpitColors.TextMuted)
                }
                StatusPill(phaseLabel, phaseColor)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = config.continueTripOnReconnect,
                        onClick = { app.settings.setContinueTripOnReconnect(!config.continueTripOnReconnect) },
                        label = { Text("Auto-continue stops", fontSize = 11.sp) },
                    )
                    if (tripStatus.tripId != null || tripStatus.pendingContinueTripId != null) {
                        TextButton(
                            onClick = {
                                app.requestStartNewTrip()
                                statusMsg = "Next drive will start a new trip."
                            },
                        ) { Text("New Trip", fontSize = 11.sp) }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        if (trips.isEmpty()) {
            CockpitCard {
                Text(
                    "No trips recorded yet. Live drives auto-save here and back up to Documents/HybridDash/. Use Import Backup to restore prior exports.",
                    color = CockpitColors.TextSecondary,
                    fontSize = 13.sp,
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(trips, key = { it.id }) { trip ->
                    CockpitCard {
                        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(trip.startedMs))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("#${trip.id} · $dateStr", fontWeight = FontWeight.Bold, color = CockpitColors.TextPrimary)
                            StatusPill(trip.source, CockpitColors.Cyan)
                        }
                        Spacer(Modifier.height(6.dp))
                        val avgStr = trip.avgL100?.let { "%.1f L/100km".format(Locale.US, it) } ?: "-- L/100km"
                        val regenStr = trip.avgRegenShare?.let { "%.0f%% regen".format(Locale.US, it * 100) } ?: "--"
                        Text(
                            "${"%.2f".format(Locale.US, trip.distanceKm)} km · $avgStr · max ${"%.0f".format(Locale.US, trip.maxSpeedKmh)} km/h · " +
                                "${"%.1f".format(Locale.US, trip.maxIceKw)} kW · ${trip.brakeEvents} brakes ($regenStr)",
                            fontSize = 12.sp,
                            color = CockpitColors.TextSecondary,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                        Spacer(Modifier.height(2.dp))
                        val odoPart = if (trip.odometerStartKm != null && trip.odometerEndKm != null) {
                            " · Odo %.0f→%.0f km".format(Locale.US, trip.odometerStartKm, trip.odometerEndKm)
                        } else {
                            ""
                        }
                        Text(
                            "Regen ${formatEnergyText(trip.regenBrakeWh)} · ICE→HV ${formatEnergyText(trip.engineChargeWh)} · " +
                                "ICE η ${pctStr(trip.avgIceEffPct)} · Hybrid η ${pctStr(trip.avgHybridEffPct)}$odoPart",
                            fontSize = 12.sp,
                            color = CockpitColors.TextMuted,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                        Spacer(Modifier.height(10.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        val samples = withContext(Dispatchers.IO) { app.tripDatabase.getSamples(trip.id) }
                                        inspectedTrip = trip to samples
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = CockpitColors.Cyan, contentColor = CockpitColors.Bg),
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
                            if (trip.endedMs != null && trips.firstOrNull()?.id == trip.id) {
                                val queued = tripStatus.pendingContinueTripId == trip.id
                                OutlinedButton(
                                    onClick = {
                                        app.requestContinueTrip(trip.id)
                                        statusMsg = "Trip #${trip.id} queued — will continue when you drive again."
                                    },
                                ) {
                                    Text(if (queued) "Continue ✓" else "Continue")
                                }
                            }
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) { app.tripDatabase.deleteTrip(trip.id) }
                                        reload()
                                    }
                                },
                            ) { Text("Delete", color = CockpitColors.Red) }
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
    context: Context,
    state: HybridTelemetryState,
    config: ObdConfig,
    btGranted: Boolean,
    notifGranted: Boolean,
    locGranted: Boolean,
    initialAvailableRelease: ReleaseInfo?,
    onUpdateDiscovered: (ReleaseInfo?) -> Unit,
    onSelectSource: (DataSource) -> Unit,
    onSelectAdapter: () -> Unit,
    onRequestNotif: () -> Unit,
    onRequestLocation: () -> Unit,
    onReconnect: () -> Unit,
    onStop: () -> Unit,
    onSaveGithubToken: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var tokenInput by rememberSaveable(config.githubToken) { mutableStateOf(config.githubToken) }
    var showTokenField by remember { mutableStateOf(config.githubToken.isNotBlank()) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var downloadingUpdate by remember { mutableStateOf(false) }
    var downloadPct by remember { mutableIntStateOf(0) }
    var updateStatus by remember(initialAvailableRelease) {
        mutableStateOf(
            initialAvailableRelease?.let { rel ->
                rel.asset?.let { asset ->
                    val mb = asset.sizeBytes / (1024.0 * 1024.0)
                    "New version ${rel.tag} ready (${asset.name}, %.1f MB)".format(Locale.US, mb)
                } ?: "Release ${rel.tag} found, but no ${BuildConfig.FLAVOR} APK asset attached."
            },
        )
    }
    var availableRelease by remember(initialAvailableRelease) { mutableStateOf(initialAvailableRelease) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Adapter & Updates",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = CockpitColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            StatusPill("v${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE}) · ${BuildConfig.FLAVOR}", CockpitColors.Cyan)
        }

        val linkCol = when (state.link) {
            LinkState.LIVE -> CockpitColors.Emerald
            LinkState.CONNECTING -> CockpitColors.Amber
            else -> CockpitColors.Red
        }
        CockpitCard(accentBorder = linkCol.copy(alpha = 0.35f)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SectionHeader("OBD Adapter", modifier = Modifier.weight(1f))
                StatusPill(state.link.name, linkCol)
            }
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(
                    selected = config.source == DataSource.ADAPTER,
                    onClick = { onSelectSource(DataSource.ADAPTER) },
                    label = { Text("OBD Adapter") },
                )
                FilterChip(
                    selected = config.source == DataSource.RECORDED_DRIVE,
                    onClick = { onSelectSource(DataSource.RECORDED_DRIVE) },
                    label = { Text("Recorded Drive (Dec 4 + GPS)") },
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(state.source.ifBlank { "Idle" }, fontWeight = FontWeight.Bold, color = CockpitColors.TextPrimary)
            Spacer(Modifier.height(4.dp))
            Text(
                "Throughput: ${"%.1f".format(Locale.US, state.requestsPerSecond)} req/s · Disabled PIDs: ${state.disabledCommands}",
                fontSize = 12.sp,
                color = CockpitColors.TextSecondary,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            val adapterLabel = config.deviceName?.let { "$it (${config.deviceAddress})" }
                ?: config.deviceAddress
                ?: "No adapter selected"
            Text("Paired Adapter: $adapterLabel", fontSize = 12.sp, color = CockpitColors.TextSecondary)
            val gpsStatus = if (locGranted) "Enabled (live GPS)" else "Permission needed for live car GPS"
            Text("GPS Logging: $gpsStatus", fontSize = 12.sp, color = CockpitColors.TextSecondary)
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onSelectAdapter,
                    colors = ButtonDefaults.buttonColors(containerColor = CockpitColors.Cyan, contentColor = CockpitColors.Bg),
                ) {
                    Text(if (btGranted) "Select Adapter" else "Grant Bluetooth Permission")
                }
                if (!locGranted) {
                    OutlinedButton(onClick = onRequestLocation) { Text("Grant Location (GPS)") }
                }
                OutlinedButton(onClick = onReconnect) { Text("Reconnect") }
                OutlinedButton(onClick = onStop) { Text("Stop") }
            }
            if (!notifGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = onRequestNotif) { Text("Allow status notification") }
            }
        }

        CockpitCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SectionHeader("App Updates (GitHub)")
                StatusPill(
                    text = availableRelease?.let { "Update ${it.tag}" } ?: "v${BuildConfig.VERSION_NAME}",
                    color = if (availableRelease != null) CockpitColors.Emerald else CockpitColors.Cyan,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Checks github.com/${AppUpdater.REPO_OWNER}/${AppUpdater.REPO_NAME} Releases (public — no token needed).",
                color = CockpitColors.TextSecondary,
                fontSize = 12.sp,
            )
            if (showTokenField) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = tokenInput,
                    onValueChange = { tokenInput = it },
                    label = { Text("GitHub Token (optional, stored locally)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    enabled = !checkingUpdate && !downloadingUpdate,
                    onClick = {
                        onSaveGithubToken(tokenInput)
                        checkingUpdate = true
                        updateStatus = "Checking GitHub Releases…"
                        availableRelease = null
                        downloadedApk = null
                        scope.launch {
                            when (
                                val res = AppUpdater.checkLatestRelease(
                                    flavor = BuildConfig.FLAVOR,
                                    currentVersion = BuildConfig.VERSION_NAME,
                                    githubToken = tokenInput,
                                )
                            ) {
                                is UpdateCheckResult.UpdateAvailable -> {
                                    availableRelease = res.release
                                    onUpdateDiscovered(res.release)
                                    val asset = res.release.asset
                                    updateStatus = if (asset != null) {
                                        val mb = asset.sizeBytes / (1024.0 * 1024.0)
                                        "New version ${res.release.tag} ready (${asset.name}, %.1f MB)".format(Locale.US, mb)
                                    } else {
                                        "Release ${res.release.tag} found, but no ${BuildConfig.FLAVOR} APK asset attached."
                                    }
                                }
                                is UpdateCheckResult.UpToDate -> {
                                    onUpdateDiscovered(null)
                                    updateStatus = "Up to date (latest: ${res.latestTag})"
                                }
                                is UpdateCheckResult.Error -> {
                                    updateStatus = "Update check failed: ${res.message}"
                                }
                            }
                            checkingUpdate = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CockpitColors.Cyan, contentColor = CockpitColors.Bg),
                ) {
                    Text(if (checkingUpdate) "Checking…" else "Check for Update")
                }

                val assetToInstall = availableRelease?.asset
                if (assetToInstall != null) {
                    OutlinedButton(
                        enabled = !downloadingUpdate && !checkingUpdate,
                        onClick = {
                            onSaveGithubToken(tokenInput)
                            downloadingUpdate = true
                            downloadPct = 0
                            scope.launch {
                                try {
                                    val cached = downloadedApk?.takeIf { it.exists() && it.length() > 0L }
                                    val apkFile = cached ?: AppUpdater.downloadApk(
                                        context = context,
                                        asset = assetToInstall,
                                        githubToken = tokenInput,
                                        onProgress = { pct -> downloadPct = pct },
                                    )
                                    downloadedApk = apkFile
                                    val launched = AppUpdater.launchApkInstaller(context, apkFile)
                                    updateStatus = if (launched) {
                                        "Installer opened for ${assetToInstall.name}."
                                    } else {
                                        "Allow 'Install unknown apps' for HybridDash in Android Settings, then tap Install again."
                                    }
                                } catch (t: Throwable) {
                                    updateStatus = "Download failed: ${t.message ?: t::class.java.simpleName}"
                                } finally {
                                    downloadingUpdate = false
                                }
                            }
                        },
                    ) {
                        Text(
                            when {
                                downloadingUpdate -> "Downloading $downloadPct%…"
                                downloadedApk != null -> "Install APK"
                                else -> "Download & Install"
                            },
                        )
                    }
                }
                TextButton(onClick = { showTokenField = !showTokenField }) {
                    Text(if (showTokenField) "Hide token" else "Private token")
                }
            }
            if (downloadingUpdate) {
                Spacer(Modifier.height(8.dp))
                LinearMeterBar(fraction = downloadPct / 100f, color = CockpitColors.Cyan)
            }
            availableRelease?.notes?.takeIf { it.isNotBlank() }?.let { notes ->
                Spacer(Modifier.height(8.dp))
                Text(
                    "What's New (${availableRelease?.tag}):\n$notes",
                    color = CockpitColors.TextSecondary,
                    fontSize = 12.sp,
                )
            }
            updateStatus?.let { msg ->
                Spacer(Modifier.height(8.dp))
                Text(msg, color = CockpitColors.TextPrimary, fontSize = 12.sp)
            }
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
        containerColor = CockpitColors.Surface,
        title = { Text("Bonded Bluetooth Adapters", color = CockpitColors.TextPrimary) },
        text = {
            if (devices.isEmpty()) {
                Text(
                    "No paired Bluetooth devices found.\n\n" +
                        "Plug in the OBDLink LX, press its Connect button, and pair it in Android Bluetooth settings first.",
                    color = CockpitColors.TextSecondary,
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

private fun norm(value: Double?, min: Double, max: Double): Float {
    if (value == null || max <= min) return 0f
    return ((value - min) / (max - min)).toFloat().coerceIn(0f, 1f)
}

private fun tempColor(value: Double?, coldBelow: Double, warmAt: Double, hotAt: Double): Color = when {
    value == null -> CockpitColors.TextMuted
    value < coldBelow -> CockpitColors.ColdBlue
    value >= hotAt -> CockpitColors.Red
    value >= warmAt -> CockpitColors.Amber
    else -> CockpitColors.Emerald
}

private fun fmt(value: Double?, decimals: Int, unit: String): String =
    if (value == null) "--" else "%.${decimals}f".format(Locale.US, value) + if (unit.isEmpty()) "" else " $unit"

private fun pctStr(value: Double?): String =
    if (value == null) "--" else "%.1f%%".format(Locale.US, value)

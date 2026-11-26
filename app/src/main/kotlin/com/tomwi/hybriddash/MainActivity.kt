package com.tomwi.hybriddash

import android.Manifest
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
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tomwi.hybriddash.obd.BondedDevice
import com.tomwi.hybriddash.obd.DataSource
import com.tomwi.hybriddash.obd.bondedBluetoothDevices
import com.tomwi.hybriddash.obd.hasBluetoothConnectPermission
import com.tomwi.hybriddash.obd.hasPostNotificationsPermission
import com.tomwi.hybriddash.render.DashView
import com.tomwi.hybriddash.render.TelemetryCanvasRenderer

/** Phone dashboard preview plus data source, Bluetooth permission, and bonded OBD adapter controls. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as HybridApp
        app.ensureSessionRunning()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val state by app.repository.state.collectAsStateWithLifecycle()
                val config by app.settings.config.collectAsStateWithLifecycle()
                var view by remember { mutableStateOf(DashView.DRIVE) }
                var permVersion by remember { mutableIntStateOf(0) }
                var showPicker by remember { mutableStateOf(false) }
                val renderer = remember { TelemetryCanvasRenderer() }

                val btGranted = remember(permVersion) { hasBluetoothConnectPermission(this@MainActivity) }
                val notifGranted = remember(permVersion) { hasPostNotificationsPermission(this@MainActivity) }
                val bonded = remember(permVersion, showPicker) { bondedBluetoothDevices(this@MainActivity) }

                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) {
                    permVersion++
                    if (hasBluetoothConnectPermission(this@MainActivity) && config.source == DataSource.ADAPTER) {
                        app.restartSession()
                    }
                }

                fun requestNeededPermissions() {
                    val req = buildList {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBluetoothConnectPermission(this@MainActivity)) {
                            add(Manifest.permission.BLUETOOTH_CONNECT)
                            add(Manifest.permission.BLUETOOTH_SCAN)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasPostNotificationsPermission(this@MainActivity)) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                    if (req.isNotEmpty()) permissionLauncher.launch(req.toTypedArray())
                }

                Column(
                    modifier = Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(),
                ) {
                    Canvas(
                        Modifier.fillMaxWidth().aspectRatio(16f / 9f).clickable {
                            view = if (view == DashView.DRIVE) DashView.THERMAL else DashView.DRIVE
                        },
                    ) {
                        drawIntoCanvas {
                            renderer.draw(it.nativeCanvas, Rect(0, 0, size.width.toInt(), size.height.toInt()), state, view, dark = true)
                        }
                    }

                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "Source: ${state.source} (${state.link})  ·  ${"%.0f".format(state.requestsPerSecond)} req/s  ·  " +
                                "${state.disabledCommands} PIDs disabled",
                            color = Color.LightGray,
                        )
                        Spacer(Modifier.height(10.dp))

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = config.source == DataSource.SIMULATOR,
                                onClick = {
                                    app.settings.setSource(DataSource.SIMULATOR)
                                    app.restartSession()
                                },
                                label = { Text("Simulator") },
                            )
                            FilterChip(
                                selected = config.source == DataSource.ADAPTER,
                                onClick = {
                                    app.settings.setSource(DataSource.ADAPTER)
                                    if (!btGranted) {
                                        requestNeededPermissions()
                                    } else if (config.deviceAddress == null) {
                                        showPicker = true
                                    } else {
                                        app.restartSession()
                                    }
                                },
                                label = { Text("OBD Adapter") },
                            )
                        }

                        Spacer(Modifier.height(8.dp))

                        val adapterLabel = config.deviceName?.let { "$it (${config.deviceAddress})" }
                            ?: config.deviceAddress
                            ?: "No adapter selected"
                        Text("Adapter: $adapterLabel", color = Color.Gray)

                        Spacer(Modifier.height(8.dp))

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    if (!btGranted) {
                                        requestNeededPermissions()
                                    } else {
                                        showPicker = true
                                    }
                                },
                            ) {
                                Text(if (btGranted) "Select Adapter" else "Grant Bluetooth Permission")
                            }
                            OutlinedButton(onClick = { app.restartSession() }) {
                                Text("Reconnect")
                            }
                            OutlinedButton(onClick = { app.stopSession() }) {
                                Text("Stop")
                            }
                        }

                        if (!notifGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            Spacer(Modifier.height(6.dp))
                            TextButton(onClick = { requestNeededPermissions() }) {
                                Text("Allow status notification")
                            }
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

@androidx.compose.runtime.Composable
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

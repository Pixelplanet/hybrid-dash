package com.tomwi.hybriddash.obd

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.tomwi.hybriddash.ui.CustomTileEntry
import com.tomwi.hybriddash.ui.CustomTileId
import com.tomwi.hybriddash.ui.CustomTileLayout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DataSource { ADAPTER, RECORDED_DRIVE }

enum class DriveHeroMode(val label: String) {
    POWER_FLOW("Power Flow"),
    ECONOMY("Economy"),
    EFFICIENCY("Efficiency"),
}

data class ObdConfig(
    val source: DataSource = DataSource.ADAPTER,
    val deviceAddress: String? = null,
    val deviceName: String? = null,
    val driveHeroMode: DriveHeroMode = DriveHeroMode.POWER_FLOW,
    val githubToken: String = "",
    val continueTripOnReconnect: Boolean = false,
    val customTiles: List<CustomTileEntry> = CustomTileLayout.defaults(),
)

data class BondedDevice(val name: String, val address: String)

fun hasBluetoothConnectPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

fun hasPostNotificationsPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

fun hasLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission")
fun bondedBluetoothDevices(context: Context): List<BondedDevice> {
    if (!hasBluetoothConnectPermission(context)) return emptyList()
    return runCatching {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        adapter.bondedDevices.orEmpty()
            .map { BondedDevice(name = it.name?.ifBlank { null } ?: it.address, address = it.address) }
            .sortedWith(
                compareByDescending<BondedDevice> {
                    val upper = it.name.uppercase()
                    upper.contains("OBD") || upper.contains("STN") || upper.contains("LX") || upper.contains("VLINKER")
                }.thenBy { it.name },
            )
    }.getOrDefault(emptyList())
}

/** Stores the bonded Bluetooth SPP OBD adapter and app preferences. */
class ObdSettings(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _config = MutableStateFlow(load())
    val config: StateFlow<ObdConfig> = _config.asStateFlow()

    private fun load(): ObdConfig {
        val rawSourceName = prefs.getString(KEY_SOURCE, DataSource.ADAPTER.name)
        val source = runCatching { DataSource.valueOf(rawSourceName ?: DataSource.ADAPTER.name) }
            .getOrDefault(DataSource.ADAPTER)
        val address = prefs.getString(KEY_ADDRESS, null)
        val heroName = prefs.getString(KEY_HERO_MODE, DriveHeroMode.POWER_FLOW.name)
        val heroMode = runCatching { DriveHeroMode.valueOf(heroName ?: DriveHeroMode.POWER_FLOW.name) }
            .getOrDefault(DriveHeroMode.POWER_FLOW)
        return ObdConfig(
            source = source,
            deviceAddress = address,
            deviceName = prefs.getString(KEY_NAME, null),
            driveHeroMode = heroMode,
            githubToken = prefs.getString(KEY_GITHUB_TOKEN, "").orEmpty(),
            continueTripOnReconnect = prefs.getBoolean(KEY_CONTINUE_TRIP, false),
            customTiles = CustomTileLayout.decode(prefs.getString(KEY_CUSTOM_TILES, null)),
        )
    }

    fun setSource(source: DataSource) {
        prefs.edit { putString(KEY_SOURCE, source.name) }
        _config.value = _config.value.copy(source = source)
    }

    fun setDriveHeroMode(mode: DriveHeroMode) {
        prefs.edit { putString(KEY_HERO_MODE, mode.name) }
        _config.value = _config.value.copy(driveHeroMode = mode)
    }

    fun setGithubToken(token: String) {
        val clean = token.trim()
        prefs.edit { putString(KEY_GITHUB_TOKEN, clean) }
        _config.value = _config.value.copy(githubToken = clean)
    }

    fun setContinueTripOnReconnect(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_CONTINUE_TRIP, enabled) }
        _config.value = _config.value.copy(continueTripOnReconnect = enabled)
    }

    fun toggleCustomTile(id: CustomTileId) {
        updateCustomTiles(CustomTileLayout.toggle(_config.value.customTiles, id))
    }

    fun moveCustomTile(id: CustomTileId, delta: Int) {
        updateCustomTiles(CustomTileLayout.move(_config.value.customTiles, id, delta))
    }

    fun resetCustomTiles() {
        updateCustomTiles(CustomTileLayout.defaults())
    }

    private fun updateCustomTiles(next: List<CustomTileEntry>) {
        prefs.edit { putString(KEY_CUSTOM_TILES, CustomTileLayout.encode(next)) }
        _config.value = _config.value.copy(customTiles = next)
    }

    fun selectAdapter(address: String, name: String?) {
        prefs.edit {
            putString(KEY_ADDRESS, address)
            putString(KEY_NAME, name)
            putString(KEY_SOURCE, DataSource.ADAPTER.name)
        }
        _config.value = _config.value.copy(
            source = DataSource.ADAPTER,
            deviceAddress = address,
            deviceName = name,
        )
    }

    private companion object {
        const val PREFS_NAME = "hybriddash_obd_prefs"
        const val KEY_SOURCE = "data_source"
        const val KEY_ADDRESS = "adapter_address"
        const val KEY_NAME = "adapter_name"
        const val KEY_HERO_MODE = "drive_hero_mode"
        const val KEY_GITHUB_TOKEN = "github_release_token"
        const val KEY_CONTINUE_TRIP = "continue_trip_on_reconnect"
        const val KEY_CUSTOM_TILES = "custom_dashboard_tiles"
    }
}

package com.tomwi.hybriddash.obd

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.tomwi.hybriddash.HybridApp
import com.tomwi.hybriddash.MainActivity
import com.tomwi.hybriddash.R
import com.tomwi.hybriddash.core.domain.TelemetrySession
import com.tomwi.hybriddash.core.domain.model.GpsFix
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import com.tomwi.hybriddash.core.obd.signals.VehicleProfile
import com.tomwi.hybriddash.core.obd.sim.MockElmAdapter
import com.tomwi.hybriddash.core.obd.sim.ReplayElmAdapter
import com.tomwi.hybriddash.core.obd.sim.SyntheticGpsTrack
import com.tomwi.hybriddash.data.TripRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Owns the active [TelemetrySession], optional [GpsTracker], and [TripRecorder], keeping them alive
 * under a foreground notification when Bluetooth/Location permissions are granted.
 */
class ObdForegroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var sessionJob: Job? = null
    private var recorderJob: Job? = null
    private var notifyJob: Job? = null
    private var gpsTracker: GpsTracker? = null
    private var isForeground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSessionAndSelf()
            return START_NOT_STICKY
        }

        val app = application as HybridApp
        val cfg = app.settings.config.value
        val restart = intent?.getBooleanExtra(EXTRA_RESTART, false) == true
        val hasBt = hasBluetoothConnectPermission(this)
        val hasLoc = hasLocationPermission(this)

        if (cfg.source == DataSource.ADAPTER) {
            if (!hasBt || cfg.deviceAddress.isNullOrBlank()) {
                val label = when {
                    !hasBt -> "Bluetooth permission required"
                    else -> "No OBD adapter selected"
                }
                app.repository.publish(HybridTelemetryState(link = LinkState.ERROR, source = label))
                stopSessionAndSelf()
                return START_NOT_STICKY
            }
        }

        var fgTypes = 0
        if (hasBt) fgTypes = fgTypes or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (hasLoc) fgTypes = fgTypes or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        if (fgTypes != 0) {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                buildNotification(app.repository.state.value),
                fgTypes,
            )
            isForeground = true
        } else {
            isForeground = false
        }

        if (restart) {
            sessionJob?.cancel()
            sessionJob = null
            recorderJob?.cancel()
            recorderJob = null
            notifyJob?.cancel()
            notifyJob = null
            gpsTracker?.stop()
            gpsTracker = null
        }

        if (sessionJob?.isActive != true) {
            val profile = VehicleProfile.load()
            val transport = when (cfg.source) {
                DataSource.REPLAY -> ReplayElmAdapter.loadBundled(profile)
                DataSource.SIMULATOR -> MockElmAdapter(profile)
                DataSource.ADAPTER -> BluetoothClassicTransport(
                    context = this,
                    address = cfg.deviceAddress!!,
                    description = cfg.deviceName ?: cfg.deviceAddress,
                )
            }
            val gpsProvider: (Double?, Long) -> GpsFix? = when (cfg.source) {
                DataSource.ADAPTER -> {
                    if (hasLoc) {
                        val tracker = GpsTracker(this).also { gpsTracker = it }
                        tracker.start()
                        val fn: (Double?, Long) -> GpsFix? = { _, _ -> tracker.latest() }
                        fn
                    } else {
                        val fn: (Double?, Long) -> GpsFix? = { _, _ -> null }
                        fn
                    }
                }
                DataSource.REPLAY, DataSource.SIMULATOR -> {
                    val synthetic = SyntheticGpsTrack()
                    val fn: (Double?, Long) -> GpsFix? = { speedKmh, nowMs -> synthetic.update(speedKmh, nowMs) }
                    fn
                }
            }
            recorderJob = serviceScope.launch {
                TripRecorder(app.tripDatabase).observe(app.repository.state)
            }
            sessionJob = serviceScope.launch {
                TelemetrySession(transport, profile, app.repository, gpsProvider = gpsProvider).run()
            }
            notifyJob = serviceScope.launch {
                app.repository.state
                    .map { it.link to it.source }
                    .distinctUntilChanged()
                    .collect {
                        if (isForeground) {
                            getSystemService(NotificationManager::class.java)
                                ?.notify(NOTIF_ID, buildNotification(app.repository.state.value))
                        }
                    }
            }
        }
        return START_NOT_STICKY
    }

    private fun stopSessionAndSelf() {
        sessionJob?.cancel()
        sessionJob = null
        recorderJob?.cancel()
        recorderJob = null
        notifyJob?.cancel()
        notifyJob = null
        gpsTracker?.stop()
        gpsTracker = null
        val app = application as HybridApp
        app.repository.publish(HybridTelemetryState(link = LinkState.DISCONNECTED, source = "Stopped"))
        if (isForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
        stopSelf()
    }

    override fun onDestroy() {
        sessionJob?.cancel()
        recorderJob?.cancel()
        notifyJob?.cancel()
        gpsTracker?.stop()
        gpsTracker = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "OBD Telemetry",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Active vehicle telemetry connection"
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(state: HybridTelemetryState): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ObdForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val statusText = when (state.link) {
            LinkState.LIVE -> "Live · ${state.source}"
            LinkState.CONNECTING -> "Connecting · ${state.source}"
            LinkState.ERROR -> "Reconnecting · ${state.source}"
            LinkState.DISCONNECTED -> "Idle · ${state.source}"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_hybrid)
            .setContentTitle("HybridDash")
            .setContentText(statusText)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "hybriddash_obd"
        private const val NOTIF_ID = 1001
        private const val ACTION_START = "com.tomwi.hybriddash.action.START"
        private const val ACTION_STOP = "com.tomwi.hybriddash.action.STOP"
        private const val EXTRA_RESTART = "extra_restart"

        fun start(context: Context, restart: Boolean = false) {
            val intent = Intent(context, ObdForegroundService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESTART, restart)
            if (hasBluetoothConnectPermission(context) || hasLocationPermission(context)) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ObdForegroundService::class.java).setAction(ACTION_STOP))
        }
    }
}

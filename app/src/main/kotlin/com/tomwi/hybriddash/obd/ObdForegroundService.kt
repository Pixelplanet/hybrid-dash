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
        val app = application as HybridApp
        val cfg = app.settings.config.value
        val hasBt = hasBluetoothConnectPermission(this)
        val hasLoc = hasLocationPermission(this)
        val startedAsForeground = intent?.getBooleanExtra(EXTRA_STARTED_AS_FOREGROUND, false) == true
        val fgTypes = resolveForegroundTypes(cfg.source, hasBt, hasLoc)

        // Pair any startForegroundService() call with startForeground() before any early stop/return.
        if (startedAsForeground || (fgTypes != 0 && intent?.action != ACTION_STOP)) {
            promoteToForeground(app, fgTypes)
        }

        if (intent?.action == ACTION_STOP) {
            stopSessionAndSelf()
            return START_NOT_STICKY
        }

        if (!canStartAdapterSession(cfg.source, hasBt, cfg.deviceAddress)) {
            val label = if (!hasBt) "Bluetooth permission required" else "No OBD adapter selected"
            app.repository.publish(HybridTelemetryState(link = LinkState.DISCONNECTED, source = label))
            stopSessionAndSelf()
            return START_NOT_STICKY
        }

        val restart = intent?.getBooleanExtra(EXTRA_RESTART, false) == true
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

    private fun promoteToForeground(app: HybridApp, fgTypes: Int) {
        if (fgTypes == 0) {
            isForeground = false
            return
        }
        val notif = buildNotification(app.repository.state.value)
        val ok = runCatching {
            ServiceCompat.startForeground(this, NOTIF_ID, notif, fgTypes)
        }.isSuccess
        if (ok) {
            isForeground = true
            return
        }
        val withoutLocation = fgTypes and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION.inv()
        if (withoutLocation != 0 && runCatching {
                ServiceCompat.startForeground(this, NOTIF_ID, notif, withoutLocation)
            }.isSuccess
        ) {
            isForeground = true
        } else {
            isForeground = false
        }
    }

    private fun stopSessionAndSelf() {
        cancelSessionJobs()
        val app = application as HybridApp
        if (app.repository.state.value.link != LinkState.ERROR) {
            app.repository.publish(HybridTelemetryState(link = LinkState.DISCONNECTED, source = "Stopped"))
        }
        if (isForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
        stopSelf()
    }

    private fun cancelSessionJobs() {
        sessionJob?.cancel()
        sessionJob = null
        recorderJob?.cancel()
        recorderJob = null
        notifyJob?.cancel()
        notifyJob = null
        gpsTracker?.stop()
        gpsTracker = null
    }

    override fun onDestroy() {
        cancelSessionJobs()
        val app = application as HybridApp
        val cur = app.repository.state.value
        if (cur.link == LinkState.LIVE || cur.link == LinkState.CONNECTING) {
            app.repository.publish(HybridTelemetryState(link = LinkState.DISCONNECTED, source = "Stopped"))
        }
        if (isForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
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
        private const val EXTRA_STARTED_AS_FOREGROUND = "extra_started_as_foreground"

        internal fun canStartAdapterSession(source: DataSource, hasBt: Boolean, deviceAddress: String?): Boolean =
            source != DataSource.ADAPTER || (hasBt && !deviceAddress.isNullOrBlank())

        internal fun resolveForegroundTypes(source: DataSource, hasBt: Boolean, hasLoc: Boolean): Int {
            var types = 0
            if (hasBt) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (hasLoc && source == DataSource.ADAPTER) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            return types
        }

        fun start(context: Context, restart: Boolean = false) {
            val app = context.applicationContext as? HybridApp
            val cfg = app?.settings?.config?.value ?: ObdConfig()
            val hasBt = hasBluetoothConnectPermission(context)
            val hasLoc = hasLocationPermission(context)

            if (!canStartAdapterSession(cfg.source, hasBt, cfg.deviceAddress)) {
                val msg = if (!hasBt) "Bluetooth permission required" else "No OBD adapter selected"
                app?.repository?.publish(HybridTelemetryState(link = LinkState.DISCONNECTED, source = msg))
                runCatching { context.stopService(Intent(context, ObdForegroundService::class.java)) }
                return
            }

            val fgTypes = resolveForegroundTypes(cfg.source, hasBt, hasLoc)
            val useForeground = fgTypes != 0
            val intent = Intent(context, ObdForegroundService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESTART, restart)
                .putExtra(EXTRA_STARTED_AS_FOREGROUND, useForeground)
            if (useForeground) {
                val started = runCatching {
                    ContextCompat.startForegroundService(context, intent)
                }.isSuccess
                if (!started) {
                    runCatching {
                        context.startService(intent.putExtra(EXTRA_STARTED_AS_FOREGROUND, false))
                    }
                }
            } else {
                runCatching { context.startService(intent) }
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, ObdForegroundService::class.java)) }
        }
    }
}

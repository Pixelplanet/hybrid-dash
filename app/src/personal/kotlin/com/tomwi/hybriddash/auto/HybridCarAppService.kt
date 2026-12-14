package com.tomwi.hybriddash.auto

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.tomwi.hybriddash.HybridApp
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.obd.DriveHeroMode
import com.tomwi.hybriddash.render.DashView
import com.tomwi.hybriddash.render.SurfaceSprites
import com.tomwi.hybriddash.render.TelemetryCanvasRenderer
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class HybridCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator =
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build()
        }

    override fun onCreateSession(): Session = object : Session() {
        private var screen: HybridCarScreen? = null

        override fun onCreateScreen(intent: Intent): Screen =
            HybridCarScreen(carContext).also { screen = it }

        override fun onCarConfigurationChanged(newConfiguration: Configuration) {
            screen?.onCarConfigChanged()
        }
    }
}

/** Full-surface gauge dashboard. The template only contributes the action strip. */
class HybridCarScreen(carContext: CarContext) : Screen(carContext), SurfaceCallback, DefaultLifecycleObserver {
    private val app = carContext.applicationContext as HybridApp
    private val renderer = TelemetryCanvasRenderer(SurfaceSprites.load(carContext.resources))
    private var surface: Surface? = null
    private var bounds = Rect()
    private var visibleArea = Rect()
    private var stableArea = Rect()
    private var view = DashView.DRIVE

    init {
        lifecycle.addObserver(this)
    }

    override fun onCreate(owner: LifecycleOwner) {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
        app.ensureSessionRunning()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(app.repository.state, app.settings.config) { state, cfg ->
                    state to cfg.driveHeroMode
                }.collect { (state, mode) ->
                    render(state, mode)
                }
            }
        }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        surface = null
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(null)
    }

    override fun onGetTemplate(): Template {
        val nextViewTitle = when (view) {
            DashView.DRIVE -> "Battery"
            DashView.BATTERY -> "Thermal"
            DashView.THERMAL -> "Drive"
        }
        val toggle = Action.Builder()
            .setTitle(nextViewTitle)
            .setOnClickListener {
                view = when (view) {
                    DashView.DRIVE -> DashView.BATTERY
                    DashView.BATTERY -> DashView.THERMAL
                    DashView.THERMAL -> DashView.DRIVE
                }
                render()
                invalidate()
            }
            .build()
        val cycleHero = Action.Builder()
            .setTitle("Mode")
            .setOnClickListener {
                val modes = DriveHeroMode.entries
                val current = app.settings.config.value.driveHeroMode
                val next = modes[(modes.indexOf(current) + 1) % modes.size]
                app.settings.setDriveHeroMode(next)
                view = DashView.DRIVE
                render(heroMode = next)
                invalidate()
            }
            .build()
        val reconnect = Action.Builder()
            .setTitle("Reconnect")
            .setOnClickListener {
                app.restartSession()
                render()
            }
            .build()
        return NavigationTemplate.Builder()
            .setActionStrip(ActionStrip.Builder().addAction(toggle).addAction(cycleHero).addAction(reconnect).build())
            .build()
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        surface = surfaceContainer.surface
        bounds = Rect(0, 0, surfaceContainer.width, surfaceContainer.height)
        render()
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = visibleArea
        render()
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        this.stableArea = stableArea
        render()
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        surface = null
    }

    fun onCarConfigChanged() {
        render()
    }

    private fun render(
        state: HybridTelemetryState = app.repository.state.value,
        heroMode: DriveHeroMode = app.settings.config.value.driveHeroMode,
    ) {
        val target = surface?.takeIf { it.isValid } ?: return
        val area = when {
            !stableArea.isEmpty -> stableArea
            !visibleArea.isEmpty -> visibleArea
            else -> bounds
        }
        if (area.isEmpty) return
        val canvas = target.lockHardwareCanvas()
        try {
            renderer.draw(canvas, area, state, view, carContext.isDarkMode, heroMode)
        } finally {
            target.unlockCanvasAndPost(canvas)
        }
    }
}

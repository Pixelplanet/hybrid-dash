package com.tomwi.hybriddash.auto

import android.content.Intent
import android.content.pm.ApplicationInfo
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
import com.tomwi.hybriddash.render.DashView
import com.tomwi.hybriddash.render.TelemetryCanvasRenderer
import kotlinx.coroutines.delay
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
        override fun onCreateScreen(intent: Intent): Screen = HybridCarScreen(carContext)
    }
}

/** Full-surface gauge dashboard. The template only contributes the action strip. */
class HybridCarScreen(carContext: CarContext) : Screen(carContext), SurfaceCallback, DefaultLifecycleObserver {
    private val app = carContext.applicationContext as HybridApp
    private val renderer = TelemetryCanvasRenderer()
    private var surface: Surface? = null
    private var bounds = Rect()
    private var visibleArea = Rect()
    private var view = DashView.DRIVE

    init {
        lifecycle.addObserver(this)
    }

    override fun onCreate(owner: LifecycleOwner) {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
        app.ensureSessionRunning()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    render()
                    delay(FRAME_MS)
                }
            }
        }
    }

    override fun onGetTemplate(): Template {
        val toggle = Action.Builder()
            .setTitle(if (view == DashView.DRIVE) "Thermal" else "Drive")
            .setOnClickListener {
                view = if (view == DashView.DRIVE) DashView.THERMAL else DashView.DRIVE
                invalidate()
            }
            .build()
        return NavigationTemplate.Builder()
            .setActionStrip(ActionStrip.Builder().addAction(toggle).build())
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

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        surface = null
    }

    private fun render() {
        val target = surface?.takeIf { it.isValid } ?: return
        val canvas = target.lockHardwareCanvas()
        try {
            val area = if (visibleArea.isEmpty) bounds else visibleArea
            renderer.draw(canvas, area, app.repository.state.value, view, carContext.isDarkMode)
        } finally {
            target.unlockCanvasAndPost(canvas)
        }
    }

    private companion object {
        const val FRAME_MS = 100L
    }
}

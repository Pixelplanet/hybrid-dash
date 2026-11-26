package com.tomwi.hybriddash

import android.graphics.Rect
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tomwi.hybriddash.render.DashView
import com.tomwi.hybriddash.render.TelemetryCanvasRenderer

/** Phase 1 phone screen: a live preview of the exact canvas Android Auto shows. Tap it to switch views. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as HybridApp
        app.ensureSessionRunning()
        setContent {
            val state by app.repository.state.collectAsStateWithLifecycle()
            var view by remember { mutableStateOf(DashView.DRIVE) }
            val renderer = remember { TelemetryCanvasRenderer() }
            Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
                Canvas(
                    Modifier.fillMaxWidth().aspectRatio(16f / 9f).clickable {
                        view = if (view == DashView.DRIVE) DashView.THERMAL else DashView.DRIVE
                    },
                ) {
                    drawIntoCanvas {
                        renderer.draw(it.nativeCanvas, Rect(0, 0, size.width.toInt(), size.height.toInt()), state, view, dark = true)
                    }
                }
                Text(
                    "Source: ${state.source} (${state.link})  ·  ${"%.0f".format(state.requestsPerSecond)} req/s  ·  " +
                        "${state.disabledCommands} PIDs disabled",
                    color = Color.Gray,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
}

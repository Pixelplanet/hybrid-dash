package com.tomwi.hybriddash.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Rect
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.obd.DriveHeroMode
import com.tomwi.hybriddash.render.DashView
import com.tomwi.hybriddash.render.SurfaceSprites
import com.tomwi.hybriddash.render.TelemetryCanvasRenderer

private enum class AutoSurfacePreset(val label: String, val aspectRatio: Float, val detail: String) {
    COROLLA_WIDE("16:9 Wide", 16f / 9f, "1280×720 Corolla"),
    STANDARD_5_3("5:3 800×480", 800f / 480f, "Standard head unit"),
    COOLWALK_SPLIT("Split 1:1", 1f, "Coolwalk tile"),
    FILL("Fill Screen", 0f, "Edge-to-edge"),
}

/**
 * Full-screen landscape preview of the exact Android Auto [TelemetryCanvasRenderer] surface.
 * Locks sensor landscape and hides system bars while open, restoring both on close.
 */
@Composable
fun AutoPreviewScreen(
    state: HybridTelemetryState,
    heroMode: DriveHeroMode,
    onSelectHeroMode: (DriveHeroMode) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val renderer = remember(context) { TelemetryCanvasRenderer(SurfaceSprites.load(context.resources)) }
    var canvasView by rememberSaveable { mutableStateOf(DashView.DRIVE) }
    var preset by rememberSaveable { mutableStateOf(AutoSurfacePreset.COROLLA_WIDE) }
    var darkPreview by rememberSaveable { mutableStateOf(true) }
    var showControls by rememberSaveable { mutableStateOf(true) }

    BackHandler(onBack = onClose)

    val view = LocalView.current
    val activity = context as? Activity

    DisposableEffect(activity, view) {
        val window = activity?.window
        val previousOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val insetsController = window?.let { WindowCompat.getInsetsController(it, view) }
        insetsController?.apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            activity?.requestedOrientation = previousOrientation
            insetsController?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF040608)),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (showControls) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = CockpitColors.Surface.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, CockpitColors.Border),
                    ) {
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                DashView.DRIVE to "Drive",
                                DashView.BATTERY to "Battery",
                                DashView.THERMAL to "Thermal",
                            ).forEach { (tabView, label) ->
                                PreviewControlPill(
                                    label = label,
                                    selected = canvasView == tabView,
                                    accent = CockpitColors.Cyan,
                                    onClick = { canvasView = tabView },
                                )
                            }

                            DriveHeroMode.entries.forEach { mode ->
                                PreviewControlPill(
                                    label = mode.label,
                                    selected = canvasView == DashView.DRIVE && heroMode == mode,
                                    accent = CockpitColors.Emerald,
                                    onClick = {
                                        onSelectHeroMode(mode)
                                        canvasView = DashView.DRIVE
                                    },
                                )
                            }

                            PreviewControlPill(
                                label = preset.label,
                                selected = true,
                                accent = CockpitColors.Amber,
                                onClick = {
                                    val all = AutoSurfacePreset.entries
                                    preset = all[(preset.ordinal + 1) % all.size]
                                },
                            )

                            PreviewControlPill(
                                label = if (darkPreview) "Night" else "Day",
                                selected = !darkPreview,
                                accent = CockpitColors.ColdBlue,
                                onClick = { darkPreview = !darkPreview },
                            )

                            PreviewControlPill(
                                label = "Hide Bar",
                                selected = false,
                                accent = CockpitColors.TextSecondary,
                                onClick = { showControls = false },
                            )

                            PreviewControlPill(
                                label = "Exit",
                                selected = true,
                                accent = CockpitColors.Red,
                                onClick = onClose,
                            )
                        }
                    }
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                val surfaceModifier = if (preset.aspectRatio <= 0f) {
                    Modifier.fillMaxSize()
                } else {
                    val containerRatio = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else preset.aspectRatio
                    val fitted = if (containerRatio > preset.aspectRatio) {
                        Modifier.fillMaxHeight().aspectRatio(preset.aspectRatio)
                    } else {
                        Modifier.fillMaxWidth().aspectRatio(preset.aspectRatio)
                    }
                    fitted.border(1.dp, CockpitColors.Border)
                }

                Canvas(
                    modifier = surfaceModifier.clickable {
                        val all = DashView.entries
                        canvasView = all[(canvasView.ordinal + 1) % all.size]
                    },
                ) {
                    drawIntoCanvas {
                        renderer.draw(
                            it.nativeCanvas,
                            Rect(0, 0, size.width.toInt(), size.height.toInt()),
                            state,
                            canvasView,
                            dark = darkPreview,
                            heroMode = heroMode,
                        )
                    }
                }
            }
        }

        if (!showControls) {
            PreviewControlPill(
                label = "Controls",
                selected = false,
                accent = CockpitColors.TextSecondary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp),
                containerColor = CockpitColors.Surface.copy(alpha = 0.55f),
                onClick = { showControls = true },
            )
        }
    }
}

@Composable
private fun PreviewControlPill(
    label: String,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    containerColor: Color = if (selected) accent.copy(alpha = 0.18f) else CockpitColors.SurfaceElevated,
    onClick: () -> Unit,
) {
    val borderColor = if (selected) accent.copy(alpha = 0.65f) else CockpitColors.Border
    val textColor = if (selected) accent else CockpitColors.TextSecondary
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(containerColor)
            .border(1.dp, borderColor, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1,
        )
    }
}

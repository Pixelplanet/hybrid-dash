package com.tomwi.hybriddash.ui

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh

data class MapCamera(
    val centerLat: Double,
    val centerLon: Double,
    val zoom: Double,
)

data class TileKey(val z: Int, val x: Int, val y: Int)

data class TileGridRange(
    val zoom: Int,
    val minX: Int,
    val maxX: Int,
    val minY: Int,
    val maxY: Int,
    val tilePx: Double,
    val originScreenX: Float,
    val originScreenY: Float,
)

/**
 * Pure-Kotlin Web Mercator (EPSG:3857) projection and camera math for interactive OpenStreetMap
 * rendering with fractional pinch-zooming, panning, and GPS route framing.
 */
object OsmProjection {
    const val TILE_SIZE = 256.0
    const val MIN_ZOOM = 2.0
    const val MAX_ZOOM = 18.0
    private const val MAX_LAT = 85.05112878

    fun worldSizePx(zoom: Double): Double = TILE_SIZE * 2.0.pow(zoom.coerceIn(MIN_ZOOM, MAX_ZOOM))

    fun latLonToWorldPx(lat: Double, lon: Double, zoom: Double): Pair<Double, Double> {
        val latC = lat.coerceIn(-MAX_LAT, MAX_LAT)
        val size = worldSizePx(zoom)
        val xNorm = (lon + 180.0) / 360.0
        val sinLat = sin(Math.toRadians(latC))
        val yNorm = 0.5 - ln((1.0 + sinLat) / (1.0 - sinLat)) / (4.0 * PI)
        return (xNorm * size) to (yNorm.coerceIn(0.0, 1.0) * size)
    }

    fun worldPxToLatLon(wx: Double, wy: Double, zoom: Double): Pair<Double, Double> {
        val size = worldSizePx(zoom)
        val clampedY = wy.coerceIn(0.0, size)
        val rawLon = (wx / size) * 360.0 - 180.0
        val lon = ((rawLon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        val n = PI - 2.0 * PI * (clampedY / size)
        val lat = Math.toDegrees(atan(sinh(n))).coerceIn(-MAX_LAT, MAX_LAT)
        return lat to lon
    }

    fun latLonToScreen(
        lat: Double,
        lon: Double,
        camera: MapCamera,
        widthPx: Float,
        heightPx: Float,
    ): Pair<Float, Float> {
        val (cWx, cWy) = latLonToWorldPx(camera.centerLat, camera.centerLon, camera.zoom)
        val (pWx, pWy) = latLonToWorldPx(lat, lon, camera.zoom)
        return ((widthPx * 0.5 + (pWx - cWx)).toFloat()) to ((heightPx * 0.5 + (pWy - cWy)).toFloat())
    }

    fun panCamera(camera: MapCamera, dragDxPx: Float, dragDyPx: Float): MapCamera {
        val (cWx, cWy) = latLonToWorldPx(camera.centerLat, camera.centerLon, camera.zoom)
        val (lat, lon) = worldPxToLatLon(cWx - dragDxPx, cWy - dragDyPx, camera.zoom)
        return camera.copy(centerLat = lat, centerLon = lon)
    }

    fun zoomCameraAround(
        camera: MapCamera,
        zoomFactor: Float,
        focalX: Float,
        focalY: Float,
        widthPx: Float,
        heightPx: Float,
    ): MapCamera {
        if (zoomFactor <= 0f || widthPx <= 0f || heightPx <= 0f) return camera
        val newZoom = (camera.zoom + ln(zoomFactor.toDouble()) / ln(2.0)).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val (cWxOld, cWyOld) = latLonToWorldPx(camera.centerLat, camera.centerLon, camera.zoom)
        val dxFromCenter = focalX - widthPx * 0.5
        val dyFromCenter = focalY - heightPx * 0.5
        val (anchorLat, anchorLon) = worldPxToLatLon(cWxOld + dxFromCenter, cWyOld + dyFromCenter, camera.zoom)
        val (anchorWxNew, anchorWyNew) = latLonToWorldPx(anchorLat, anchorLon, newZoom)
        val (newCenterLat, newCenterLon) = worldPxToLatLon(anchorWxNew - dxFromCenter, anchorWyNew - dyFromCenter, newZoom)
        return MapCamera(newCenterLat, newCenterLon, newZoom)
    }

    fun fitRouteCamera(
        points: List<Pair<Double, Double>>,
        widthPx: Double,
        heightPx: Double,
        paddingPx: Double = 44.0,
    ): MapCamera {
        if (points.isEmpty()) return MapCamera(0.0, 0.0, 14.0)
        if (points.size == 1 || widthPx <= 0.0 || heightPx <= 0.0) {
            return MapCamera(points.first().first, points.first().second, 15.0)
        }
        val minLat = points.minOf { it.first }
        val maxLat = points.maxOf { it.first }
        val minLon = points.minOf { it.second }
        val maxLon = points.maxOf { it.second }

        val (tlx, tly) = latLonToWorldPx(maxLat, minLon, 0.0)
        val (brx, bry) = latLonToWorldPx(minLat, maxLon, 0.0)
        val spanWorldX = (brx - tlx).coerceAtLeast(1e-6)
        val spanWorldY = (bry - tly).coerceAtLeast(1e-6)
        val availW = (widthPx - paddingPx * 2.0).coerceAtLeast(48.0)
        val availH = (heightPx - paddingPx * 2.0).coerceAtLeast(48.0)
        val zoomX = ln(availW / spanWorldX) / ln(2.0)
        val zoomY = ln(availH / spanWorldY) / ln(2.0)
        val zoom = minOf(zoomX, zoomY).coerceIn(MIN_ZOOM, 17.0)

        val (midLat, midLon) = worldPxToLatLon((tlx + brx) * 0.5, (tly + bry) * 0.5, 0.0)
        return MapCamera(midLat, midLon, zoom)
    }

    fun visibleTiles(camera: MapCamera, widthPx: Float, heightPx: Float): TileGridRange {
        val z = floor(camera.zoom).toInt().coerceIn(2, 18)
        val tileCount = 1 shl z
        val tilePx = TILE_SIZE * 2.0.pow(camera.zoom - z)
        val (cWx, cWy) = latLonToWorldPx(camera.centerLat, camera.centerLon, camera.zoom)
        val screenLeftWx = cWx - widthPx * 0.5
        val screenTopWy = cWy - heightPx * 0.5
        val screenRightWx = cWx + widthPx * 0.5
        val screenBottomWy = cWy + heightPx * 0.5

        val minX = floor(screenLeftWx / tilePx).toInt().coerceIn(0, tileCount - 1)
        val maxX = floor(screenRightWx / tilePx).toInt().coerceIn(0, tileCount - 1)
        val minY = floor(screenTopWy / tilePx).toInt().coerceIn(0, tileCount - 1)
        val maxY = floor(screenBottomWy / tilePx).toInt().coerceIn(0, tileCount - 1)

        val originScreenX = (minX * tilePx - screenLeftWx).toFloat()
        val originScreenY = (minY * tilePx - screenTopWy).toFloat()
        return TileGridRange(
            zoom = z,
            minX = minX,
            maxX = maxX,
            minY = minY,
            maxY = maxY,
            tilePx = tilePx,
            originScreenX = originScreenX,
            originScreenY = originScreenY,
        )
    }
}

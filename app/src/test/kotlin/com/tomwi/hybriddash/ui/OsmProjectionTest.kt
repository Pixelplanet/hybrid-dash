package com.tomwi.hybriddash.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OsmProjectionTest {
    @Test fun `latLonToWorldPx and worldPxToLatLon round-trip accurately`() {
        val lat = 50.1109
        val lon = 8.6821
        val (wx, wy) = OsmProjection.latLonToWorldPx(lat, lon, 14.0)
        val (rLat, rLon) = OsmProjection.worldPxToLatLon(wx, wy, 14.0)
        assertEquals(lat, rLat, 1e-6)
        assertEquals(lon, rLon, 1e-6)
    }

    @Test fun `fitRouteCamera centers and fits real GPS route bounds`() {
        val pts = listOf(50.100 to 8.660, 50.125 to 8.705)
        val cam = OsmProjection.fitRouteCamera(pts, widthPx = 900.0, heightPx = 700.0)
        assertTrue(cam.zoom in 11.0..15.5)
        for ((lat, lon) in pts) {
            val (sx, sy) = OsmProjection.latLonToScreen(lat, lon, cam, 900f, 700f)
            assertTrue("sx=$sx out of bounds", sx in 20f..880f)
            assertTrue("sy=$sy out of bounds", sy in 20f..680f)
        }
    }

    @Test fun `panCamera and zoomCameraAround keep anchor stable under focal point`() {
        val cam = MapCamera(50.11, 8.68, 13.0)
        val focalX = 320f
        val focalY = 210f
        val w = 800f
        val h = 600f
        val zoomed = OsmProjection.zoomCameraAround(cam, zoomFactor = 1.8f, focalX = focalX, focalY = focalY, widthPx = w, heightPx = h)
        assertTrue(zoomed.zoom > cam.zoom)

        // Screen coordinates of anchor before vs after zoom should stay unchanged
        val (cWx, cWy) = OsmProjection.latLonToWorldPx(cam.centerLat, cam.centerLon, cam.zoom)
        val (anchorLat, anchorLon) = OsmProjection.worldPxToLatLon(cWx + (focalX - w / 2f), cWy + (focalY - h / 2f), cam.zoom)
        val (afterX, afterY) = OsmProjection.latLonToScreen(anchorLat, anchorLon, zoomed, w, h)
        assertEquals(focalX, afterX, 1.0f)
        assertEquals(focalY, afterY, 1.0f)

        val panned = OsmProjection.panCamera(cam, dragDxPx = 100f, dragDyPx = -60f)
        val (shiftedX, shiftedY) = OsmProjection.latLonToScreen(cam.centerLat, cam.centerLon, panned, w, h)
        assertEquals(w * 0.5f + 100f, shiftedX, 1.0f)
        assertEquals(h * 0.5f - 60f, shiftedY, 1.0f)
    }

    @Test fun `visibleTiles stays bounded inside valid tile grid indices`() {
        val cam = MapCamera(50.11, 8.68, 14.3)
        val grid = OsmProjection.visibleTiles(cam, widthPx = 800f, heightPx = 600f)
        val maxIdx = (1 shl grid.zoom) - 1
        assertEquals(14, grid.zoom)
        assertTrue(grid.minX in 0..maxIdx && grid.maxX in grid.minX..maxIdx)
        assertTrue(grid.minY in 0..maxIdx && grid.maxY in grid.minY..maxIdx)
    }
}

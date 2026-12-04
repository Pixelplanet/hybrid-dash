package com.tomwi.hybriddash.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomTileLayoutTest {
    @Test fun `defaults include all tiles with chassis and engine enabled`() {
        val defaults = CustomTileLayout.defaults()
        assertEquals(CustomTileId.entries.size, defaults.size)
        assertTrue(defaults.first { it.id == CustomTileId.CHASSIS_DYNAMICS }.enabled)
        assertTrue(defaults.first { it.id == CustomTileId.ENGINE_IGNITION }.enabled)
        assertFalse(defaults.first { it.id == CustomTileId.POWER_FLOW }.enabled)
    }

    @Test fun `encode and decode preserve custom order and visibility`() {
        val reordered = CustomTileLayout.move(CustomTileLayout.defaults(), CustomTileId.ENGINE_IGNITION, -1)
        val toggled = CustomTileLayout.toggle(reordered, CustomTileId.POWER_FLOW)
        val encoded = CustomTileLayout.encode(toggled)
        val decoded = CustomTileLayout.decode(encoded)
        assertEquals(toggled, decoded)
        assertEquals(CustomTileId.ENGINE_IGNITION, decoded[0].id)
        assertTrue(decoded.first { it.id == CustomTileId.POWER_FLOW }.enabled)
    }

    @Test fun `decode ignores unknown tokens, deduplicates, and appends missing tiles`() {
        val decoded = CustomTileLayout.decode("UNKNOWN_TILE:1,TPMS_TIRES:0,TPMS_TIRES:1,POWER_FLOW:1")
        assertEquals(CustomTileId.entries.size, decoded.size)
        assertEquals(CustomTileId.TPMS_TIRES, decoded[0].id)
        assertFalse(decoded[0].enabled)
        assertEquals(CustomTileId.POWER_FLOW, decoded[1].id)
        assertTrue(decoded[1].enabled)
        assertEquals(CustomTileId.entries.size, decoded.map { it.id }.toSet().size)
    }

    @Test fun `move clamps cleanly at list boundaries`() {
        val defaults = CustomTileLayout.defaults()
        val atTop = CustomTileLayout.move(defaults, defaults.first().id, -1)
        assertEquals(defaults, atTop)
        val atBottom = CustomTileLayout.move(defaults, defaults.last().id, 1)
        assertEquals(defaults, atBottom)
    }
}

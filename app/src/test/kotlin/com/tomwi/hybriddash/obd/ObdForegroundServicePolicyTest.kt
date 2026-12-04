package com.tomwi.hybriddash.obd

import android.content.pm.ServiceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdForegroundServicePolicyTest {
    @Test fun `canStartAdapterSession checks bluetooth for ADAPTER and allows RECORDED_DRIVE`() {
        assertFalse(ObdForegroundService.canStartAdapterSession(DataSource.ADAPTER, hasBt = false, deviceAddress = null))
        assertFalse(ObdForegroundService.canStartAdapterSession(DataSource.ADAPTER, hasBt = true, deviceAddress = null))
        assertFalse(ObdForegroundService.canStartAdapterSession(DataSource.ADAPTER, hasBt = true, deviceAddress = "  "))
        assertFalse(ObdForegroundService.canStartAdapterSession(DataSource.ADAPTER, hasBt = false, deviceAddress = "00:04:3E:5A:11:22"))
        assertTrue(ObdForegroundService.canStartAdapterSession(DataSource.ADAPTER, hasBt = true, deviceAddress = "00:04:3E:5A:11:22"))
        assertTrue(ObdForegroundService.canStartAdapterSession(DataSource.RECORDED_DRIVE, hasBt = false, deviceAddress = null))
    }

    @Test fun `resolveForegroundTypes only requests foreground types for active ADAPTER sessions`() {
        assertEquals(0, ObdForegroundService.resolveForegroundTypes(DataSource.RECORDED_DRIVE, hasBt = true, hasLoc = true))
        assertEquals(0, ObdForegroundService.resolveForegroundTypes(DataSource.ADAPTER, hasBt = false, hasLoc = false))
        assertEquals(0, ObdForegroundService.resolveForegroundTypes(DataSource.ADAPTER, hasBt = false, hasLoc = true))
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            ObdForegroundService.resolveForegroundTypes(DataSource.ADAPTER, hasBt = true, hasLoc = true),
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            ObdForegroundService.resolveForegroundTypes(DataSource.ADAPTER, hasBt = true, hasLoc = false),
        )
    }
}

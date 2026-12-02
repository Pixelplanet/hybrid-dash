package com.tomwi.hybriddash.obd

import android.content.pm.ServiceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdForegroundServicePolicyTest {
    @Test fun `canStartAdapterSession requires bluetooth permission and non-blank address for ADAPTER`() {
        assertFalse(ObdForegroundService.canStartAdapterSession(DataSource.ADAPTER, hasBt = false, deviceAddress = null))
        assertFalse(ObdForegroundService.canStartAdapterSession(DataSource.ADAPTER, hasBt = true, deviceAddress = null))
        assertFalse(ObdForegroundService.canStartAdapterSession(DataSource.ADAPTER, hasBt = true, deviceAddress = "  "))
        assertTrue(ObdForegroundService.canStartAdapterSession(DataSource.ADAPTER, hasBt = true, deviceAddress = "00:04:3E:5A:11:22"))

        assertTrue(ObdForegroundService.canStartAdapterSession(DataSource.SIMULATOR, hasBt = false, deviceAddress = null))
        assertTrue(ObdForegroundService.canStartAdapterSession(DataSource.REPLAY, hasBt = false, deviceAddress = null))
    }

    @Test fun `resolveForegroundTypes only includes location for active ADAPTER sessions`() {
        assertEquals(0, ObdForegroundService.resolveForegroundTypes(DataSource.SIMULATOR, hasBt = false, hasLoc = false))
        assertEquals(0, ObdForegroundService.resolveForegroundTypes(DataSource.SIMULATOR, hasBt = false, hasLoc = true))
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            ObdForegroundService.resolveForegroundTypes(DataSource.SIMULATOR, hasBt = true, hasLoc = true),
        )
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

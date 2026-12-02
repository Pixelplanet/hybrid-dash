package com.tomwi.hybriddash.obd

import android.content.pm.ServiceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdForegroundServicePolicyTest {
    @Test fun `canStartAdapterSession requires bluetooth permission and non-blank address`() {
        assertFalse(ObdForegroundService.canStartAdapterSession(hasBt = false, deviceAddress = null))
        assertFalse(ObdForegroundService.canStartAdapterSession(hasBt = true, deviceAddress = null))
        assertFalse(ObdForegroundService.canStartAdapterSession(hasBt = true, deviceAddress = "  "))
        assertFalse(ObdForegroundService.canStartAdapterSession(hasBt = false, deviceAddress = "00:04:3E:5A:11:22"))
        assertTrue(ObdForegroundService.canStartAdapterSession(hasBt = true, deviceAddress = "00:04:3E:5A:11:22"))
    }

    @Test fun `resolveForegroundTypes requires bluetooth and adds location when granted`() {
        assertEquals(0, ObdForegroundService.resolveForegroundTypes(hasBt = false, hasLoc = false))
        assertEquals(0, ObdForegroundService.resolveForegroundTypes(hasBt = false, hasLoc = true))
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            ObdForegroundService.resolveForegroundTypes(hasBt = true, hasLoc = true),
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            ObdForegroundService.resolveForegroundTypes(hasBt = true, hasLoc = false),
        )
    }
}

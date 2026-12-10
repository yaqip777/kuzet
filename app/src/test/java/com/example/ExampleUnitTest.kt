package com.example

import com.example.data.CameraQuality
import com.example.data.ThemeMode
import com.example.security.PermissionStatusSnapshot
import com.example.security.PermissionStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun `theme mode and camera quality map persisted ids cleanly`() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromId("system"))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromId("light"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromId("dark"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromId("unknown"))

        assertEquals(CameraQuality.STANDARD, CameraQuality.fromId("standard"))
        assertEquals(CameraQuality.HIGH, CameraQuality.fromId("high"))
        assertEquals(CameraQuality.STANDARD, CameraQuality.fromId("unknown"))
    }

    @Test
    fun `permission chain steps resolve in strict order`() {
        val initial = PermissionStatusSnapshot(notificationsGranted = false)
        assertEquals(PermissionStep.CAMERA, initial.nextMissingStep)
        assertEquals(4, initial.missingCount)

        val afterCamera = initial.copy(cameraGranted = true)
        assertEquals(PermissionStep.NOTIFICATIONS, afterCamera.nextMissingStep)

        val afterNotifs = afterCamera.copy(notificationsGranted = true)
        assertEquals(PermissionStep.DEVICE_ADMIN, afterNotifs.nextMissingStep)

        val afterAdmin = afterNotifs.copy(deviceAdminActive = true)
        assertEquals(PermissionStep.BATTERY_OPTIMIZATION, afterAdmin.nextMissingStep)

        val allReady = afterAdmin.copy(batteryOptimizationIgnored = true)
        assertEquals(PermissionStep.COMPLETE, allReady.nextMissingStep)
        assertTrue(allReady.allGranted)
    }
}

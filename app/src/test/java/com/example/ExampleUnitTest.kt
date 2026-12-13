package com.example

import com.example.data.CameraQuality
import com.example.data.IntruderPhotoRepository
import com.example.data.SentinelPreferences
import com.example.data.ThemeMode
import com.example.security.PermissionStatusSnapshot
import com.example.security.PermissionStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        assertEquals(5, initial.missingCount)

        val afterCamera = initial.copy(cameraGranted = true)
        assertEquals(PermissionStep.NOTIFICATIONS, afterCamera.nextMissingStep)

        val afterNotifs = afterCamera.copy(notificationsGranted = true)
        assertEquals(PermissionStep.DEVICE_ADMIN, afterNotifs.nextMissingStep)

        val afterAdmin = afterNotifs.copy(deviceAdminActive = true)
        assertEquals(PermissionStep.OVERLAY, afterAdmin.nextMissingStep)

        val afterOverlay = afterAdmin.copy(overlayGranted = true)
        assertEquals(PermissionStep.BATTERY_OPTIMIZATION, afterOverlay.nextMissingStep)

        val allReady = afterOverlay.copy(batteryOptimizationIgnored = true)
        assertEquals(PermissionStep.COMPLETE, allReady.nextMissingStep)
        assertTrue(allReady.allGranted)
    }

    @Test
    fun `every failed attempt from threshold onward triggers capture even rapidly`() {
        val t0 = 1_765_465_979_000L

        // Threshold = 1: 1st, 2nd, 3rd rapid attempts (500ms apart) ALL trigger with incrementing count
        val (c1, cap1) = SentinelPreferences.evaluateFailedAttempt(0, 0L, threshold = 1, nowMs = t0)
        assertEquals(1, c1)
        assertTrue(cap1)

        val (c2, cap2) = SentinelPreferences.evaluateFailedAttempt(c1, t0, threshold = 1, nowMs = t0 + 500L)
        assertEquals(2, c2)
        assertTrue(cap2)

        val (c3, cap3) = SentinelPreferences.evaluateFailedAttempt(c2, t0 + 500L, threshold = 1, nowMs = t0 + 900L)
        assertEquals(3, c3)
        assertTrue(cap3)

        // Threshold = 2: 1st ignored, 2nd AND 3rd capture
        val (t2c1, t2cap1) = SentinelPreferences.evaluateFailedAttempt(0, 0L, threshold = 2, nowMs = t0)
        assertEquals(1, t2c1)
        assertFalse(t2cap1)

        val (t2c2, t2cap2) = SentinelPreferences.evaluateFailedAttempt(t2c1, t0, threshold = 2, nowMs = t0 + 800L)
        assertEquals(2, t2c2)
        assertTrue(t2cap2)

        val (t2c3, t2cap3) = SentinelPreferences.evaluateFailedAttempt(t2c2, t0 + 800L, threshold = 2, nowMs = t0 + 1600L)
        assertEquals(3, t2c3)
        assertTrue(t2cap3)

        // 15+ minute gap resets attempt count back to 1
        val (resetCount, _) = SentinelPreferences.evaluateFailedAttempt(
            previousCount = 3,
            lastAttemptTs = t0,
            threshold = 1,
            nowMs = t0 + SentinelPreferences.ATTEMPT_WINDOW_RESET_MS + 1L,
        )
        assertEquals(1, resetCount)
    }

    @Test
    fun `unique intruder filenames preserve millisecond timestamp and attempt metadata`() {
        val ts1 = 1_765_465_979_123L
        val ts2 = 1_765_465_979_456L

        val f1 = IntruderPhotoRepository.buildUniqueFileName(ts1, attemptNumber = 1)
        val f2 = IntruderPhotoRepository.buildUniqueFileName(ts2, attemptNumber = 2)
        val f3 = IntruderPhotoRepository.buildUniqueFileName(ts2, attemptNumber = 2, uniqueSuffix = "a1b2c3")

        assertEquals("intruder_1765465979123_attempt1.jpg", f1)
        assertEquals("intruder_1765465979456_attempt2.jpg", f2)
        assertNotEquals(f2, f3)

        val meta1 = IntruderPhotoRepository.parsePhotoMetadataFromFileName(f1)
        assertNotNull(meta1)
        assertEquals(ts1, meta1!!.timestampMillis)
        assertEquals(1, meta1.attemptNumber)

        val meta3 = IntruderPhotoRepository.parsePhotoMetadataFromFileName(f3)
        assertNotNull(meta3)
        assertEquals(ts2, meta3!!.timestampMillis)
        assertEquals(2, meta3.attemptNumber)

        val legacyMeta = IntruderPhotoRepository.parsePhotoMetadataFromFileName("IMG_20261211_071500.jpg")
        assertNotNull(legacyMeta)
        assertNull(legacyMeta!!.attemptNumber)
    }
}

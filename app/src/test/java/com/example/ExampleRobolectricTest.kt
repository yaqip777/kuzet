package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.IntruderPhotoRepository
import com.example.data.SentinelPreferences
import com.example.data.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

    @Test
    fun `app name matches Observer`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Observer", appName)
    }

    @Test
    fun `failed attempt threshold and burst settings persist accurately`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SentinelPreferences(context)

        prefs.setThemeMode(ThemeMode.DARK)
        assertEquals(ThemeMode.DARK, prefs.themeMode)

        prefs.setBurstPhotoCount(3)
        assertEquals(3, prefs.burstPhotoCount)

        prefs.setCameraQuality(com.example.data.CameraQuality.HIGH)
        assertEquals(com.example.data.CameraQuality.HIGH, prefs.cameraQuality)

        prefs.setFailedAttemptThreshold(3)
        val t0 = 1_700_000_000_000L
        assertNull(prefs.recordFailedAttemptAndGetCaptureAttempt(t0))
        assertNull(prefs.recordFailedAttemptAndGetCaptureAttempt(t0 + 500L))
        assertEquals(3, prefs.recordFailedAttemptAndGetCaptureAttempt(t0 + 1_000L))
        assertEquals(4, prefs.recordFailedAttemptAndGetCaptureAttempt(t0 + 1_500L))

        prefs.resetFailedAttempts()
        assertNull(prefs.recordFailedAttemptAndGetCaptureAttempt(t0 + 2_000L))
    }

    @Test
    fun `app lock pin hashes and verifies securely`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SentinelPreferences(context)

        prefs.setAppLockPin("4829")
        assertTrue(prefs.isAppLockEnabled)
        assertTrue(prefs.verifyAppLockPin("4829"))
        assertFalse(prefs.verifyAppLockPin("0000"))

        prefs.clearAppLockPin()
        assertFalse(prefs.isAppLockEnabled)
    }

    @Test
    fun `vault directory creates nomedia and unique millisecond intruder filenames`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(IntruderPhotoRepository.isNomediaPresent(context))
        val ts = 1_765_465_979_123L
        val file1 = IntruderPhotoRepository.createOutputFile(context, ts, attemptNumber = 1)
        val file2 = IntruderPhotoRepository.createOutputFile(context, ts, attemptNumber = 2)
        assertTrue(file1.name.matches(Regex("""intruder_\d+_attempt1(_[a-zA-Z0-9]+)?\.jpg""")))
        assertTrue(file2.name.matches(Regex("""intruder_\d+_attempt2(_[a-zA-Z0-9]+)?\.jpg""")))
        assertNotEquals(file1.name, file2.name)
    }
}

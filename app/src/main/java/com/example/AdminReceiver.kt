package com.example

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.UserHandle
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.SentinelPreferences
import com.example.security.PermissionHelper

/**
 * Receives Device Administration security callbacks from Android's [android.app.admin.DevicePolicyManager].
 *
 * Only triggers [CameraCaptureService] when:
 * 1. The master protection toggle (`prefs.isProtectionEnabled`) is turned **ON**.
 * 2. The configured failed-attempts threshold (1st, 2nd, or 3rd wrong password) is reached.
 * 3. Rapid consecutive bursts are debounced cleanly.
 */
class AdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Log.i(TAG, "Sentinel Device Admin enabled.")
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        Log.i(TAG, "Sentinel Device Admin disabled; pausing protection.")
        val prefs = SentinelPreferences(context)
        prefs.setProtectionEnabled(false)
        prefs.resetFailedAttempts()
    }

    /**
     * Resets the consecutive failed-attempt counter when the rightful owner unlocks the phone.
     */
    override fun onPasswordSucceeded(context: Context, intent: Intent, user: UserHandle) {
        SentinelPreferences(context).resetFailedAttempts()
    }

    @Deprecated("Handled by UserHandle overload on API 26+")
    override fun onPasswordSucceeded(context: Context, intent: Intent) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            SentinelPreferences(context).resetFailedAttempts()
        }
    }

    /**
     * Modern API 26+ failed-password callback.
     * Deliberately omits `super.onPasswordFailed(context, intent, user)` to prevent the platform
     * base class from delegating to the deprecated two-argument overload.
     */
    override fun onPasswordFailed(context: Context, intent: Intent, user: UserHandle) {
        handleFailedUnlockAttempt(context)
    }

    @Deprecated("Handled by UserHandle overload on API 26+")
    override fun onPasswordFailed(context: Context, intent: Intent) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            handleFailedUnlockAttempt(context)
        }
    }

    private fun handleFailedUnlockAttempt(context: Context) {
        val appContext = context.applicationContext
        val prefs = SentinelPreferences(appContext)

        // Master protection toggle check
        if (!prefs.isProtectionEnabled) {
            Log.d(TAG, "Failed password ignored because master protection switch is OFF.")
            return
        }

        if (!PermissionHelper.hasCameraPermission(appContext)) {
            Log.w(TAG, "Failed password detected, but CAMERA permission is not granted.")
            return
        }

        // Trigger capture once threshold is reached AND on every subsequent failed attempt
        val attemptNumber = prefs.recordFailedAttemptAndGetCaptureAttempt()
        if (attemptNumber == null) {
            Log.d(
                TAG,
                "Failed password #${prefs.consecutiveFailedAttempts} logged; threshold (${prefs.failedAttemptThreshold}) not met yet."
            )
            return
        }

        val serviceIntent = CameraCaptureService.createTriggerIntent(
            context = appContext,
            triggerSource = CameraCaptureService.TRIGGER_FAILED_UNLOCK,
            burstCount = prefs.burstPhotoCount,
            quality = prefs.cameraQuality,
            attemptNumber = attemptNumber,
        )

        try {
            ContextCompat.startForegroundService(appContext, serviceIntent)
            Log.i(
                TAG,
                "Triggered CameraCaptureService for Attempt #$attemptNumber (burst=${prefs.burstPhotoCount})."
            )
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Unable to start CameraCaptureService from background", e)
        } catch (e: SecurityException) {
            Log.e(TAG, "Missing foreground camera service permission", e)
        }
    }

    companion object {
        private const val TAG = "SentinelAdminReceiver"
    }
}

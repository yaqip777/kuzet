package com.example

import android.app.ForegroundServiceStartNotAllowedException
import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.UserHandle
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.IntruderPhotoRepository
import com.example.data.SentinelPreferences
import com.example.security.PermissionHelper

/**
 * Receives Device Administration security callbacks from Android's [android.app.admin.DevicePolicyManager].
 *
 * Uses Device Protected Storage via [SentinelPreferences] so Direct Boot / Before First Unlock (BFU)
 * events after a reboot never crash on locked Credential Encrypted storage, and surfaces clear
 * error feedback if Android 14–16 blocks background FGS camera start without overlay exemption.
 */
class AdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Log.i(TAG, "Sentinel Device Admin enabled.")
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        Log.i(TAG, "Sentinel Device Admin disabled; pausing protection.")
        try {
            val prefs = SentinelPreferences(context)
            prefs.setProtectionEnabled(false)
            prefs.resetFailedAttempts()
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Unable to update preferences while storage is locked", e)
        }
    }

    /**
     * Resets the consecutive failed-attempt counter when the rightful owner unlocks the phone.
     */
    override fun onPasswordSucceeded(context: Context, intent: Intent, user: UserHandle) {
        safelyResetFailedAttempts(context)
    }

    @Deprecated("Handled by UserHandle overload on API 26+")
    override fun onPasswordSucceeded(context: Context, intent: Intent) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            safelyResetFailedAttempts(context)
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

    private fun safelyResetFailedAttempts(context: Context) {
        try {
            SentinelPreferences(context).resetFailedAttempts()
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Unable to reset failed attempts (storage locked)", e)
        }
    }

    private fun handleFailedUnlockAttempt(context: Context) {
        val appContext = context.applicationContext
        val prefs = try {
            SentinelPreferences(appContext)
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Direct Boot storage error reading preferences on failed unlock", e)
            return
        }

        // Master protection toggle check (stored in Device Protected Storage)
        if (!prefs.isProtectionEnabled) {
            Log.d(TAG, "Failed password ignored because master protection switch is OFF.")
            return
        }

        if (!PermissionHelper.hasCameraPermission(appContext)) {
            Log.w(TAG, "Failed password detected, but CAMERA permission is not granted.")
            IntruderPhotoRepository.notifyCaptureError(
                appContext.getString(R.string.msg_capture_missing_camera)
            )
            return
        }

        // Trigger capture once threshold is reached AND on every subsequent failed attempt
        val attemptNumber = try {
            prefs.recordFailedAttemptAndGetCaptureAttempt()
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Failed to record attempt count in preferences", e)
            return
        }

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
        } catch (e: SecurityException) {
            Log.e(TAG, "OS denied background camera foreground service (SecurityException)", e)
            notifyBackgroundStartFailure(appContext, e)
        } catch (e: IllegalStateException) {
            val isFgsDenied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            Log.e(TAG, "Unable to start CameraCaptureService from background (fgsDenied=$isFgsDenied)", e)
            notifyBackgroundStartFailure(appContext, e)
        }
    }

    private fun notifyBackgroundStartFailure(appContext: Context, error: Exception) {
        val message = if (!PermissionHelper.hasOverlayPermission(appContext)) {
            appContext.getString(R.string.msg_capture_overlay_required)
        } else {
            appContext.getString(R.string.msg_capture_service_error, error.localizedMessage ?: "")
        }
        IntruderPhotoRepository.notifyCaptureError(message)
    }

    companion object {
        private const val TAG = "SentinelAdminReceiver"
    }
}

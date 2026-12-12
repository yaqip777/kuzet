package com.example.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import java.security.SecureRandom

enum class ThemeMode(val id: String) {
    SYSTEM("system"),
    DARK("dark"),
    LIGHT("light");

    companion object {
        fun fromId(id: String?): ThemeMode =
            entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

enum class CameraQuality(val id: String) {
    STANDARD("standard"),
    HIGH("high");

    companion object {
        fun fromId(id: String?): CameraQuality =
            entries.firstOrNull { it.id == id } ?: STANDARD
    }
}

/**
 * Lightweight synchronous preferences store for Sentinel.
 *
 * Uses SharedPreferences so [com.example.AdminReceiver] (a synchronous BroadcastReceiver)
 * can inspect protection toggles, attempt thresholds, burst count, and camera quality
 * immediately without async overhead, while exposing reactive [StateFlow]s for Compose UI.
 */
class SentinelPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val isOnboardingComplete: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_COMPLETE, false)

    val isProtectionEnabled: Boolean
        get() = prefs.getBoolean(KEY_PROTECTION_ENABLED, false)

    val lastCaptureTimestampMs: Long
        get() = prefs.getLong(KEY_LAST_CAPTURE_TS, 0L)

    val themeMode: ThemeMode
        get() = ThemeMode.fromId(prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.id))

    val failedAttemptThreshold: Int
        get() = prefs.getInt(KEY_FAILED_ATTEMPT_THRESHOLD, 1).coerceIn(1, 3)

    val burstPhotoCount: Int
        get() = prefs.getInt(KEY_BURST_PHOTO_COUNT, 1).coerceIn(1, 3)

    val cameraQuality: CameraQuality
        get() = CameraQuality.fromId(prefs.getString(KEY_CAMERA_QUALITY, CameraQuality.STANDARD.id))

    val isAppLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_APP_LOCK_ENABLED, false) && hasAppLockPinConfigured()

    fun hasAppLockPinConfigured(): Boolean =
        !prefs.getString(KEY_APP_LOCK_HASH, null).isNullOrEmpty() &&
            !prefs.getString(KEY_APP_LOCK_SALT, null).isNullOrEmpty()

    fun setOnboardingComplete(complete: Boolean) {
        prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETE, complete).apply()
        _onboardingCompleteFlow.value = complete
    }

    fun setProtectionEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PROTECTION_ENABLED, enabled).apply()
        _protectionEnabledFlow.value = enabled
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.id).apply()
        _themeModeFlow.value = mode
    }

    fun setFailedAttemptThreshold(threshold: Int) {
        val clamped = threshold.coerceIn(1, 3)
        prefs.edit().putInt(KEY_FAILED_ATTEMPT_THRESHOLD, clamped).apply()
        _failedAttemptThresholdFlow.value = clamped
    }

    fun setBurstPhotoCount(count: Int) {
        val clamped = count.coerceIn(1, 3)
        prefs.edit().putInt(KEY_BURST_PHOTO_COUNT, clamped).apply()
        _burstPhotoCountFlow.value = clamped
    }

    fun setCameraQuality(quality: CameraQuality) {
        prefs.edit().putString(KEY_CAMERA_QUALITY, quality.id).apply()
        _cameraQualityFlow.value = quality
    }

    /**
     * Hashes and stores a 4-digit App Lock PIN using a per-installation random 16-byte salt
     * and SHA-256 so the raw PIN is never persisted in SharedPreferences.
     */
    fun setAppLockPin(pin: String) {
        require(pin.length == 4 && pin.all { it.isDigit() }) { "PIN must be 4 digits" }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = hashPin(pin, salt)
        prefs.edit()
            .putString(KEY_APP_LOCK_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_APP_LOCK_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .putBoolean(KEY_APP_LOCK_ENABLED, true)
            .apply()
        _appLockEnabledFlow.value = true
    }

    fun verifyAppLockPin(candidatePin: String): Boolean {
        if (candidatePin.length != 4 || !candidatePin.all { it.isDigit() }) return false
        val saltB64 = prefs.getString(KEY_APP_LOCK_SALT, null) ?: return false
        val hashB64 = prefs.getString(KEY_APP_LOCK_HASH, null) ?: return false
        val salt = Base64.decode(saltB64, Base64.NO_WRAP)
        val expectedHash = Base64.decode(hashB64, Base64.NO_WRAP)
        val actualHash = hashPin(candidatePin, salt)
        return MessageDigest.isEqual(expectedHash, actualHash)
    }

    fun setAppLockEnabled(enabled: Boolean) {
        if (enabled && !hasAppLockPinConfigured()) return
        prefs.edit().putBoolean(KEY_APP_LOCK_ENABLED, enabled).apply()
        _appLockEnabledFlow.value = isAppLockEnabled
    }

    fun clearAppLockPin() {
        prefs.edit()
            .remove(KEY_APP_LOCK_SALT)
            .remove(KEY_APP_LOCK_HASH)
            .putBoolean(KEY_APP_LOCK_ENABLED, false)
            .apply()
        _appLockEnabledFlow.value = false
    }

    fun recordLastCapture(timestampMs: Long) {
        prefs.edit().putLong(KEY_LAST_CAPTURE_TS, timestampMs).apply()
        _lastCaptureTimestampFlow.value = timestampMs
    }

    val consecutiveFailedAttempts: Int
        get() = prefs.getInt(KEY_CONSECUTIVE_FAILED_ATTEMPTS, 0)

    /**
     * Increments consecutive failed password attempts and evaluates the configured
     * [failedAttemptThreshold].
     *
     * Once [failedAttemptThreshold] is reached (e.g., 1st, 2nd, or 3rd), returns the current
     * attempt number on **that attempt and every subsequent failed attempt** until
     * [resetFailedAttempts] is called on unlock. Rapid consecutive triggers are never dropped.
     *
     * Returns `null` when the attempt count is still below [failedAttemptThreshold].
     */
    @Synchronized
    fun recordFailedAttemptAndGetCaptureAttempt(nowMs: Long = System.currentTimeMillis()): Int? {
        val lastAttemptTs = prefs.getLong(KEY_LAST_FAILED_ATTEMPT_TS, 0L)
        val storedPreviousCount = prefs.getInt(KEY_CONSECUTIVE_FAILED_ATTEMPTS, 0)
        val (currentCount, shouldCapture) = evaluateFailedAttempt(
            previousCount = storedPreviousCount,
            lastAttemptTs = lastAttemptTs,
            threshold = failedAttemptThreshold,
            nowMs = nowMs,
        )

        prefs.edit()
            .putInt(KEY_CONSECUTIVE_FAILED_ATTEMPTS, currentCount)
            .putLong(KEY_LAST_FAILED_ATTEMPT_TS, nowMs)
            .commit()

        return if (shouldCapture) currentCount else null
    }

    @Synchronized
    fun resetFailedAttempts() {
        prefs.edit()
            .putInt(KEY_CONSECUTIVE_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LAST_FAILED_ATTEMPT_TS, 0L)
            .commit()
    }

    fun syncFlowsFromDisk() {
        _onboardingCompleteFlow.value = isOnboardingComplete
        _protectionEnabledFlow.value = isProtectionEnabled
        _lastCaptureTimestampFlow.value = lastCaptureTimestampMs
        _themeModeFlow.value = themeMode
        _failedAttemptThresholdFlow.value = failedAttemptThreshold
        _burstPhotoCountFlow.value = burstPhotoCount
        _cameraQualityFlow.value = cameraQuality
        _appLockEnabledFlow.value = isAppLockEnabled
    }

    private fun hashPin(pin: String, salt: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt)
        return digest.digest(pin.toByteArray(Charsets.UTF_8))
    }

    companion object {
        private const val PREFS_NAME = "sentinel_vault_prefs"
        private const val KEY_ONBOARDING_COMPLETE = "onboarding_complete"
        private const val KEY_PROTECTION_ENABLED = "protection_enabled"
        private const val KEY_LAST_CAPTURE_TS = "last_capture_ts"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_FAILED_ATTEMPT_THRESHOLD = "failed_attempt_threshold"
        private const val KEY_BURST_PHOTO_COUNT = "burst_photo_count"
        private const val KEY_CAMERA_QUALITY = "camera_quality"
        private const val KEY_CONSECUTIVE_FAILED_ATTEMPTS = "consecutive_failed_attempts"
        private const val KEY_LAST_FAILED_ATTEMPT_TS = "last_failed_attempt_ts"
        private const val KEY_APP_LOCK_ENABLED = "app_lock_enabled"
        private const val KEY_APP_LOCK_SALT = "app_lock_salt"
        private const val KEY_APP_LOCK_HASH = "app_lock_hash"

        /** Reset attempt counter if > 15 minutes pass without unlock/failure. */
        const val ATTEMPT_WINDOW_RESET_MS = 15 * 60_000L

        /**
         * Pure evaluation for consecutive failed unlock attempts:
         * - Resets count to 1 if [ATTEMPT_WINDOW_RESET_MS] elapsed since [lastAttemptTs].
         * - Otherwise increments [previousCount] by 1.
         * - Triggers capture (`shouldCapture = true`) on the attempt matching [threshold] AND
         *   on every subsequent failed attempt (`currentCount >= threshold`).
         */
        fun evaluateFailedAttempt(
            previousCount: Int,
            lastAttemptTs: Long,
            threshold: Int,
            nowMs: Long,
        ): Pair<Int, Boolean> {
            val effectivePrevious = if (lastAttemptTs <= 0L || nowMs - lastAttemptTs > ATTEMPT_WINDOW_RESET_MS) {
                0
            } else {
                previousCount.coerceAtLeast(0)
            }
            val currentCount = effectivePrevious + 1
            val effectiveThreshold = threshold.coerceIn(1, 3)
            return currentCount to (currentCount >= effectiveThreshold)
        }

        @Volatile
        var isSessionUnlocked: Boolean = false

        @Volatile
        var isInternalActivityTransition: Boolean = false

        private val _onboardingCompleteFlow = MutableStateFlow(false)
        val onboardingCompleteFlow: StateFlow<Boolean> = _onboardingCompleteFlow.asStateFlow()

        private val _protectionEnabledFlow = MutableStateFlow(false)
        val protectionEnabledFlow: StateFlow<Boolean> = _protectionEnabledFlow.asStateFlow()

        private val _lastCaptureTimestampFlow = MutableStateFlow(0L)
        val lastCaptureTimestampFlow: StateFlow<Long> = _lastCaptureTimestampFlow.asStateFlow()

        private val _themeModeFlow = MutableStateFlow(ThemeMode.SYSTEM)
        val themeModeFlow: StateFlow<ThemeMode> = _themeModeFlow.asStateFlow()

        private val _failedAttemptThresholdFlow = MutableStateFlow(1)
        val failedAttemptThresholdFlow: StateFlow<Int> = _failedAttemptThresholdFlow.asStateFlow()

        private val _burstPhotoCountFlow = MutableStateFlow(1)
        val burstPhotoCountFlow: StateFlow<Int> = _burstPhotoCountFlow.asStateFlow()

        private val _cameraQualityFlow = MutableStateFlow(CameraQuality.STANDARD)
        val cameraQualityFlow: StateFlow<CameraQuality> = _cameraQualityFlow.asStateFlow()

        private val _appLockEnabledFlow = MutableStateFlow(false)
        val appLockEnabledFlow: StateFlow<Boolean> = _appLockEnabledFlow.asStateFlow()
    }
}
